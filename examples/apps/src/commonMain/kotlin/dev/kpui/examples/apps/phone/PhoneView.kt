package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.titleHeight
import dev.kpui.examples.apps.accessRoom
import dev.kpui.examples.apps.topNotices
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.searchPill
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.discardChanges
import dev.kpui.examples.apps.besideWidth
import dev.kpui.examples.apps.listHalf
import dev.kpui.examples.apps.nothingOpen
import dev.kpui.examples.apps.openRow
import dev.kpui.examples.apps.pageColumn
import dev.kpui.examples.apps.sideBySide
import dev.kpui.examples.apps.withAppNavigation
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.KpuiGreen
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.awayWhileTyping
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.emptyPage
import dev.kpui.examples.apps.headColor
import dev.kpui.examples.apps.headGlow
import dev.kpui.examples.apps.shadeOnceScrolled
import dev.kpui.examples.apps.heldSideways
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.navigationBeside
import dev.kpui.examples.apps.navigationFrame
import dev.kpui.examples.apps.navigationRoom
import dev.kpui.examples.apps.pageHeight
import dev.kpui.examples.apps.pageWidth
import dev.kpui.examples.apps.contacts.Birthdays
import dev.kpui.examples.apps.contacts.ContactsAccount
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactEditorModel
import dev.kpui.examples.apps.contacts.EditedEmail
import dev.kpui.examples.apps.contacts.EditedNumber
import dev.kpui.examples.apps.contacts.EditorProblem
import dev.kpui.examples.apps.contacts.ContactsModel
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.PhoneNumbers

/**
 * The call button's green, the same in light and dark: the light theme's kpui green, dark
 * enough for its white handset (6.1:1).
 */
private val callGreen = KpuiGreen.Light

// Buttons that call are green whatever colour the user gave the apps: a red one hangs up.
private val callFill: Color get() = if (theme.isDark) KpuiGreen.Dark else KpuiGreen.Light
private val onCallFill: Color get() = if (theme.isDark) KpuiGreen.OnDark else Color.White

/** An e-mail address, one row of a contact's page. */
private class Email(val address: PhoneNumber)

/** The birthday in words, a row of a contact's page. */
private class Birthday(val words: String)

/** The starred contacts, one row of the contact list. */
private class Favourites(val contacts: List<Contact>)

/** The height of each letter on the contact list's letter bar. */
private const val LETTER_SLOT = 17f

// Closer together the letters run into each other, and a finger finds none of them.
private const val LEAST_LETTER_SLOT = 13f
private const val LETTER_PAD = 6f

/** The tabs at the foot, and the title and the search field above the list of contacts. */
private const val TABS = 56f

// The search field's row under a list's title: the 44 px field and 8 px under it.
private const val SEARCH_ROW = 52f
private const val ABOVE_CONTACTS = 108f

/** The dial pad's keys, row by row. */
private val padRows = listOf("123", "456", "789", "*0#")

/** The phone app's light and dark theme, starting in [mode]: the default apps' look and green. */
fun phoneThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode, style = { it.withAppNavigation() })

/**
 * The phone app's screen: the dial pad, which works from the start, the recent calls and the
 * contacts, which explain why the app needs them until it may read them. A bar at the bottom
 * switches.
 */
