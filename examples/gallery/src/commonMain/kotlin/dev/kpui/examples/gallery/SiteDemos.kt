package dev.kpui.examples.gallery

import dev.kpui.*

/**
 * The live demos of the project's site: one small view per component page, each drawn by kpui in
 * a `<canvas data-kpui-demo="name">` of that page (examples/web) and rendered to the pictures
 * of the components' overview (examples/desktop's screenshots). They follow the visitor's light
 * or dark setting, as the windows of the other examples do.
 */
object SiteDemos {
    /** The demos by the name a page asks for, in the order of the components' overview. */
    val all: Map<String, () -> View> = linkedMapOf(
        "buttons" to ::ButtonsDemo,
        "selection" to ::SelectionDemo,
        "chips" to ::ChipsDemo,
        "sliders" to ::SlidersDemo,
        "pickers" to ::PickersDemo,
        "charts" to ::ChartsDemo,
        "text-field" to ::TextFieldDemo,
        "containers" to ::ContainersDemo,
        "lists" to ::ListsDemo,
        "dialogs" to ::DialogsDemo,
        "menus" to ::MenusDemo,
        "command-palette" to ::CommandPaletteDemo,
        "panes" to ::PanesDemo,
        "navigation" to ::NavigationDemo,
        "rail" to ::RailDemo,
        "styles" to ::StylesDemo,
        "hero" to ::HeroDemo,
    )

    /** A new view for the demo [name], or null if there is none of that name. */
    fun create(name: String): View? = all[name]?.invoke()
}

/** The page every demo stands on: the window's colour, its content centred with some room. */
private fun demoPage(content: Div.() -> Unit): Div = surface {
    col(); center(); gap(4); p(6)
    content()
}

private class ButtonsDemo : View() {
    private var clicks by state(0)

    override fun render() = demoPage {
        div {
            row(); wrap(); center(); gap(2)
            button("Primary", ButtonVariant.Primary) { onClick { clicks++ } }
            button("Default") { onClick { clicks++ } }
            button("Ghost", ButtonVariant.Ghost) { onClick { clicks++ } }
            button("Danger", ButtonVariant.Danger) { onClick { clicks++ } }
            button("Disabled", enabled = false)
        }
        caption(if (clicks == 0) "Click, or Tab to a button and press Space" else "Clicked $clicks times")
    }
}

private class SelectionDemo : View() {
    private var wifi by state(true)
    private var bluetooth by state(false)
    private var size by state("Medium")
    private var autoSave by state(true)

    override fun render() = demoPage {
        div {
            row(); wrap(); gap(8); itemsStart()
            div {
                col(); gap(2)
                caption("Checkbox")
                checkbox(wifi, "Wi-Fi") { wifi = it }
                checkbox(bluetooth, "Bluetooth") { bluetooth = it }
                checkbox(false, "Unavailable", enabled = false) {}
            }
            div {
                col(); gap(2)
                caption("Radio")
                for (option in listOf("Small", "Medium", "Large")) radio(size == option, option) { size = option }
            }
            div {
                col(); gap(2)
                caption("Switch")
                div {
                    row(); itemsCenter(); gap(2)
                    switch(autoSave, style = { label("Save automatically") }) { autoSave = it }
                    text(if (autoSave) "Saves automatically" else "Saves on request")
                }
            }
        }
    }
}

/** One of a few, one of several and one of many; the badge counts the chips that are on. */
private class ChipsDemo : View() {
    private var tags by state(setOf("Work"))
    private var range by state("Week")
    private var language by state("English")
    private var open by state(false)

    override fun render() = demoPage {
        div {
            col(); gap(4); itemsStart()
            div {
                row(); itemsCenter(); gap(2)
                for (tag in listOf("Work", "Home", "Garden")) {
                    chip(tag, selected = tag in tags) { onClick { tags = if (tag in tags) tags - tag else tags + tag } }
                }
                badge(tags.size, label = "${tags.size} chosen")
            }
            segmentedButton(listOf("Day", "Week", "Month"), range) { range = it }
            select(listOf("English", "German", "Italian", "Spanish"), language, open, onOpenChange = { open = it }, name = "Language") {
                language = it
            }
        }
        caption("$range, in $language")
    }
}

private class SlidersDemo : View() {
    private var volume by state(0.6f)
    private var steps by state(3f)

