package dev.kpui.backend

import kotlinx.coroutines.awaitCancellation
import java.io.IOException
import java.io.OutputStream
import java.net.URLDecoder

/**
 * A kpui-backend in memory, for the tests of the apps that sync: the contract's sign-in, devices
 * and sync routes, with its rules (revisions from the space's sequence, conflicts on an old
 * `base_rev`, idempotent mutation ids, tombstones, a revoked device's tokens refused at once).
 * Each device talks to it through its own [transport]; [online] cuts a device off, and
 * [expireAccessTokens] makes the next call renew its token. [contract], [oldest] and [unknown]
 * make it a server of another age than the app.
 */
class FakeServer(private val now: () -> Long = System::currentTimeMillis) {
    private class User(val account: Account, var password: String, var code: String? = null, var pending: Boolean = false, val recovery: MutableList<String> = ArrayList())
    private class DeviceSession(val device: Device, val account: Account, var access: String, var refresh: String, var revoked: Boolean = false)
    private class Stored(val entity: ServerEntity)

    private val users = LinkedHashMap<String, User>()
    private val sessions = ArrayList<DeviceSession>()
    private val entities = LinkedHashMap<String, MutableMap<Pair<String, String>, Stored>>()
    private val sequences = HashMap<String, Long>()
    private val results = HashMap<Pair<String, String>, MutationResult>()
    private val appPasswords = ArrayList<Pair<String, AppPassword>>()
    private var epoch = 1
    private var counter = 0

    /** Whether this server has passwords for other programs; those before contract 0.5 do not. */
    var hasAppPasswords = true

    /** Which devices (by the name they signed in with) cannot reach the server. */
    val offline = HashSet<String>()

    /** Which devices get no answer to what they push: the server does it, and the answer is lost. */
    val loseAnswers = HashSet<String>()

    /** The contract it serves, which every answer names; `null` for a server from before that. */
    var contract: String? = CONTRACT

    /** The oldest contract it still takes from an app. */
    var oldest: String = "0.1.0"

    /** The collections it does not know, as one that is older than the app. */
    val unknown = HashSet<String>()

    /** How many pushes and pulls were served, for a test that counts them. */
    var calls = 0
        private set

    /** Makes an account [username] with [password]; answers it. */
    fun addUser(username: String, password: String, displayName: String = username): Account {
        val account = Account(id(), username, displayName, if (users.isEmpty()) "admin" else "member", id())
        users[username] = User(account, password)
        sequences[account.personalSpaceId] = 0
        entities[account.personalSpaceId] = LinkedHashMap()
        return account
    }

    /** Makes signing in to [username] ask for [code] too, as an authenticator app does; a code works once. */
    fun askForCode(username: String, code: String) {
        users.getValue(username).code = code
    }

    private val usedCodes = HashSet<String>()
    // The token of each, which the server itself would keep as a hash, and what it tells of it.
    private val invites = LinkedHashMap<String, OpenInvite>()

    /** An invite that makes one account; [by] is the admin who made it, or `null` for the server's command line. */
    fun invite(by: String? = null): String = "invite-${id()}".also {
        invites[it] = OpenInvite(id(), Iso.format(now()), Iso.format(now() + 7L * 86_400_000), by)
    }

    /** Whether this server lists the open invites; those before contract 0.24 do not. */
    var listsInvites = true

    /** What `exportAccount` answers with. */
    var export: ByteArray = "PK, everything".encodeToByteArray()

    /** After how many bytes of [export] the line breaks, if it does. */
    var exportBreaksAfter: Int? = null

    /** The accounts there are, by their usernames. */
    val usernames: Set<String> get() = users.keys

    /** Ends every access token now, as an hour would; refresh tokens stay valid. */
    fun expireAccessTokens() {
        for (s in sessions) s.access = "expired-" + s.access
    }

