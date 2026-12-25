package dev.kpui.backend

import java.util.Calendar
import java.util.TimeZone

// The contract's types (openapi.yaml beside this module, copied from kpui-backend by its
// scripts/sync-openapi.sh), with the fields the apps use. ContractTest holds them against the
// copy: a field the contract requires and the client does not know fails there.

/** A device as it names itself when signing in: "Pixel 8", "Laptop", and its [platform]. */
data class DeviceInfo(val name: String, val platform: String) {
    internal fun json() = mapOf("name" to name, "platform" to platform)
}

/** The signed-in account. [personalSpaceId] is the space its own notes go into. */
data class Account(
    val id: String,
    val username: String,
    val displayName: String,
    val role: String,
    val personalSpaceId: String,
) {
    internal fun json() = mapOf(
        "id" to id, "username" to username, "display_name" to displayName, "role" to role,
        "personal_space_id" to personalSpaceId,
    )

    internal companion object {
        fun of(m: Map<String, Any?>) = Account(m.need("id"), m.need("username"), m.need("display_name"), m.need("role"), m.need("personal_space_id"))
    }
}

/**
 * One of the account's signed-in devices. [lastSeenOn] is a day only (the server keeps no
 * more), [current] is true for the device that asked.
 */
data class Device(
    val id: String,
    val name: String,
    val platform: String,
    val createdAt: String,
    val lastSeenOn: String,
    val current: Boolean,
) {
    internal fun json() = mapOf(
        "id" to id, "name" to name, "platform" to platform, "created_at" to createdAt,
        "last_seen_on" to lastSeenOn, "current" to current,
    )

    internal companion object {
        fun of(m: Map<String, Any?>) = Device(
            m.need("id"), m.need("name"), m.need("platform"), m.need("created_at"), m.need("last_seen_on"),
            m["current"] == true,
        )
    }
}

/**
 * A password of its own for another program (the contract's `ApiToken`), without the password
 * itself, which the server tells once ([Backend.createAppPassword]). [scopes] says what it opens;
 * [lastUsedOn] is a day only.
 */
data class AppPassword(
    val id: String,
    val name: String,
    val scopes: List<String>,
    val createdAt: String,
    val expiresAt: String,
    val lastUsedOn: String,
) {
    internal fun json() = mapOf(
        "id" to id, "name" to name, "scopes" to scopes, "created_at" to createdAt,
        "expires_at" to expiresAt, "last_used_on" to lastUsedOn,
    )

    companion object {
        /** Contacts over CardDAV, read and changed. */
        val CONTACTS: List<String> = listOf("contacts:read", "contacts:write")

        /** Calendars over CalDAV, read and changed. */
        val CALENDAR: List<String> = listOf("calendar:read", "calendar:write")

        /** The longest the server lets one last. */
        const val MAX_DAYS: Int = 365

        internal fun of(m: Map<String, Any?>) = AppPassword(
            m.need("id"), m.need("name"), m.list("scopes").map { it.toString() }, m.need("created_at"), m.need("expires_at"), m.need("last_used_on"),
        )
    }
}

/** A device session: its two tokens, and whom and what they belong to. */
data class Session(
    val accessToken: String,
    val accessExpiresAt: String,
    val refreshToken: String,
    val refreshExpiresAt: String,
    val account: Account,
    val device: Device,
) {
    internal companion object {
        fun of(m: Map<String, Any?>) = Session(
            m.need("access_token"), m.need("access_expires_at"), m.need("refresh_token"), m.need("refresh_expires_at"),
            Account.of(m.obj("account") ?: error("no account")), Device.of(m.obj("device") ?: error("no device")),
        )
    }
}

/**
 * An item of a collection as the server has it (the contract's `Entity`): [rev] is its space's
 * sequence at its last change, [deleted] marks a tombstone, [payload] is the collection's object (absent for a
 * tombstone and for an encrypted payload, which this client does not read yet).
 */
