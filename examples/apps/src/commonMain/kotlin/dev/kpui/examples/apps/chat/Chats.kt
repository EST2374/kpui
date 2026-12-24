package dev.kpui.examples.apps.chat

import dev.kpui.*

/** Someone who writes here: the colour of their picture is made from [hue], [address] finds them on the server. */
data class Person(val name: String, val hue: Float, val address: String = "") {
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

/** One message. [day] groups messages under a date separator. */
data class Message(
    val id: Int,
    val text: String,
    val mine: Boolean,
    val time: String,
    val day: String = "Today",
    val read: Boolean = true,
    /** Who wrote it, in a group; `null` in a chat of two, where [mine] says it. */
    val sender: Person? = null,
    /** The message it answers. */
    val replyTo: Int? = null,
    val reactions: List<Reaction> = emptyList(),
    val picture: SamplePicture? = null,
    /** The length of a voice message, in seconds. */
    val voice: Int? = null,
    val poll: Poll? = null,
    val edited: Boolean = false,
    /** Taken back by its sender: only the place where it stood is left. */
    val deleted: Boolean = false,
    /** Passed on from another chat. */
    val forwarded: Boolean = false,
) {
    /** What the message says in one line: in the list, in a quote, when it is passed on. */
    val summary: String
        get() = when {
            deleted -> if (mine) "You deleted this message" else "This message was deleted"
            poll != null -> "Poll: ${poll.question}"
            voice != null -> "Voice message, ${clock(voice)}"
            picture != null && text.isEmpty() -> "Picture"
            else -> text.replace('\n', ' ')
        }

    /** Whether [query] is found in what the message says. */
    fun matches(query: String): Boolean = !deleted &&
        (text.contains(query, ignoreCase = true) || poll?.question?.contains(query, ignoreCase = true) == true)
}

/** A conversation with one person or a group. */
data class Chat(
    val id: Int,
    val name: String,
    val hue: Float,
    val messages: List<Message>,
    val unread: Int = 0,
    val typing: Boolean = false,
    val muted: Boolean = false,
    val group: Boolean = false,
    /** Who is in it besides the user. */
    val people: List<Person> = emptyList(),
) {
    val last: Message? get() = messages.lastOrNull()

    /** The other person's first name, for a sentence. */
    val firstName: String get() = name.substringBefore(' ')

    /** Who can read what is written here, which is what end-to-end encryption means to a reader. */
    val readers: String
        get() = if (group) "Only the ${people.size + 1} people here can read this chat" else "Only you and $firstName can read this chat"

    /** Everyone in a group in one line: "Maya, Priya, Tom and you". */
    val names: String
        get() = if (people.isEmpty()) "Only you" else people.joinToString(", ") { it.firstName } + " and you"
}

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

    /** The server the messages go through. */
    data object Server : ChatPage
}

/** A chat brought along from WhatsApp, read as far as [percent]. */
data class ImportedChat(val name: String, val hue: Float, val contents: String, val percent: Int = 0)

/** Minutes and seconds as a voice message shows them: `0:42`. */
internal fun clock(seconds: Int): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

/** The people of the samples: those who are here already, and contacts who are not. */
internal object SamplePeople {
    val aiko = Person("Aiko Tanaka", 300f, "@aiko")
    val jonas = Person("Jonas Weber", 120f, "@jonas")
    val leo = Person("Leo Martins", 60f, "@leo")
    val maya = Person("Maya Lindqvist", 200f, "@maya")
    val mum = Person("Mum", 270f, "@ingrid")
    val nora = Person("Nora Haddad", 20f, "@nora")
    val priya = Person("Priya Shah", 330f, "@priya")
    val tom = Person("Tom Keller", 10f, "@tom")

    val here = listOf(aiko, jonas, leo, maya, mum, priya, tom)
    val contacts = listOf(
        Person("Emil Novak", 15f, "Mobile"),
        Person("Hannah Berg", 175f, "Mobile"),
        Person("Sam Okafor", 240f, "E-mail"),
    )
}

