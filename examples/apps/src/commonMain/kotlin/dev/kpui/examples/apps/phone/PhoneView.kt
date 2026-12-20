package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.withAppNavigation
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactsModel
import dev.kpui.examples.apps.contacts.PhoneNumber

/** The accent of the phone app: the calm green people know from calling. */
private val phoneAccent = rgb(0x2E8B57)

/** Near black, the text of the light theme. */
private val ink = rgb(0x111111)

/** The call button's green, the same in light and dark. */
private val callGreen = phoneAccent

/**
 * kpui's "Tropfen" (drop): every corner rounded by [radius] except the top-right one, which
 * stays nearly square. Round enough to sit beside the launcher, odd enough to be recognised.
 */
internal fun Div.drop(fill: Color, radius: Float = 14f) {
    val r = radius.px
    rounded(r, 4.px, r, r); bg(fill)
}

/** The starred contacts, one row of the contact list. */
private class Favourites(val contacts: List<Contact>)

/** The height of each letter on the contact list's letter bar. */
private const val LETTER_SLOT = 17f

/** The dial pad's keys, row by row. */
private val padRows = listOf("123", "456", "789", "*0#")

/** The phone app's light and dark theme, starting in [mode]. */
fun phoneThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(phoneAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0xF4F4F2), surface = Color.White, text = ink))
    }.withAppNavigation(),
    dark = Theme.dark().withAccent(phoneAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0x111111), surface = rgb(0x1F1F1F)))
    }.withAppNavigation(),
    mode = mode,
)

/**
 * The phone app's screen: the dial pad, which works from the start, the recent calls and the
 * contacts, which explain why the app needs them until it may read them. A bar at the bottom
 * switches.
 */
