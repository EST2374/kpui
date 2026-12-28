package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.store.TimelineEvent
import de.connect2x.trixnity.client.store.eventId
import de.connect2x.trixnity.client.store.originTimestamp
import de.connect2x.trixnity.client.store.sender
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.core.model.events.ClientEvent.RoomEvent.StateEvent
import de.connect2x.trixnity.core.model.events.StateEventContent
import de.connect2x.trixnity.core.model.events.m.room.AvatarEventContent
import de.connect2x.trixnity.core.model.events.m.room.CreateEventContent
import de.connect2x.trixnity.core.model.events.m.room.MemberEventContent
import de.connect2x.trixnity.core.model.events.m.room.Membership
import de.connect2x.trixnity.core.model.events.m.room.NameEventContent
import de.connect2x.trixnity.core.model.events.m.room.JoinRulesEventContent
import de.connect2x.trixnity.core.model.events.m.room.PowerLevelsEventContent
import dev.kpui.examples.apps.chat.Note
import dev.kpui.examples.apps.chat.Person

/** What was there before this, where the server says so. */
internal val StateEvent<*>.before: StateEventContent? get() = unsigned?.previousContent

/** Who comes into a group without having been asked. */
internal enum class Door {
    /** Nobody. */
    Closed,

    /** Whoever asks, and is let in by somebody. */
    OnRequest,

    /** Everybody. */
    Open;

    companion object {
        fun of(rules: JoinRulesEventContent?): Door = when (rules?.joinRule) {
            JoinRulesEventContent.JoinRule.Public -> Open
            JoinRulesEventContent.JoinRule.Knock, JoinRulesEventContent.JoinRule.KnockRestricted -> OnRequest
            else -> Closed
        }
    }
}

/** From this level on somebody is an admin, as every Matrix app counts it. */
internal const val ADMIN = 100L

/** From this level on somebody is a moderator: who may send people away and delete what others wrote, unless a room says otherwise. */
internal const val MODERATOR = 50L

/**
 * Puts into words what happens in a group besides its messages, for the user [me]: who comes and
 * goes, and what it is called. Give it everything that happened, oldest first. What several people
 * do one after the other becomes one line, and so does what somebody does to several.
 */
internal class GroupNotes(private val me: UserId, private val person: (UserId) -> Person) {
    private class Line(val first: TimelineEvent, val after: String?, val kind: Kind, val by: UserId, val whom: ArrayList<UserId>, val what: String = "")

    private enum class Kind { Made, Asked, Came, Declined, Left, TookBack, Removed, Renamed, Picture, NoPicture, Admin, NoAdmin, Moderator, NoModerator, KeptOut, Allowed, Opened, OnRequest, Closed, Knocked, TookBackKnock, LetIn, Refused, Ended }

    private val lines = ArrayList<Line>()
    private val members = HashMap<UserId, Membership>()

    // Who makes the group, until something is done in it that was not part of making it.
    private var maker: UserId? = null

    /** Something was written, or can't be read: the message [id], after which the next line stands. */
    fun message(id: String) {
        maker = null
        after = id
    }

    private var after: String? = null

    fun add(event: TimelineEvent) {
        val state = event.event as? StateEvent<*> ?: return
        val before = state.before
        val by = event.sender
        if (by != maker) maker = null
        when (val content = state.content) {
            is CreateEventContent -> {
                maker = by
                line(event, Kind.Made, by)
            }
            is MemberEventContent -> member(event, UserId(state.stateKey), content.membership, before)
            is NameEventContent -> if (maker == null && content.name.isNotBlank() && (before as? NameEventContent)?.name != content.name) line(event, Kind.Renamed, by, what = content.name)
            is AvatarEventContent -> if (maker == null && (before as? AvatarEventContent)?.url != content.url) line(event, if (content.url.isNullOrEmpty()) Kind.NoPicture else Kind.Picture, by)
            is JoinRulesEventContent -> if (maker == null) {
                val was = Door.of(before as? JoinRulesEventContent)
                val now = Door.of(content)
                if (now != was) line(event, when (now) { Door.Open -> Kind.Opened; Door.OnRequest -> Kind.OnRequest; Door.Closed -> Kind.Closed }, by)
            }
            is PowerLevelsEventContent -> if (maker == null && before is PowerLevelsEventContent) {
                for (user in content.users.keys + before.users.keys) {
                    val was = standing(before.level(user))
                    val now = standing(content.level(user))
                    // An admin who becomes a moderator reads as that: it says what they are now.
                    if (now != was) line(event, if (now == 2) Kind.Admin else if (now == 1) Kind.Moderator else if (was == 2) Kind.NoAdmin else Kind.NoModerator, by, user)
                }
            }
            else -> Unit
        }
    }

    /** With [event] somebody ended the poll about [question]. */
    fun ended(event: TimelineEvent, question: String) = line(event, Kind.Ended, event.sender, what = question)

    private fun PowerLevelsEventContent.level(user: UserId) = users[user] ?: usersDefault

