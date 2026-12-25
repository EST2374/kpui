package dev.kpui.examples.messenger

import dev.kpui.backend.Json

/** A sign-in that worked: who the user is on which server, and what this device shows it to be let in. */
internal data class MatrixSession(
    /** Where the server's API is. */
    val address: String,
    /** What the user calls the server: `example.org`. */
    val server: String,
    /** The user's full id: `@anna:example.org`. */
    val userId: String,
    val deviceId: String,
    val token: String,
    /** The name others see, as last heard, so that it is there without a network. */
    val name: String,
) {
    fun write(): String = Json.write(
        mapOf("address" to address, "server" to server, "user" to userId, "device" to deviceId, "token" to token, "name" to name),
    )

    // A token has no place in a log.
    override fun toString(): String = "MatrixSession($userId on $address)"

    companion object {
        /** The session in [text], or `null` when that is none. */
        fun read(text: String): MatrixSession? {
            val map = runCatching { Json.parseObject(text) }.getOrNull() ?: return null
            fun part(key: String) = map[key] as? String
            return MatrixSession(
                part("address") ?: return null, part("server") ?: return null, part("user") ?: return null,
                part("device") ?: return null, part("token") ?: return null, part("name") ?: return null,
            )
        }
    }
}