class PhoneView(val model: PhoneModel, val themes: Themes = phoneThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Phone")

    // The contact list, moved by the letter bar beside it.
    private val contactScroll = ListHandle()

    /** The letter under the finger on the letter bar while it is held, shown large beside it. */
    private var heldLetter: Char? by state(null)

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        val person = if (model.tab == PhoneTab.Contacts && model.access.allowed) model.openContact else null
        // The keypad has no title, as on the phone's own dialer: the room goes to suggestions.
        // A contact's page has its own top bar.
        val title = when {
            person != null -> null
            model.tab == PhoneTab.Keypad -> null
            model.tab == PhoneTab.Recents -> "Recents"
            else -> "Contacts"
        }
        if (title != null) {
            div {
                row(); itemsCenter(); h(60.px); pl(20.px); pr(12.px); flexNone()
                text(title) { flex1(); size(24.px); weight(FontWeight.Medium) }
                child(feedback)
                if (model.tab == PhoneTab.Contacts && model.access.allowed) {
                    roundIcon("contact-new", AppIcons.Plus) { model.edit(null) }
                }
            }
        }
        div {
            col(); flex1(); minH(0.px)
            when (model.tab) {
                PhoneTab.Keypad -> keypad(model.dial)
                PhoneTab.Recents -> gate { recents(model.calls) }
                PhoneTab.Contacts -> gate { if (person != null) contactPage(person) else contactList(model.contacts) }
            }
        }
        tabBar()
    }

    private fun ParentElement.gate(content: Div.() -> Unit) = accessGate(
        model.access,
        title = "Your contacts and calls",
        why = "The phone app shows who called and suggests contacts while you dial. " +
            "Nothing leaves the phone.",
        icon = AppIcons.Contacts,
        content = content,
    )

    private fun ParentElement.tabBar() = navigationBar(style = { h(56.px) }) {
        tab("tab-keypad", AppIcons.Keypad, "Keypad", PhoneTab.Keypad)
        tab("tab-recents", AppIcons.Clock, "Recents", PhoneTab.Recents)
        tab("tab-contacts", AppIcons.Contacts, "Contacts", PhoneTab.Contacts)
    }

    // The chosen tab is a block of the surface colour with the cut corner, not a tinted icon
    // (withAppNavigation).
    private fun ParentElement.tab(key: String, path: String, label: String, page: PhoneTab) =
        navigationItem(label, path, selected = model.tab == page, filled = path == AppIcons.Keypad, style = { id(key) }) {
            // The chosen tab tapped again goes back to its start, as on the phone's own app.
            if (model.tab == page) model.closeContact()
            model.tab = page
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
        text(dial.shown) { h(64.px); px(20.px); flexNone(); size(30.px); textCenter(); ellipsis() }
        div {
            id("pad"); col(); gap(10.px); px(48.px); flexNone()
            // Wherever the finger is lifted on the pad, a hold ends.
            onMouseUp { dial.lift() }
            for (keys in padRows) {
                div {
                    row(); gap(14.px)
                    for (key in keys) padKey(key, dial)
                }
            }
        }
        // The call button in the middle, the backspace beside it once there is something to take
        // back: where the thumb is.
        div {
            row(); itemsCenter(); px(20.px); pt(12.px); pb(16.px); flexNone()
            div { flex1() }
            div {
                id("dial-call"); w(128.px); h(56.px); row(); center(); gap(8.px); cursorPointer()
                drop(palette.accent, 20f); active { opacity(0.8f) }
                onClick { dial.call() }
                icon(AppIcons.Call) { size(20.px); color(palette.onAccent) }
                text("Call") { size(14.px); weight(FontWeight.Medium); color(palette.onAccent) }
            }
            div {
                flex1(); row(); center()
                if (dial.typed.isNotEmpty()) {
                    div {
                        id("dial-backspace"); w(56.px); h(56.px); row(); center(); cursorPointer()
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
        id("key-$key"); flex1(); h(56.px); col(); center(); cursorPointer()
        drop(palette.surface, 16f); active { opacity(0.6f) }
        onMouseDown { dial.press(key) }
        val digitSize = if (key == '*' || key == '#') 22.px else 24.px
        text(key.toString()) { size(digitSize) }
        val letters = T9.letters(key)
        // Every key keeps the line of letters, so the digits sit at the same height.
        text(letters.ifEmpty { " " }) { size(10.px); weight(FontWeight.Medium); color(palette.textMuted) }
    }

    private fun Div.suggestionRow(suggestion: DialSuggestion, dial: DialModel) {
        val palette = theme.palette
        val contact = suggestion.contact
        row(); itemsCenter(); gap(12.px); h(56.px); px(20.px); cursorPointer()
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
                includeComposition(); id("contact-search"); flex1(); h(40.px); rounded(14.px, 4.px, 14.px, 14.px); px(14.px)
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
        val rows = ArrayList<Any>(shown.size + 27)
        val favourites = if (contacts.query.isBlank()) shown.filter { it.starred && it.numbers.isNotEmpty() } else emptyList()
        if (favourites.isNotEmpty()) rows += Favourites(favourites)
        var letter: Char? = null
        for (contact in shown) {
            val initial = contact.name.firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() } ?: '#'
            if (initial != letter && contacts.query.isBlank()) {
                rows += initial
                letter = initial
            }
            rows += contact
        }
        val letters = ArrayList<Char>()
        val letterRows = ArrayList<Int>()
        for (i in rows.indices) {
            val row = rows[i]
            if (row is Char) { letters += row; letterRows += i }
        }
        div {
            row(); flex1(); minH(0.px)
            list(count = rows.size, key = { rows[it].let { row -> if (row is Contact) row.id else if (row is Favourites) "favourites" else "letter-$row" } },
                estimatedHeight = 64.px, handle = contactScroll, block = { id("contacts"); flex1() }) { index ->
                when (val row = rows[index]) {
                    is Contact -> contactRow(row, contacts)
                    is Favourites -> favouriteTiles(row.contacts)
                    else -> div {
                        px(20.px); pt(14.px); pb(4.px)
                        text(row.toString()) { size(15.px); weight(FontWeight.Medium); color(palette.accent) }
                    }
                }
            }
            // A search narrows the list to a few rows: then there is nothing to jump between.
            if (letters.size > 1) letterBar(letters, letterRows)
        }
    }

    /**
     * The letters down the right edge, as the phone's own contacts have them: a tap or a drag
     * along them scrolls the list to that letter, and the letter under the finger shows large.
     */
    private fun ParentElement.letterBar(letters: List<Char>, rows: List<Int>) = div {
        val palette = theme.palette
        w(28.px); flexNone(); col(); justifyCenter(); itemsCenter()
        val held = heldLetter
        if (held != null) {
            div {
                id("held-letter"); absolute(); right(44.px); top(45.percent); w(64.px); h(64.px); row(); center()
                drop(palette.accent, 22f)
                text(held.toString()) { size(30.px); weight(FontWeight.Medium); color(palette.onAccent) }
            }
        }
        div {
            id("letter-bar"); col(); itemsCenter(); py(6.px); w(28.px); cursorPointer()
            if (held != null) drop(palette.surface, 14f)
            // The letter under the finger, from its height on the bar: the bar has one slot each.
            fun pick(event: MouseEvent) {
                val b = event.bounds
                val slot = ((event.position.y - b.y - 6f) / (b.height - 12f) * letters.size).toInt()
                    .coerceIn(0, letters.size - 1)
                if (heldLetter != letters[slot]) {
                    heldLetter = letters[slot]
                    contactScroll.scrollToItem(rows[slot])
                }
            }
            onMouseDown { pick(it) }
            onMouseMove { if (it.isDragging) pick(it) else it.propagate() }
            onMouseUp { heldLetter = null }
            for (letter in letters) {
                text(letter.toString()) {
                    h(LETTER_SLOT.px); size(11.px); weight(FontWeight.Medium)
                    color(if (letter == held) palette.accent else palette.textMuted)
                }
            }
        }
    }

    private fun Div.contactRow(contact: Contact, contacts: ContactsModel) {
        val palette = theme.palette
        id("contact-${contact.id}"); row(); itemsCenter(); gap(12.px); h(56.px); px(20.px); cursorPointer()
        active { bg(palette.surfacePressed) }
        onClick { model.open(contact) }
        portrait(contact, 44.px)
        val first = contact.numbers.firstOrNull()
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            div {
                row(); itemsCenter(); gap(6.px)
                text(contact.name) { size(15.px); ellipsis() }
                if (contact.starred) icon(AppIcons.Star) { size(14.px); flexNone(); color(palette.accent) }
            }
            if (first != null) text(numberLine(first, contacts)) { size(13.px); color(palette.textMuted); ellipsis() }
        }
        if (first != null) {
            // Only the button calls: a tap on the row opens the contact (T7).
            div {
                id("call-${contact.id}"); w(44.px); h(44.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
                active { bg(palette.surfacePressed) }
                onClick { model.dial.call(first.number) }
                icon(AppIcons.Call) { size(22.px); color(callGreen) }
            }
        }
    }

    /** The starred contacts as tiles above the list, as the phone's own app shows them: a tap calls. */
    private fun Div.favouriteTiles(favourites: List<Contact>) {
        val palette = theme.palette
        col(); gap(8.px); px(16.px); pt(4.px); pb(8.px)
        div {
            row(); itemsCenter(); gap(6.px); px(4.px)
            icon(AppIcons.Star) { size(14.px); color(palette.textMuted) }
            text("Favourites") { size(13.px); weight(FontWeight.SemiBold); color(palette.textMuted) }
        }
        div {
            row(); wrap(); gap(10.px)
            for (contact in favourites) {
                div {
                    id("favourite-${contact.id}"); w(104.px); h(124.px); col(); itemsCenter(); justifyCenter(); gap(6.px)
                    px(8.px); drop(palette.surface); cursorPointer()
                    active { opacity(0.6f) }
                    onClick { model.dial.call(contact.numbers.first().number) }
                    portrait(contact, 52.px)
                    // A first name and a family name seldom fit one line of a tile; two lines
                    // show both, and their room is kept so that every tile's picture stands alike.
                    div {
                        h(34.px); wFull(); col(); justifyCenter()
                        // ellipsis() means one line, so the two lines are asked for after it.
                        text(contact.name) { size(13.px); lineHeight(1.3f); textCenter(); ellipsis(); maxLines(2) }
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // A contact's page (T7)
    // -----------------------------------------------------------------------------------------

    /**
     * One contact: the photo and name, buttons to call, write and edit, each number with its
     * own call and message buttons, and the calls with them, as the phone's own contacts show.
     */
    private fun ParentElement.contactPage(contact: Contact) {
        val palette = theme.palette
        val first = contact.numbers.firstOrNull()
        div {
            col(); flex1(); minH(0.px)
            onBack { model.closeContact() }
            div {
                row(); itemsCenter(); h(60.px); px(8.px); flexNone()
                roundIcon("contact-back", AppIcons.Back) { model.closeContact() }
                div { flex1() }
                roundIcon("contact-edit", AppIcons.Edit) { model.edit(contact) }
            }
            val calls = model.callsWith(contact)
            // Rows of one list: the head, each number, a header and the calls.
            val rows = ArrayList<Any>(3 + contact.numbers.size + calls.size)
            rows += contact
            rows.addAll(contact.numbers)
            if (calls.isNotEmpty()) rows += "calls"
            rows.addAll(calls)
            list(count = rows.size, key = { i -> rows[i].let { r -> if (r is CallEntry) "call-${r.id}" else if (r is PhoneNumber) "number-${r.number}" else r.toString() } },
                estimatedHeight = 64.px, block = { id("contact-page"); flex1() }) { index ->
                when (val row = rows[index]) {
                    is Contact -> div {
                        col(); itemsCenter(); gap(10.px); pt(8.px); pb(20.px)
                        portrait(row, 112.px)
                        div {
                            row(); itemsCenter(); gap(6.px); px(20.px)
                            text(row.name) { size(26.px); textCenter() }
                            if (row.starred) icon(AppIcons.Star) { size(18.px); flexNone(); color(palette.accent) }
                        }
                        if (first != null) {
                            div {
                                row(); gap(12.px); pt(10.px)
                                pageAction("contact-call", AppIcons.Call, "Call", accent = true) { model.dial.call(first.number) }
                                pageAction("contact-message", AppIcons.Chat, "Message") { model.message(first.number) }
                            }
                        }
                    }
                    is PhoneNumber -> numberRow(row)
                    is CallEntry -> pageCallRow(row)
                    else -> div {
                        px(24.px); pt(20.px); pb(6.px)
                        text("Calls") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
                    }
                }
            }
        }
    }

    /** One of the contact's numbers: a tap calls it, the bubble beside it writes to it. */
    private fun Div.numberRow(number: PhoneNumber) {
        val palette = theme.palette
        px(12.px); py(3.px)
        div {
            id("number-${number.number}"); row(); itemsCenter(); gap(12.px); h(64.px); pl(16.px); pr(8.px); cursorPointer()
            drop(palette.surface); active { opacity(0.6f) }
            onClick { model.dial.call(number.number) }
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(model.contacts.format(number.number)) { size(16.px); ellipsis() }
                if (number.label.isNotEmpty()) text(number.label) { size(13.px); color(palette.textMuted) }
            }
            roundIcon("message-${number.number}", AppIcons.Chat) { model.message(number.number) }
            div {
                w(44.px); h(44.px); flexNone(); row(); center()
                icon(AppIcons.Call) { size(22.px); color(callGreen) }
            }
        }
    }

    /** A call with the contact, on the contact's page: kind, length, day and time. */
    private fun Div.pageCallRow(call: CallEntry) {
        val palette = theme.palette
        val calls = model.calls
        row(); itemsCenter(); gap(14.px); h(48.px); px(28.px)
        icon(directionIcon(call.type)) {
            size(18.px); stroke(2f); flexNone()
            color(if (call.type.missed) palette.danger else if (call.type == CallType.Outgoing) callGreen else palette.textMuted)
        }
        div {
            col(); flex1(); minW(0.px)
            val what = describe(call.type) + if (call.seconds > 0) " · " + callDuration(call.seconds) else ""
            text(what) { size(14.px); ellipsis(); if (call.type.missed) color(palette.danger) }
            text(model.contacts.format(call.number)) { size(12.px); color(palette.textMuted); ellipsis() }
        }
        text(calls.dayLabel(calls.dates.day(call.at)) + ", " + calls.dates.time(call.at)) { size(12.px); color(palette.textMuted) }
    }

    /** A large button under the contact's name. */
    private fun ParentElement.pageAction(key: String, path: String, label: String, accent: Boolean = false, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(8.px); h(48.px); px(20.px); cursorPointer()
        drop(if (accent) palette.accent else palette.surface, 16f); active { opacity(0.8f) }
        onClick { onTap() }
        val color = if (accent) palette.onAccent else palette.text
        icon(path) { size(20.px); color(color); if (path != AppIcons.Call) stroke(2f) }
        text(label) { size(14.px); weight(FontWeight.Medium); color(color) }
    }

    /** A round icon button of a top bar. */
    private fun ParentElement.roundIcon(key: String, path: String, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); w(44.px); h(44.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        icon(path) { size(22.px); stroke(2f); color(palette.text) }
    }

    // -----------------------------------------------------------------------------------------
    // Recent calls (T2)
    // -----------------------------------------------------------------------------------------

    /** The log under a header for each day, newest first; a tap opens a row. */
    private fun ParentElement.recents(calls: CallsModel) {
        val palette = theme.palette
        // The search and the filter stay while nothing matches: they are the way back.
        if (calls.calls.isNotEmpty()) {
            div {
                row(); itemsCenter(); gap(8.px); px(16.px); pb(8.px); flexNone()
                textField(calls.query, placeholder = "Search calls", style = {
                    includeComposition(); id("call-search"); flex1(); minW(0.px); h(40.px); rounded(14.px, 4.px, 14.px, 14.px); px(14.px)
                }) { calls.query = it }
                div {
                    id("calls-missed"); row(); itemsCenter(); gap(6.px); h(40.px); px(14.px); flexNone(); cursorPointer()
                    role(Role.Button); label(if (calls.missedOnly) "Show all calls" else "Show missed calls only")
                    drop(if (calls.missedOnly) palette.danger else palette.surface, 14f)
                    active { opacity(0.8f) }
                    onClick { calls.missedOnly = !calls.missedOnly }
                    icon(directionIcon(CallType.Missed)) { size(16.px); stroke(2f); color(if (calls.missedOnly) palette.onDanger else palette.danger) }
                    text("Missed") { size(14.px); weight(FontWeight.Medium); color(if (calls.missedOnly) palette.onDanger else palette.text) }
                }
            }
        }
        val groups = calls.groups
        if (calls.loaded && groups.isEmpty()) {
            div {
                col(); flex1(); center()
                text(when {
                    calls.calls.isEmpty() -> "No calls yet."
                    calls.query.isNotBlank() -> "No call matches."
                    else -> "No missed calls."
                }) { color(palette.textMuted) }
            }
            return
        }
        val rows = ArrayList<Any>(groups.size + 8)
        var day: Long? = null
        for (group in groups) {
            val d = calls.dates.day(group.latest.at)
            if (d != day) {
                rows += d
                day = d
            }
            rows += group
        }
        list(count = rows.size, key = { rows[it].let { row -> if (row is CallGroup) row.key else "day-$row" } },
            estimatedHeight = 64.px, block = { id("recents"); flex1() }) { index ->
            when (val row = rows[index]) {
                is CallGroup -> callRow(row, calls)
                else -> div {
                    px(24.px); pt(16.px); pb(6.px)
                    text(calls.dayLabel(row as Long)) { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
                }
            }
        }
    }

    private fun Div.callRow(group: CallGroup, calls: CallsModel) {
        val palette = theme.palette
        val call = group.latest
        val open = calls.open == group.key
        val missedColor = palette.danger
        px(12.px); py(3.px)
        div {
            id(group.key); col(); drop(palette.surface)
            div {
                row(); itemsCenter(); gap(12.px); h(56.px); px(14.px); cursorPointer()
                active { opacity(0.6f) }
                onClick { calls.toggle(group.key) }
                icon(directionIcon(call.type)) {
                    size(18.px); stroke(2f); flexNone()
                    color(if (call.type.missed) missedColor else if (call.type == CallType.Outgoing) callGreen else palette.textMuted)
                }
                val who = call.name ?: if (call.number.isEmpty()) "Unknown number" else model.contacts.format(call.number)
                val count = if (group.calls.size > 1) " (${group.calls.size})" else ""
                text(who + count) {
                    flex1(); size(15.px); ellipsis()
                    if (call.type.missed) color(missedColor)
                }
                text(calls.dates.time(call.at)) { size(13.px); color(palette.textMuted) }
            }
            if (open) {
                div {
                    col(); gap(6.px); px(16.px); pb(14.px)
                    if (call.name != null && call.number.isNotEmpty()) {
                        text(model.contacts.format(call.number)) { size(14.px); color(palette.textMuted); pl(32.px) }
                    }
                    for (each in group.calls) {
                        div {
                            row(); itemsCenter(); gap(14.px); pl(32.px)
                            val what = describe(each.type) + if (each.seconds > 0) " · " + callDuration(each.seconds) else ""
                            text(what) { flex1(); size(13.px); color(if (each.type.missed) missedColor else palette.textMuted) }
                            text(calls.dates.time(each.at)) { size(13.px); color(palette.textMuted) }
                        }
                    }
                    if (call.number.isNotEmpty()) {
                        val person = model.contactFor(call)
                        div {
                            // Three buttons do not fit beside each other on every phone.
                            row(); wrap(); gap(8.px); pl(32.px); pt(6.px)
                            div {
                                id("call-back"); row(); itemsCenter(); gap(6.px); h(40.px); px(14.px); cursorPointer()
                                drop(palette.accent, 14f); active { opacity(0.8f) }
                                onClick { model.dial.call(call.number) }
                                icon(AppIcons.Call) { size(18.px); color(palette.onAccent) }
                                text("Call") { size(14.px); weight(FontWeight.Medium); color(palette.onAccent) }
                            }
                            div {
                                id("call-message"); row(); itemsCenter(); gap(6.px); h(40.px); px(14.px); cursorPointer()
                                drop(palette.window, 14f); active { opacity(0.8f) }
                                onClick { model.message(call.number) }
                                icon(AppIcons.Chat) { size(18.px); stroke(2f); color(palette.text) }
                                text("Message") { size(14.px); weight(FontWeight.Medium) }
                            }
                            // The caller's page when they are a contact, else saving them as one.
                            div {
                                id("call-contact"); row(); itemsCenter(); gap(6.px); h(40.px); px(14.px); cursorPointer()
                                drop(palette.window, 14f); active { opacity(0.8f) }
                                onClick { if (person != null) model.open(person) else model.edit(null, call.number) }
                                icon(if (person != null) AppIcons.Contacts else AppIcons.Plus) { size(18.px); stroke(2f); color(palette.text) }
                                text(if (person != null) "Contact" else "Save") { size(14.px); weight(FontWeight.Medium) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun describe(type: CallType): String = when (type) {
        CallType.Incoming -> "Incoming"
        CallType.Outgoing -> "Outgoing"
        CallType.Missed -> "Missed"
        CallType.Rejected -> "Declined"
        CallType.Blocked -> "Blocked"
        CallType.Voicemail -> "Voicemail"
    }

    private fun directionIcon(type: CallType): String = when (type) {
        CallType.Outgoing -> AppIcons.Outgoing
        CallType.Rejected, CallType.Blocked -> AppIcons.Declined
        else -> AppIcons.Incoming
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
