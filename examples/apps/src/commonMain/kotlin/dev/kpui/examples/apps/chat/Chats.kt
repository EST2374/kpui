package dev.kpui.examples.apps.chat

import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.formatDuration

/**
 * Someone who writes here: [address] finds them on the server. Without a [picture], which
 * [ChatBackend.face] knows, their initials stand on a colour made from [hue].
 */
data class Person(val name: String, val hue: Float, val address: String = "", val picture: String? = null) {
    /** What they are called in a sentence. */
    val firstName: String get() = name.substringBefore(' ')
}

/** An [emoji] under a message, from how many people, and whether the user is one of them. */
data class Reaction(val emoji: String, val count: Int, val mine: Boolean = false)

/** One answer of a [Poll]. Its [id] is what the server calls it, if there is one. */
data class PollOption(val text: String, val votes: Int = 0, val mine: Boolean = false, val id: String = "")

/** A question to a chat where everyone picks one answer, or as many as [most]. */
data class Poll(
    val question: String,
    val options: List<PollOption>,
    val most: Int = 1,
    /** Whether nobody is to see the votes before it has [ended]. */
    val secret: Boolean = false,
    /** Whether nobody can vote any more. */
    val ended: Boolean = false,
    /** How many people's votes this device can't open. They are in no count. */
    val unread: Int = 0,
) {
    /** Whether the user is to see how many picked what. */
    val showsVotes: Boolean get() = ended || !secret

    /** The answers with the most votes: several when they have as many, none while nobody has voted. */
    val winners: List<PollOption> get() = options.filter { one -> one.votes > 0 && options.none { it.votes > one.votes } }

    /** This poll after the user picked option [index], or took the pick back. It stays the same where they may not. */
    fun voted(index: Int): Poll {
        val had = options.getOrNull(index)?.mine
        if (ended || had == null || !had && most > 1 && options.count { it.mine } >= most) return this
        return copy(
            options = options.mapIndexed { i, option ->
                // Where only one can be picked, a new one takes the place of the old one.
                val on = if (i == index) !had else option.mine && most > 1
                option.copy(votes = option.votes + (if (on) 1 else 0) - (if (option.mine) 1 else 0), mine = on)
            },
        )
    }

    /** The same question for others, who have not voted yet. */
    fun again(): Poll = copy(options = options.map { PollOption(it.text) }, ended = false)
}

/** How far one of the user's own messages got. */
enum class MessageState {
    /** On its way to the server. */
    Sending,

    /** The server has it. */
    Sent,

    /** Somebody has seen it. */
    Read,

    /** It did not get through, and waits for the user to try again. */
    Failed,
}

/** One message. */
data class Message(
    val id: String,
    val text: String,
    val mine: Boolean,
    /** When it was written, in milliseconds since 1970. */
    val at: Long,
    /** Says something about the user's [mine] only. */
    val state: MessageState = MessageState.Sent,
    /** How much of its file the server has at least, 0 to 1, while it is [MessageState.Sending] and under way. */
    val progress: Float? = null,
    /** Who wrote it, in a group; `null` in a chat of two, where [mine] says it. */
    val sender: Person? = null,
    /** The message it answers. */
    val replyTo: String? = null,
    val reactions: List<Reaction> = emptyList(),
    val picture: SamplePicture? = null,
    val file: ChatFile? = null,
    /** Set on a voice message. Where it can be heard, its sound is in [file]. */
    val voice: Voice? = null,
    val poll: Poll? = null,
    val edited: Boolean = false,
    /** Taken back by its sender: only the place where it stood is left. */
    val deleted: Boolean = false,
    /** Passed on from another chat. */
    val forwarded: Boolean = false,
    /** It is here, but only its place and its time: this device can't open it. */
    val unreadable: Boolean = false,
) {
    val read: Boolean get() = state == MessageState.Read

    /** Whether the server has it, so that others can see it. */
    val isOut: Boolean get() = !mine || state == MessageState.Sent || state == MessageState.Read

    /** What the message says in one line: in the list, in a quote, when it is passed on. */
    val summary: String
        get() = when {
            unreadable -> "This message can't be read here"
            deleted -> if (mine) "You deleted this message" else "This message was deleted"
            poll != null -> "Poll: ${poll.question}"
            voice != null -> "Voice message, ${clock(voice.seconds)}"
            picture != null && text.isEmpty() -> "Picture"
            file != null && text.isEmpty() -> if (file.kind == ChatFile.Kind.Other) file.name else file.kind.label
            else -> text.replace('\n', ' ')
        }

    /** Whether [query] is found in what the message says. */
    fun matches(query: String): Boolean = !deleted &&
        (text.contains(query, ignoreCase = true) || file?.name?.contains(query, ignoreCase = true) == true || poll?.question?.contains(query, ignoreCase = true) == true)
}

/** Something that happened in a group besides what was written, as a line between the messages. */
data class Note(
    val id: String,
    val text: String,
    val at: Long,
    /** The message it comes after, or `null` where it comes before all that are here. */
    val after: String? = null,
)