/** The chats a new installation shows, with one message of every kind the app knows. */
internal fun sampleChats(): List<Chat> {
    var id = 1
    fun msg(
        text: String, mine: Boolean, time: String, day: String = "Today", sender: Person? = null, replyTo: Int? = null,
        reactions: List<Reaction> = emptyList(), picture: SamplePicture? = null, voice: Int? = null, poll: Poll? = null,
    ) = Message(
        id++, text, mine, time, day, sender = sender, replyTo = replyTo, reactions = reactions,
        picture = picture, voice = voice, poll = poll,
    )

    return with(SamplePeople) {
        listOf(
            Chat(
                1, maya.name, maya.hue,
                listOf(
                    msg("Are we still on for Saturday?", false, "18:02", "Yesterday"),
                    msg("Yes! Hiking at ten, I'll bring snacks.", true, "18:05", "Yesterday"),
                    msg("Great. Weather looks perfect", false, "18:06", "Yesterday"),
                    msg("Good morning ☀️", false, "8:57"),
                    msg("Did you see the trail is closed after the bridge?", false, "8:58"),
                    msg("Oh no. We could take the lake loop instead, it's about the same length.", true, "9:12", replyTo = 5),
                    msg("From last year", false, "9:20", picture = SamplePicture.Lake, reactions = listOf(Reaction("❤️", 1, mine = true))),
                    msg("", true, "9:26", voice = 18),
                    msg("Lake loop it is. Meet at the parking lot?", false, "9:30"),
                ),
                people = listOf(maya),
            ),
            Chat(
                2, "Weekend Crew", 30f,
                listOf(
                    msg("Last weekend in three pictures", false, "19:40", "Sunday", sender = priya, picture = SamplePicture.Dunes),
                    msg("", false, "19:41", "Sunday", sender = priya, picture = SamplePicture.Sea),
                    msg("", false, "19:41", "Sunday", sender = priya, picture = SamplePicture.Dusk),
                    msg("Who has the projector?", false, "8:10", sender = priya),
                    msg("Not me, I gave it back in autumn.", true, "8:21"),
                    msg(
                        "", false, "8:30", sender = tom,
                        poll = Poll("Which evening?", listOf(PollOption("Friday", 3, mine = true), PollOption("Saturday", 1))),
                    ),
                    msg("Friday is good. I'll bring something to eat.", false, "8:39", sender = maya),
                    msg("Found it", false, "8:43", sender = tom),
                    msg("I have the projector", false, "8:44", sender = tom),
                    msg("Perfect, then Friday at mine", false, "8:44", sender = priya),
                ),
                unread = 3, group = true, people = listOf(maya, priya, tom),
            ),
            Chat(
                3, jonas.name, jonas.hue,
                listOf(
                    msg("Thanks for the review yesterday", false, "Yesterday", "Yesterday"),
                    msg("Anytime! The layout code looks much cleaner now.", true, "Yesterday", "Yesterday"),
                ),
                people = listOf(jonas),
            ),
            Chat(
                4, priya.name, priya.hue,
                listOf(msg("The photos from the concert are up 🎶", false, "Mon", "Monday")),
                unread = 1, people = listOf(priya),
            ),
            Chat(
                5, mum.name, mum.hue,
                listOf(
                    msg("Call me when you have a minute", false, "Sun", "Sunday"),
                    msg("Will do ❤️", true, "Sun", "Sunday"),
                    msg("", false, "Sun", "Sunday", voice = 42),
                ),
                people = listOf(mum),
            ),
            Chat(
                6, "Book Club", 160f,
                listOf(msg("Next pick: something short please 😅", false, "Sat", "Saturday", sender = aiko)),
                unread = 12, muted = true, group = true, people = listOf(aiko, jonas),
            ),
            Chat(
                7, leo.name, leo.hue,
                listOf(msg("Do you still have my charger?", false, "Fri", "Friday")),
                people = listOf(leo),
            ),
            Chat(
                8, aiko.name, aiko.hue,
                listOf(msg("ありがとう! See you in Kyoto", false, "Thu", "Thursday")),
                people = listOf(aiko),
            ),
        )
    }
}
