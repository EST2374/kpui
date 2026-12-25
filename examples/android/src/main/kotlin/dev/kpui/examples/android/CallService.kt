package dev.kpui.examples.android

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.VideoProfile
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.NotificationAction
import dev.kpui.NotificationImportance
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import dev.kpui.android.AndroidNotifications
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.phone.CallControl
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.contacts.PhoneNumbers
import java.util.Locale
import dev.kpui.Notification as KpuiNotification
import dev.kpui.NotificationChannel as KpuiChannel

/**
 * The calls the phone has right now, shared by [KpuiInCallService], which Telecom tells about
 * them, the call screen ([CallActivity]) and the notification ([CallNotifier]). Everything here
 * runs on the main thread, where Telecom calls the service.
 */
object PhoneCalls {
    /** The call screen's model; [CallActivity] shows it. */
    val model: CallModel by lazy { CallModel(AndroidDates(appContext)) }

    internal lateinit var appContext: Context
    internal var service: KpuiInCallService? = null
    internal val calls = ArrayList<Call>()
    private val names = HashMap<String, String?>()

    /** The call the screen shows: one that rings first, then the one that talks, then any. */
    val shown: Call?
        get() = calls.firstOrNull { it.state == Call.STATE_RINGING }
            ?: calls.firstOrNull { it.state == Call.STATE_ACTIVE }
            ?: calls.firstOrNull { it.state != Call.STATE_DISCONNECTED }
            ?: calls.firstOrNull()

    /** Writes the shown call into [model] and the notification. */
    internal fun refresh() {
        val call = shown
        if (call == null) {
            model.clear()
            CallNotifier.stop(appContext)
            return
        }
        val number = numberOf(call)
        val audio = service?.callAudioState
        model.show(
            control = Control(call),
            number = format(number),
            name = nameOf(number),
            phase = phaseOf(call),
            connectedAt = call.details.connectTimeMillis,
            muted = audio?.isMuted ?: model.muted,
            speaker = audio?.route == CallAudioState.ROUTE_SPEAKER,
            others = calls.count { it !== call && it.state != Call.STATE_DISCONNECTED },
        )
        CallNotifier.update(appContext)
    }

    internal fun phaseOf(call: Call): CallPhase = when (call.state) {
        // Only a call that comes in rings; one placed from here dials.
        Call.STATE_RINGING -> CallPhase.Ringing
        Call.STATE_ACTIVE -> CallPhase.Active
        Call.STATE_HOLDING -> CallPhase.Holding
        Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> CallPhase.Ended
        else -> CallPhase.Dialing
    }

    internal fun numberOf(call: Call): String = call.details.handle?.schemeSpecificPart.orEmpty()

    private fun format(number: String): String {
        if (number.isEmpty()) return number
        val telephony = appContext.getSystemService(TelephonyManager::class.java)
        val country = PhoneNumbers.country(telephony?.networkCountryIso, telephony?.simCountryIso, Locale.getDefault().country)
        return PhoneNumberUtils.formatNumber(number, country) ?: number
    }