    /** What the server has of [collection] in [account]'s space, by id, tombstones left out. */
    fun items(account: Account, collection: String): Map<String, Map<String, Any?>> =
        entities[account.personalSpaceId].orEmpty().values.map { it.entity }
            .filter { it.collection == collection && !it.deleted }
            .associate { it.id to (it.payload ?: emptyMap()) }

    /**
     * Keeps what the server holds now, and answers with what puts it back there: a restored backup.
     * Whether the devices are still signed in then is the test's to say ([signOutAll]).
     */
    fun backup(): () -> Unit {
        val kept = entities.mapValues { LinkedHashMap(it.value) }
        val numbers = HashMap(sequences)
        return {
            entities.clear()
            kept.forEach { (space, items) -> entities[space] = LinkedHashMap(items) }
            sequences.putAll(numbers)
            results.clear()
            epoch++
        }
    }

    /** Ends every session, as for devices whose sign-in a restored backup does not know. */
    fun signOutAll() {
        for (s in sessions) s.revoked = true
    }

    /** The devices signed in to [account] and not revoked, by name. */
    fun devices(account: Account): List<String> = sessions.filter { it.account.id == account.id && !it.revoked }.map { it.device.name }

    /** The passwords of other programs that [account] has. */
    fun appPasswords(account: Account): List<AppPassword> = appPasswords.filter { it.first == account.id }.map { it.second }

    /** The way the device named [device] reaches this server, with an app written for [app]'s contract. */
    fun transport(device: String, app: () -> String = { CONTRACT }): HttpTransport = object : HttpTransport {
        override suspend fun send(request: HttpRequest): HttpResponse {
            if (device in offline) throw IOException("$device is offline")
            val response = synchronized(this@FakeServer) { if (outdated(app(), request)) tooOld() else serve(request) }
            if (device in loseAnswers && request.path == "/api/v1/sync/push") throw IOException("The answer to $device was lost")
            return HttpResponse(response.status, response.body, contract)
        }

        override suspend fun download(request: HttpRequest, to: OutputStream): HttpResponse {
            if (device in offline) throw IOException("$device is offline")
            val refused = synchronized(this@FakeServer) {
                try {
                    session(request.token)
                    null
                } catch (e: Refusal) {
                    e.response
                }
            }
            if (refused != null) return refused
            val broken = exportBreaksAfter
            to.write(export, 0, broken ?: export.size)
            if (broken != null) throw IOException("Premature EOF")
            return HttpResponse(200, "", contract)
        }

        override suspend fun events(path: String, token: String, onEvent: (name: String, data: String) -> Unit) {
            if (device in offline) throw IOException("$device is offline")
            if (older(app(), oldest)) throw problemOf(426, tooOld().body)
            awaitCancellation()
        }
    }

    // As the server's: whoever cannot update still signs out and removes a device.
    private fun outdated(app: String, request: HttpRequest): Boolean = older(app, oldest) &&
        !request.path.startsWith("/api/v1/account") && !request.path.startsWith("/api/v1/devices") &&
        request.path != "/api/v1/auth/refresh" && request.path != "/api/v1/auth/logout"

    private fun older(one: String, other: String): Boolean {
        val a = one.split('.').map { it.toInt() }
        val b = other.split('.').map { it.toInt() }
        for (i in a.indices) if (a[i] != b[i]) return a[i] < b[i]
        return false
    }

    private fun tooOld() = HttpResponse(426, Json.write(Problem(426, "client.outdated", "The app is too old for this server").json() + ("oldest_contract" to oldest)))

    private fun id() = Sync.uuid7(now() + counter++)

