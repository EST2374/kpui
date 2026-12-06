package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactsModel
import dev.kpui.examples.apps.contacts.PhoneNumber

/** The accent of the phone app: a clear blue. */
private val phoneAccent = rgb(0x2F6FEB)

/** The call button's green, the same in light and dark. */
private val callGreen = rgb(0x1E9E50)

/** The dial pad's keys, row by row. */
private val padRows = listOf("123", "456", "789", "*0#")

/** The phone app's light and dark theme, starting in [mode]. */
fun phoneThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(phoneAccent),
    dark = Theme.dark().withAccent(phoneAccent, onAccent = Color.White),
    mode = mode,
)

/**
 * The phone app's screen: the dial pad, which works from the start, and the contacts, which
 * explain why the app needs them until it may read them. A bar at the bottom switches.
 */
class PhoneView(val model: PhoneModel, val themes: Themes = phoneThemes()) : View() {
    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        // The keypad has no title, as on the phone's own dialer: the room goes to suggestions.
        if (model.tab == PhoneTab.Contacts) {
            div {
                row(); itemsCenter(); h(56.px); px(20.px); flexNone()
                text("Contacts") { size(22.px); weight(FontWeight.SemiBold) }
            }
        }
        div {
            col(); flex1(); minH(0.px)
            when (model.tab) {
                PhoneTab.Keypad -> keypad(model.dial)
                PhoneTab.Contacts -> accessGate(
                    model.access,
                    title = "Your contacts and calls",
                    why = "The phone app shows who called and suggests contacts while you dial. " +
                        "Nothing leaves the phone.",
                    icon = AppIcons.Contacts,
                ) {
                    contactList(model.contacts)
                }
            }
        }
        tabBar()
    }

    private fun ParentElement.tabBar() = div {
        row(); h(60.px); flexNone(); borderT(1.px); borderColor(theme.palette.border)
        tab("tab-keypad", AppIcons.Keypad, "Keypad", PhoneTab.Keypad)
        tab("tab-contacts", AppIcons.Contacts, "Contacts", PhoneTab.Contacts)
    }

    private fun ParentElement.tab(key: String, path: String, label: String, page: PhoneTab) = div {
        id(key); flex1(); col(); center(); gap(4.px); cursorPointer()
        onClick { model.tab = page }
        val color = if (model.tab == page) theme.palette.accent else theme.palette.textMuted
        icon(path) {
            size(22.px); color(color)
            if (path == AppIcons.Contacts) stroke(2f)
        }
        text(label) { size(11.px); color(color) }
    }

    // -----------------------------------------------------------------------------------------
    // The dial pad (T1)
    // -----------------------------------------------------------------------------------------

    /** Suggestions, the number, the keys and the call button, from the top. */
    private fun ParentElement.keypad(dial: DialModel) {
        val palette = theme.palette
        val suggestions = dial.suggestions
        div {
            col(); flex1(); minH(0.px)
            if (suggestions.isNotEmpty()) {
                list(count = suggestions.size, key = { suggestions[it].let { s -> "${s.contact.id}-${s.number.number}" } },
                    estimatedHeight = 60.px, block = { id("suggestions"); flex1() }) { index ->
                    suggestionRow(suggestions[index], dial)
                }
            }
        }
        text(dial.shown) { h(72.px); px(20.px); flexNone(); size(32.px); textCenter(); ellipsis() }
        div {
            id("pad"); col(); gap(6.px); px(32.px); flexNone()
            // Wherever the finger is lifted on the pad, a hold ends.
            onMouseUp { dial.lift() }
            for (keys in padRows) {
                div {
                    row(); gap(10.px)
                    for (key in keys) padKey(key, dial)
                }
            }
        }
        // The call button in the middle, the backspace beside it once there is something to take
        // back: where the thumb is.
        div {
            row(); itemsCenter(); px(32.px); pt(14.px); pb(18.px); flexNone()
            div { flex1() }
            div {
                id("dial-call"); w(64.px); h(64.px); roundedFull(); row(); center(); cursorPointer()
                bg(callGreen); active { opacity(0.8f) }
                onClick { dial.call() }
                icon(AppIcons.Call) { size(28.px); color(Color.White) }
            }
            div {
                flex1(); row(); center()
                if (dial.typed.isNotEmpty()) {
                    div {
                        id("dial-backspace"); w(56.px); h(56.px); row(); center(); roundedFull(); cursorPointer()
                        active { bg(palette.surfacePressed) }
                        onMouseDown { dial.backspace() }
                        onMouseUp { dial.lift() }
                        icon(AppIcons.Backspace) { size(26.px); stroke(1.8f); color(palette.textMuted) }
                    }
                }
            }
        }
    }

    private fun ParentElement.padKey(key: Char, dial: DialModel) = div {
        val palette = theme.palette
        id("key-$key"); flex1(); h(62.px); col(); center(); roundedFull(); cursorPointer()
        active { bg(palette.surfacePressed) }
        onMouseDown { dial.press(key) }
        val digitSize = if (key == '*' || key == '#') 26.px else 28.px
        text(key.toString()) { size(digitSize) }
        val letters = T9.letters(key)
        // Every key keeps the line of letters, so the digits sit at the same height.
        text(letters.ifEmpty { " " }) { size(10.px); weight(FontWeight.SemiBold); color(palette.textMuted) }
    }

    private fun Div.suggestionRow(suggestion: DialSuggestion, dial: DialModel) {
        val palette = theme.palette
        val contact = suggestion.contact
        row(); itemsCenter(); gap(14.px); h(60.px); px(20.px); cursorPointer()
        active { bg(palette.surfacePressed) }
        onClick { dial.pick(suggestion) }
        portrait(contact, 40.px)
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(contact.name) { size(15.px); ellipsis() }
            text(numberLine(suggestion.number, model.contacts)) { size(13.px); color(palette.textMuted); ellipsis() }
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
        portrait(contact, 44.px)
        val first = contact.numbers.firstOrNull()
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            div {
                row(); itemsCenter(); gap(6.px)
                text(contact.name) { size(16.px); ellipsis() }
                if (contact.starred) icon(AppIcons.Star) { size(14.px); flexNone(); color(palette.accent) }
            }
            if (first != null) text(numberLine(first, contacts)) { size(13.px); color(palette.textMuted); ellipsis() }
        }
        if (first != null) {
            // Only the button calls: a tap on the row will open the contact (T7).
            div {
                id("call-${contact.id}"); w(44.px); h(44.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
                active { bg(palette.surfacePressed) }
                onClick { model.dial.call(first.number) }
                icon(AppIcons.Call) { size(22.px); color(callGreen) }
            }
        }
    }

    private fun ParentElement.portrait(contact: Contact, diameter: Px) {
        val photo = contact.photo
        if (photo != null) {
            img(photo) { size(diameter); roundedFull(); flexNone() }
        } else {
            avatar(contact.name, contact.hue, diameter)
        }
    }

    private fun numberLine(number: PhoneNumber, contacts: ContactsModel): String {
        val label = if (number.label.isEmpty()) "" else "${number.label} · "
        return label + contacts.format(number.number)
    }
}