    /** The contact's name for [number], looked up once per number while the app runs. */
    internal fun nameOf(number: String): String? {
        if (number.isEmpty()) return null
        if (appContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return names.getOrPut(number) {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            try {
                appContext.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            } catch (e: RuntimeException) {
                null
            }
        }
    }

    /** What the call screen's buttons do to one call. */
    private class Control(val call: Call) : CallControl {
        override fun answer() = call.answer(VideoProfile.STATE_AUDIO_ONLY)
        override fun decline() = call.reject(false, null)
        override fun hangUp() = call.disconnect()
        override fun mute(on: Boolean) { service?.setMuted(on) }

        @Suppress("DEPRECATION") // setAudioRoute works on every version; endpoints are T5.
        override fun speaker(on: Boolean) {
            service?.setAudioRoute(if (on) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE)
        }

        override fun hold(on: Boolean) = if (on) call.hold() else call.unhold()

        override fun tone(key: Char) {
            call.playDtmfTone(key)
            call.stopDtmfTone()
        }

        override fun equals(other: Any?): Boolean = other is Control && other.call === call
        override fun hashCode(): Int = System.identityHashCode(call)
    }
}

/**
 * The phone app's part in Telecom (APPS-ROADMAP.md, T3): while kpui is the default phone app,
 * Telecom binds this service for every call and reports its changes here. It keeps
 * [PhoneCalls] current, opens the call screen for calls placed from the phone and leaves
 * incoming calls to the notification, whose full-screen intent opens the screen over the lock
 * screen.
 */
class KpuiInCallService : InCallService() {
    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (state == Call.STATE_SELECT_PHONE_ACCOUNT) pickAccount(call)
            PhoneCalls.refresh()
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) = PhoneCalls.refresh()
    }

    override fun onCreate() {
        super.onCreate()
        PhoneCalls.appContext = applicationContext
        PhoneCalls.service = this
        CallNotifier.listen(this)
    }

    override fun onCallAdded(call: Call) {
        PhoneCalls.calls += call
        call.registerCallback(callback)
        if (call.state == Call.STATE_SELECT_PHONE_ACCOUNT) pickAccount(call)
        PhoneCalls.refresh()
        // A call placed from the phone opens its screen at once. A ringing one goes through the
        // notification: Android lets it open the screen over the lock screen, and shows it as
        // a banner while the phone is in use.
        if (PhoneCalls.phaseOf(call) != CallPhase.Ringing) CallActivity.open(this)
    }

    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(callback)
        PhoneCalls.calls.remove(call)
        PhoneCalls.refresh()
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState) = PhoneCalls.refresh()

    override fun onDestroy() {
        if (PhoneCalls.service === this) PhoneCalls.service = null
        PhoneCalls.calls.clear()
        PhoneCalls.refresh()
        super.onDestroy()
    }

    /**
     * A phone with two SIMs and no default asks which one to call with. Choosing per call is
     * T6; until then the first SIM Telecom offers places it, so the call never waits.
     */
    private fun pickAccount(call: Call) {
        val accounts: List<PhoneAccountHandle>? = if (Build.VERSION.SDK_INT >= 33) {
            call.details.intentExtras?.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS, PhoneAccountHandle::class.java)
        } else {
            @Suppress("DEPRECATION")
            call.details.intentExtras?.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS)
        }
        val first = accounts?.firstOrNull()
        if (first != null) call.phoneAccountSelected(first, false) else call.disconnect()
    }
}

/**
 * The notification of a call, through kpui's notifications (K6) with a call style: with answer
 * and decline while it rings, and with hang up while it goes on. It is the foreground
 * notification of [CallKeeper], so the process stays while the call screen is in the
 * background, and its full screen opens the call screen when the phone is locked. It posts
 * through a host of its own, whose tap opens the call screen rather than the app's launcher
 * activity; the buttons come back through `Kpui.notifications` ([listen]).
 */
@OptIn(ExperimentalKpuiApi::class)
object CallNotifier {
    private val ringing = KpuiChannel(
        "calls-ringing", "Incoming calls", NotificationImportance.High,
        // Telecom rings and vibrates as the system's settings say; the channel stays quiet.
        sound = false, vibrate = false,
    )
    private val ongoing = KpuiChannel("calls-ongoing", "Ongoing calls", sound = false)
    private const val KEY = "call"
    private const val ANSWER = "answer"
    private const val DECLINE = "decline"
    private const val HANG_UP = "hang-up"

    /** The number Android knows the notification by, for `startForeground`. */
    val ID: Int get() = AndroidNotifications.androidId(KEY)
    private var keeping = false
    private var host: AppNotifications? = null

    /** Set by [CallKeeper] once it runs in the foreground: only then may a CallStyle be posted. */
    internal var foreground = false

    /** Hands the notification's buttons to the call; [KpuiInCallService] calls it when it starts. */
    fun listen(context: Context) {
        val app = context.applicationContext
        val handler: (NotificationResponse) -> Unit = { response ->
            val model = PhoneCalls.model
            when (response.action) {
                ANSWER -> {
                    model.answer()
                    CallActivity.open(app)
                }
                DECLINE -> model.decline()
                HANG_UP -> model.hangUp()
            }
        }
        Kpui.notifications.onResponse(ringing.id, handler)
        Kpui.notifications.onResponse(ongoing.id, handler)
    }