    override fun render() = demoPage {
        div {
            col(); gap(3); w(320.px)
            div {
                row(); justifyBetween()
                text("Volume")
                caption("${(volume * 100).toInt()} %")
            }
            slider(volume, style = { label("Volume") }) { volume = it }
            div {
                row(); justifyBetween()
                text("Steps of one")
                caption("${steps.toInt()} of 5")
            }
            slider(steps, range = 0f..5f, step = 1f, style = { label("Steps") }) { steps = it }
            caption("Progress follows the volume")
            progressBar(volume)
        }
    }
}

/** A time on two wheels beside a day of the month; a narrow page has room for the calendar only. */
private class PickersDemo : View() {
    private var hour by state(7)
    private var minute by state(30)
    private var day by state(CalendarDate(2026, 12, 20))
    private var month by state(day)

    override fun render() = surface {
        row(); center(); gap(8)
        datePicker(day, month, onMonthChange = { month = it }) { day = it }
        if (windowSize().width >= 560f) timeWheels(hour, minute) { h, m -> hour = h; minute = m }
    }
}

/** A week's steps; a narrow page leaves the code out. */
private class ChartsDemo : View() {
    private val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val steps = listOf(6204f, 9120f, 4310f, 11020f, 7600f, 2980f, 5400f)
    private var day by state(3)
    private val code = QrCode.of("https://est2374.github.io/kpui/")

    override fun render() = surface {
        row(); center(); gap(10); p(6)
        div {
            col(); gap(3); w(300.px)
            text("${days[day]}: ${steps[day].toInt()} steps")
            barChart(
                steps, days, selected = day, goal = 8000f,
                describe = { "${days[it]}, ${steps[it].toInt()} steps" },
            ) { day = it }
        }
        if (code != null && windowSize().width >= 560f) qrCode(code, "The address of kpui's site as a QR code", size = 160.px)
    }
}

private class TextFieldDemo : View() {
    private var name by state("")
    private var city by state("Vienna")
    private var notes by state("")

    override fun render() = demoPage {
        div {
            col(); gap(3); w(320.px)
            textField(name, placeholder = "Your name") { name = it }
            textField(city, placeholder = "City") { city = it }
            textField("Read only", enabled = false) {}
            textArea(notes, placeholder = "Notes: Enter starts a new line", minLines = 2, style = { maxH(120.px) }) { notes = it }
            caption(if (name.isBlank()) "Type, select, copy and paste as anywhere else" else "Hello, $name from $city")
        }
    }
}

private class ContainersDemo : View() {
    override fun render() = demoPage {
        card {
            col(); gap(3); w(340.px)
            heading("Heading 1")
            heading("Heading 2", level = 2)
            heading("Heading 3", level = 3)
            divider()
            text("A card groups what belongs together, on the surface colour of the theme.")
            caption("A caption is small, muted text for hints.")
            div {
                row(); gap(3); h(24.px); itemsCenter()
                caption("Left")
                divider(vertical = true) { h(16.px) }
                caption("Right")
            }
        }
    }
}

/** Rows of a settings page over mails that are pushed aside; one pushed out comes back after the last. */
private class ListsDemo : View() {
    private var vibrates by state(true)
    private var mails by state(listOf("Anna", "Ben"))
    private var said by state("Push a mail to the left or to the right")

    override fun render() = demoPage {
        div {
            col(); gap(3); w(380.px); maxW(100.percent)
            listGroup {
                listItem("Ringtone", detail = "Rain on the window", icon = BELL, onClick = { said = "Opened the ringtones" })
                switchItem("Vibrate", vibrates, detail = "Also while it rings", icon = PHONE) { vibrates = it }
            }
            div {
                col()
                for (mail in mails) swipeActions(
                    start = SwipeAction("Read", CHECK, leaves = false) { said = "Read $mail's mail" },
                    end = SwipeAction("Delete", TRASH, danger = true) { said = "Deleted $mail's mail"; mails = mails - mail + mail },
                ) { listItem(mail, detail = "See you tomorrow", onClick = { said = "Opened $mail's mail" }) }.id(mail)
            }
        }
        caption(said)
    }

    private companion object {
        const val BELL = "M6 9a6 6 0 0 1 12 0c0 6 2 7 2 7H4s2-1 2-7zM10 20h4"
        const val PHONE = "M8 3h8v18H8zM4 9v6M20 9v6"
        const val CHECK = "M5 12.5l4.5 4.5L19 7.5"
        const val TRASH = "M5 7h14M10 7V4.5h4V7M7 7l1 13h8l1-13"
    }
}

private class DialogsDemo : View() {
    private var dialogOpen by state(false)
    private var sheetOpen by state(false)
    private var result by state("Nothing chosen yet")