data class ServerEntity(
    val spaceId: String,
    val collection: String,
    val id: String,
    val rev: Long,
    val deleted: Boolean,
    val payload: Map<String, Any?>?,
    val updatedAt: String,
    val updatedByDevice: String?,
    val payloadFormat: String = "json",
) {
    internal fun json(): Map<String, Any?> = buildMap {
        put("space_id", spaceId); put("collection", collection); put("id", id); put("rev", rev)
        put("deleted", deleted)
        if (payload != null) { put("payload_format", payloadFormat); put("payload", payload) }
        put("updated_at", updatedAt)
        if (updatedByDevice != null) put("updated_by_device", updatedByDevice)
    }

    internal companion object {
        fun of(m: Map<String, Any?>): ServerEntity {
            val format = m.str("payload_format") ?: "json"
            return ServerEntity(
                m.need("space_id"), m.need("collection"), m.need("id"), m.long("rev") ?: error("no rev"),
                m["deleted"] == true, if (format == "json") m.obj("payload") else null, m.need("updated_at"),
                m.str("updated_by_device"), format,
            )
        }
    }
}

/**
 * A pull's answer: the [changes], the [token] to send next, whether [hasMore] follow, and whether it is a [reset].
 * [restored] says why: the server went back to a backup, and may lack what it once took.
 */
data class ChangeBatch(val changes: List<ServerEntity>, val token: String, val hasMore: Boolean, val reset: Boolean, val restored: Boolean = false)

/** What a [Mutation] does. */
enum class Op(internal val wire: String) { Put("put"), Delete("delete") }

/**
 * A change of the device's: [baseRev] is the revision it was made on, `null` for a new item;
 * [force] sends `"*"` instead, so that it wins over whatever the server has.
 */
data class Mutation(
    val mutationId: String,
    val spaceId: String,
    val collection: String,
    val id: String,
    val op: Op,
    val baseRev: Long?,
    val payload: Map<String, Any?>? = null,
    val force: Boolean = false,
) {
    internal fun json(): Map<String, Any?> = buildMap {
        put("mutation_id", mutationId); put("space_id", spaceId); put("collection", collection); put("id", id)
        put("op", op.wire)
        put("base_rev", if (force) "*" else baseRev)
        if (op == Op.Put) { put("payload_format", "json"); put("payload", payload ?: emptyMap<String, Any?>()) }
    }

    internal companion object {
        fun of(m: Map<String, Any?>) = Mutation(
            m.need("mutation_id"), m.need("space_id"), m.need("collection"), m.need("id"),
            if (m["op"] == "delete") Op.Delete else Op.Put, m.long("base_rev"), m.obj("payload"), m["base_rev"] == "*",
        )
    }
}

/** How a [Mutation] went. */
enum class MutationStatus { Applied, Conflict, Rejected }

/**
 * The result of one mutation: [Applied][MutationStatus.Applied] with the new [rev],
 * [Conflict][MutationStatus.Conflict] with the server's [current] version, or
 * [Rejected][MutationStatus.Rejected] with the [problem].
 */
data class MutationResult(
    val mutationId: String,
    val status: MutationStatus,
    val rev: Long? = null,
    val current: ServerEntity? = null,
    val problem: Problem? = null,
) {
    internal fun json(): Map<String, Any?> = buildMap {
        put("mutation_id", mutationId); put("status", status.name.lowercase())
        if (rev != null) put("rev", rev)
        if (current != null) put("current", current.json())
        if (problem != null) put("problem", problem.json())
    }

    internal companion object {
        fun of(m: Map<String, Any?>) = MutationResult(
            m.need("mutation_id"),
            when (m["status"]) {
                "applied" -> MutationStatus.Applied
                "conflict" -> MutationStatus.Conflict
                // An unknown status is treated as one that resending will not help.
                else -> MutationStatus.Rejected
            },
            m.long("rev"), m.obj("current")?.let(ServerEntity::of), m.obj("problem")?.let(Problem::of),
        )
    }
}

/** An error of the server's (RFC 9457) with its stable [code], such as `auth.session_revoked`. */
data class Problem(val status: Int, val code: String, val title: String, val detail: String? = null) {
    internal fun json(): Map<String, Any?> = buildMap {
        put("type", "about:blank"); put("title", title); put("status", status); put("code", code)
        if (detail != null) put("detail", detail)
    }

    internal companion object {
        fun of(m: Map<String, Any?>) = Problem(
            m.long("status")?.toInt() ?: 0, m.str("code") ?: "unknown", m.str("title") ?: "", m.str("detail"),
        )
    }
}