    private fun serve(request: HttpRequest): HttpResponse {
        val path = request.path.substringBefore('?')
        val query = request.path.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        val body = request.body?.let(Json::parseObject).orEmpty()
        return try {
            when {
                path == "/api/v1/auth/login" -> login(body)
                path == "/api/v1/auth/register" -> register(body)
                path == "/api/v1/auth/refresh" -> refresh(body)
                else -> {
                    val session = session(request.token)
                    when {
                        path == "/api/v1/auth/logout" -> { session.revoked = true; HttpResponse(204, "") }
                        path == "/api/v1/account" -> if (request.method == "DELETE") erase(session, body) else ok(session.account.json())
                        path == "/api/v1/devices" -> ok(mapOf("items" to sessions.filter { it.account.id == session.account.id && !it.revoked }
                            .map { it.device.copy(current = it === session).json() }))
                        path.startsWith("/api/v1/devices/") && request.method == "DELETE" -> {
                            val id = path.substringAfterLast('/')
                            val target = sessions.firstOrNull { it.device.id == id && it.account.id == session.account.id && !it.revoked }
                                ?: return problem(404, "not_found", "No such device")
                            target.revoked = true
                            HttpResponse(204, "")
                        }
                        hasAppPasswords && path.startsWith("/api/v1/tokens") -> tokens(session, request.method, path, body)
                        path.startsWith("/api/v1/account/") -> security(session, request.method, path.removePrefix("/api/v1/account/"), body)
                        path.startsWith("/api/v1/invites") -> invites(session, request.method, path)
                        path == "/api/v1/sync/changes" -> { calls++; pull(session, query) }
                        path == "/api/v1/sync/push" -> { calls++; push(session, body) }
                        else -> problem(404, "not_found", "No route $path")
                    }
                }
            }
        } catch (e: Refusal) {
            e.response
        }
    }

    private class Refusal(val response: HttpResponse) : Exception()

    private fun ok(value: Any?, status: Int = 200) = HttpResponse(status, Json.write(value))

    private fun problem(status: Int, code: String, title: String) =
        HttpResponse(status, Json.write(Problem(status, code, title).json()))

    private fun session(token: String?): DeviceSession {
        val found = sessions.firstOrNull { it.access == token }
            ?: sessions.firstOrNull { "expired-" + it.access == token || it.access == "expired-$token" }
            ?: throw Refusal(problem(401, "auth.invalid_credentials", "Unknown token"))
        if (found.revoked) throw Refusal(problem(401, "auth.session_revoked", "The session was revoked"))
        if (found.access != token) throw Refusal(problem(401, "auth.token_expired", "The access token expired"))
        return found
    }

    private fun login(body: Map<String, Any?>): HttpResponse {
        val user = users[body.str("username")]
        if (user == null || user.password != body.str("password")) return problem(401, "auth.invalid_credentials", "Wrong name or password")
        user.code?.let { code ->
            val given = body.str("totp_code")?.filter { it != ' ' && it != '-' } ?: return problem(401, "auth.totp_required", "A code is needed")
            if (!user.recovery.remove(body.str("totp_code")) && (given != code || !usedCodes.add(given))) return problem(401, "auth.totp_invalid", "The code is wrong")
        }
        return newSession(user, body)
    }

    private fun register(body: Map<String, Any?>): HttpResponse {
        val username = body.str("username").orEmpty().lowercase()
        if (body.str("invite_token").orEmpty() !in invites) return problem(403, "auth.invite_invalid", "The invite is not valid")
        if (username in users) return problem(409, "auth.username_taken", "The username is taken")
        invites.remove(body.str("invite_token"))
        addUser(username, body.str("password")!!, body.str("display_name")!!)
        return newSession(users.getValue(username), body)
    }

    private fun invites(session: DeviceSession, method: String, path: String): HttpResponse {
        if (session.account.role != "admin") return problem(403, "auth.admin_required", "Only an admin may invite")
        if (method == "POST") {
            val token = invite(session.account.username)
            val made = invites.getValue(token)
            return ok(mapOf("token" to token, "expires_at" to made.expiresAt) + if (listsInvites) mapOf("id" to made.id) else emptyMap(), 201)
        }
        if (!listsInvites) return problem(405, "method_not_allowed", "Method not allowed")
        if (method == "GET") return ok(mapOf("items" to invites.values.map { it.json() }))
        val token = invites.entries.firstOrNull { it.value.id == path.substringAfterLast('/') }?.key ?: return problem(404, "not_found", "Not found")
        invites.remove(token)
        return HttpResponse(204, "")
    }

