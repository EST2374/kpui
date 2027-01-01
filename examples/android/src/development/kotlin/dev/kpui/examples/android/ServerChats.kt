package dev.kpui.examples.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.media.MediaDataSource
import android.net.Uri
import android.os.PowerManager
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.NotificationResponse
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.android.AndroidNotifications
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.chat.AlertWay
import dev.kpui.examples.apps.chat.ChatBackend
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatNotifier
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatSound
import dev.kpui.examples.apps.chat.PhoneAlerts
import dev.kpui.examples.apps.messages.VoiceListener
import dev.kpui.examples.apps.messages.VoicePlayer
import dev.kpui.examples.messenger.AndroidChatStore
import dev.kpui.examples.messenger.AppLinkBrowser
import dev.kpui.examples.messenger.MatrixChats
import dev.kpui.examples.messenger.recordVoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID

/**
 * The user's own chats, once in the process: [ServerChatActivity] shows them, and without it a
 * message that wakes the app ([UnifiedPushReceiver]), the button of a notification or the open
 * connection ([ChatLink]) work with the same ones. Their store takes one user only.
 *
 * Everything here runs on the main thread.
 */
@OptIn(ExperimentalKpuiApi::class)
internal class ServerChats private constructor(private val context: Context) {
    /** The activity on the screen: it asks the user, and opens the browser. */
    var activity: ServerChatActivity? = null
        private set

    val browser = AppLinkBrowser("dev.kpui.chat") { address ->
        try {
            (activity ?: throw IOException("Nobody is there to sign in"))
                .startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (e: ActivityNotFoundException) {
            throw IOException("No browser opens here", e)
        }
    }
    private val account = phoneBackend(context)
    private val chats = MatrixChats(AndroidDates(context), account, browser, store = AndroidChatStore(context))
    private val settings = Kpui.settings(SETTINGS)
    val notifier = ChatNotifier(
        chats, AndroidNotifications(context, smallIcon = R.drawable.ic_new_message) { Intent(context, ServerChatActivity::class.java) }, settings,
    )
    val alerts = PhoneAlerts(settings, Phone(), { UUID.randomUUID().toString() }, chats::pushTo)
    private val scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher)

    init {
        // Until somebody needs the news, see [hold].
        chats.pause()
        // Not from an app that was only paused a moment ago, when the user wants no messages then.
        scope.launch { chats.state.collect { if (notifier.onScreen || tells) notifier.show(it) } }
        scope.launch {
            chats.state.filter { it.ready }.map { it.signedIn }.distinctUntilChanged().collectLatest {
                settled = true
                alerts.signedIn(it)
            }
        }
    }

    private val tells get() = alerts.state.value.way.let { it != null && it != AlertWay.Off }

    /** A model for the screen. The chats stay when it goes. */
    fun model() = ChatModel(object : ChatBackend by chats { override fun close() {} }, settings, alerts, account.savePlace, sound)

    private val sound = object : ChatSound {
        @SuppressLint("MissingPermission")
        override suspend fun record(): ChatSound.Recording {
            val asker = activity?.asker ?: throw ChatProblem("Open the chat first.")
            if (asker.ask(PermissionRequest(listOf(MICROPHONE)))[MICROPHONE] != PermissionState.Granted) {
                throw ChatProblem("Without the microphone nothing can be recorded. Android's settings for this app can allow it.")
            }
            return recordVoice(context)
        }

        // From memory: a file would be there for others to find.
        override fun player(bytes: ByteArray, type: String?, listener: VoiceListener): VoicePlayer =
            AndroidVoice(context, listener) { setDataSource(HeldSound(bytes)) }
    }

    private class HeldSound(private val bytes: ByteArray) : MediaDataSource() {
        override fun getSize(): Long = bytes.size.toLong()

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = minOf(size.toLong(), bytes.size - position).toInt()
            bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
            return count
        }