/** Whether signing in to the account takes a code of an authenticator app, and how many recovery codes are left. */
data class TotpStatus(val enabled: Boolean, val recoveryCodesLeft: Int) {
    internal companion object {
        fun of(m: Map<String, Any?>) = TotpStatus(m["enabled"] == true, m.long("recovery_codes_left")?.toInt() ?: 0)
    }
}

/** What an authenticator app takes in: [uri] as a QR code, or [secret] by hand. The server shows it only this once. */
data class TotpSetup(val secret: String, val uri: String) {
    override fun toString() = "TotpSetup"

    internal companion object {
        fun of(m: Map<String, Any?>) = TotpSetup(m.need("secret"), m.need("otpauth_uri"))
    }
}

/** An invite that nobody used yet, as an admin sees it later: [createdBy] made it, or `null` the server's command line. */
data class OpenInvite(val id: String, val createdAt: String, val expiresAt: String, val createdBy: String?) {
    internal fun json() = mapOf("id" to id, "role" to "member", "created_at" to createdAt, "expires_at" to expiresAt, "created_by" to createdBy)

    internal companion object {
        fun of(m: Map<String, Any?>) = OpenInvite(m.need("id"), m.need("created_at"), m.need("expires_at"), m.str("created_by"))
    }
}

/** An invite for one new account; the server shows [token] only this once. [id] names it among the open ones, if the server lists them. */
data class Invite(val token: String, val expiresAt: String, val id: String? = null) {
    /** What to send to the one invited: the address of [server], unless that leads to this device only, and the token. */
    fun message(server: String): String {
        val here = server.startsWith("http://")
        return "An invite to my kpui server, until ${expiresAt.take(10)}.\n" + (if (here) "" else "Server: $server\n") + "Invite: $token"
    }

    /** What the one invited pasted: the server, where the text names one, and the token. */
    internal class Pasted(val server: String?, val token: String)

    internal companion object {
        fun of(m: Map<String, Any?>) = Invite(m.need("token"), m.need("expires_at"), m.str("id"))

        // A field of one line leaves the line breaks out, with nothing in their place.
        private val inMessage = Regex("""Invite:\s*(\S+)""")
        private val serverInMessage = Regex("""Server:\s*(\S+?)(?=Invite:|\s|$)""")

        /** Reads a whole [message], or takes [text] for the token itself. */
        fun read(text: String): Pasted {
            val token = inMessage.find(text)?.groupValues?.get(1) ?: return Pasted(null, text)
            return Pasted(serverInMessage.find(text)?.groupValues?.get(1), token)
        }
    }
}

/** The server answered with an error: [problem] says which. */
class ProblemException(val problem: Problem) : Exception("${problem.status} ${problem.code}: ${problem.title}")

/** Times as the contract writes them: RFC 3339 in UTC. */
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

    private val pattern = Regex("""(\d{4})-(\d{2})-(\d{2})[Tt ](\d{2}):(\d{2}):(\d{2})(\.\d+)?([Zz]|[+-]\d{2}:\d{2})""")

    /** The milliseconds of an RFC 3339 time, or `null` when [text] is none. */
    fun parse(text: String): Long? {
        val m = pattern.matchEntire(text.trim()) ?: return null
        val g = m.groupValues
        val c = Calendar.getInstance(utc).apply {
            clear()
            set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
        }
        val fraction = g[7].takeIf { it.isNotEmpty() }?.drop(1)?.padEnd(3, '0')?.take(3)?.toInt() ?: 0
        val offset = if (g[8].length == 1) 0L else {
            val sign = if (g[8][0] == '-') -1 else 1
            sign * (g[8].substring(1, 3).toLong() * 60 + g[8].substring(4, 6).toLong()) * 60_000L
        }
        return c.timeInMillis + fraction - offset
    }
}

/** Where a server's chat server (a Matrix homeserver) is, and how one signs in there with an account of the server. */
data class ChatConfig(
    /** The address of its API, without a path. */
    val homeserver: String,
    /** The part of the names there after the colon: `example.org` in `@anna:example.org`. */
    val serverName: String,
    /** The name it knows kpui's server by, as a way to sign in. */
    val identityProvider: String,
    /** The address the last step of a sign-in leads to. Nothing is there: the app reads the token out of it. */
    val redirectUrl: String,
) {
    internal companion object {
        fun of(m: Map<String, Any?>) = ChatConfig(m.need("homeserver"), m.need("server_name"), m.need("identity_provider"), m.need("redirect_url"))
    }
}
