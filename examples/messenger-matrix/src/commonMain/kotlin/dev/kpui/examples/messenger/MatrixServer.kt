package dev.kpui.examples.messenger

import de.connect2x.trixnity.clientserverapi.client.ClassicMatrixClientAuthProviderData
import de.connect2x.trixnity.clientserverapi.client.MatrixClientServerApiClient
import de.connect2x.trixnity.clientserverapi.client.MatrixClientServerApiClientImpl
import de.connect2x.trixnity.clientserverapi.client.useApi
import de.connect2x.trixnity.clientserverapi.model.authentication.IdentifierType
import de.connect2x.trixnity.clientserverapi.model.authentication.Login
import de.connect2x.trixnity.clientserverapi.model.authentication.LoginType
import de.connect2x.trixnity.clientserverapi.model.device.Device
import de.connect2x.trixnity.clientserverapi.model.push.PusherData
import de.connect2x.trixnity.clientserverapi.model.push.SetPushers
import de.connect2x.trixnity.core.ErrorResponse
import de.connect2x.trixnity.core.MatrixServerException
import de.connect2x.trixnity.core.model.ProfileField
import de.connect2x.trixnity.core.model.UserId
import dev.kpui.backend.Json
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodeURLPathPart
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException

/** Whether [e] says that nobody answered, rather than what somebody answered. */
internal fun isNoAnswer(e: Throwable): Boolean = e is IOException

/** What the app asks of Matrix homeservers around a sign-in. It sends nothing anywhere else. */
internal class MatrixServer(private val engine: HttpClientEngine) {
    /**
     * Finds the server that people call [name]: `example.org`, an address on it (`@anna:example.org`),
     * or where its API is. The name's `/.well-known/matrix/client` may point somewhere else.
     */
    suspend fun find(name: String, opensBrowser: Boolean): ChatServer {
        val asked = name.trim().trimEnd('/')
        val typed = if (asked.startsWith("@") && ':' in asked) asked.substringAfter(':') else asked
        val home = address(typed) ?: throw ChatProblem("“$asked” is not the name of a server. It looks like example.org.")
        val shown = typed.substringAfter("://")
        val pointed = open(home) { api ->
            try {
                api.discovery.getClient().getOrThrow().homeserver.baseUrl
            } catch (_: ResponseException) {
                null
            } catch (e: Exception) {
                // An answer, but none of Matrix's: a website's own page for everything it lacks.
                if (isNoAnswer(e)) throw e
                null
            }
        }
        val base = if (pointed == null) home else address(pointed) ?: throw ChatProblem("$shown names a chat server that can't be reached safely.")
        val ways = open(base) { api ->
            api.server.getVersions().getOrThrow()
            api.authentication.getLoginTypes().getOrThrow()
        }
        return ChatServer(shown, base, password = ways.any { it is LoginType.Password }, browser = opensBrowser && ways.any { it is LoginType.SSO })
    }

    /** The address of [server]'s own page to sign in, which leads back to [returnTo] with a word for [enter]. */
    fun page(server: ChatServer, returnTo: String): String = signInPage(server.address, null, returnTo)

    /** Signs in with the word that a sign-in page gave. It is good once. */
    suspend fun enter(address: String, server: String, word: String, device: String): MatrixSession =
        enter(address, server, refusal = NOT_IN) { it.authentication.login(token = word, type = LoginType.Token(), initialDeviceDisplayName = device) }

    suspend fun enter(address: String, server: String, username: String, password: String, device: String): MatrixSession = enter(address, server, refusal = "The name or the password is wrong.") {
        it.authentication.login(IdentifierType.User(username), password, type = LoginType.Password, initialDeviceDisplayName = device)
    }