    // A notification Android refuses must never take the call down with the process: Telecom
    // would give the call to the phone's own dialer. Hence every post here is guarded.
    fun update(context: Context) {
        if (!keeping) {
            keeping = true
            val intent = Intent(context, CallKeeper::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            } catch (e: RuntimeException) {
                keeping = false
            }
            // The keeper posts the first notification itself, with startForeground.
            return
        }
        if (!foreground) return
        // Android drops updates of a notification that come faster than a few a second, and
        // answering a call brings a burst of state changes: the last one, which says the call
        // is answered, was lost and the banner kept offering answer and decline. So only a
        // change of what the notification shows posts it, a short moment after the burst.
        val model = PhoneCalls.model
        val shows = "${model.phase}|${model.name}|${model.number}|${model.phase == CallPhase.Active}"
        if (shows == posted) return
        main.removeCallbacks(post)
        main.postDelayed(post, SETTLE_MILLIS)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var posted: String? = null
    private const val SETTLE_MILLIS = 150L
    private val post = Runnable {
        if (!keeping || !foreground) return@Runnable
        val model = PhoneCalls.model
        posted = "${model.phase}|${model.name}|${model.number}|${model.phase == CallPhase.Active}"
        // The host catches what Android refuses; the call screen still controls the call.
        hostFor(PhoneCalls.appContext).post(notification())
    }

    fun stop(context: Context) {
        if (!keeping) return
        keeping = false
        foreground = false
        posted = null
        main.removeCallbacks(post)
        context.stopService(Intent(context, CallKeeper::class.java))
        hostFor(context).cancel(KEY)
    }

    /** The Android notification for [CallKeeper]'s `startForeground`. */
    fun build(context: Context): android.app.Notification = hostFor(context).build(notification())

    private fun hostFor(context: Context): AppNotifications = host ?: AppNotifications(
        context, PhoneActivity::class.java, smallIcon = R.drawable.ic_phone_notification, open = { CallActivity.intent(context.applicationContext) },
    ).also { host = it }

    /** What the notification shows for the call on the screen. */
    private fun notification(): KpuiNotification {
        val model = PhoneCalls.model
        val isRinging = model.phase == CallPhase.Ringing
        val who = model.name ?: model.number.ifEmpty { "Unknown number" }
        val connected = if (model.phase == CallPhase.Active && model.seconds >= 0) System.currentTimeMillis() - model.seconds * 1000L else null
        return KpuiNotification(
            id = KEY,
            channel = if (isRinging) ringing else ongoing,
            title = who,
            text = model.status,
            actions = if (isRinging) {
                listOf(NotificationAction(DECLINE, "Decline"), NotificationAction(ANSWER, "Answer"))
            } else {
                listOf(NotificationAction(HANG_UP, "Hang up"))
            },
            style = if (isRinging) {
                NotificationStyle.Call(who, answer = ANSWER, decline = DECLINE)
            } else {
                NotificationStyle.Call(who, hangUp = HANG_UP, since = connected)
            },
            ongoing = true,
            fullScreen = isRinging,
        )
    }
}

/**
 * Runs in the foreground while there is a call, with the call's notification, so Android keeps
 * the app (and the call's controls) when the call screen is in the background.
 */
class CallKeeper : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        PhoneCalls.appContext = applicationContext
        try {
            val notification = CallNotifier.build(this)
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(CallNotifier.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
            } else {
                startForeground(CallNotifier.ID, notification)
            }
            CallNotifier.foreground = true
            // The call may have changed while the keeper started.
            CallNotifier.update(this)
        } catch (e: RuntimeException) {
            // Android refused the foreground (or the call is already gone): no notification,
            // the call screen remains.
        }
        // Started again after the process went, with no call left: nothing to keep.
        if (PhoneCalls.calls.isEmpty()) stopSelf()
        return START_NOT_STICKY
    }
}
