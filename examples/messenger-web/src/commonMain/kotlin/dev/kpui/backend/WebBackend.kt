package dev.kpui.backend

import dev.kpui.Div
import dev.kpui.Kpui
import dev.kpui.Subscription
import dev.kpui.View
import java.io.IOException
import java.util.Calendar
import java.util.TimeZone

// What the chats name of the client of kpui-backend, which talks through the JVM's sockets. A page
// has no kpui account of its device: people sign in at their chat server, on its own page where it
// has one, and that of a kpui server leads to the account (MESSENGER-ROADMAP C14).

/** What this device calls itself when it signs in. */
class DeviceInfo(val name: String, val platform: String)

/** What a kpui server says went wrong. None answers a page, so nothing here makes one. */
class Problem(val status: Int, val code: String, val title: String)

class ProblemException(val problem: Problem) : Exception("${problem.status} ${problem.code}: ${problem.title}")

/** There is no session: on a page there never is one. */
class SignedOutException : IOException("Signed out")

/** Where a kpui server's chat server is, and how one signs in there with an account of the server. */
class ChatConfig(val homeserver: String, val serverName: String, val identityProvider: String, val redirectUrl: String)

/** The calls of a kpui server that the chats name. */
class BackendApi private constructor() {
    suspend fun chatConfig(@Suppress("UNUSED_PARAMETER") token: String): ChatConfig = throw SignedOutException()

    suspend fun authorize(@Suppress("UNUSED_PARAMETER") token: String, @Suppress("UNUSED_PARAMETER") query: String): String = throw SignedOutException()
}

/** Where a session is kept between two visits. */
interface TokenVault {
    /** Whether this platform keeps secrets at all; without, signing in lasts for this visit only. */
    val available: Boolean get() = true

    suspend fun read(key: String): String?

    suspend fun write(key: String, value: String)

    suspend fun delete(key: String)
}

/** [TokenVault] in [Kpui.secrets], which a page has once it chose a place for them (`BrowserSecrets`). */
object SecretsVault : TokenVault {
    override val available: Boolean get() = Kpui.secrets.available
    override suspend fun read(key: String): String? = Kpui.secrets.read(key)
    override suspend fun write(key: String, value: String) = Kpui.secrets.write(key, value)
    override suspend fun delete(key: String) = Kpui.secrets.delete(key)
}

/** The kpui account of this device: none, on a page. [savePlace] is how the page hands a file to the browser. */
class Backend(val deviceInfo: DeviceInfo, val savePlace: SavePlace) {
    val signedIn: Boolean get() = false

    /** The address of the account's server. */
    val server: String get() = ""

    suspend fun <T> authorized(@Suppress("UNUSED_PARAMETER") call: suspend (api: BackendApi, token: String) -> T): T = throw SignedOutException()

    fun onAccountChange(@Suppress("UNUSED_PARAMETER") listener: (signedIn: Boolean) -> Unit): Subscription = Subscription {}

    fun wordsFor(problem: Problem): String = problem.title
}

/** The page of the kpui account. Nothing on a page leads to it. */
class AccountView(@Suppress("UNUSED_PARAMETER") backend: Backend, @Suppress("UNUSED_PARAMETER") title: String, @Suppress("UNUSED_PARAMETER") onBack: () -> Unit) : View() {
    override fun render() = Div()
}

/** Times as the contract writes them: RFC 3339 in UTC, here only written. */
object Iso {
    private val utc = TimeZone.getTimeZone("UTC")

    /** [millis] since 1970 as `2026-12-20T19:02:55.000Z`. */
    fun format(millis: Long): String {
        val c = Calendar.getInstance(utc).apply { timeInMillis = millis }
        fun two(n: Int) = n.toString().padStart(2, '0')
        return "${c.get(Calendar.YEAR).toString().padStart(4, '0')}-${two(c.get(Calendar.MONTH) + 1)}-${two(c.get(Calendar.DAY_OF_MONTH))}" +
            "T${two(c.get(Calendar.HOUR_OF_DAY))}:${two(c.get(Calendar.MINUTE))}:${two(c.get(Calendar.SECOND))}" +
            ".${c.get(Calendar.MILLISECOND).toString().padStart(3, '0')}Z"
    }
}