    private fun standing(level: Long) = if (level >= ADMIN) 2 else if (level >= MODERATOR) 1 else 0

    private fun member(event: TimelineEvent, user: UserId, now: Membership, before: StateEventContent?) {
        val by = event.sender
        // Not every server says what was before; then what was seen here has to do.
        val was = (before as? MemberEventContent)?.membership ?: members[user]
        members[user] = now
        // Another name or picture is no coming or going.
        if (now == was) return
        when (now) {
            Membership.INVITE -> {
                maker = null
                line(event, if (was == Membership.KNOCK) Kind.LetIn else Kind.Asked, by, user)
            }
            Membership.KNOCK -> line(event, Kind.Knocked, by, user)
            // Whoever makes a group is in it.
            Membership.JOIN -> if (user != maker) line(event, Kind.Came, by, user)
            Membership.LEAVE -> when {
                was == Membership.BAN -> line(event, Kind.Allowed, by, user)
                user == by -> line(event, if (was == Membership.INVITE) Kind.Declined else if (was == Membership.KNOCK) Kind.TookBackKnock else Kind.Left, by, user)
                else -> line(event, if (was == Membership.INVITE) Kind.TookBack else if (was == Membership.KNOCK) Kind.Refused else Kind.Removed, by, user)
            }
            Membership.BAN -> line(event, Kind.KeptOut, by, user)
        }
    }

    private fun line(event: TimelineEvent, kind: Kind, by: UserId, whom: UserId? = null, what: String = "") {
        val last = lines.lastOrNull()
        // Of their own accord they come and go one by one, so [by] is another one each time.
        if (whom != null && last != null && last.kind == kind && last.after == after && (last.by == by || kind.alone)) {
            if (whom !in last.whom) last.whom += whom
        } else {
            lines += Line(event, after, kind, by, arrayListOf<UserId>().apply { whom?.let(::add) }, what)
        }
    }

    private val Kind.alone get() = this == Kind.Came || this == Kind.Left || this == Kind.Declined || this == Kind.Knocked || this == Kind.TookBackKnock

    fun read(): List<Note> = lines.map { Note(it.first.eventId.full, words(it), it.first.originTimestamp, it.after) }

    private fun words(line: Line): String {
        val by = atStart(name(line.by), line.by)
        val whom = names(line.whom)
        val they = atStart(whom, line.whom.firstOrNull())
        return when (line.kind) {
            Kind.Made -> "$by made this group"
            Kind.Asked -> "$by asked $whom to join"
            Kind.Came -> "$they joined"
            Kind.Declined -> "$they said no"
            Kind.Left -> "$they left"
            Kind.TookBack -> "$by took back the invite for $whom"
            Kind.Removed -> "$by removed $whom"
            Kind.Renamed -> "$by called the group “${line.what}”"
            Kind.Ended -> "$by ended the poll “${line.what}”"
            Kind.Picture -> "$by changed the group's picture"
            Kind.NoPicture -> "$by took the group's picture away"
            Kind.Admin -> if (line.whom.size == 1) "$by made $whom an admin" else "$by made $whom admins"
            Kind.NoAdmin -> if (line.whom.size == 1 && line.whom[0] != me) "$they is no longer an admin" else if (line.whom.size == 1) "You are no longer an admin" else "$they are no longer admins"
            Kind.Moderator -> if (line.whom.size == 1) "$by made $whom a moderator" else "$by made $whom moderators"
            Kind.NoModerator -> if (line.whom.size == 1 && line.whom[0] != me) "$they is no longer a moderator" else if (line.whom.size == 1) "You are no longer a moderator" else "$they are no longer moderators"
            Kind.KeptOut -> "$by removed $whom for good"
            Kind.Allowed -> "$by allowed $whom back"
            Kind.Opened -> "$by turned on joining by link"
            Kind.OnRequest -> "$by turned on asking to join by link"
            Kind.Knocked -> "$they asked to be let in"
            Kind.TookBackKnock -> "$they stopped asking to be let in"
            Kind.LetIn -> "$by let $whom in"
            Kind.Refused -> "$by did not let $whom in"
            Kind.Closed -> "$by turned off joining by link"
        }
    }

    // A name is written as its owner writes it, at the start of a line too.
    private fun atStart(words: String, first: UserId?) = if (first == me) words.replaceFirstChar { it.uppercase() } else words

    private fun name(user: UserId) = if (user == me) "you" else person(user).firstName

    private fun names(users: List<UserId>): String {
        val names = users.map(::name)
        return when {
            names.size <= 1 -> names.firstOrNull().orEmpty()
            names.size <= MOST_NAMES -> names.dropLast(1).joinToString(", ") + " and " + names.last()
            else -> names.take(MOST_NAMES - 1).joinToString(", ") + " and ${names.size - MOST_NAMES + 1} others"
        }
    }

    private companion object {
        /** So many people a line names; one more and it counts the rest. */
        const val MOST_NAMES = 4
    }
}
