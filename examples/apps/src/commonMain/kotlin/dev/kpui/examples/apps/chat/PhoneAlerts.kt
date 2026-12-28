package dev.kpui.examples.apps.chat

import dev.kpui.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [ChatAlerts] on a phone: another app that wakes this one, or a connection of its own. It keeps
 * what the user chose in [settings] and has [phone] and the user's server ([pushTo]) follow it.
 *
 * A waking app knows this one by a random word, and gives out an address where the server says
 * that something is new. It answers when it likes, also long after it was asked, so the platform
 * passes on what it says ([gave], [refused], [ended], [paused]). Any app can say such things:
 * only who knows the word counts.
 *
 * @param pushTo tells the server the address, or with `null` to forget it, and throws
 * [ChatProblem]; it does nothing when the server knows already, or nobody is signed in.
 */
class PhoneAlerts(
    private val settings: SettingsStore,
    private val phone: Phone,
    private val newWord: () -> String,
    private val pushTo: suspend (address: String?) -> Unit,
) : ChatAlerts {
    /** What a phone does for this. */
    interface Phone {
        /** The apps that can wake others. */
        fun wakingApps(): List<AlertWay.Through>

        /** Asks [app] for an address for this app, which calls itself [word] there. The same word again gets the same address. */
        fun register(app: String, word: String)
        fun unregister(app: String, word: String)

        /** Keeps this app running and its connection open, or ends that. */
        fun stayConnected(on: Boolean)

        /** Asks the user for leave to show notifications, where that takes one. */
        suspend fun mayNotify(): Boolean
    }

    private val held = MutableStateFlow(AlertState(read(), ways()))
    override val state: StateFlow<AlertState> = held.asStateFlow()

    private val way get() = held.value.way
    private var word: String?
        get() = settings[WORD]
        set(value) = settings.set(WORD, value)
    private var address: String?
        get() = settings[ADDRESS]
        set(value) = settings.set(ADDRESS, value)

    /** An app that was just asked for the first time: how it is called there, and what it answers. */
    private class Asked(val name: String, val word: String, val answer: CompletableDeferred<String>)

    private var asked: Asked? = null
    private val choosing = Mutex()

    private var signedIn = false

    private fun ways() = phone.wakingApps() + AlertWay.Connection

    private fun read(): AlertWay? {
        val kept = settings.lines(WAY)
        return when (kept.firstOrNull()) {
            OFF -> AlertWay.Off
            CONNECTION -> AlertWay.Connection
            THROUGH -> if (kept.size == 3) AlertWay.Through(kept[1], kept[2]) else null
            else -> null
        }
    }

    private fun keep(way: AlertWay) {
        settings.setLines(
            WAY,
            when (way) {
                AlertWay.Off -> listOf(OFF)
                AlertWay.Connection -> listOf(CONNECTION)
                is AlertWay.Through -> listOf(THROUGH, way.app, way.name)
            },
        )
        held.update { it.copy(way = way, trouble = null) }
    }

    override suspend fun choose(way: AlertWay) = choosing.withLock {
        val before = held.value
        if (way == before.way && before.trouble == null) return@withLock
        if (way != AlertWay.Off && !phone.mayNotify()) {
            throw ChatProblem("This app may not show notifications. Allow them in the phone's settings, and choose again.")
        }
        val oldApp = (before.way as? AlertWay.Through)?.app
        val oldWord = word
        if (way is AlertWay.Through) {
            val new = Asked(way.name, newWord(), CompletableDeferred())
            asked = new
            try {
                phone.register(way.app, new.word)
                val given = withTimeoutOrNull(ANSWER_MILLIS) { new.answer.await() }
                    ?: throw ChatProblem("${way.name} does not answer. Open it once, and choose it again.")
                pushTo(given)
                word = new.word
                address = given
            } catch (e: Exception) {
                phone.unregister(way.app, new.word)
                throw e
            } finally {
                asked = null
            }
        } else {
            word = null
            address = null
        }
        keep(way)
        phone.stayConnected(way == AlertWay.Connection && signedIn)
        // The word is another one by now, so that what the app says to this is not taken for trouble.
        if (oldApp != null && oldWord != null) phone.unregister(oldApp, oldWord)
        if (way !is AlertWay.Through) tellServer()
    }

    /**
     * The app has come before the user: looks for waking apps that came or went, and asks the
     * chosen one again, in case it has forgotten this app or has another address by now.
     */
    suspend fun look() {
        held.update { it.copy(ways = ways()) }
        val way = way
        if (way is AlertWay.Through) {
            if (held.value.ways.none { it is AlertWay.Through && it.app == way.app }) {
                trouble("${way.name} is no longer on this phone. Choose another way, or install it again.")
                return
            }
            phone.register(way.app, word ?: newWord().also { word = it })
        }
        tellServer()
    }

    /** The user has [now] signed in, or out. Without chats there is nothing to stay connected for. */
    suspend fun signedIn(now: Boolean) {
        signedIn = now
        phone.stayConnected(now && way == AlertWay.Connection)
        if (now) tellServer()
    }

    /** Whether the app that [word] was made for speaks. */
    fun knows(word: String?): Boolean = word != null && (word == this.word || word == asked?.word)

    /** The waking app has [address] for this one: the first, or a new one. */
    suspend fun gave(word: String?, address: String) {
        val asked = asked
        if (asked != null && word == asked.word) {
            asked.answer.complete(address)
        } else if (word != null && word == this.word) {
            this.address = address
            tellServer()
        }
    }

    /** The waking app does not do it, and says [why]. */
    fun refused(word: String?, why: Refusal) {
        val asked = asked
        if (asked != null && word == asked.word) {
            asked.answer.completeExceptionally(ChatProblem(why.words(asked.name)))
        } else if (word != null && word == this.word) {
            trouble(why.words((way as? AlertWay.Through)?.name ?: return))
        }
    }

    /** The waking app has ended it by itself: the user has removed this app there. */
    suspend fun ended(word: String?) {
        if (word == null || word != this.word) return
        address = null
        tellServer()
        trouble("${(way as? AlertWay.Through)?.name ?: return} does not wake this app any more. Choose it again, or another way.")
    }

    /** The waking app has lost its own connection. Once it is back it says so with [gave]. */
    fun paused(word: String?) {
        if (word == null || word != this.word) return
        trouble("${(way as? AlertWay.Through)?.name ?: return} has no connection at the moment.")
    }

    private fun trouble(words: String?) = held.update { it.copy(trouble = words) }

    private suspend fun tellServer() {
        val through = way as? AlertWay.Through
        try {
            pushTo(if (through != null) address else null)
            if (through != null && address != null) trouble(null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ChatProblem) {
            // What the server does not have to say any more does no harm: nobody is woken by it.
            if (through != null) trouble(e.message)
        }
    }

    /** Why a waking app refuses. */
    enum class Refusal {
        /** It wants the user to do something in it first. */
        NeedsUser,

        /** It can't reach its own server. */
        NoConnection,
        Other,
        ;

        internal fun words(name: String) = when (this) {
            NeedsUser -> "$name needs you first. Open the app, and choose it here again."
            NoConnection -> "$name has no connection at the moment. Try again later."
            Other -> "$name can't wake this app. Choose another way."
        }
    }

    companion object {
        /** Whether [AlertWay.Connection] is what the [settings] hold, for a start of the phone, before there are any chats. */
        fun staysConnected(settings: SettingsStore): Boolean = settings.lines(WAY).firstOrNull() == CONNECTION

        internal const val WAY = "alert-way"
        private const val WORD = "alert-word"
        private const val ADDRESS = "alert-address"
        internal const val OFF = "off"
        internal const val CONNECTION = "connection"
        private const val THROUGH = "through"

        /** How long a waking app may think about it. It asks its own server meanwhile. */
        private const val ANSWER_MILLIS = 20_000L
    }
}