    private fun erase(session: DeviceSession, body: Map<String, Any?>): HttpResponse {
        if (body.str("password") != users.getValue(session.account.username).password) return problem(403, "auth.password_mismatch", "Wrong password")
        users.remove(session.account.username)
        entities.remove(session.account.personalSpaceId)
        sessions.removeAll { it.account.id == session.account.id }
        return HttpResponse(204, "")
    }

    /** The code that an authenticator app shows for every account here, once it is turned on. */
    val authenticatorCode = "246810"

    private fun security(session: DeviceSession, method: String, what: String, body: Map<String, Any?>): HttpResponse {
        val user = users.getValue(session.account.username)
        fun newCodes() = ok(mapOf("codes" to List(10) { "code-$it-${counter++}" }.also { user.recovery.clear(); user.recovery += it }))
        if (method == "GET") return ok(mapOf("enabled" to (user.code != null), "recovery_codes_left" to user.recovery.size))
        if (what == "totp/confirm") {
            if (!user.pending) return problem(404, "not_found", "Nothing to confirm")
            if (body.str("code") != authenticatorCode) return problem(403, "auth.totp_invalid", "The code is wrong")
            user.code = authenticatorCode
            user.pending = false
            return newCodes()
        }
        if (body.str("password") != user.password) return problem(403, "auth.password_mismatch", "Wrong password")
        return when (what) {
            "password" -> {
                user.password = body.str("new_password")!!
                if (body["sign_out_others"] == true) sessions.filter { it !== session && it.account.id == session.account.id }.forEach { it.revoked = true }
                HttpResponse(204, "")
            }
            "totp" -> if (method == "DELETE") {
                user.code = null
                user.recovery.clear()
                HttpResponse(204, "")
            } else {
                user.pending = true
                ok(mapOf("secret" to "JBSWY3DPEHPK3PXP", "otpauth_uri" to "otpauth://totp/kpui%3A${session.account.username}?secret=JBSWY3DPEHPK3PXP&issuer=kpui"), 201)
            }
            else -> newCodes()
        }
    }

    private fun newSession(user: User, body: Map<String, Any?>): HttpResponse {
        val info = body.obj("device").orEmpty()
        val device = Device(id(), info.str("name") ?: "Device", info.str("platform") ?: "other", Iso.format(now()), Iso.format(now()).take(10), true)
        val session = DeviceSession(device, user.account, "a-" + id(), "r-" + id())
        sessions += session
        return ok(sessionJson(session))
    }

    private fun tokens(session: DeviceSession, method: String, path: String, body: Map<String, Any?>): HttpResponse {
        val account = session.account
        if (method == "GET") return ok(mapOf("items" to appPasswords(account).map { it.json() }))
        if (method == "DELETE") {
            val gone = appPasswords.removeAll { it.first == account.id && it.second.id == path.substringAfterLast('/') }
            return if (gone) HttpResponse(204, "") else problem(404, "not_found", "No such API token")
        }
        if (users.getValue(account.username).password != body.str("password")) return problem(403, "auth.password_mismatch", "The password is wrong")
        val days = body.long("expires_in_days") ?: 0
        val made = AppPassword(
            id(), body.str("name").orEmpty(), body.list("scopes").map { it.toString() }, Iso.format(now()),
            Iso.format(now() + days * 86_400_000), Iso.format(now()).take(10),
        )
        if (made.name.isEmpty() || made.scopes.isEmpty() || days !in 1..365) return problem(400, "validation", "Not a valid token")
        appPasswords += account.id to made
        return ok(mapOf("token" to "kpui_pat_" + made.id, "api_token" to made.json()), 201)
    }

