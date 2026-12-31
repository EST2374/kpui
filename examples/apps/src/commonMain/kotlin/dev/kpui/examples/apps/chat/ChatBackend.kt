package dev.kpui.examples.apps.chat

import dev.kpui.Image
import dev.kpui.PickedFile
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

    /** Whether messages are encrypted before they leave the device. While they are not, the app doesn't say so. */
    val encrypts: Boolean get() = true

    /** The clock and the calendar that say when a message was written. */
    val dates: Dates

    /**
     * Whether the chats are a page in a browser. Such a page has no kpui account for [signIn], so
     * every way in begins with the name of a server, and a server's own page for signing in takes
     * this page's place and leads back to it, where elsewhere a browser opens beside the app.
     */
    val inPage: Boolean get() = false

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

    /**
     * Makes [file] ready to be sent. A picture gets smaller, and what its camera wrote beside it is
     * left out: where it was taken above all. As an [original] everything goes as it is.
     */
    suspend fun prepare(file: PickedFile, original: Boolean): ReadyFile

    /** The file of a message, to be sent to another chat. */
    suspend fun again(chatId: String, messageId: String): ReadyFile

    /** What is in the file of a message. */
    suspend fun file(chatId: String, messageId: String): ByteArray

    /**
     * The picture of a message, decoded so that it covers [width] × [height] pixels where it has
     * as many: the small one that came along, or the [whole] one. `null` when it can't be shown.
     */
    suspend fun picture(chatId: String, messageId: String, whole: Boolean, width: Int, height: Int): Image?

    /** Sends a [MessageState.Failed] message again, as the newest of its chat. */
    fun retry(chatId: String, messageId: String)

    /** Changes the words of the user's own message, for everyone. */
    suspend fun edit(chatId: String, messageId: String, text: String)

    /** Takes back the user's own message, for everyone. One that the server does not have yet is just gone, and is not sent any more. */
    suspend fun delete(chatId: String, messageId: String)

    /** Puts [emoji] under a message in place of another one of the user's, or takes it away again. */
    suspend fun react(chatId: String, messageId: String, emoji: String)

    /** Picks the answer [option] of a poll, or takes the pick back. */
    suspend fun vote(chatId: String, messageId: String, option: Int)

    /** Ends the user's own poll, for everyone and for good. */
    suspend fun endPoll(chatId: String, messageId: String)

    /**
     * The user has seen everything in the chat: its unread count is 0 at once. The others learn
     * of it only when [tellOthers] is set.
     */
    fun markRead(chatId: String, tellOthers: Boolean)

    /**
     * Brings the messages before the first one of the chat into [state], as many as fill a screen
     * or two, as long as [Chat.older] says that there are some. The app asks before the user
     * reaches the first one, so also when they open a chat of which little is here.
     */
    suspend fun loadOlder(chatId: String) = Unit

    /** The chat with every message that is left of it, also what is not in [state]. In a long one that takes a while. */
    suspend fun wholeChat(chatId: String): Chat =
        state.value.chats.firstOrNull { it.id == chatId } ?: throw ChatProblem("This chat is gone.")

    /** Tells the chat that the user is writing in it, or stopped. */
    fun setTyping(chatId: String, typing: Boolean)

    suspend fun setMuted(chatId: String, muted: Boolean)

    /** Who on the server is called [query], or has that address; people outside of [ChatState.people] too. */
    suspend fun findPeople(query: String): List<Person> = emptyList()

    /** The id of the chat with [person], a new one if there is none yet. */
    suspend fun chatWith(person: Person): String

    /** Makes a group of [people] and the user, with the picture in [picture] if there is one, and returns its id. */
    suspend fun newGroup(name: String, people: List<Person>, picture: PickedFile? = null): String

    // What follows is for whom [Chat.rights] allows it.

    suspend fun renameGroup(chatId: String, name: String)

    /** Gives a group the picture in [file], or none. Like [setPicture] it is not only for those in the group. */
    suspend fun setGroupPicture(chatId: String, file: PickedFile?)

    /** Asks [people] into a group. Whoever asked for that themselves, in [Chat.knocking], is in it then. */
    suspend fun addPeople(chatId: String, people: List<Person>)

    /** Sends [person] out of a group, takes back that they were asked in, or says no where they asked. */
    suspend fun removePerson(chatId: String, person: Person)

    /** Makes [person] an [admin] of a group, or no longer one. */
    suspend fun setAdmin(chatId: String, person: Person, admin: Boolean)

    /** Makes [person] a [moderator] of a group, or no longer one. Of an admin it makes a moderator. */
    suspend fun setModerator(chatId: String, person: Person, moderator: Boolean)

    /** Sends [person] out of a group for good: nobody can ask them in until [letIn]. They are in [Chat.keptOut] then. */
    suspend fun keepOut(chatId: String, person: Person)

    /** Ends [keepOut]: [person] can be asked in again. It does not ask them. */
    suspend fun letIn(chatId: String, person: Person)

    /**
     * Lets anybody come into a group who has its [Chat.link], or again only whom somebody asks.
     * With [asksFirst] whoever has the link can only ask, and is in [Chat.knocking] until somebody
     * says yes ([addPeople]) or no ([removePerson]).
     */
    suspend fun setOpen(chatId: String, open: Boolean, asksFirst: Boolean = false)

    /** Whether [text] is a link to a group, such as [Chat.link]: something that [join] takes. */
    fun isGroupLink(text: String): Boolean = false

    /**
     * Comes into the group that [link] leads to, and returns its id. Where somebody there has to
     * say yes first it asks them and returns `null`: the group is in [ChatState.requests] until then.
     */
    suspend fun join(link: String): String? = throw ChatProblem("There is no group behind this link.")

    /** Takes back that the user asked to be let into a group. */
    suspend fun takeBack(request: JoinRequest)

    /** Asks who is in a group and has not written lately. */
    suspend fun loadPeople(chatId: String) = Unit

    /** Leaves a group or a chat of two; it is no longer in [ChatState.chats]. */
    suspend fun leave(chatId: String)

    /** Says yes to one of [ChatState.invites], and returns the id of its chat. */
    suspend fun accept(invite: Invite): String

    suspend fun decline(invite: Invite)

    /** Asks [person], one of [ChatState.contacts], to come here too. */
    suspend fun invite(person: Person)

    /** The user has [ChatState.recoveryKey] somewhere safe: [ChatState.keyToKeep] is over. */
    suspend fun keyKept()

    /** Opens on this device what was written before it was signed in on, with the [recoveryKey] as it is written down. */
    suspend fun unlock(recoveryKey: String)

    /**
     * Makes a new recovery key for somebody who has neither the old one nor a device that can
     * help. What only the old key opens is lost. Throws [NeedsPassword] where the server wants the
     * [password] of the account for it.
     */
    suspend fun newKey(password: String? = null)

    /**
     * Asks [person] to compare emoji, or with `null` the user's own other devices, which lets
     * this one in. How far that is stands in [ChatState.comparing].
     */
    suspend fun compare(person: Person?)

    /** Says yes to somebody who asks, at [Comparing.Step.Asked]. */
    suspend fun acceptComparing()

    /** The user sees the same emoji on both screens. Returns whether the other side said so too, once it did. */
    suspend fun emojiMatch(): Boolean

    /** The emoji are not the same, which ends it for both with a warning. */
    suspend fun emojiDiffer()

    /** Ends the comparing, or puts away what it ended with. */
    suspend fun stopComparing()

    /** Changes the name others see. */
    suspend fun rename(name: String)

    /** Changes the picture others see to the one in [file], or to none. The server sees it too: it is no message. */
    suspend fun setPicture(file: PickedFile?)

    /** What [Person.picture] or [Chat.picture] stands for, so that it covers a square of [side] pixels. */
    suspend fun face(picture: String, side: Int): Image?

    /** Asks again on which devices the user is signed in; one can have come since the start. */
    suspend fun loadDevices() = Unit

    /**
     * Signs out another device of the user's. Like [deleteAccount] it throws [NeedsPassword]
     * where the server wants the [password] of the account for it; a server that asks on a page of
     * its own does so in the browser, and [ChatState.asksInBrowser] is set until the user is through.
     */
    suspend fun signOutDevice(device: ChatDevice, password: String? = null)

    /** Deletes the user's account on the server and everything here. Nobody can bring it back. */
    suspend fun deleteAccount(password: String? = null)

    /** What is known of whoever runs the server. */
    suspend fun aboutServer(): AboutServer = AboutServer()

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
    /** Who wants to write to the user, or have them in a group, and waits for a yes. */
    val invites: List<Invite> = emptyList(),
    /** The groups the user asked to be let into. One that says yes is in [chats] then, one that says no is gone. */
    val requests: List<JoinRequest> = emptyList(),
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
    /** Whether [recoveryKey] is new, and the user has not said yet that they kept it. */
    val keyToKeep: Boolean = false,
    /** Set while this device may not open the user's messages, with what would let it in. */
    val locked: Locked? = null,
    /** The comparing of emoji that is under way, asked for here or by somebody else. */
    val comparing: Comparing? = null,
    /** What the user's server is called. */
    val server: String = "",
    /** The link that lets somebody new in, once; empty where the user has none to give. */
    val inviteLink: String = "",
    /** Whether chats from another messenger can be brought along. */
    val bringsChats: Boolean = false,
    /** Whether [chats] is what the server has: at first it has to be asked, and meanwhile there may be none here. */
    val chatsKnown: Boolean = true,
    /** Whether the server can't be reached at the moment. It is tried again until it can. */
    val offline: Boolean = false,
    /** What the user has to do before the chats can be here, in words, such as closing another window with them. */
    val waitsFor: String? = null,
    /** Whether these are the samples, which have pictures of their own to send, and voice messages without a sound. */
    val sendsMore: Boolean = true,
    /** Everybody this device talks to for the chats. */
    val contacted: List<Contacted> = emptyList(),
    /** Whether the server asks the user in their browser if it is them. */
    val asksInBrowser: Boolean = false,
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