class PhoneView(
    val model: PhoneModel,
    val themes: Themes = phoneThemes(),
    /** The account the contacts are kept with, where the app keeps them itself; its screen opens from their page. */
    private val account: ContactsAccount? = null,
    /** The call that can go on while this app is in front, where the call screen is a screen of its own. */
    private val call: CallModel? = null,
    /** Brings that call's screen to the front. */
    private val onShowCall: () -> Unit = {},
) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Phone")

    // The contact list, moved by the letter bar beside it.
    private val contactScroll = ListHandle()
    private val contactPageScroll = ListHandle()

    /** The letter under the finger on the letter bar while it is held, shown large beside it. */
    private var heldLetter: Char? by state(null)

    // Whether the rail beside the pages shows its labels beside the icons.
    private var railExpanded by state(false)

    /** Whether the account screen lies over the pages. */
    private var syncing: Boolean by state(false)

    // Made when it is first looked at.
    private val accountPage by lazy { account?.view(onBack = { syncing = false }) }

    /** "Delete this contact?" or "Discard your changes?" while it is asked, over the contact editor. */
    private var confirming: Confirmation? by state(null)

    /**
     * While a call goes on behind this app (after "Add call", or when the app was opened
     * beside it), the way back to it, above every page: the call is never lost from sight.
     */
    private fun ParentElement.backToCall() {
        val call = call ?: return
        if (call.control == null || call.phase == CallPhase.Ended) return
        div {
            id("back-to-call"); row(); itemsCenter(); gap(10.px); h(44.px); mx(12.px); mt(8.px); px(16.px); flexNone()
            roundedFull(); bg(KpuiGreen.Light); cursorPointer()
            active { opacity(0.85f) }
            onClick { onShowCall() }
            icon(AppIcons.Call) { size(18.px); color(Color.White); flexNone() }
            text("Back to the call with ${call.who}") { flex1(); minW(0.px); size(15.px); weight(FontWeight.SemiBold); color(Color.White); ellipsis() }
        }
    }

    /** Opens the screen of the contacts' account. */
    fun showAccount() {
        syncing = account != null
        account?.refresh()
    }

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        // The tabs' pages keep to the middle of what their rail leaves; what lies over them all, to the window's.
        val over = model.editor != null || model.showsBlocked || syncing && account != null
        if (over) pageColumn()
        div { col(); flexNone(); if (!over && !listBeside()) pageColumn(); backToCall() }
        // kpui's own contact editor lies over every page, since a call's row opens it too.
        val editing = model.editor
        if (editing != null) {
            contactEditor(editing)
            return@surface
        }
        if (model.showsBlocked) {
            blockedPage()
            said()
            confirmDialog(confirming, onClose = { confirming = null })
            return@surface
        }
        val accountScreen = if (syncing) accountPage else null
        if (accountScreen != null) {
            div {
                id("account"); col(); flex1(); minH(0.px)
                onBack { syncing = false }
                child(accountScreen)
            }
            return@surface
        }
        div {
            col(); flex1(); minH(0.px)
            // A computer's contacts are one page, with nothing to switch to.
            if (model.contactsOnly) page(pageWidth())
            else navigationFrame(railExpanded, onWide = { railExpanded = it }, tabs = { tabs() }, bar = { h(TABS.px) }) { page(it) }
        }
        said()
        confirmDialog(confirming, onClose = { confirming = null })
    }

    /** The page of the chosen tab, [width] wide. */
    private fun Div.page(width: Float) {
        val person = if (model.tab == PhoneTab.Contacts && model.showsContacts) model.openContact else null
        // On a tablet the contacts stay beside the page of the one that is open.
        if (listBeside()) {
            div {
                row(); flex1(); minH(0.px)
                listHalf(width) {
                    val rowHeight = titleHeight()
                    underTop(height = (rowHeight + SEARCH_ROW).px, bar = {
                        titleRow("Contacts")
                        contactSearch(model.contacts)
                    }) { room ->
                        val top = topNotices(room) { account?.note(this) }
                        contactList(model.contacts, top)
                    }
                }
                div {
                    col(); flex1(); minW(0.px)
                    if (person != null) { pageColumn(within = besideWidth(width)); contactPage(person) } else nothingOpen(AppIcons.Contacts, "Choose a contact.")
                }
            }
            return
        }
        pageColumn(within = width)
        // The keypad has no title, as on the phone's own dialer: the room goes to suggestions.
        // A contact's page has its own top bar.
        val title = when {
            person != null -> null
            model.tab == PhoneTab.Keypad -> null
            model.tab == PhoneTab.Recents -> "Recents"
            else -> "Contacts"
        }
        if (title != null) {
            // The title and the search stay at the top, the list runs on under them and the
            // status bar (docs/LOOK.md, "The top is the page's").
            val open = model.contactsOnly || model.access.allowed
            val search = open && (model.tab == PhoneTab.Contacts || model.calls.calls.isNotEmpty())
            val rowHeight = titleHeight()
            underTop(height = (rowHeight + if (search) SEARCH_ROW else 0f).px, bar = {
                titleRow(title)
                if (search) if (model.tab == PhoneTab.Contacts) contactSearch(model.contacts) else callSearch(model.calls)
            }) { room ->
                val top = if (model.tab == PhoneTab.Contacts) topNotices(room) { account?.note(this) } else room
                gate(top) { inner ->
                    if (model.tab == PhoneTab.Recents) recents(model.calls, inner) else contactList(model.contacts, inner)
                }
            }
        } else {
            div {
                col(); flex1(); minH(0.px)
                when (model.tab) {
                    PhoneTab.Keypad -> keypad(model.dial)
                    else -> gate(0.px) { if (person != null) contactPage(person) }
                }
            }
        }
    }

    /** What did not work, over the tabs, for a few seconds. */
    private fun ParentElement.said() {
        val said = model.said ?: return
        snackbar(said, style = { id("phone-said"); bottom((SystemAppearance.safeArea.bottom + TABS + 16f).px) })
    }

    private fun listBeside(): Boolean = model.tab == PhoneTab.Contacts && model.showsContacts &&
        sideBySide(if (model.contactsOnly) pageWidth() else navigationRoom(railExpanded))

    private fun ParentElement.titleRow(title: String) = div {
        row(); itemsCenter(); h(HEADER.px); px(12.px); gap(6.px); flexNone(); awayWhileTyping()
        topTitle(title)
        topActions {
            child(feedback)
            if (model.tab == PhoneTab.Contacts && model.showsContacts) {
                if (account != null) roundIcon("contacts-sync", AppIcons.Repeat, "Sync contacts") { showAccount() }
                roundIcon("contact-new", AppIcons.Plus, "New contact") { model.edit(null) }
            }
            if (model.tab == PhoneTab.Recents && model.blocks) {
                roundIcon("blocked-numbers", AppIcons.Declined, "Blocked numbers") { model.showsBlocked = true }
            }
        }
    }

    // [room] is what the bar above takes at the top; [content] gets what of it it leaves.
    private fun ParentElement.gate(room: Px, content: Div.(room: Px) -> Unit) = if (model.contactsOnly) div { col(); flex1(); minH(0.px); content(room) } else accessGate(
        model.access,
        title = "Your contacts and calls",
        why = "The phone app shows who called and suggests contacts while you dial. " +
            "Nothing leaves the phone.",
        icon = AppIcons.Contacts,
        top = room,
        content = { content(accessRoom(model.access, room)) },
    )

    private fun ParentElement.tabs() {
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

    /**
     * Suggestions, the number, the keys and the call button, from the top. Held sideways the
     * phone has no height for all of them: the keys go beside the rest then.
     */
    private fun ParentElement.keypad(dial: DialModel) {
        if (!heldSideways()) {
            dialed(dial)
            pad(dial, sideways = false)
            callRow(dial)
            return
        }
        div {
            row(); flex1(); minH(0.px)
            div {
                col(); flex1(); minW(0.px)
                dialed(dial)
                callRow(dial)
            }
            pad(dial, sideways = true)
        }
    }

    /** The contacts that go with the number so far, and the number. */
    private fun ParentElement.dialed(dial: DialModel) {
        val suggestions = dial.suggestions
        div {
            col(); flex1(); minH(0.px)
            if (suggestions.isNotEmpty()) {
                list(count = suggestions.size, key = { suggestions[it].let { s -> "${s.contact.id}-${s.number.number}" } },
                    estimatedHeight = 60.px, block = { id("suggestions"); flex1(); fadeFoot() }) { index ->
                    suggestionRow(suggestions[index], dial)
                }
            }
        }
        text(dial.shown) { h(64.px); px(20.px); flexNone(); size(30.px); textCenter(); ellipsis() }
    }

    private fun ParentElement.pad(dial: DialModel, sideways: Boolean) {
        div {
            id("pad"); col()
            // Sideways the keys share the height there is.
            if (sideways) { flex1(); minW(0.px); justifyCenter(); gap(8.px); pl(8.px); pr(20.px); pb(8.px) } else { gap(10.px); px(48.px); flexNone() }
            // Wherever the finger is lifted on the pad, a hold ends.
            onMouseUp { dial.lift() }
            for (keys in padRows) {
                div {
                    row(); gap(14.px)
                    if (sideways) { flex1(); minH(0.px); maxH(56.px) }
                    for (key in keys) padKey(key, dial, sideways)
                }
            }
        }
    }

    private fun ParentElement.callRow(dial: DialModel) {
        val palette = theme.palette
        // The call button in the middle, the backspace beside it once there is something to take
        // back: where the thumb is.
        div {
            row(); itemsCenter(); px(20.px); pt(12.px); pb(16.px); flexNone()
            div {
                flex1(); minW(0.px); row(); center()
                // With two SIMs, the one this call goes with; a tap takes the other.
                val sim = dial.simFor()
                if (sim != null) {
                    div {
                        id("dial-sim"); col(); center(); h(56.px); px(12.px); minW(0.px); cursorPointer()
                        drop(palette.surface, 16f); active { opacity(0.7f) }
                        role(Role.Button); label("Calls with ${sim.label}, ${sim.name}. Tap for another SIM.")
                        onClick { dial.nextSim() }
                        text(sim.label) { size(14.px); weight(FontWeight.Medium) }
                        text(sim.name) { size(11.px); color(palette.textMuted); ellipsis(); maxW(84.px) }
                    }
                }
            }
            div {
                id("dial-call"); w(128.px); h(56.px); row(); center(); gap(8.px); cursorPointer()
                drop(callFill, 20f); active { opacity(0.8f) }
                onClick { dial.call() }
                icon(AppIcons.Call) { size(20.px); color(onCallFill) }
                text("Call") { size(14.px); weight(FontWeight.Medium); color(onCallFill) }
            }
            div {
                flex1(); row(); center()
                if (dial.typed.isNotEmpty()) {
                    div {
                        id("dial-backspace"); w(56.px); h(56.px); row(); center(); cursorPointer()
                        active { bg(palette.surfacePressed) }
                        role(Role.Button); label("Delete the last digit")
                        onAccessibilityAction(AccessibilityAction.Default) { dial.backspace(); dial.lift() }
                        onMouseDown { dial.backspace() }
                        onMouseUp { dial.lift() }
                        icon(AppIcons.Backspace) { size(26.px); stroke(1.8f); color(palette.textMuted) }
                    }
                }
            }
        }
    }

    private fun ParentElement.padKey(key: Char, dial: DialModel, sideways: Boolean) = div {
        val palette = theme.palette
        id("key-$key"); flex1(); if (!sideways) h(56.px); col(); center(); cursorPointer()
        drop(palette.surface, 16f); active { opacity(0.6f) }
        // The key acts when the finger goes down, so nothing says that it is a button: a screen
        // reader is told, and presses it by going down and up at once.
        role(Role.Button)
        label(when (key) { '*' -> "Star"; '#' -> "Hash"; '0' -> "0, hold for plus"; '1' -> "1, hold for your mailbox"; else -> key.toString() })
        onAccessibilityAction(AccessibilityAction.Default) { dial.press(key); dial.lift() }
        onMouseDown { event ->
            // The tick of the key, as the phone's own dial pad has it (K4); the line plays the tone.
            event.window.performHaptic(Haptic.KeyPress)
            dial.press(key)
        }
        val digitSize = if (key == '*' || key == '#') 22.px else 24.px
        text(key.toString()) { size(digitSize) }
        val letters = T9.letters(key)
        // Every key keeps the line of letters, so the digits sit at the same height. Under the
        // 1 the sign of the mailbox, which holding the key calls.
        if (key == '1') icon(AppIcons.Voicemail) { w(18.px); h(13.px); stroke(1.8f); color(palette.textMuted) }
        else text(letters.ifEmpty { " " }) { size(10.px); weight(FontWeight.Medium); color(palette.textMuted) }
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
    private fun ParentElement.contactSearch(contacts: ContactsModel) = div {
        px(12.px); pb(8.px); flexNone()
        searchPill(contacts.query, "Search contacts", "contact-search") { contacts.query = it }
    }

    // [top] is the room of the bar the list runs under.
    private fun ParentElement.contactList(contacts: ContactsModel, top: Px) {
        val palette = theme.palette
        val shown = contacts.shown
        if (contacts.loaded && shown.isEmpty()) {
            div {
                pt(top)
                if (contacts.query.isBlank()) emptyPage("No contacts yet.", "The + at the top adds one.")
                else emptyPage("No contact matches.")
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
                estimatedHeight = 64.px, handle = contactScroll, block = { id("contacts"); flex1(); fadeFoot(); pt(top); scrollPadding(top = top) }) { index ->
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
            // Nor where the page is too low for all letters, on a phone held sideways.
            val room = pageHeight() - (if (model.contactsOnly || navigationBeside()) 0f else TABS) - ABOVE_CONTACTS - 2 * LETTER_PAD
            val slot = minOf(LETTER_SLOT, room / letters.size)
            if (letters.size > 1 && slot >= LEAST_LETTER_SLOT) letterBar(letters, letterRows, slot).pt(top)
        }
    }

    /**
     * The letters down the right edge, as the phone's own contacts have them: a tap or a drag
     * along them scrolls the list to that letter, and the letter under the finger shows large.
     */
    private fun ParentElement.letterBar(letters: List<Char>, rows: List<Int>, slotHeight: Float) = div {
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
            id("letter-bar"); col(); itemsCenter(); py(LETTER_PAD.px); w(28.px); cursorPointer()
            if (held != null) drop(palette.surface, 14f)
            // The letter under the finger, from its height on the bar: the bar has one slot each.
            fun pick(event: MouseEvent) {
                val b = event.bounds
                val slot = ((event.position.y - b.y - LETTER_PAD) / (b.height - 2 * LETTER_PAD) * letters.size).toInt()
                    .coerceIn(0, letters.size - 1)
                if (heldLetter != letters[slot]) {
                    heldLetter = letters[slot]
                    contactScroll.scrollToItem(rows[slot])
                }
            }
            onMouseDown { pick(it) }
            onMouseMove { if (it.isDragging) pick(it) else it.propagate() }
            onMouseUp { heldLetter = null }
            onPressCancel { heldLetter = null }
            for (letter in letters) {
                text(letter.toString()) {
                    h(slotHeight.px); size(11.px); weight(FontWeight.Medium)
                    color(if (letter == held) palette.accent else palette.textMuted)
                }
            }
        }
    }

    private fun Div.contactRow(contact: Contact, contacts: ContactsModel) {
        val palette = theme.palette
        id("contact-${contact.id}"); row(); itemsCenter(); gap(12.px); h(56.px); px(20.px); cursorPointer()
        if (contact.id == model.contactId && listBeside()) bg(openRow())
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
            else contact.emails.firstOrNull()?.let { text(it.number) { size(13.px); color(palette.textMuted); ellipsis() } }
        }
        if (first != null && !model.contactsOnly) {
            // Only the button calls: a tap on the row opens the contact (T7).
            div {
                id("call-${contact.id}"); w(44.px); h(44.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
                active { bg(palette.surfacePressed) }
                label("Call ${contact.name}")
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
                    onClick { if (model.contactsOnly) model.open(contact) else model.dial.call(contact.numbers.first().number) }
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
            col(); flex1(); minH(0.px); relative()
            onBack { model.closeContact() }
            // The page runs on under its buttons and the status bar (docs/LOOK.md, "The top is the page's").
            underTop(height = HEADER.px, bar = {
                div {
                    row(); itemsCenter(); h(HEADER.px); px(12.px); flexNone()
                    if (!listBeside()) topActions { roundIcon("contact-back", AppIcons.Back, "Back") { model.closeContact() } }
                    div { flex1() }
                    topActions { roundIcon("contact-edit", AppIcons.Edit, "Edit") { model.edit(contact) } }
                }
            }, shade = Color.Transparent) { room ->
                contactRows(contact, room)
                shadeOnceScrolled {
                    if (contactPageScroll.firstVisibleIndex == 0) contactPageScroll.firstVisibleOffset else Float.POSITIVE_INFINITY
                }
            }
        }
    }

    private fun Div.contactRows(contact: Contact, room: Px) {
        val palette = theme.palette
        val first = contact.numbers.firstOrNull()
        run {
            headGlow(headColor(contact.photo, contact.hue), size = 112f, middle = room.value + 8f + 56f) {
                if (contactPageScroll.firstVisibleIndex == 0) contactPageScroll.firstVisibleOffset else Float.POSITIVE_INFINITY
            }
            val calls = model.callsWith(contact)
            // Rows of one list: the head, each number, a header and the calls.
            val rows = ArrayList<Any>(3 + contact.numbers.size + calls.size)
            rows += contact
            rows.addAll(contact.numbers)
            for (email in contact.emails) rows += Email(email)
            if (contact.birthday.isNotEmpty()) rows += Birthday(Birthdays.words(contact.birthday))
            if (calls.isNotEmpty()) rows += "calls"
            rows.addAll(calls)
            list(count = rows.size, key = { i -> rows[i].let { r -> if (r is CallEntry) "call-${r.id}" else if (r is PhoneNumber) "number-${r.number}" else if (r is Email) "email-${r.address.number}" else if (r is Birthday) "birthday" else r.toString() } },
                estimatedHeight = 64.px, handle = contactPageScroll, block = { id("contact-page"); flex1(); fadeFoot(); pt(room); scrollPadding(top = room) }) { index ->
                when (val row = rows[index]) {
                    is Contact -> div {
                        col(); itemsCenter(); gap(10.px); pt(8.px); pb(20.px)
                        portrait(row, 112.px)
                        div {
                            row(); itemsCenter(); gap(6.px); px(20.px)
                            text(row.name) { size(26.px); textCenter() }
                            if (row.starred) icon(AppIcons.Star) { size(18.px); flexNone(); color(palette.accent) }
                        }
                        if (first != null && !model.contactsOnly) {
                            div {
                                row(); gap(12.px); pt(10.px)
                                pageAction("contact-call", AppIcons.Call, "Call", accent = true) { model.dial.call(first.number) }
                                pageAction("contact-message", AppIcons.Chat, "Message") { model.message(first.number) }
                            }
                        }
                    }
                    is PhoneNumber -> if (model.contactsOnly) copyRow("number-${row.number}", row.number, row.label) else numberRow(row)
                    is Email -> copyRow("email-${row.address.number}", row.address.number, row.address.label)
                    is Birthday -> copyRow("birthday", row.words, "Birthday")
                    is CallEntry -> pageCallRow(row)
                    else -> div {
                        px(24.px); pt(20.px); pb(6.px)
                        text("Calls") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The contact editor (T7)
    // -----------------------------------------------------------------------------------------

    /**
     * kpui's own editor: the name, the favourite, a row for each number with its label, and a
     * way on to the platform's editor for what this one leaves alone. Leaving with something
     * changed asks first.
     */
    private fun ParentElement.contactEditor(editor: ContactEditorModel) {
        val palette = theme.palette
        fun leave() {
            if (!editor.changed) editor.close()
            else confirming = discardChanges(if (editor.id == null) "The new contact is not saved yet." else "What you changed is not saved yet.") { editor.close() }
        }
        div {
            col(); flex1(); minH(0.px)
            onBack { leave() }
            underTop(height = HEADER.px, bar = {
                div {
                    row(); itemsCenter(); gap(6.px); h(60.px); px(12.px); flexNone()
                    topHeading(back = { roundIcon("editor-close", AppIcons.Close, "Close") { leave() } }) { text(if (editor.id == null) "New contact" else "Edit contact") { size(20.px); weight(FontWeight.Medium); ellipsis() } }
                    // keepFocus: a tap on Save leaves the keyboard and the word being typed alone.
                    button(if (editor.saving) "Saving…" else "Save", ButtonVariant.Primary, enabled = editor.canSave) {
                        id("editor-save"); keepFocus(); px(18.px)
                        onClick { editor.save() }
                    }
                }
            }) { room ->
                if (editor.gone) {
                    div {
                        col(); flex1(); center(); px(32.px); pt(room)
                        text(if (model.contactsOnly) "This contact is no longer there." else "This contact is no longer on the phone.") { size(15.px); color(palette.textMuted); textCenter() }
                    }
                    return@underTop
                }
                div {
                    id("editor-page"); col(); flex1(); minH(0.px); overflowYScroll(); gap(10.px); px(16.px); pt((room.value + 4f).px); pb(32.px); scrollPadding(top = room)
                    textField(editor.name, placeholder = "Name", style = {
                        id("editor-name"); includeComposition(); h(56.px); px(16.px); textSize(18.px); drop(14f)
                        // A new contact starts at its name; one made from a call already has its number.
                        if (editor.id == null) autoFocus()
                    }) { editor.name = it }
                    div {
                        // The whole row takes the tap; the switch keeps its own for the keyboard.
                        id("editor-star-row"); row(); itemsCenter(); gap(12.px); h(56.px); pl(16.px); pr(14.px); flexNone(); cursorPointer()
                        drop(palette.surface)
                        onClick { editor.starred = !editor.starred }
                        icon(AppIcons.Star) { size(20.px); flexNone(); color(if (editor.starred) palette.accent else palette.textMuted) }
                        text("Favourite") { flex1(); size(16.px) }
                        switch(editor.starred, style = { id("editor-star"); label("Favourite") }) { editor.starred = it }
                    }
                    text("Numbers") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted); px(8.px); pt(10.px) }
                    for (number in editor.numbers) numberEditor(editor, number)
                    addRow("editor-add-number", "Add a number") { editor.addNumber() }
                    text("E-mail") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted); px(8.px); pt(10.px) }
                    for (email in editor.emails) emailEditor(editor, email)
                    addRow("editor-add-email", "Add an e-mail address") { editor.addEmail() }
                    text("Birthday") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted); px(8.px); pt(10.px) }
                    val birthday = editor.typedBirthday
                    if (birthday == null) addRow("editor-add-birthday", "Add a birthday") { editor.addBirthday() } else birthdayEditor(editor, birthday)
                    when (editor.problem) {
                        EditorProblem.NotAllowed -> editorNote("kpui Phone may not change your contacts. Save asks again.", danger = true)
                        EditorProblem.NotAllowedForGood -> {
                            editorNote("kpui Phone may not change your contacts. You can allow it in the settings.", danger = true)
                            button("Open the settings") { id("editor-settings"); selfStart(); onClick { editor.openSettings() } }
                        }
                        EditorProblem.Failed -> editorNote(
                            if (model.contactsOnly) "The contact could not be saved. Is there room left on the disk?" else "The contact could not be saved. The phone's own editor may be able to.",
                            danger = true,
                        )
                        EditorProblem.NotDeleted -> editorNote("The contact could not be deleted. It may belong to another app.", danger = true)
                        null -> {}
                    }
                    val home = editor.home
                    if (editor.id == null && home != null) editorNote("Saved to: $home")
                    if (!model.contactsOnly) div {
                        id("editor-elsewhere"); row(); itemsCenter(); h(44.px); px(8.px); flexNone(); cursorPointer()
                        role(Role.Button); active { opacity(0.6f) }
                        onClick {
                            // The number goes along; anything else that was typed does not.
                            val typed = editor.draft
                            if (!editor.changed || editor.id == null && typed.name.isEmpty() && typed.emails.isEmpty() && typed.birthday.isEmpty()) model.editElsewhere()
                            else confirming = discardChanges(
                                "The phone's editor opens without what you wrote here." + if (editor.id == null) " It takes the first number along." else "",
                            ) { model.editElsewhere() }
                        }
                        text("Photo, address and more in the phone's editor") { size(14.px); color(palette.accent) }
                    }
                    if (editor.id != null) {
                        // As in the clock's alarm editor: last on the page, and asked about first.
                        div {
                            id("editor-delete"); row(); itemsCenter(); justifyCenter(); h(48.px); mt(8.px); flexNone(); cursorPointer()
                            role(Role.Button); label("Delete contact"); active { opacity(0.6f) }
                            onClick {
                                if (editor.canDelete) {
                                    val who = editor.name.trim().ifEmpty { "This contact" }
                                    confirming = Confirmation("Delete this contact?", if (model.contactsOnly) "$who is removed" + (if (account?.signedIn == true) " on all your devices" else "") + ", with every number and address." else "$who is removed from the phone, with every number and address.", "Delete") { editor.delete() }
                                }
                            }
                            text("Delete contact") { size(15.px); weight(FontWeight.Medium); color(palette.danger) }
                        }
                    }
                }
            }
        }
        confirmDialog(confirming, onClose = { confirming = null })
    }

    /** A row that adds an empty number or address to the editor. */
    private fun ParentElement.addRow(key: String, words: String, onTap: () -> Unit) = div {
        id(key); row(); itemsCenter(); gap(10.px); h(48.px); px(16.px); flexNone(); cursorPointer()
        role(Role.Button); active { opacity(0.6f) }
        onClick { onTap() }
        icon(AppIcons.Plus) { size(18.px); stroke(2f); color(theme.palette.accent) }
        text(words) { size(15.px); weight(FontWeight.Medium); color(theme.palette.accent) }
    }

    /** One e-mail address of the editor, laid out as a number's row. */
    private fun ParentElement.emailEditor(editor: ContactEditorModel, email: EditedEmail) = div {
        val palette = theme.palette
        id("editor-email-row-${email.key}"); col(); gap(8.px); p(8.px); flexNone()
        drop(palette.surface)
        if (email.fixed) {
            div {
                col(); gap(2.px); px(8.px); py(6.px)
                text(email.address) { size(16.px) }
                text(listOf(email.label, "kept by another app").filter { it.isNotEmpty() }.joinToString(" · ")) { size(13.px); color(palette.textMuted) }
            }
            return@div
        }
        div {
            row(); itemsCenter(); gap(4.px)
            textField(email.address, placeholder = "E-mail", style = {
                id("editor-email-${email.key}"); includeComposition(); flex1(); minW(0.px); h(44.px); px(12.px); textSize(16.px)
                bg(palette.window); border(0.px, palette.window)
                if (editor.added == email.key) autoFocus()
            }) { editor.setEmail(email.key, it) }
            roundIcon("editor-remove-email-${email.key}", AppIcons.Close, "Remove this address") { editor.removeEmail(email.key) }
        }
        div {
            row(); wrap(); gap(6.px); px(4.px); pb(2.px)
            val labels = if (email.label.isEmpty() || email.label in editor.emailLabels) editor.emailLabels else editor.emailLabels + email.label
            for (label in labels) {
                chip(label, selected = label == email.label) {
                    id("editor-email-label-${email.key}-$label"); keepFocus()
                    onClick { editor.setEmailLabel(email.key, label) }
                }
            }
        }
    }

    /** The birthday's three fields, and under them the day in words, so that day and month cannot be mixed up. */
    private fun ParentElement.birthdayEditor(editor: ContactEditorModel, typed: Triple<String, String, String>) = div {
        val palette = theme.palette
        val (day, month, year) = typed
        val valid = editor.birthday
        id("editor-birthday"); col(); gap(8.px); p(8.px); flexNone()
        drop(palette.surface)
        if (editor.birthdayFixed) {
            div {
                col(); gap(2.px); px(8.px); py(6.px)
                text(Birthdays.words(valid.orEmpty())) { size(16.px) }
                text("kept by another app") { size(13.px); color(palette.textMuted) }
            }
            return@div
        }
        div {
            row(); itemsCenter(); gap(6.px)
            fun field(key: String, value: String, hint: String, focus: Boolean, onChange: (String) -> Unit) = textField(value, placeholder = hint, style = {
                id("editor-birthday-$key"); label(hint); flex1(); minW(0.px); h(44.px); px(12.px); textSize(16.px)
                bg(palette.window); border(0.px, palette.window)
                if (focus) autoFocus()
            }, onChange = onChange)
            field("day", day, "Day", focus = day.isEmpty() && month.isEmpty() && year.isEmpty()) { editor.setBirthday(it, month, year) }
            field("month", month, "Month", focus = false) { editor.setBirthday(day, it, year) }
            field("year", year, "Year", focus = false) { editor.setBirthday(day, month, it) }
            roundIcon("editor-remove-birthday", AppIcons.Close, "Remove the birthday") { editor.removeBirthday() }
        }
        if (!valid.isNullOrEmpty()) editorNote(Birthdays.words(valid))
        else if (valid == null && !editor.birthdayUnfinished) editorNote("There is no such day.", danger = true)
        else editorNote("In numbers. The year has four digits, or stays empty.")
    }

    /** A line of explanation in the editor. */
    private fun ParentElement.editorNote(words: String, danger: Boolean = false) =
        text(words) { size(13.px); lineHeight(1.35f); px(8.px); color(if (danger) theme.palette.danger else theme.palette.textMuted) }

    /** One number of the editor: the field, a button that takes the row away, and the labels. */
    private fun ParentElement.numberEditor(editor: ContactEditorModel, number: EditedNumber) = div {
        val palette = theme.palette
        id("editor-row-${number.key}"); col(); gap(8.px); p(8.px); flexNone()
        drop(palette.surface)
        if (number.fixed) {
            // Another app's number: shown as it is.
            div {
                col(); gap(2.px); px(8.px); py(6.px)
                text(model.contacts.format(number.number)) { size(16.px) }
                text(listOf(number.label, "kept by another app").filter { it.isNotEmpty() }.joinToString(" · ")) { size(13.px); color(palette.textMuted) }
            }
            return@div
        }
        div {
            row(); itemsCenter(); gap(4.px)
            textField(number.number, placeholder = "Number", style = {
                id("editor-number-${number.key}"); includeComposition(); flex1(); minW(0.px); h(44.px); px(12.px); textSize(16.px)
                bg(palette.window); border(0.px, palette.window)
                if (editor.added == number.key) autoFocus()
            }) { editor.setNumber(number.key, it) }
            roundIcon("editor-remove-${number.key}", AppIcons.Close, "Remove this number") { editor.removeNumber(number.key) }
        }
        div {
            row(); wrap(); gap(6.px); px(4.px); pb(2.px)
            // A label the phone gave that is none of the usual ones stays on offer.
            val labels = if (number.label.isEmpty() || number.label in editor.labels) editor.labels else editor.labels + number.label
            for (label in labels) {
                chip(label, selected = label == number.label) {
                    id("editor-label-${number.key}-$label"); keepFocus()
                    onClick { editor.setLabel(number.key, label) }
                }
            }
        }
    }

    /** A number or an address on the contact's page that nothing here can call: a tap copies it. */
    private fun Div.copyRow(key: String, value: String, about: String) {
        val palette = theme.palette
        val copied = justCopied(value)
        px(12.px); py(3.px)
        div {
            id(key); row(); itemsCenter(); gap(12.px); minH(64.px); pl(16.px); pr(20.px); cursorPointer()
            drop(palette.surface); active { opacity(0.6f) }
            role(Role.Button); label("Copy $value")
            onClick { it.window.copy(value) }
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(if (key.startsWith("number-")) model.contacts.format(value) else value) { size(16.px); ellipsis() }
                text(if (copied) "Copied" else about) { size(13.px); color(if (copied) palette.accent else palette.textMuted) }
            }
            icon(if (copied) AppIcons.Check else AppIcons.Copy) { size(18.px); stroke(2f); color(palette.textMuted) }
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
            roundIcon("message-${number.number}", AppIcons.Chat, "Write a message") { model.message(number.number) }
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
        drop(if (accent) callFill else palette.surface, 16f); active { opacity(0.8f) }
        onClick { onTap() }
        val color = if (accent) onCallFill else palette.text
        icon(path) { size(20.px); color(color); if (path != AppIcons.Call) stroke(2f) }
        text(label) { size(14.px); weight(FontWeight.Medium); color(color) }
    }

    /** A round icon button of a top bar. */
    private fun ParentElement.roundIcon(key: String, path: String, name: String, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); label(name); w(44.px); h(44.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        icon(path) { size(22.px); stroke(2f); color(palette.text) }
    }

    // -----------------------------------------------------------------------------------------
    // Recent calls (T2)
    // -----------------------------------------------------------------------------------------

    /** The log under a header for each day, newest first; a tap opens a row. */
    // The search and the filter stay while nothing matches: they are the way back.
    private fun ParentElement.callSearch(calls: CallsModel) {
        val palette = theme.palette
        run {
            div {
                row(); itemsCenter(); gap(8.px); px(12.px); pb(8.px); flexNone()
                textField(calls.query, placeholder = "Search calls", style = {
                    includeComposition(); id("call-search"); flex1(); minW(0.px); h(40.px); drop(14f); px(14.px)
                }) { calls.query = it }
                div {
                    id("calls-missed"); row(); itemsCenter(); gap(6.px); h(40.px); px(14.px); flexNone(); cursorPointer()
                    role(Role.Button); label(if (calls.missedOnly) "Show all calls" else "Show missed calls only")
                    drop(if (calls.missedOnly) palette.danger else palette.surface, 14f); floatingEdge()
                    active { opacity(0.8f) }
                    onClick { calls.missedOnly = !calls.missedOnly }
                    icon(directionIcon(CallType.Missed)) { size(16.px); stroke(2f); color(if (calls.missedOnly) palette.onDanger else palette.danger) }
                    text("Missed") { size(14.px); weight(FontWeight.Medium); color(if (calls.missedOnly) palette.onDanger else palette.text) }
                }
            }
        }
    }

    // [top] is the room of the bar the list runs under.
    private fun ParentElement.recents(calls: CallsModel, top: Px) {
        val palette = theme.palette
        val groups = calls.groups
        if (calls.loaded && groups.isEmpty()) {
            div {
                pt(top)
                when {
                    calls.calls.isEmpty() -> emptyPage("No calls yet.", "The calls you make and get are listed here.")
                    calls.query.isNotBlank() -> emptyPage("No call matches.")
                    else -> emptyPage("No missed calls.")
                }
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
            estimatedHeight = 64.px, block = { id("recents"); flex1(); fadeFoot(); pt(top); scrollPadding(top = top) }) { index ->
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
                                drop(callFill, 14f); active { opacity(0.8f) }
                                onClick { model.dial.call(call.number) }
                                icon(AppIcons.Call) { size(18.px); color(onCallFill) }
                                text("Call") { size(14.px); weight(FontWeight.Medium); color(onCallFill) }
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
                            if (model.blocks) {
                                val isBlocked = model.isBlocked(call.number)
                                div {
                                    id("call-block"); row(); itemsCenter(); gap(6.px); h(40.px); px(14.px); cursorPointer()
                                    drop(palette.window, 14f); active { opacity(0.8f) }
                                    onClick {
                                        if (isBlocked) model.unblock(call.number) else confirming = Confirmation(
                                            "Block ${call.name ?: model.contacts.format(call.number)}?",
                                            "Calls and messages from this number no longer reach you, in any app. You can undo it under \"Blocked numbers\".",
                                            "Block",
                                        ) { model.block(call.number) }
                                    }
                                    icon(AppIcons.Declined) { size(18.px); stroke(2f); color(if (isBlocked) palette.text else palette.danger) }
                                    text(if (isBlocked) "Unblock" else "Block") { size(14.px); weight(FontWeight.Medium); if (!isBlocked) color(palette.danger) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Blocked numbers and callers turned away (T6)
    // -----------------------------------------------------------------------------------------

    /** What is typed into "Block a number". */
    private var blockTyped: String by state("")

    /** The phone's blocked numbers, a field to add one, and which callers are turned away unseen. */
    private fun ParentElement.blockedPage() = div {
        id("blocked-page"); col(); flex1(); minH(0.px)
        onBack { model.showsBlocked = false }
        underTop(bar = { topBar("Blocked numbers", onBack = { model.showsBlocked = false }) }) { room -> blockedNumbers(room) }
    }

    private fun Div.blockedNumbers(room: Px) {
        val palette = theme.palette
        div {
            id("blocked"); col(); flex1(); minH(0.px); overflowYScroll(); gap(4.px); pt(room); pb(24.px); scrollPadding(top = room)
            if (!model.canBlock) {
                text("Only the phone's default phone app can block numbers and turn callers away. Make kpui Phone the default phone app, then come back here.") {
                    size(14.px); color(palette.textMuted); px(24.px); pb(12.px)
                }
                return@div
            }
            text("Calls and messages from these numbers do not reach you. The list is the phone's own: its messages app uses it too.") {
                size(14.px); color(palette.textMuted); px(24.px); pb(12.px)
            }
            div {
                row(); itemsCenter(); gap(8.px); px(16.px); pb(8.px)
                textField(blockTyped, placeholder = "Block a number", style = {
                    includeComposition(); id("block-number"); flex1(); minW(0.px); h(44.px); drop(14f); px(14.px)
                }) { blockTyped = it }
                button("Block", ButtonVariant.Ghost) {
                    id("block-add")
                    onClick {
                        model.block(blockTyped)
                        blockTyped = ""
                    }
                }
            }
            val numbers = model.blocked
            if (numbers.isEmpty()) {
                text("No numbers are blocked.") { size(15.px); px(24.px); pt(12.px); color(palette.textMuted) }
            }
            for ((i, number) in numbers.withIndex()) {
                val person = model.contacts.contacts.firstOrNull { c -> c.numbers.any { PhoneNumbers.sameAnywhere(it.number, number) } }
                div {
                    row(); itemsCenter(); gap(12.px); h(64.px); pl(24.px); pr(12.px)
                    div {
                        col(); flex1(); minW(0.px); gap(2.px)
                        text(person?.name ?: model.contacts.format(number)) { size(16.px); ellipsis() }
                        if (person != null) text(model.contacts.format(number)) { size(13.px); color(palette.textMuted); ellipsis() }
                    }
                    button("Unblock", ButtonVariant.Ghost) { id("unblock-$i"); onClick { model.unblock(number) } }
                }
            }
            text("Turn away without ringing") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted); px(24.px); pt(24.px); pb(4.px) }
            screeningRow("reject-hidden", "Callers who hide their number", "They hear that you cannot be reached. The call stays in the list of calls.", model.rejectsHidden) { model.rejectsHidden = it }
            screeningRow("reject-strangers", "Numbers that are not in your contacts", "Also a doctor or a parcel service calling back: turn it on only when you are sure.", model.rejectsStrangers) { model.rejectsStrangers = it }
        }
    }

    private fun ParentElement.screeningRow(key: String, title: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) = div {
        row(); itemsCenter(); gap(12.px); px(24.px); py(10.px)
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(title) { size(16.px) }
            text(about) { size(13.px); color(theme.palette.textMuted) }
        }
        switch(on, style = { id(key); label(title) }) { onChange(it) }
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
