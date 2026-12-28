package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.tickCorners

/** The round picture of somebody or of a group: what they chose, or the initials of [name] on their colour. */
internal fun ParentElement.face(model: ChatModel, name: String, hue: Float, picture: String?, side: Float): Div {
    val request = picture?.let(model::face) ?: return avatar(name, hue, side.px)
    // On the plain colour until it is there: the initials would show through one with clear parts.
    return div {
        size(side.px); roundedFull(); flexNone(); relative(); overflowHidden(); bg(hsla(hue, 0.45f, 0.52f))
        img(request) { absolute(); inset(0.px); roundedFull() }
    }
}

internal fun ParentElement.face(model: ChatModel, person: Person, side: Float): Div = face(model, person.name, person.hue, person.picture, side)

internal fun ParentElement.face(model: ChatModel, chat: Chat, side: Float): Div = face(model, chat.name, chat.hue, chat.picture, side)

/**
 * Asks for another name and picture: of the user, or of the group [chat]. A picture is taken at
 * once, as picking one is a decision already; the name in the field, [name], with "Save".
 */
internal fun Div.profileDialog(model: ChatModel, open: Boolean, chat: Chat?, name: String, onName: (String) -> Unit, onClose: () -> Unit) =
    dialog(open, onClose = onClose, title = if (chat == null) "Your name and picture" else "Name and picture", style = { w(360.px) }) {
        id("profile-form")
        val of = chat?.id
        val picture = if (chat == null) model.me.picture else chat.picture
        fun keep() {
            if (of == null) model.rename(name) else model.renameGroup(of, name)
            onClose()
        }
        div {
            row(); itemsCenter(); gap(16.px)
            val face = if (chat == null) face(model, model.me, 72f) else face(model, chat, 72f)
            if (model.changingPicture) face.opacity(0.5f)
            div {
                col(); itemsStart(); flex1(); minW(0.px); gap(6.px)
                button(if (picture == null) "Pick a picture" else "Another picture", enabled = !model.changingPicture) {
                    id("pick-picture"); h(44.px); onClick { model.pickFace(of, it.window) }
                }
                if (picture != null) button("No picture", ButtonVariant.Ghost, enabled = !model.changingPicture) {
                    id("drop-picture"); h(44.px); onClick { model.dropFace(of) }
                }
            }
        }
        textField(name, placeholder = "Name", style = {
            id("profile-name"); h(CONTROL.px); px(16.px); bg(theme.palette.window); onSubmit { keep() }
        }) { onName(it) }
        text(if (chat == null) "Whoever you write with sees both, and so does your server." else "Everybody in the group sees both, and so does your server.") {
            size(13.px); lineHeight(1.4f); color(theme.palette.textMuted)
        }
        div {
            row(); justifyEnd(); gap(8.px)
            button("Cancel") { id("profile-cancel"); onClick { onClose() } }
            button("Save", ButtonVariant.Primary, enabled = name.isNotBlank()) { id("profile-save"); onClick { keep() } }
        }
    }

/** Who can be picked for a group, without those in [there]: people the user writes with, and whom a search finds on the server. */
internal class PeoplePicker(private val model: ChatModel) {
    var query = ""
        private set
    var chosen = emptyList<Person>()
        private set

    fun begin() {
        query = ""
        chosen = emptyList()
        model.lookFor("")
    }

    /** The search and the list; [changed] is called after a tap or a key. */
    fun Div.people(there: Set<String>, changed: () -> Unit) {
        searchField(query, placeholder = "Name or @address", field = { id("picker-search"); includeComposition(); bg(theme.palette.window) }) {
            query = it
            model.lookFor(it)
            changed()
        }
        div {
            id("group-people"); col(); h(280.px); overflowYScroll(); mx((-8).px)
            val addresses = chosen.mapTo(HashSet()) { it.address }
            val here = model.peopleHere(query) + model.found
            // Those who were picked stay in sight when the search is for somebody else.
            val shown = (if (query.isBlank()) chosen.filter { one -> here.none { it.address == one.address } } + here else here).filter { it.address !in there }
            for (person in shown) personToPick(person, person.address in addresses) {
                chosen = if (person.address in addresses) chosen.filter { it.address != person.address } else chosen + person
                changed()
            }
            if (shown.isEmpty()) div {
                p(20.px); row(); justifyCenter(); flexNone()
                text(if (query.isBlank()) "Look for people by their name." else "Nobody by that name.") { size(14.px); color(theme.palette.textMuted); textCenter() }
            }
        }
    }

    private fun Div.personToPick(person: Person, picked: Boolean, onPick: () -> Unit) = div {
        id("pick-${person.address}"); row(); itemsCenter(); gap(12.px); h(52.px); pl(8.px); pr(20.px); flexNone(); inside(14f)
        role(Role.Checkbox); label(person.name); checked(picked); cursorPointer(); focusable()
        hover { bg(theme.palette.text.withAlpha(0.04f)) }
        onClick { onPick() }
        face(model, person, 36f)
        text(person.name) { size(15.px); flex1(); ellipsis() }
        div {
            size(24.px); tickCorners(24f); row(); center(); flexNone()
            if (picked) {
                bg(theme.palette.accent)
                icon(AppIcons.Check) { size(16.px); stroke(2.2f); color(theme.palette.onAccent) }
            } else {
                border(1.5f.px, theme.palette.borderStrong)
            }
        }
    }
}