/** Somebody this device talks to: what their [server] is called, and [why], in words. */
data class Contacted(val server: String, val why: String)

/** Whoever runs the user's server, as far as the server says. */
data class AboutServer(
    /** Where they can be reached: mail addresses, and people on the server. */
    val contacts: List<String> = emptyList(),
    /** Their page for questions. */
    val page: String? = null,
)

/** Another device the user is signed in on, and when that was last used, in words. */
data class ChatDevice(val id: String, val name: String, val lastUsed: String)

/**
 * This device is new to an account that has messages already, and can't open them.
 */
data class Locked(
    /** Whether the user's recovery key lets it in. */
    val byKey: Boolean,
    /** Whether another device of the user's can let it in, by comparing emoji. */
    val byDevice: Boolean,
)

/**
 * Two people who see the same emoji are talking to each other and to nobody in between. The same
 * goes for two devices of one user.
 */
data class Comparing(
    /** With whom, or `null` for another device of the user's. */
    val with: Person?,
    val step: Step,
) {
    sealed interface Step {
        /** The other side asks, and waits for a yes. */
        data object Asked : Step

        /** The other side has not said yes yet. */
        data object Waiting : Step

        /** Both have said yes, and the emoji are being made. */
        data object Making : Step

        /** Both screens show these. */
        data class Compare(val emoji: List<Emoji>) : Step

        /** The user has seen the same ones, and the other side has not said so yet. */
        data object Checking : Step

        /** It came to nothing; [why] says so in plain words. */
        data class Failed(val why: String) : Step
    }

    data class Emoji(val sign: String, val word: String)
}

/** What a message is made of before it is sent. */
class NewMessage(
    val text: String,
    val replyTo: String? = null,
    val picture: SamplePicture? = null,
    val file: ReadyFile? = null,
    /** Set on a voice message, whose sound is in [file]. */
    val voice: Voice? = null,
    val poll: Poll? = null,
    val forwarded: Boolean = false,
)

/** Something the server or the network did not let happen. [message] tells the user, in plain words. */
open class ChatProblem(override val message: String, cause: Throwable? = null) : Exception(message, cause)

/** The server wants the password of the account once more. */
class NeedsPassword(message: String = "Your server asks for your password.") : ChatProblem(message)

/** [ChatBackend.signIn] was called on a device without a kpui account. */
class NoAccount : ChatProblem("Sign in to your kpui account first.")