    private fun refresh(body: Map<String, Any?>): HttpResponse {
        val token = body.str("refresh_token")
        val session = sessions.firstOrNull { it.refresh == token } ?: return problem(401, "auth.invalid_credentials", "Unknown refresh token")
        if (session.revoked) return problem(401, "auth.session_revoked", "The session was revoked")
        session.access = "a-" + id()
        session.refresh = "r-" + id()
        return ok(sessionJson(session))
    }

    private fun sessionJson(s: DeviceSession) = mapOf(
        "access_token" to s.access, "access_expires_at" to Iso.format(now() + 3_600_000),
        "refresh_token" to s.refresh, "refresh_expires_at" to Iso.format(now() + 90L * 86_400_000),
        "account" to s.account.json(), "device" to s.device.json(),
    )

    // The token is the space's last sequence the device has, and before which restore: "v1:<epoch>:<seq>".
    private fun pull(session: DeviceSession, query: Map<String, String>): HttpResponse {
        val space = session.account.personalSpaceId
        val token = query["token"]
        val from = token?.split(':').orEmpty()
        val restored = from.size == 3 && from[1] != "$epoch"
        val since = from.getOrNull(2)?.toLongOrNull()?.takeUnless { restored }
        val reset = token != null && since == null
        val limit = query["limit"]?.toIntOrNull() ?: 500
        val wanted = query["collections"]?.split(',')?.toSet()
        wanted?.firstOrNull { it in unknown }?.let { return problem(400, "sync.unknown_collection", "Unknown collection $it") }
        val all = entities[space].orEmpty().values.map { it.entity }
            .filter { wanted == null || it.collection in wanted }
            .filter { if (since == null) !it.deleted else it.rev > since }
            .sortedBy { it.rev }
        val page = all.take(limit)
        val last = if (all.size > limit) page.last().rev else sequences[space] ?: 0
        return ok(mapOf("changes" to page.map { it.json() }, "token" to "v1:$epoch:$last", "has_more" to (all.size > limit), "reset" to reset, "restored" to restored))
    }

    private fun push(session: DeviceSession, body: Map<String, Any?>): HttpResponse {
        @Suppress("UNCHECKED_CAST")
        val mutations = body.list("mutations").map { Mutation.of(it as Map<String, Any?>) }
        val out = mutations.map { m ->
            val key = session.device.id to m.mutationId
            val known = results[key]
            if (known != null && known.status != MutationStatus.Conflict) return@map known
            val result = apply(session, m)
            if (result.status != MutationStatus.Conflict) results[key] = result
            result
        }
        return ok(mapOf("results" to out.map { it.json() }))
    }

    private fun apply(session: DeviceSession, m: Mutation): MutationResult {
        if (m.spaceId != session.account.personalSpaceId) {
            return MutationResult(m.mutationId, MutationStatus.Rejected, problem = Problem(403, "sync.no_access", "No access to the space"))
        }
        if (m.collection in unknown) {
            return MutationResult(m.mutationId, MutationStatus.Rejected, problem = Problem(400, "sync.unknown_collection", "Unknown collection ${m.collection}"))
        }
        val space = entities.getValue(m.spaceId)
        val current = space[m.collection to m.id]?.entity
        if (!m.force && current?.rev != m.baseRev) {
            if (m.op == Op.Delete && current != null && current.deleted) return MutationResult(m.mutationId, MutationStatus.Applied, current.rev)
            if (current != null || m.baseRev != null) {
                if (current != null) return MutationResult(m.mutationId, MutationStatus.Conflict, current = current)
            }
        }
        val seq = (sequences[m.spaceId] ?: 0) + 1
        sequences[m.spaceId] = seq
        val entity = ServerEntity(
            m.spaceId, m.collection, m.id, seq, m.op == Op.Delete, if (m.op == Op.Put) m.payload else null,
            Iso.format(now()), session.device.id,
        )
        space[m.collection to m.id] = Stored(entity)
        return MutationResult(m.mutationId, MutationStatus.Applied, seq)
    }
}
