package dev.kpui.examples.apps.chat

import dev.kpui.View
import dev.kpui.examples.apps.Dates
import kotlinx.coroutines.flow.StateFlow

/**
 * Where the chats are: a server somewhere, or [FakeChatBackend]'s made-up ones. [ChatModel]
 * shows what [state] holds and passes on what the user does; it keeps only what belongs to the
 * screen (which chat is open, what is typed, the search).
 *
 * Call it on the UI thread. What it does elsewhere it brings into [state], from any thread. A
 * function that suspends returns once the server agreed, and throws [ChatProblem] when it did not.
 */
interface ChatBackend {
    val state: StateFlow<ChatState>

    /** The clock and the calendar that say when a message was written. */
    val dates: Dates

    /**
     * Signs in with the kpui account of this device. Throws [NoAccount] when there is none, and
     * [accountView] is where the user gets one. Like the other ways in it returns once
     * [ChatState.signedIn] is set.
     */
    suspend fun signIn()

    /**
     * The page to sign in to a kpui account, or to make one with an invite. It calls [onSignedIn]
     * once there is one. `null` where no server stands behind the chats.
     */
    fun accountView(onBack: () -> Unit, onSignedIn: () -> Unit): View? = null

    /** Looks for the chat server called [name], as people say it: `example.org`. */
    suspend fun findServer(name: String): ChatServer

    /** Signs in to [server] with a name and a password, where [ChatServer.password] says it takes one. */
    suspend fun signIn(server: ChatServer, username: String, password: String)

    /** Signs in on [server]'s own page in the browser, and returns when the user is done there. */
    suspend fun signInWithBrowser(server: ChatServer)

    /** Ends the session. Nothing of the user stays on this device. */
    suspend fun signOut()

    /**
     * Puts [message] at the end of the chat, [MessageState.Sending] at first. It never throws:
     * what becomes of the message is in its state.
     */
    fun send(chatId: String, message: NewMessage)

    /** Sends a [MessageState.Failed] message again, as the newest of its chat. */
    fun retry(chatId: String, messageId: String)

    /** Changes the words of the user's own message, for everyone. */
    suspend fun edit(chatId: String, messageId: String, text: String)

    /** Takes back the user's own message, for everyone. One that was never sent is just gone. */
    suspend fun delete(chatId: String, messageId: String)

    /** Puts [emoji] under a message in place of another one of the user's, or takes it away again. */
    suspend fun react(chatId: String, messageId: String, emoji: String)

    /** Picks the answer [option] of a poll, or takes the pick back. */
    suspend fun vote(chatId: String, messageId: String, option: Int)

    /**
     * The user has seen everything in the chat: its unread count is 0 at once. The others learn
     * of it only when [tellOthers] is set.
     */
    fun markRead(chatId: String, tellOthers: Boolean)

    /** Tells the chat that the user is writing in it, or stopped. */
    fun setTyping(chatId: String, typing: Boolean)

    suspend fun setMuted(chatId: String, muted: Boolean)

    /** The id of the chat with [person], a new one if there is none yet. */
    suspend fun chatWith(person: Person): String

    /** Makes a group of [people] and the user, and returns its id. */
    suspend fun newGroup(name: String, people: List<Person>): String

    /** Leaves a group or a chat of two; it is no longer in [ChatState.chats]. */
    suspend fun leave(chatId: String)

    /** Lets [person], one of [ChatState.invites], write to the user. */
    suspend fun accept(person: Person)

    suspend fun decline(person: Person)

    /** Asks [person], one of [ChatState.contacts], to come here too. */
    suspend fun invite(person: Person)

    /** The user compared the emoji with [person], and they were the same. */
    suspend fun confirm(person: Person)

    /** Changes the name others see. */
    suspend fun rename(name: String)

    /** Signs out another device of the user's. */
    suspend fun signOutDevice(device: ChatDevice)

    /** Stops what still runs. The session stays, for the next start. */
    fun close()
}

/** Everything a [ChatBackend] knows, at one moment. */
data class ChatState(
    /** Whether it is known yet who is signed in: it takes a moment when the app starts. */
    val ready: Boolean = true,
    /** Whether somebody is signed in; without, the rest says nothing. */
    val signedIn: Boolean = false,
    /** The user as others see them. */
    val me: Person = Person("", 0f),
    /** The chats, the one written in last first. */
    val chats: List<Chat> = emptyList(),
    /** People who want to write to the user and wait for a yes. */
    val invites: List<Person> = emptyList(),
    /** Everyone the user can write to. */
    val people: List<Person> = emptyList(),
    /** The user's contacts who are not here yet. */
    val contacts: List<Person> = emptyList(),
    /** The addresses of those whose device the user compared emoji with. */
    val checked: Set<String> = emptySet(),
    /** The user's other devices; this one is not among them. */
    val devices: List<ChatDevice> = emptyList(),
    /** The key that opens the old messages on a new device, in groups; empty while there is none. */
    val recoveryKey: List<String> = emptyList(),
    /** What the user's server is called. */
    val server: String = "",
    /** The link that lets somebody new in, once; empty where the user has none to give. */
    val inviteLink: String = "",
    /** Whether chats from another messenger can be brought along. */
    val bringsChats: Boolean = false,
    /** Why the server ended the session, in words for the user, until they sign in again. */
    val signedOutBecause: String? = null,
)

/** A chat server that [ChatBackend.findServer] found, and how one signs in there. */
data class ChatServer(
    /** As the user named it. */
    val name: String,
    /** Where it answers. */
    val address: String,
    /** Whether it takes a name and a password from the app. */
    val password: Boolean,
    /** Whether it signs people in on a page of its own, and the app can open that here. */
    val browser: Boolean,
)

/** Another device the user is signed in on, and when that was last used, in words. */
data class ChatDevice(val id: String, val name: String, val lastUsed: String)

/** What a message is made of before it is sent. */
class NewMessage(
    val text: String,
    val replyTo: String? = null,
    val picture: SamplePicture? = null,
    /** The length of a voice message, in seconds. */
    val voice: Int? = null,
    val poll: Poll? = null,
    val forwarded: Boolean = false,
)

/** Something the server or the network did not let happen. [message] tells the user, in plain words. */
open class ChatProblem(override val message: String, cause: Throwable? = null) : Exception(message, cause)

/** [ChatBackend.signIn] was called on a device without a kpui account. */
class NoAccount : ChatProblem("Sign in to your kpui account first.")
