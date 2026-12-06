package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactsModel

/** The accent of the phone app: a clear blue. */
private val phoneAccent = rgb(0x2F6FEB)

/** The phone app's light and dark theme, starting in [mode]. */
fun phoneThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(phoneAccent),
    dark = Theme.dark().withAccent(phoneAccent, onAccent = Color.White),
    mode = mode,
)

/**
 * The phone app's screen. Until it may read contacts and calls it explains why it needs them;
 * what it shows then grows with the roadmap's items.
 */
class PhoneView(val model: PhoneModel, val themes: Themes = phoneThemes()) : View() {
    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        div {
            row(); itemsCenter(); h(56.px); px(20.px)
            text("Phone") { size(22.px); weight(FontWeight.SemiBold) }
        }
        accessGate(
            model.access,
            title = "Your contacts and calls",
            why = "The phone app shows who called and suggests contacts while you dial. " +
                "Nothing leaves the phone.",
            icon = AppIcons.Contacts,
        ) {
            contactList(model.contacts)
        }
    }

    /** The contacts with a search field, under a letter for each new initial. */
    private fun ParentElement.contactList(contacts: ContactsModel) {
        val palette = theme.palette
        div {
            row(); px(16.px); pb(8.px)
            textField(contacts.query, placeholder = "Search contacts", style = {
                id("contact-search"); flex1(); h(40.px); roundedFull(); px(16.px)
            }) { contacts.query = it }
        }
        val shown = contacts.shown
        if (contacts.loaded && shown.isEmpty()) {
            div {
                col(); flex1(); center()
                text(if (contacts.query.isBlank()) "No contacts with a number yet." else "No contact matches.") {
                    color(palette.textMuted)
                }
            }
            return
        }
        // A header row before the first contact of each initial, as the phone's own lists do.
        val rows = ArrayList<Any>(shown.size + 26)
        var letter: Char? = null
        for (contact in shown) {
            val initial = contact.name.firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() } ?: '#'
            if (initial != letter && contacts.query.isBlank()) {
                rows += initial
                letter = initial
            }
            rows += contact
        }
        list(count = rows.size, key = { rows[it].let { row -> if (row is Contact) row.id else "letter-$row" } },
            estimatedHeight = 64.px, block = { id("contacts"); flex1() }) { index ->
            when (val row = rows[index]) {
                is Contact -> contactRow(row, contacts)
                else -> div {
                    px(20.px); pt(14.px); pb(4.px)
                    text(row.toString()) { size(13.px); weight(FontWeight.SemiBold); color(palette.accent) }
                }
            }
        }
    }

    private fun Div.contactRow(contact: Contact, contacts: ContactsModel) {
        val palette = theme.palette
        row(); itemsCenter(); gap(14.px); h(64.px); px(20.px)
        val photo = contact.photo
        if (photo != null) {
            img(photo) { size(44.px); roundedFull(); flexNone() }
        } else {
            avatar(contact.name, contact.hue, 44.px)
        }
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(contact.name) { size(16.px); ellipsis() }
            val first = contact.numbers.firstOrNull()
            if (first != null) {
                val label = if (first.label.isEmpty()) "" else "${first.label} · "
                text(label + contacts.format(first.number)) { size(13.px); color(palette.textMuted); ellipsis() }
            }
        }
        if (contact.starred) icon(AppIcons.Star) { size(18.px); color(palette.accent) }
    }
}
