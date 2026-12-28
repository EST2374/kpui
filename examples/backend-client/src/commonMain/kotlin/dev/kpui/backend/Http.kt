package dev.kpui.backend

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

/** A request to the server: [path] starts with `/` and carries its query. */
class HttpRequest(val method: String, val path: String, val body: String? = null, val token: String? = null)

/** The server's answer, and the version of the [contract] it serves, if it names one. */
class HttpResponse(val status: Int, val body: String, val contract: String? = null)

/**
 * How the client reaches a server: [UrlTransport] over the network, a fake server in the tests.
 * Both calls throw an [IOException] when the server cannot be reached.
 */
interface HttpTransport {
    /** Sends [request] and waits for the whole answer. */
    suspend fun send(request: HttpRequest): HttpResponse

    /**
     * Opens the Server-Sent Events stream at [path] and calls [onEvent] with each event's name
     * and data until the stream ends (returns) or the coroutine is cancelled. An answer other
     * than 200 throws a [ProblemException].
     */
    suspend fun events(path: String, token: String, onEvent: (name: String, data: String) -> Unit)

    /**
     * Sends [request] and writes the answer into [to] as it comes, however large it is; its
     * [HttpResponse.body] stays empty then. A refusal goes there instead, and nothing into [to].
     */
    suspend fun download(request: HttpRequest, to: OutputStream): HttpResponse = throw IOException("No downloads here")
}

/**
 * HTTP through `java.net`, which the desktop and Android both have, to the server at [baseUrl]
 * (`https://kpui.example.org`, or `http://localhost:8080` for one on this machine).
 *
 * With [certificate], the SHA-256 of one that the user took ([Backend.trust]), the server must show
 * that one, and an authority's word counts for nothing. A server in the user's own network whose
 * certificate is not accepted makes the calls throw an [UnknownServerException].
 *
 * Every request says which [app] sends it and which contract that was written for ([CONTRACT]).
 */
