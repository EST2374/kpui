package dev.kpui.examples.messenger

import dev.kpui.backend.Json
import kotlin.io.encoding.Base64
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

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
    /** What opens the [ChatStore] with the chats of this session, and of no other. */
    val storeKey: String = newStoreKey(),
    /** Whether the [ChatStore] has the chats of this session; before that a start begins anew. */
    val kept: Boolean = false,
    /** What opens the user's messages on their other devices, where this one knows it. */
    val recoveryKey: RecoveryKey? = null,
    /** Where the server says that something is new, while the app is closed. */
    val pushes: String? = null,
    /** The address of the picture others see beside the name. */
    val picture: String? = null,
) {
    fun write(): String = Json.write(
        mapOf("address" to address, "server" to server, "user" to userId, "device" to deviceId, "token" to token, "name" to name, "store" to storeKey, "kept" to kept.toString()) +
            recoveryKey?.let { mapOf("recovery" to it.key, "recoveryStep" to it.step.name) }.orEmpty() +
            pushes?.let { mapOf("push" to it) }.orEmpty() +
            picture?.let { mapOf("picture" to it) }.orEmpty(),
    )

    // A token has no place in a log.
    override fun toString(): String = "MatrixSession($userId on $address)"

    companion object {
        // Two random ids: 244 bits from the system's source for secrets.
        @OptIn(ExperimentalUuidApi::class)
        private fun newStoreKey(): String = Base64.encode(Uuid.random().toByteArray() + Uuid.random().toByteArray())

        /** The session in [text], or `null` when that is none. */
        fun read(text: String): MatrixSession? {
            val map = runCatching { Json.parseObject(text) }.getOrNull() ?: return null
            fun part(key: String) = map[key] as? String
            return MatrixSession(
                part("address") ?: return null, part("server") ?: return null, part("user") ?: return null,
                part("device") ?: return null, part("token") ?: return null, part("name") ?: return null,
                // Without a key it is from before the chats were kept: they come from the server once more.
                part("store") ?: newStoreKey(),
                kept = part("kept") == "true",
                recoveryKey = RecoveryKey.Step.entries.firstOrNull { it.name == part("recoveryStep") }?.let { step -> part("recovery")?.let { RecoveryKey(it, step) } },
                pushes = part("push"),
                picture = part("picture"),
            )
        }
    }
}