    override fun render() = demoPage {
        div {
            row(); gap(2)
            button("Open a dialog", ButtonVariant.Primary) {
                onClick { dialogOpen = true }
                dialog(dialogOpen, onClose = { dialogOpen = false }, title = "Discard the draft?") {
                    caption("The changes since it was last saved are lost.")
                    div {
                        row(); gap(2); justifyEnd()
                        button("Keep editing") { onClick { result = "Kept editing"; dialogOpen = false } }
                        button("Discard", ButtonVariant.Danger) { onClick { result = "Discarded"; dialogOpen = false } }
                    }
                }
            }
            button("Open a sheet") {
                onClick { sheetOpen = true }
                sheet(sheetOpen, onClose = { sheetOpen = false }) {
                    heading("Share", level = 3)
                    for (target in listOf("Copy link", "Send by email", "Save to files")) {
                        button(target, ButtonVariant.Ghost) {
                            justifyStart()
                            onClick { result = target; sheetOpen = false }
                        }
                    }
                }
            }
        }
        caption(result)
    }
}

private class MenusDemo : View() {
    private var menuOpen by state(false)
    private var bar by state<String?>(null)
    private var contextAt by state<Point?>(null)
    private var picked by state("Pick something")

    override fun render() = demoPage {
        div {
            col(); w(360.px)
            border(1.px, theme.palette.border); rounded(theme.metrics.radius)
            menuBar(bar, onOpen = { bar = it }, style = {
                border(0.px, theme.palette.border)
                style.borderWidths = style.borderWidths.copy(bottom = 1f)
            }) {
                menu("File", mnemonic = 'f') {
                    item("New", shortcut = "Ctrl+N", mnemonic = 'n') { picked = "New" }
                    item("Open…", shortcut = "Ctrl+O", mnemonic = 'o') { picked = "Open" }
                    submenu("Open recent", mnemonic = 'r') {
                        item("notes.md") { picked = "notes.md" }
                        item("todo.md") { picked = "todo.md" }
                    }
                    separator()
                    item("Quit", mnemonic = 'q') { picked = "Quit" }
                }
                menu("Edit", mnemonic = 'e') {
                    item("Undo", shortcut = "Ctrl+Z", mnemonic = 'u') { picked = "Undo" }
                    item("Redo", enabled = false) {}
                }
            }
            div {
                h(72.px); center()
                caption("Right-click or long-press here")
                onContextMenu { contextAt = it.position }
                contextMenu(contextAt, onClose = { contextAt = null }) {
                    item("Cut", shortcut = "Ctrl+X") { picked = "Cut" }
                    item("Copy", shortcut = "Ctrl+C") { picked = "Copy" }
                    item("Paste", shortcut = "Ctrl+V") { picked = "Paste" }
                }
            }
        }
        div {
            row(); gap(2)
            button("Menu") {
                onClick { menuOpen = !menuOpen }
                menu(menuOpen, onClose = { menuOpen = false }) {
                    item("Rename", shortcut = "F2") { picked = "Rename" }
                    item("Duplicate") { picked = "Duplicate" }
                    submenu("Move to") {
                        item("Inbox") { picked = "Moved to Inbox" }
                        item("Projects") { picked = "Moved to Projects" }
                    }
                    separator()
                    item("Delete", danger = true) { picked = "Delete" }
                }
            }
            button("Hover me", ButtonVariant.Ghost) { tooltip("A tooltip, after half a second") }
        }
        caption(picked)
    }
}

/** The commands the palette demo offers. */
private object SayHello : Action
private object ToggleTheme : Action

private class CommandPaletteDemo : View() {
    private var open by state(false)
    private var query by state("")
    private var said by state("Nothing run yet")

    override fun render() = demoPage {
        val themes = themes()
        val dark = theme.isDark
        onAction<SayHello> { said = "Hello!" }
        onAction<ToggleTheme> {
            themes.mode = if (dark) ThemeMode.Light else ThemeMode.Dark
            said = "Theme switched"
        }
        button("Open the palette", ButtonVariant.Primary) { onClick { open = true; query = "" } }
        caption(said)
        commandPalette(open, onClose = { open = false }, query, { query = it }, commands = listOf(SayHello, ToggleTheme))
    }
}

/** The files of [PanesDemo]'s project, by folder. */
private val demoFolders = linkedMapOf(
    "src" to listOf("Main.kt", "Screens.kt", "Theme.kt"),
    "docs" to listOf("guide.md", "notes.md"),
)