class UrlTransport(
    baseUrl: String,
    private val certificate: String? = null,
    private val timeoutMillis: Int = 20_000,
    private val app: AppInfo? = null,
) : HttpTransport {
    private val base = baseUrl.trimEnd('/')

    override suspend fun send(request: HttpRequest): HttpResponse = known {
        val connection = open(request.path, request.token)
        try {
            connection.requestMethod = request.method
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            if (request.body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(request.body.toByteArray()) }
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            HttpResponse(status, stream?.use { it.readBytes().decodeToString() } ?: "", connection.getHeaderField(CONTRACT_HEADER))
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun events(path: String, token: String, onEvent: (name: String, data: String) -> Unit) = known {
        val connection = open(path, token)
        try {
            connection.connectTimeout = timeoutMillis
            // The server writes a comment every 25 seconds: a minute of silence is a dead line.
            connection.readTimeout = 60_000
            connection.setRequestProperty("Accept", "text/event-stream")
            val status = connection.responseCode
            if (status != 200) throw problemOf(status, connection.errorStream?.use { it.readBytes().decodeToString() } ?: "")
            connection.inputStream.bufferedReader().use { reader ->
                var name = "message"
                val data = StringBuilder()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> {
                            if (data.isNotEmpty()) onEvent(name, data.toString())
                            name = "message"
                            data.clear()
                        }
                        line.startsWith(":") -> {}
                        line.startsWith("event:") -> name = line.substringAfter(':').trim()
                        line.startsWith("data:") -> {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.substringAfter(':').removePrefix(" "))
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun download(request: HttpRequest, to: OutputStream): HttpResponse = known {
        val connection = open(request.path, request.token)
        try {
            connection.requestMethod = request.method
            connection.connectTimeout = timeoutMillis
            // The server gathers what it sends on the way.
            connection.readTimeout = 60_000
            connection.setRequestProperty("Accept", "*/*")
            val status = connection.responseCode
            val contract = connection.getHeaderField(CONTRACT_HEADER)
            if (status >= 400) return@known HttpResponse(status, connection.errorStream?.use { it.readBytes().decodeToString() } ?: "", contract)
            connection.inputStream.use { from ->
                val part = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = from.read(part)
                    if (read < 0) break
                    to.write(part, 0, read)
                }
            }
            HttpResponse(status, "", contract)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Runs [call] and, when the server's certificate was not accepted, says which one it showed.
     * Only at home: on the internet such a certificate is a mistake or an attack, and no question.
     */
    private suspend fun <T> known(call: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.IO) {
        try {
            call()
        } catch (e: SSLException) {
            if (certificate == null && !HomeNetwork.has(base)) throw e
            val shown = OwnCertificate.ask(base, timeoutMillis)
            // The line broke for another reason, or the server has the right one again.
            if (shown == null || shown == certificate) throw e
            throw UnknownServerException(UnknownServer(base, shown, changed = certificate != null))
        }
    }

    private fun open(path: String, token: String?): HttpURLConnection {
        // A session kept from before such addresses were refused, or a caller that skipped
        // Backend.normalize: nothing of it leaves this device.
        if (Backend.unprotected(base)) throw UnprotectedServerException(base)
        val connection = URL(base + path).openConnection() as HttpURLConnection
        connection.setRequestProperty("Accept", "application/json, application/problem+json")
        connection.setRequestProperty(CONTRACT_HEADER, CONTRACT)
        connection.setRequestProperty("User-Agent", app?.userAgent ?: "kpui")
        if (certificate != null && connection is HttpsURLConnection) OwnCertificate.require(connection, certificate)
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        return connection
    }
}

/** [server] is written with `http://` and is not on this device ([Backend.unprotected]): nothing was sent to it. */
class UnprotectedServerException(val server: String) : IOException("$server has no https, so nothing is sent to it")

internal fun problemOf(status: Int, body: String): ProblemException {
    val parsed = runCatching { Problem.of(Json.parseObject(body)) }.getOrNull()
    return ProblemException(
        if (parsed != null && parsed.code != "unknown") parsed.copy(status = status)
        else Problem(status, "http.$status", body.take(200).ifBlank { "HTTP $status" }),
    )
}

/**
 * The contract's calls, one function each: the requests and answers as Kotlin values, an error
 * of the server's as a [ProblemException], no network as an [IOException]. It keeps nothing:
 * [Backend] holds the tokens and renews them.
 */
class BackendApi(
    private val transport: HttpTransport,
    /** Is told with every answer which contract the server serves; `null` when it does not say. */
    private val onContract: (String?) -> Unit = {},
) {
    private suspend fun call(method: String, path: String, body: Any? = null, token: String? = null): HttpResponse {
        return accepted(transport.send(HttpRequest(method, path, body?.let(Json::write), token)))
    }

    private fun accepted(response: HttpResponse): HttpResponse {
        onContract(response.contract)
        if (response.status >= 400) throw problemOf(response.status, response.body)
        return response
    }

    private suspend fun obj(method: String, path: String, body: Any? = null, token: String? = null): Map<String, Any?> =
        Json.parseObject(call(method, path, body, token).body)

    /**
     * `login`: signs this device in. [code] is one of the account's authenticator app or a
     * recovery code, for an account that has them turned on (`auth.totp_required` without).
     */
    suspend fun login(username: String, password: String, device: DeviceInfo, code: String? = null): Session =
        Session.of(
            obj(
                "POST", "/api/v1/auth/login",
                buildMap {
                    put("username", username); put("password", password); put("device", device.json())
                    if (code != null) put("totp_code", code)
                },
            ),
        )

    /** `register`: makes an account with an invite token and signs this device in. */
    suspend fun register(inviteToken: String, username: String, displayName: String, password: String, device: DeviceInfo): Session =
        Session.of(
            obj(
                "POST", "/api/v1/auth/register",
                mapOf(
                    "invite_token" to inviteToken, "username" to username, "display_name" to displayName,
                    "password" to password, "device" to device.json(),
                ),
            ),
        )

    /** `createInvite`: an invite for one member's account; only for an admin. */
    suspend fun createInvite(token: String): Invite = Invite.of(obj("POST", "/api/v1/invites", token = token))

    /** `listInvites`: those nobody used yet, of every admin. */
    suspend fun invites(token: String): List<OpenInvite> {
        @Suppress("UNCHECKED_CAST")
        return obj("GET", "/api/v1/invites", token = token).list("items").map { OpenInvite.of(it as Map<String, Any?>) }
    }

    /** `withdrawInvite`: the invite [id] makes no account any more. */
    suspend fun withdrawInvite(token: String, id: String) {
        call("DELETE", "/api/v1/invites/${enc(id)}", token = token)
    }

    /** `changePassword`: [new] in place of [password], and with [signOutOthers] the end of every other device's session. */
    suspend fun changePassword(token: String, password: String, new: String, signOutOthers: Boolean) {
        call("POST", "/api/v1/account/password", mapOf("password" to password, "new_password" to new, "sign_out_others" to signOutOthers), token)
    }

    /** `getTotpStatus`: whether signing in takes a code. */
    suspend fun totpStatus(token: String): TotpStatus = TotpStatus.of(obj("GET", TOTP, token = token))

    /** `startTotp`: a secret for an authenticator app, which counts once [confirmTotp] had a code of it. */
    suspend fun startTotp(token: String, password: String): TotpSetup = TotpSetup.of(obj("POST", TOTP, mapOf("password" to password), token))

    /** `confirmTotp`: turns codes on with the first one; answers the recovery codes, only this once. */
    suspend fun confirmTotp(token: String, code: String): List<String> = codes(obj("POST", "$TOTP/confirm", mapOf("code" to code), token))

    /** `renewRecoveryCodes`: new ones in place of those there were. */
    suspend fun renewRecoveryCodes(token: String, password: String): List<String> =
        codes(obj("POST", "$TOTP/recovery-codes", mapOf("password" to password), token))

    /** `disableTotp`: signing in takes no code from now on. */
    suspend fun disableTotp(token: String, password: String) {
        call("DELETE", TOTP, mapOf("password" to password), token)
    }

    private fun codes(answer: Map<String, Any?>): List<String> = answer.list("codes").map { it as String }

    /** `refreshSession`: new tokens for the refresh token, which this uses up. */
    suspend fun refresh(refreshToken: String): Session =
        Session.of(obj("POST", "/api/v1/auth/refresh", mapOf("refresh_token" to refreshToken)))

    /** `logout`: ends this device's session. */
    suspend fun logout(token: String) {
        call("POST", "/api/v1/auth/logout", token = token)
    }

    /** `getAccount`. */
    suspend fun account(token: String): Account = Account.of(obj("GET", "/api/v1/account", token = token))

    /** `exportAccount`: writes the ZIP with everything the server keeps of the account into [to]. */
    suspend fun exportAccount(token: String, to: OutputStream) {
        accepted(transport.download(HttpRequest("POST", "/api/v1/account/export", token = token), to))
    }

    /** `deleteAccount`: erases the account and what only it has on the server, for its [password]. */
    suspend fun deleteAccount(token: String, password: String) {
        call("DELETE", "/api/v1/account", mapOf("password" to password), token)
    }

    /** `listDevices`, every page of it. */
    suspend fun devices(token: String): List<Device> {
        val all = ArrayList<Device>()
        var cursor: String? = null
        do {
            val query = if (cursor == null) "" else "?cursor=" + enc(cursor)
            val page = obj("GET", "/api/v1/devices$query", token = token)
            page.list("items").forEach { item -> (item as? Map<*, *>)?.let { @Suppress("UNCHECKED_CAST") all.add(Device.of(it as Map<String, Any?>)) } }
            cursor = page.str("next_cursor")
        } while (cursor != null)
        return all
    }

    /** `revokeDevice`: signs the device [id] out at once. */
    suspend fun revokeDevice(token: String, id: String) {
        call("DELETE", "/api/v1/devices/${enc(id)}", token = token)
    }

    /** `listApiTokens`: the passwords of other programs, also those that ran out lately. */
    suspend fun appPasswords(token: String): List<AppPassword> {
        @Suppress("UNCHECKED_CAST")
        return obj("GET", "/api/v1/tokens", token = token).list("items").map { AppPassword.of(it as Map<String, Any?>) }
    }

    /** `createApiToken`: a password called [name] that opens [scopes], for the account's [password]; answers it, only this once. */
    suspend fun createAppPassword(token: String, name: String, scopes: List<String>, days: Int, password: String): String =
        obj("POST", "/api/v1/tokens", mapOf("name" to name, "scopes" to scopes, "expires_in_days" to days, "password" to password), token).need("token")

    /** `deleteApiToken`: the password [id] stops working at once. */
    suspend fun deleteAppPassword(token: String, id: String) {
        call("DELETE", "/api/v1/tokens/${enc(id)}", token = token)
    }

    /** `pullChanges`: the changes since [syncToken] (everything without one) in [collections]. */
    suspend fun pull(token: String, syncToken: String?, collections: Collection<String>, limit: Int = 500): ChangeBatch {
        val query = buildList {
            if (syncToken != null) add("token=" + enc(syncToken))
            if (collections.isNotEmpty()) add("collections=" + collections.joinToString(",") { enc(it) })
            add("limit=$limit")
        }.joinToString("&")
        val m = obj("GET", "/api/v1/sync/changes?$query", token = token)
        @Suppress("UNCHECKED_CAST")
        val changes = m.list("changes").map { ServerEntity.of(it as Map<String, Any?>) }
        return ChangeBatch(changes, m.need("token"), m["has_more"] == true, m["reset"] == true, m["restored"] == true)
    }

    /** `pushChanges`: one result per mutation, in their order. */
    suspend fun push(token: String, mutations: List<Mutation>): List<MutationResult> {
        val m = obj("POST", "/api/v1/sync/push", mapOf("mutations" to mutations.map { it.json() }), token)
        @Suppress("UNCHECKED_CAST")
        return m.list("results").map { MutationResult.of(it as Map<String, Any?>) }
    }

    /** `streamEvents`: calls [onChanged] for every `changed` or `spaces` event until the stream ends. */
    suspend fun events(token: String, onChanged: () -> Unit) {
        transport.events("/api/v1/events", token) { name, _ -> if (name == "changed" || name == "spaces") onChanged() }
    }

    /** `getChatConfig`: where this server's chat server is; `chat.unavailable` where it has none. */
    suspend fun chatConfig(token: String): ChatConfig = ChatConfig.of(obj("GET", "/api/v1/chat/config", token = token))

    /**
     * `authorizeOidc`: this device's account agrees to a sign-in elsewhere. [query] is that of the
     * address the other server sent the app to; the answer is where to go on, with the server's word.
     */
    suspend fun authorize(token: String, query: String): String = obj("GET", "/oidc/authorize?$query", token = token).need("redirect_to")

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val TOTP = "/api/v1/account/totp"
    }
}
