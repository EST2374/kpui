package dev.kpui.examples.messenger

import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.Message
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URI

/** The password of every [account]. */
internal const val TEST_PASSWORD = "probe-password-1"

/**
 * Makes an account on the server at [address], where anybody can: [name] with something behind it
 * that no other has, so that no test meets what another left, a server's patience included.
 */
internal fun account(address: String, name: String): String {
    // A new server makes its first account the owner, who also has a chat with the server itself.
    if (servers.add(address)) register(address, "owner")
    return register(address, name)
}

private val servers = HashSet<String>()

private fun register(address: String, name: String): String {
    val user = "$name${System.nanoTime() % 100_000_000}"
    val call = URI("$address/_matrix/client/v3/register").toURL().openConnection() as HttpURLConnection
    call.requestMethod = "POST"
    call.doOutput = true
    call.outputStream.use { it.write("""{"username":"$user","password":"$TEST_PASSWORD","auth":{"type":"m.login.dummy"},"inhibit_login":true}""".encodeToByteArray()) }
    check(call.responseCode == 200) { "No account: ${call.responseCode}" }
    return user
}

/** Waits until these chats are as [condition] wants them; [what] says in a failure what never came. */
internal suspend fun MatrixChats.until(what: String, condition: (ChatState) -> Boolean): ChatState =
    withTimeoutOrNull(45_000) { state.first(condition) } ?: error("${state.value.me.address} never saw $what: ${state.value}")

/**
 * Waits until this device has made the account's keys, or knows that it is locked. While an
 * account's very first keys are on their way to the server, nobody can write to it so that it could read it.
 */
internal suspend fun MatrixChats.keyed(): ChatState = until("its keys") { it.keyToKeep || it.locked != null }

internal suspend fun MatrixChats.chat(id: String, what: String, condition: (Chat) -> Boolean): Chat =
    until(what) { state -> state.chats.firstOrNull { it.id == id }?.let(condition) == true }.chats.first { it.id == id }

/** The message [text], once the server has it. */
internal suspend fun MatrixChats.message(chat: String, text: String): Message =
    chat(chat, "“$text”") { it.messages.any { message -> message.text == text && message.isOut } }.messages.last { it.text == text }

/** A chat of [this] with [other], who said yes. */
internal suspend fun MatrixChats.meet(other: MatrixChats): String {
    val id = chatWith(other.state.value.me)
    other.accept(other.until("the invite") { state -> state.invites.any { it.id == id } }.invites.first { it.id == id })
    return id
}