private class PanesDemo : View() {
    private var sidebar by state(190f)
    private var expanded by state(setOf("src"))
    private var selected by state<Any?>("src/Main.kt")
    private var open by state(listOf("Main.kt", "Theme.kt", "guide.md"))
    private var active by state("Main.kt")

    /** The rows that show: a folder's files only while it is unfolded. */
    private fun rows(): List<TreeRow> = buildList {
        for ((folder, files) in demoFolders) {
            val unfolded = folder in expanded
            add(TreeRow(folder, folder, depth = 0, expandable = true, expanded = unfolded))
            if (unfolded) for (file in files) add(TreeRow("$folder/$file", file, depth = 1))
        }
        add(TreeRow("README.md", "README.md", depth = 0))
    }

    private fun toggle(row: TreeRow) {
        val folder = row.key as String
        expanded = if (folder in expanded) expanded - folder else expanded + folder
    }

    private fun openFile(row: TreeRow) {
        if (row.label !in open) open = open + row.label
        active = row.label
    }

    private fun close(name: String) {
        val index = open.indexOf(name)
        open = open - name
        if (active == name) active = open[(index - 1).coerceAtLeast(0)]
    }

    override fun render() = surface {
        col(); p(4)
        div {
            col(); flex1(); overflowHidden()
            border(1.px, theme.palette.border); rounded(theme.metrics.radius)
            splitPane(sidebar, { sidebar = it }, minSize = 120f, maxSize = 360f, style = { flex1() }, first = {
                tree(rows(), selected, onSelect = { selected = it.key }, onToggle = ::toggle, onOpen = ::openFile, style = { flex1() })
            }, second = {
                tabBar {
                    for (name in open) {
                        val closable = open.size > 1
                        tab(name, selected = name == active, modified = name == "Theme.kt", onClose = if (closable) ({ close(name) }) else null) {
                            active = name
                        }
                    }
                }
                div {
                    col(); flex1(); gap(2); p(4)
                    heading(active, level = 3)
                    caption("Double-click a file to open it in a tab, drag the divider, or close a tab with its ×.")
                }
            })
        }
    }
}

/** The lines of the menu and the back arrow of [NavigationDemo]'s top bar, on a 24-unit grid. */
private const val MENU_ICON = "M4 6h16M4 12h16M4 18h16"
private const val BACK_ICON = "M19 12H5M12 19l-7-7 7-7"

/** The mails of each folder of [NavigationDemo]. */
private val demoMails = mapOf(
    "Inbox" to listOf("Lunch on Friday?", "Your order has shipped", "Notes from the meeting"),
    "Archive" to listOf("Tickets for the concert", "Welcome to the team"),
    "Trash" to listOf("A newsletter you never read"),
)

private class NavigationDemo : View() {
    // A screen is a folder's name or "mail:" and its subject.
    private val nav = Nav("Inbox")
    private var drawerOpen by state(false)

    override fun render() = surface {
        col(); relative()
        val top = nav.top
        val folder = nav.stack.first()
        div {
            row(); itemsCenter(); gap(2); px(2); h(52.px); shrink0()
            borderB(1.px); borderColor(theme.palette.border)
            if (nav.canPop) iconButton(BACK_ICON, "Back") { onClick { nav.pop() } }
            else iconButton(MENU_ICON, "Folders") { onClick { drawerOpen = true } }
            text(if (top.startsWith("mail:")) top.substringAfter(':') else folder) { semibold() }
        }
        navHost(nav) { screen ->
            // Room at the sides as wide as a ghost button's own, so its label and the captions line up.
            px(1); py(4); gap(1)
            if (screen.startsWith("mail:")) {
                heading(screen.substringAfter(':'), level = 3) { px(3) }
                caption("Back goes to the list: the arrow, Escape, the mouse's back button or, on a phone, its back gesture.") { px(3) }
            } else {
                for (subject in demoMails.getValue(screen)) {
                    button(subject, ButtonVariant.Ghost) {
                        justifyStart()
                        onClick { nav.push("mail:$subject") }
                    }
                }
                caption("Swipe from the left edge, or press the menu, for the folders.") { px(3) }
            }
        }
        edgeSwipe { drawerOpen = true }
        drawer(drawerOpen, onClose = { drawerOpen = false }) {
            heading("Folders", level = 3)
            for (name in demoMails.keys) {
                button(name, if (name == folder) ButtonVariant.Primary else ButtonVariant.Ghost) {
                    justifyStart()
                    onClick {
                        nav.reset(listOf(name))
                        drawerOpen = false
                    }
                }
            }
        }
    }
}