        override fun close() {}
    }

    // -----------------------------------------------------------------------------------------
    // Who needs what is new as it comes
    // -----------------------------------------------------------------------------------------

    private val holders = HashSet<Any>()

    /** Follows the server until [release] for the same [who]. */
    fun hold(who: Any) {
        holders += who
        chats.resume()
    }

    fun release(who: Any) {
        holders -= who
        if (holders.isEmpty()) chats.pause()
    }

    /** Whether [ChatLink] has something to do. */
    val linked: Boolean get() = staying || answering > 0

    /** Whether that is known already: after a start the chats have to be read first. */
    var settled = false
        private set
    private var staying = false
    private var answering = 0

    fun shown(activity: ServerChatActivity) {
        this.activity = activity
        hold(this)
        notifier.onScreen = true
        scope.launch { alerts.look() }
        ChatLink.follow(context, linked)
    }

    fun hidden(activity: ServerChatActivity) {
        if (this.activity !== activity) return
        this.activity = null
        notifier.onScreen = false
        release(this)
    }

    private val catching = Mutex()

    /** Something is new, says the app that wakes this one. */
    suspend fun wake() = awake("wake") {
        // Of several calls while one look is on its way, one more look is enough.
        if (waiting) return@awake
        waiting = true
        catching.withLock {
            waiting = false
            chats.catchUp()
            if (tells) notifier.show()
        }
    }

    private var waiting = false

    /**
     * Does what a button of a notification asks for. The answer needs the server, and Android
     * may stop an app nobody sees: it lets a notification's button start [ChatLink], which
     * shows only when it takes longer than a few seconds.
     */
    fun respond(response: NotificationResponse) {
        if (response.action == null) {
            scope.launch { notifier.respond(response) }
            return
        }
        val press = Any()
        answering++
        hold(press)
        ChatLink.follow(context, true)
        scope.launch {
            try {
                awake("answer") {
                    notifier.respond(response)
                    chats.sent()
                }
            } finally {
                answering--
                release(press)
                ChatLink.follow(context, linked)
            }
        }
    }

    // Keeps the processor on while [block] works, though not for longer than it may take.
    private suspend fun awake(what: String, block: suspend () -> Unit) {
        val lock = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kpui:chat-$what")
        lock.acquire(90_000)
        try {
            block()
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private inner class Phone : PhoneAlerts.Phone {
        private val push = UnifiedPush(context)
        override fun wakingApps() = push.apps()
        override fun register(app: String, word: String) = push.register(app, word)
        override fun unregister(app: String, word: String) = push.unregister(app, word)

        override fun stayConnected(on: Boolean) {
            staying = on
            ChatLink.follow(context, linked)
        }

        override suspend fun mayNotify(): Boolean {
            val needed = Kpui.notifications.permissions
            if (needed.isNotEmpty()) activity?.asker?.ask(PermissionRequest(needed))
            return context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        }
    }

    companion object {
        private var made: ServerChats? = null

        fun of(context: Context): ServerChats = made ?: ServerChats(context.applicationContext).also { made = it }

        /** After a start of the phone: without the chats, which take a while to read, when nothing has to be connected. */
        fun startIfConnected(context: Context) {
            if (PhoneAlerts.staysConnected(Kpui.settings(SETTINGS))) ChatLink.follow(context, true)
        }

        private const val SETTINGS = "chat"
        private const val MICROPHONE = Manifest.permission.RECORD_AUDIO
    }
}

/**
 * Runs before anything else in the process, as every provider does, and holds nothing: Android
 * may start the process only for the button of a notification, and somebody must listen for it
 * then. The application is not the place, since the released apps without these chats share it.
 */
class ServerChatStart : ContentProvider() {
    @OptIn(ExperimentalKpuiApi::class)
    override fun onCreate(): Boolean {
        val context = context ?: return false
        Kpui.notifications.onResponse(ChatNotifier.channel.id) { ServerChats.of(context).respond(it) }
        return true
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, arguments: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, arguments: Array<String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, arguments: Array<String>?): Int = 0
}