    private suspend fun enter(
        address: String,
        server: String,
        refusal: String,
        login: suspend (MatrixClientServerApiClient) -> Result<Login.Response>,
    ): MatrixSession = open(address) { api ->
        val answer = login(api).getOrElse { e ->
            if (e is MatrixServerException && e.errorResponse is ErrorResponse.Forbidden) throw ChatProblem(refusal, e)
            throw e
        }
        MatrixSession(address, server, answer.userId.full, answer.deviceId, answer.accessToken, answer.userId.localpart)
    }

    /**
     * Signs in at [address] through [provider], another server that knows the user, without a
     * browser: [agree] gets the question the homeserver has for that server, and answers with the
     * address it leads back to. Returns the word for [enter].
     */
    suspend fun wordThrough(address: String, provider: String, returnTo: String, agree: suspend (question: String) -> String): String =
        HttpClient(engine) { limits(); followRedirects = false; expectSuccess = false }.use { http ->
            val question = http.get(signInPage(address, provider, returnTo))
            // The homeserver knows by it that who comes back is who left.
            val cookies = question.headers.getAll(HttpHeaders.SetCookie).orEmpty().map { it.substringBefore(';') }
            val back = agree(question.target())
            if (origin(back) != origin(address)) throw ChatProblem("The sign-in led to another server than ${Url(address).host}, so it was stopped.")
            val answer = http.get(back) { if (cookies.isNotEmpty()) header(HttpHeaders.Cookie, cookies.joinToString("; ")) }
            wordIn(answer.target(), returnTo)
        }

    /** The word in the address a sign-in page led to, which has to be [returnTo]. */
    fun wordIn(address: String, returnTo: String): String =
        address.takeIf { it.substringBefore('?') == returnTo }?.let { Url(it).parameters["loginToken"] }?.takeIf { it.isNotEmpty() }
            ?: throw ChatProblem(NOT_IN)

    /** The name others see of the user of [session]; what they are called there when they chose none. */
    suspend fun name(session: MatrixSession): String = open(session) { api ->
        val user = UserId(session.userId)
        api.user.getProfile(user).getOrThrow()[ProfileField.DisplayName]?.value?.takeIf { it.isNotBlank() } ?: user.localpart
    }

    suspend fun rename(session: MatrixSession, name: String) = open(session) { api ->
        api.user.setProfileField(UserId(session.userId), ProfileField.DisplayName(name)).getOrThrow()
    }

    /** The devices the user of [session] is signed in on, without this one. */
    suspend fun otherDevices(session: MatrixSession): List<Device> = open(session) { api ->
        api.device.getDevices().getOrThrow().filter { it.deviceId != session.deviceId }
    }

    /** Whether the server knows keys of this device already, which no other store than the one they were made in can go on with. */
    suspend fun hasKeys(session: MatrixSession): Boolean = open(session) { api ->
        val user = UserId(session.userId)
        api.key.getKeys(mapOf(user to setOf(session.deviceId))).getOrThrow().deviceKeys?.get(user)?.get(session.deviceId)?.signed?.keys?.keys.orEmpty().isNotEmpty()
    }

    /**
     * Where the push server that gave out [endpoint] takes what a Matrix server has to say, or
     * `null` when it does not. Whether it does it says itself (https://unifiedpush.org/users/gateway/):
     * an app could name another server for that, but this one is the only one the user has chosen.
     */
    suspend fun gateway(endpoint: String): String? {
        if ("://" !in endpoint) return null
        val server = endpoint.substringBefore("://") + "://" + endpoint.substringAfter("://").takeWhile { it != '/' && it != '?' }
        val gateway = (address(server) ?: return null) + "/_matrix/push/v1/notify"
        val answer = HttpClient(engine) { limits(); followRedirects = false; expectSuccess = false }.use { http ->
            val got = http.get(gateway)
            if (got.status.isSuccess()) got.bodyAsText() else return null
        }
        val says = runCatching { Json.parseObject(answer)["unifiedpush"] as? Map<*, *> }.getOrNull()
        return gateway.takeIf { says?.get("gateway") == "matrix" }
    }