private const val INBOX_ICON = "M4 13v6h16v-6l-3-8H7zM4 13h5a3 3 0 0 0 6 0h5"
private const val SENT_ICON = "M20 4 3 11l7 3 3 7zM20 4l-10 10"
private const val STAR_ICON = "m12 4 2.5 5.2 5.5.7-4 3.9 1 5.7-5-2.8-5 2.8 1-5.7-4-3.9 5.5-.7z"
private const val TRASH_ICON = "M5 7h14M10 4h4M7 7l1 13h8l1-13"
private const val PEN_ICON = "M4 20h4L19 9l-4-4L4 16zM13 7l4 4"

/** A mail app's pages in a rail that its menu button widens, or in a drawer where the page is narrow. */
private class RailDemo : View() {
    private var page by state("Inbox")
    private var expanded by state(false)
    private var open by state(false)

    override fun render() = surface {
        row()
        val narrow = windowSize().width < 480f
        fun Div.pages() {
            navigationHeading("Mail")
            navigationItem("Inbox", INBOX_ICON, page == "Inbox", badge = 24) { page = "Inbox" }
            navigationItem("Sent", SENT_ICON, page == "Sent") { page = "Sent" }
            navigationItem("Starred", STAR_ICON, page == "Starred") { page = "Starred" }
            navigationHeading("Tidy up")
            navigationItem("Trash", TRASH_ICON, page == "Trash") { page = "Trash" }
        }
        if (!narrow) navigationRail(expanded, onExpandedChange = { expanded = it }) { pages() }
        div {
            col(); flex1(); minW(0.px); p(4); gap(2)
            if (narrow) iconButton(Icons.Menu, "Mail") { onClick { open = true } }
            heading(page, level = 3)
            caption(if (narrow) "The menu opens the same pages as a drawer." else "The menu button shows the names beside the icons.")
        }
        navigationDrawer(open, onClose = { open = false }) { pages() }
    }
}

/**
 * The palette, the type scale and the drop shape of the theme the page is in. On a phone's
 * page, whose canvas is too small for three columns, it leaves the type scale out and lays the
 * palette out in two columns.
 */
private class StylesDemo : View() {
    override fun render() = demoPage {
        val palette = theme.palette
        val drop = theme.metrics.dropCorner
        val narrow = windowSize().width < 560f
        val roles = listOf(
            "accent" to palette.accent, "danger" to palette.danger, "text" to palette.text,
            "textMuted" to palette.textMuted, "surface" to palette.surface, "border" to palette.border,
            "track" to palette.track,
        )
        div {
            row(); gap(if (narrow) 6 else 10); itemsStart()
            div {
                col(); gap(2)
                caption("Palette")
                div {
                    if (narrow) { row(); wrap(); w(200.px); gap(2) } else { col(); gap(2) }
                    for ((name, colour) in roles) {
                        div {
                            row(); itemsCenter(); gap(2)
                            if (narrow) w(92.px)
                            div { w(20.px); h(20.px); bg(colour); border(1.px, palette.border); rounded(6.px, 2.px, 6.px, 6.px) }
                            text(name) { textSize(13.px) }
                        }
                    }
                }
            }
            if (!narrow) {
                div {
                    col(); gap(2)
                    caption("Type")
                    heading("Heading 1")
                    heading("Heading 2", level = 2)
                    heading("Heading 3", level = 3)
                    text("Body text, 14 px")
                    caption("Caption, 12 px, muted")
                }
            }
            div {
                col(); gap(2)
                caption("Shape")
                div {
                    col(); gap(1); w(if (narrow) 120.px else 150.px); p(3)
                    bg(palette.surface); border(1.px, palette.border)
                    rounded(16.px, drop, 16.px, 16.px)
                    text("The drop") { semibold() }
                    if (!narrow) caption("Three round corners, the top right one nearly square")
                }
                button("Primary", ButtonVariant.Primary)
            }
        }
    }
}

/** The landing page's demo: the counter of its code sample, live. */
private class HeroDemo : View() {
    private var count by state(0)

    override fun render() = demoPage {
        text("Count: $count") { textSize(20.px) }
        div {
            row(); gap(2)
            button("−1") { onClick { count-- } }
            button("+1", ButtonVariant.Primary) { onClick { count++ } }
        }
        caption("Drawn by kpui, in this canvas")
    }
}