/** What the user may do in a group, and who else may. */
data class GroupRights(
    /** Whether they may give it another name and picture. */
    val change: Boolean = false,
    /** Whether they may ask others in, and say yes to [Chat.knocking]. */
    val add: Boolean = false,
    /** Whether they may make somebody an admin. */
    val appoint: Boolean = false,
    /** Whether they stand above the admins. Everybody else can't end what they make somebody. */
    val above: Boolean = false,
    /** The addresses of the admins, the user's too. */
    val admins: Set<String> = emptySet(),
    /** The addresses of those the user may send away. An admin among them can be made one no more. */
    val below: Set<String> = emptySet(),
    /** Whether they may decide if there is a [Chat.link], and whether it only leads to a question. */
    val opens: Boolean = false,
    /** The addresses of the moderators, the user's too: they stand between a member and an admin, and may send people away and delete what others wrote. */
    val moderators: Set<String> = emptySet(),
    /** The addresses of those the user may keep out of the group, and of those in [Chat.keptOut] they may let in again. */
    val keepsOut: Set<String> = emptySet(),
)

/** A conversation with one person or a group. */
data class Chat(
    val id: String,
    val name: String,
    val hue: Float,
    /** What of it is on this device, oldest first. */
    val messages: List<Message>,
    val unread: Int = 0,
    val typing: Boolean = false,
    val muted: Boolean = false,
    val group: Boolean = false,
    /** Who is in it besides the user. */
    val people: List<Person> = emptyList(),
    /** Whether the server has older messages than the first of [messages]; see [ChatBackend.loadOlder]. */
    val older: Boolean = false,
    /** Whether only its people can read it, and not the server either. */
    val private: Boolean = true,
    /** Why the user can't write here, in words, or `null` where they can. */
    val closed: String? = null,
    /** What the group chose as its picture, or the other person; see [Person.picture]. */
    val picture: String? = null,
    /** What happened in a group between its [messages], oldest first. */
    val notes: List<Note> = emptyList(),
    /** Who was asked into a group and has not said yes. */
    val asked: List<Person> = emptyList(),
    /** `null` in a chat of two. */
    val rights: GroupRights? = null,
    /** Who was sent out of a group for good: nobody can ask them in. */
    val keptOut: List<Person> = emptyList(),
    /** The link through which anybody can come into a group or [asksFirst], or `null` where only who is asked comes in. */
    val link: String? = null,
    /** Whether whoever comes with the [link] only asks to be let in, and somebody who may ask others in says yes or no. */
    val asksFirst: Boolean = false,
    /** Who asked to be let into a group, and waits for an answer. */
    val knocking: List<Person> = emptyList(),
) {
    val last: Message? get() = messages.lastOrNull()

    /** The other person's first name, for a sentence. */
    val firstName: String get() = name.substringBefore(' ')

    /** Who can read what is written here, which is what end-to-end encryption means to a reader. */
    val readers: String
        get() = if (!private) "Whoever runs the server could read this chat"
        else if (group) "Only the ${people.size + 1} people here can read this chat" else "Only you and $firstName can read this chat"

    /** Everyone in a group in one line: "Maya, Priya, Tom and you". */
    val names: String
        get() = if (people.isEmpty()) "Only you" else people.joinToString(", ") { it.firstName } + " and you"
}

/** Somebody asks the user into a chat that does not exist for them before they say yes. */
data class Invite(
    /** The chat's id. */
    val id: String,
    val from: Person,
    /** What the group is called, or `null` when [from] just wants to write to the user. */
    val group: String? = null,
    /** The picture of the group, or of [from]; see [Person.picture]. */
    val picture: String? = from.picture,
)

/** A group the user asked to be let into. Nobody there has answered yet. */
data class JoinRequest(
    /** The group's id. */
    val id: String,
    val hue: Float,
    /** What it is called, or `null` where the server does not say. */
    val group: String? = null,
    /** Its picture; see [Person.picture]. */
    val picture: String? = null,
)

/** Which chats the list shows. */
enum class ChatFilter(val label: String) { All("All"), Unread("Unread"), Groups("Groups") }

/** The app's main pages, the tabs of its navigation bar. */
enum class ChatTab(val label: String) { Chats("Chats"), People("People"), You("You") }

/** A page on top of the tabs, beside the list in a wide window. */
sealed interface ChatPage {
    /** About the open chat: its people, its pictures, whether it may ring. */
    data object Info : ChatPage

    /** The key that opens old messages on a new device. */
    data object Recovery : ChatPage

    /** Old chats from WhatsApp. */
    data object Import : ChatPage

    /** Where the user is signed in. */
    data object Devices : ChatPage

    /** The server the messages go through, and who else hears of the user. */
    data object Server : ChatPage

    /** How messages reach the user while the app is closed. */
    data object Alerts : ChatPage
}

/** A chat brought along from WhatsApp, read as far as [percent]. */
data class ImportedChat(val name: String, val hue: Float, val contents: String, val percent: Int = 0)

/** Minutes and seconds as a voice message shows them: `0:42`. */
internal fun clock(seconds: Int): String = formatDuration(seconds)

/** The day [at] fell on, as it stands above its messages: "Today", "Sunday", "Sunday, 6 December". */
internal fun Dates.dayLabel(at: Long): String {
    val day = day(at)
    return when (day(now()) - day) {
        0L -> "Today"
        1L -> "Yesterday"
        // Within a week the weekday alone says which day it was.
        in 2L..6L -> dayName(day).substringBefore(',')
        else -> dayName(day)
    }
}

/** When a chat was last written in, as short as the list needs it: "9:30", "Yesterday", "Sun", "6 Dec". */
internal fun Dates.listTime(at: Long): String {
    val day = day(at)
    return when (day(now()) - day) {
        0L -> time(at)
        1L -> "Yesterday"
        in 2L..6L -> weekday(day)
        else -> shortDate(day)
    }
}
