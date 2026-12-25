package dev.kpui.examples.apps.chat

import dev.kpui.examples.apps.Dates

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

/** One answer of a [Poll]. */
data class PollOption(val text: String, val votes: Int = 0, val mine: Boolean = false)

/** A question to a chat where everyone picks one answer. */
data class Poll(val question: String, val options: List<PollOption>) {
    /** This poll after the user picked option [index], or took the pick back. */
    fun voted(index: Int): Poll = copy(
        options = options.mapIndexed { i, option ->
            val on = i == index && !option.mine
            option.copy(votes = option.votes + (if (on) 1 else 0) - (if (option.mine) 1 else 0), mine = on)
        },
    )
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
    /** Who wrote it, in a group; `null` in a chat of two, where [mine] says it. */
    val sender: Person? = null,
    /** The message it answers. */
    val replyTo: String? = null,
    val reactions: List<Reaction> = emptyList(),
    val picture: SamplePicture? = null,
    val file: ChatFile? = null,
    /** The length of a voice message, in seconds. */
    val voice: Int? = null,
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
            voice != null -> "Voice message, ${clock(voice)}"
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
    /** Whether they may ask others in. */
    val add: Boolean = false,
    /** Whether they may make somebody an admin. */
    val appoint: Boolean = false,
    /** Whether they stand above the admins. Everybody else can't end what they make somebody. */
    val above: Boolean = false,
    /** The addresses of the admins, the user's too. */
    val admins: Set<String> = emptySet(),
    /** The addresses of those the user may send away. An admin among them can be made one no more. */
    val below: Set<String> = emptySet(),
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
internal fun clock(seconds: Int): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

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