    /** Has the server tell [endpoint], through its [gateway], that something is new, and in which chat, but nothing of what it says. */
    suspend fun push(session: MatrixSession, endpoint: String, gateway: String, device: String) = open(session) { api ->
        api.push.setPushers(SetPushers.Request.Set(APP, endpoint, "http", "kpui", device, "en", PusherData(format = "event_id_only", url = gateway))).getOrThrow()
    }

    suspend fun stopPush(session: MatrixSession, endpoint: String) = open(session) { it.push.setPushers(SetPushers.Request.Remove(APP, endpoint)).getOrThrow() }

    suspend fun leave(session: MatrixSession) = open(session) { it.authentication.logout().getOrThrow() }

    // Not on the UI's thread: making a client reads what all of Matrix's events look like, which
    // on a phone the user would feel.
    private suspend fun <T> open(address: String, block: suspend (MatrixClientServerApiClient) -> T): T = withContext(Dispatchers.Default) {
        MatrixClientServerApiClientImpl(Url(address), httpClientEngine = engine, httpClientConfig = { limits(); askOnce() }).use { block(it) }
    }

    private suspend fun <T> open(session: MatrixSession, block: suspend (MatrixClientServerApiClient) -> T): T = withContext(Dispatchers.Default) {
        ClassicMatrixClientAuthProviderData(Url(session.address), session.token, accessTokenExpiresInMs = null, refreshToken = null)
            .useApi(httpClientEngine = engine, httpClientConfig = limits) { block(it) }
    }

    private fun signInPage(address: String, provider: String?, returnTo: String): String = URLBuilder(address).apply {
        encodedPath = "/_matrix/client/v3/login/sso/redirect" + (provider?.let { "/" + it.encodeURLPathPart() } ?: "")
        parameters.append("redirectUrl", returnTo)
    }.buildString()

    // Where [this] leads: a redirect that is not followed.
    private fun HttpResponse.target(): String = headers[HttpHeaders.Location]?.takeIf { status.value in 300..399 }
        ?: throw ChatProblem(if (status.isSuccess()) NO_WAY_ON else "$NO_WAY_ON (${status.value})")

    companion object {
        /** For every client: Trixnity's has no time limit of its own, except where it waits for news. */
        val limits: HttpClientConfig<*>.() -> Unit = {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 30_000
            }
        }

        // Trixnity asks again and again for minutes when a server has had enough. Whoever typed a
        // wrong password a few times should hear that at once.
        private val askOnce: HttpClientConfig<*>.() -> Unit = { install(HttpRequestRetry) { noRetry() } }

        /** What the server calls this app where it pushes to it. */
        private const val APP = "dev.kpui.chat"

        private const val NOT_IN = "The server did not let you in. Try again."
        private const val NO_WAY_ON = "The chat server did not take your kpui account."

        /**
         * [text] as the address of a server, without a path: `https://` unless it is this very
         * machine. `null` when it is none, or one that everybody on the way could listen to.
         */
        fun address(text: String): String? {
            if (text.isBlank() || text.any { it.isWhitespace() || it == '@' || it == '?' || it == '#' }) return null
            val host = text.substringAfter("://").substringBefore('/').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
            val here = host == "localhost" || host == "127.0.0.1" || host == "[::1]"
            val url = runCatching { Url(if ("://" in text) text else (if (here) "http://" else "https://") + text) }.getOrNull() ?: return null
            if (url.host.isBlank() || url.protocol != URLProtocol.HTTPS && !(here && url.protocol == URLProtocol.HTTP)) return null
            return origin(url)
        }

        private fun origin(address: String): String? = runCatching { origin(Url(address)) }.getOrNull()

        private fun origin(url: Url): String = "${url.protocol.name}://${url.host}" + if (url.port == url.protocol.defaultPort) "" else ":${url.port}"
    }
}
