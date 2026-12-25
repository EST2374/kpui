package dev.kpui.examples.gallery

import dev.kpui.*
import kotlin.math.roundToInt

/** A to-do item. Immutable, so replacing the list is what signals a change. */
data class Todo(val id: Int, val title: String, val done: Boolean = false)

/** A model in GPUI's sense: state without UI that views observe. */
class TodoList : Entity() {
    var items by state(
        listOf(
            Todo(1, "Port GPUI's element tree", done = true),
            Todo(2, "Write a flexbox layout engine", done = true),
            Todo(3, "Ship it on desktop and Android"),
        ),
    )
        private set

    private var nextId = 4

    val remaining: Int get() = items.count { !it.done }

    fun add(title: String) {
        if (title.isBlank()) return
        items = items + Todo(nextId++, title.trim())
    }

    fun toggle(id: Int) {
        items = items.map { if (it.id == id) it.copy(done = !it.done) else it }
    }

    fun remove(id: Int) {
        items = items.filterNot { it.id == id }
    }
}

/**
 * A view of its own, embedded in the gallery with `child(...)`; it keeps its state across frames.
 *
 * It is written in the chained style, as GPUI code is: every call returns the element, children
 * are added with `child(...)`, and whole numbers are steps of the theme's spacing unit
 * (`gap(3)` is 12 px). The rest of the gallery uses blocks; both make the same elements and
 * can be mixed.
 */
class CounterView : View() {
    var count by state(0)

    override fun render(): Element = div().col().gap(3)
        .child(heading("Counter", level = 2))
        .child(caption("A separate View with its own state, embedded with child()."))
        .child(
            div().row().itemsCenter().gap(2)
                // Square buttons and a number with room for "-10", so nothing moves as it counts.
                .child(button("−").size(32.px).p(0.px).onClick { count-- })
                .child(text("$count").size(22.px).weight(FontWeight.SemiBold).minW(40.px).textCenter())
                .child(button("+").size(32.px).p(0.px).onClick { count++ })
                .child(spacer())
                .child(button("Reset", ButtonVariant.Ghost, enabled = count != 0).onClick { count = 0 }),
        )
}

private val accents = listOf(rgb(0x2F6FEB), rgb(0x7C3AED), rgb(0x0F9D6E), rgb(0xE0672B), rgb(0xDB2777))

/** What a screen reader calls the colours of [accents]. */
private val accentNames = listOf("Blue", "Violet", "Green", "Orange", "Pink")

/** The commands of the gallery's notes card, sent by keys, its menu bar and the command palette. */
object NewNote : Action
object DuplicateNote : Action
object DeleteNote : Action

/** The gallery's key bindings, process-wide: added to [Kpui.keymap] once, by the first gallery. */
private object GalleryKeys {
    init {
        Kpui.keymap.add(
            Keymap {
                bind("primary-shift-p", ToggleCommandPalette)
                context("Notes") {
                    bind("primary-n", NewNote)
                    bind("primary-d", DuplicateNote)
                    bind("delete", DeleteNote)
                }
            },
        )
    }

    fun install() {}
}

/**
 * The demo shared by the desktop and the Android example: every primitive and component on one
 * scrolling page that reflows from several columns down to one.
 *
 * [rightToLeft] starts it as an interface in Arabic or Hebrew is laid out, every box mirrored;
 * its theme card has a switch for it, so that a phone shows it without changing its language.
 */
class GalleryView(rightToLeft: Boolean = false) : View() {
    private val todos = TodoList()
    private val counter = CounterView()

    private var name by state("")
    private var linkClicks by state(0)
    private var jottings by state("")
    private var newTodo by state("")
    private var volume by state(0.4f)
    private var steps by state(3f)
    private var notifications by state(true)
    private var agreed by state(false)
    private var plan by state("Pro")
    private var accent by state(0)
    private var pills by state(false)
    private var rtl by state(rightToLeft)
    private var menuOpen by state(false)
    private var dialogOpen by state(false)
    private var sheetOpen by state(false)
    private var contextAt by state<Point?>(null)
    private var picked by state("Nothing chosen yet.")
    private var notes by state(listOf("Groceries", "Ideas for the talk", "Books to read"))
    private var selectedNote by state(0)
    private var nextNote = 1
    private var openMenu by state<String?>(null)
    private var paletteOpen by state(false)
    private var paletteQuery by state("")
    private var turn by state(35f)
    private val housePlace = Transform3D()

    // The figure that walks past the house: how far along its way it is, whether it walks by
    // itself, and its pose, made in the frame after the first so that the gallery's start does
    // not wait for the model to be read.
    private var walked by state(0.55f)
    private var walking by state(false)
    private var walker: ModelPose? = null
    private var walkerAsked = false
    private var walkingSince = 0L
    private val walkerPlace = Transform3D()

    init {
        GalleryKeys.install()
    }

    /**
     * Rebuilds both of [themes] from the chosen accent colour and shape, the way an app would
     * brand kpui. They are the window's: another window of the process keeps its look.
     */
    private fun applyTheme(themes: Themes) {
        fun brand(base: Theme): Theme {
            val coloured = base.withAccent(accents[accent])
            if (!pills) return coloured
            return coloured.styled {
                button { roundedFull() }
                textField { roundedFull() }
                card { rounded(18.px); shadowMd() }
            }
        }
        themes.light = brand(Theme.light())
        themes.dark = brand(Theme.dark())
    }

    override fun render(): Element = surface {
        col()
        if (rtl) textDirection(TextDirection.Rtl)
        // Anywhere in the window, Ctrl+Shift+P opens the palette for what has focus.
        onAction<ToggleCommandPalette> { paletteOpen = !paletteOpen; paletteQuery = "" }
        header()
        // The cards with roughly how tall each is, to share them out between the columns.
        val sections: List<Pair<Int, Div.() -> Unit>> = listOf(
            // Heights in pixels at a column 340 px wide, as rendered.
            290 to { child(counter) },
            570 to { themeSection() },
            990 to { inputSection() },
            470 to { todoSection() },
            590 to { listSection() },
            480 to { chartSection() },
            700 to { threeDSection() },
            670 to { textSection() },
            520 to { overlaySection() },
            540 to { commandSection() },
        )
        // As many columns of at least 320 px as fit, up to four. Each card goes into the column
        // that is shortest so far, so the columns end at about the same height instead of
        // leaving a hole under a short card, as wrapped rows did.
        val count = ((windowSize().width - 16f) / (320f + 16f)).toInt().coerceIn(1, 4)
        val columns = List(count) { ArrayList<Div.() -> Unit>() }
        val heights = IntArray(count)
        for ((height, content) in sections) {
            val shortest = heights.indices.minBy { heights[it] }
            columns[shortest].add(content)
            heights[shortest] += height
        }
        div {
            flex1(); overflowYScroll()
            div {
                row(); itemsStart(); gap(16.px); p(16.px)
                for (column in columns) {
                    div {
                        col(); flex1(); minW(0.px); gap(16.px)
                        for (content in column) card { content() }
                    }
                }
            }
        }
    }

    private fun ParentElement.header() = div {
        row(); itemsCenter(); gap(12.px); flexNone()
        p(12.px, 16.px)
        bg(theme.palette.surface)
        borderB(1.px); borderColor(theme.palette.border)
        div {
            size(28.px); rounded(8.px); row(); itemsCenter()
            style.justify = dev.kpui.Justify.Center
            bg(theme.palette.accent)
            text("k") { color(theme.palette.onAccent); weight(dev.kpui.FontWeight.Bold) }
        }
        div {
            col()
            text("kpui Gallery") { weight(dev.kpui.FontWeight.SemiBold) }
            caption("GPUI's ideas in Kotlin")
        }
        spacer()
        val open = todos.remaining
        caption(if (open == 1) "1 task open" else "$open tasks open")
    }

    private fun ParentElement.overlaySection() = div {
        col(); gap(12.px)
        heading("Overlays", level = 2)
        caption("Menus, tooltips, dialogs and sheets are popovers: drawn above the page, placed against their anchor.")
        div {
            row(); wrap(); gap(8.px)
            button("Menu") {
                onClick { menuOpen = !menuOpen }
                menu(menuOpen, onClose = { menuOpen = false }) {
                    item("Rename", shortcut = "F2", mnemonic = 'r') { picked = "Rename" }
                    item("Duplicate", shortcut = "Ctrl+D", mnemonic = 'd') { picked = "Duplicate" }
                    submenu("Move to", mnemonic = 'm') {
                        item("Inbox", mnemonic = 'i') { picked = "Move to Inbox" }
                        item("Projects", mnemonic = 'p') { picked = "Move to Projects" }
                        submenu("Older", mnemonic = 'o') {
                            item("2025") { picked = "Move to 2025" }
                            item("2026") { picked = "Move to 2026" }
                        }
                    }
                    separator()
                    item("Archive", enabled = false) {}
                    item("Delete", danger = true, mnemonic = 'l') { picked = "Delete" }
                }
            }
            button("Dialog") {
                onClick { dialogOpen = true }
                dialog(dialogOpen, onClose = { dialogOpen = false }, title = "Discard the draft?") {
                    caption("The changes since it was last saved are lost.")
                    div {
                        row(); gap(8.px); justifyEnd()
                        button("Keep editing") { onClick { dialogOpen = false } }
                        button("Discard", ButtonVariant.Danger) { onClick { picked = "Discard"; dialogOpen = false } }
                    }
                }
            }
            button("Sheet") {
                onClick { sheetOpen = true }
                sheet(sheetOpen, onClose = { sheetOpen = false }) {
                    heading("Share", level = 3)
                    for (target in listOf("Copy link", "Send by email", "Save to files")) {
                        button(target, ButtonVariant.Ghost) {
                            justifyStart()
                            onClick { picked = target; sheetOpen = false }
                        }
                    }
                }
            }
            button("Hover me", ButtonVariant.Ghost) { tooltip("Shows after half a second") }
        }
        div {
            h(56.px); rounded(theme.metrics.radius); center()
            border(1.px, theme.palette.border)
            caption("Right-click here")
            onContextMenu { contextAt = it.position }
            contextMenu(contextAt, onClose = { contextAt = null }) {
                item("Cut", shortcut = "Ctrl+X") { picked = "Cut" }
                item("Copy", shortcut = "Ctrl+C") { picked = "Copy" }
                item("Paste", shortcut = "Ctrl+V") { picked = "Paste" }
            }
        }
        caption(picked)
    }

    private fun ParentElement.commandSection() = div {
        val palette = theme.palette
        col(); gap(12.px)
        heading("Commands", level = 2)
        caption("Actions sent by keys, a menu bar (F10, Alt+F) and the command palette (Ctrl+Shift+P) to what has focus.")
        div {
            col()
            border(1.px, palette.border); rounded(theme.metrics.radius)
            menuBar(openMenu, onOpen = { openMenu = it }, style = {
                border(0.px, palette.border)
                style.borderWidths = style.borderWidths.copy(bottom = 1f)
            }) {
                menu("File", mnemonic = 'f') {
                    action(NewNote, mnemonic = 'n')
                    action(DuplicateNote, mnemonic = 'd')
                    separator()
                    action(DeleteNote, danger = true, mnemonic = 'l')
                }
                menu("View", mnemonic = 'v') {
                    action(ToggleCommandPalette, label = "Command palette…", mnemonic = 'c')
                }
            }
            // A list that takes focus and handles the notes' actions; without focus there the
            // menu greys them out and the palette leaves them out.
            div {
                id("notes"); col(); p(4.px); minH(120.px)
                focusable(); keyContext("Notes")
                onAction<NewNote> {
                    notes = notes + "Note ${nextNote++}"
                    selectedNote = notes.lastIndex
                }
                onAction<DuplicateNote> {
                    if (notes.isNotEmpty()) {
                        notes = notes + "${notes[selectedNote]} (copy)"
                        selectedNote = notes.lastIndex
                    }
                }
                onAction<DeleteNote> {
                    if (notes.isNotEmpty()) {
                        notes = notes.filterIndexed { i, _ -> i != selectedNote }
                        selectedNote = selectedNote.coerceAtMost(notes.lastIndex).coerceAtLeast(0)
                    }
                }
                onKeyDown { event ->
                    when (event.key) {
                        Keys.Down -> selectedNote = (selectedNote + 1).coerceAtMost(notes.lastIndex)
                        Keys.Up -> selectedNote = (selectedNote - 1).coerceAtLeast(0)
                        else -> event.propagate()
                    }
                }
                if (notes.isEmpty()) caption("No notes. File → New note, or Ctrl+N here.") { p(8.px) }
                for ((index, note) in notes.withIndex()) {
                    div {
                        id(note to index)
                        px(8.px); py(6.px); rounded(4.px)
                        if (index == selectedNote) bg(palette.selection)
                        onClick { selectedNote = index }
                        text(note)
                    }
                }
            }
        }
        commandPalette(paletteOpen, onClose = { paletteOpen = false }, paletteQuery, { paletteQuery = it })
    }

    private fun ParentElement.themeSection() = div {
        // The themes this view is shown under, kept for the handlers, which run outside it.
        val themes = themes()
        col(); gap(12.px)
        heading("Theme", level = 2)
        caption("A base look you restyle in layers: palette, style rules, single instances.")
        // One control with three segments: the chosen one is a raised block on the track, as a
        // chosen tab is, instead of three buttons of which one is loud.
        val palette = theme.palette
        val radius = theme.metrics.radius
        div {
            row(); selfStart(); p(3.px); gap(2.px); rounded(Px(radius.value + 3f)); bg(palette.track)
            for (mode in ThemeMode.entries) {
                val chosen = themes.mode == mode
                div {
                    row(); center(); h(28.px); px(14.px); rounded(radius); cursorPointer(); focusable()
                    border(1.px, Color.Transparent)
                    role(Role.RadioButton); label(mode.name); checked(chosen)
                    if (chosen) { bg(palette.surface); shadowSm() } else hover { bg(palette.surface.withAlpha(0.5f)) }
                    focusVisible { borderColor(palette.accent) }
                    onClick { themes.mode = mode }
                    text(mode.name) { size(13.px); weight(FontWeight.Medium); if (!chosen) color(palette.textMuted) }
                }
            }
        }
        div {
            row(); itemsCenter(); gap(8.px)
            text("Accent") { mr(2.px) }
            for ((index, color) in accents.withIndex()) {
                // The chosen swatch has a ring with a gap around it, so its own colour stays whole.
                div {
                    size(28.px); roundedFull(); center(); cursorPointer()
                    border(2.px, if (index == accent) palette.text else Color.Transparent)
                    // A swatch shows only its colour; a screen reader needs it in words.
                    role(Role.RadioButton); label("${accentNames[index]} accent"); checked(index == accent)
                    onClick { accent = index; applyTheme(themes) }
                    div { size(20.px); roundedFull(); bg(color) }
                }
            }
        }
        div {
            row(); itemsCenter(); justifyBetween()
            text("Pill-shaped controls")
            switch(pills, style = { id("pills"); label("Pill-shaped controls") }) { pills = it; applyTheme(themes) }
        }
        div {
            row(); itemsCenter(); justifyBetween()
            text("Right to left")
            switch(rtl, style = { id("right-to-left"); label("Right to left") }) { rtl = it }
        }
        // A part of the window in the other theme, as a dark sidebar in a light app would be.
        themed(if (theme.isDark) themes.light else themes.dark) {
            row(); itemsCenter(); gap(10.px); p(10.px)
            rounded(theme.metrics.radius)
            bg(theme.palette.window)
            border(1.px, theme.palette.border)
            text("themed(…)") { flex1() }
            button("Button") {}
            switch(true) {}
        }
    }

    private fun ParentElement.inputSection() = div {
        col(); gap(12.px)
        heading("Inputs", level = 2)
        textField(name, placeholder = "Your name") { name = it }
        caption(if (name.isBlank()) "Type something above." else "Hello, ${name.trim()}!")
        textArea(jottings, placeholder = "Notes, as many lines as you like", style = { maxH(140.px) }) { jottings = it }
        // Text to copy, not to edit: a long press or a double click selects a word.
        selectableText("Parcel 1Z 999 AA1 0123 4567 leaves the depot today.") { id("parcel"); textColor(theme.palette.textMuted) }
        div {
            row(); itemsCenter(); gap(12.px)
            text("Volume") { minW(64.px) }
            slider(volume, style = { flex1(); label("Volume") }) { volume = it }
            text("${(volume * 100).roundToInt()}%") { minW(48.px); textEnd() }
        }
        div {
            row(); itemsCenter(); gap(12.px)
            text("Steps") { minW(64.px) }
            slider(steps, range = 0f..10f, step = 1f, style = { flex1(); label("Steps") }) { steps = it }
            text("${steps.roundToInt()}") { minW(48.px); textEnd() }
        }
        // Labelled like the sliders, so it does not read as a third one without a thumb.
        div {
            row(); itemsCenter(); gap(12.px)
            text("Progress") { minW(64.px) }
            progressBar(volume) { flex1() }
            text("${(volume * 100).roundToInt()}%") { minW(48.px); textEnd() }
        }
        div {
            row(); itemsCenter(); justifyBetween()
            text("Notifications")
            switch(notifications, style = { label("Notifications") }) { notifications = it }
        }
        checkbox(agreed, "I agree to the terms") { agreed = it }
        div {
            row(); wrap(); gap(16.px)
            for (option in listOf("Free", "Pro", "Team")) {
                radio(plan == option, option) { plan = option }
            }
        }
        div {
            row(); wrap(); gap(8.px)
            button("Continue", ButtonVariant.Primary, enabled = agreed)
            button("Cancel")
            button("Delete", ButtonVariant.Danger)
        }
    }

    private fun ParentElement.todoSection() = div {
        col(); gap(12.px)
        heading("To-dos", level = 2)
        caption("Backed by a model entity; ${todos.remaining} of ${todos.items.size} left.")
        div {
            row(); gap(8.px)
            textField(newTodo, placeholder = "Add a task", style = {
                flex1()
                onSubmit { todos.add(newTodo); newTodo = "" }
            }) { newTodo = it }
            button(variant = ButtonVariant.Primary) {
                icon(Icons.Plus) { size(16.px); stroke(2.5f) }
                onClick { todos.add(newTodo); newTodo = "" }
            }
        }
        div {
            col(); gap(4.px)
            if (todos.items.isEmpty()) caption("All done — add a task above.") { py(8.px) }
            for (todo in todos.items) {
                div {
                    id(todo.id)
                    row(); itemsCenter(); gap(8.px)
                    checkbox(todo.done, style = { flexNone() }) { todos.toggle(todo.id) }
                    text(todo.title) {
                        flex1()
                        if (todo.done) { lineThrough(); color(theme.palette.textMuted) }
                    }
                    button(variant = ButtonVariant.Ghost) {
                        w(28.px); h(28.px); style.padding = dev.kpui.Edges.Zero
                        // Quiet until it is aimed at; then red, as deleting is.
                        label("Delete ${todo.title}")
                        textColor(theme.palette.textMuted)
                        hover { textColor(theme.palette.danger) }
                        icon(Icons.Close) { size(14.px); stroke(2.5f) }
                        onClick { todos.remove(todo.id) }
                    }
                }
            }
        }
    }

    private fun ParentElement.listSection() = div {
        col(); gap(12.px)
        heading("Virtual list", level = 2)
        caption("100,000 rows as tall as their text; only those in view are built and measured.")
        val stripe = theme.palette.surfaceHover
        val muted = theme.palette.textMuted
        list(
            count = 100_000,
            estimatedHeight = 36.px,
            block = {
                h(180.px); rounded(theme.metrics.radius); overflowHidden()
                border(1.px, theme.palette.border)
            },
        ) { index ->
            row(); itemsStart(); gap(12.px); p(6.px, 12.px)
            if (index % 2 == 1) bg(stripe)
            text("#${index + 1}") { w(64.px); flexNone(); color(muted) }
            text(if (index % 3 == 1) "Row ${index + 1} says more than fits on one line, so it wraps and its row grows." else "Row ${index + 1}") {
                flex1()
            }
        }
    }

    /** Scripts, directions and fonts on one line each: what the text pipeline has to get right. */
    private fun ParentElement.textSection() = div {
        col(); gap(12.px)
        heading("Text", level = 2)
        caption("Shaped into glyphs once, then broken into lines and drawn run by run.")
        text("Latin with ligatures and kerning: office, waffle, AVATAR To.")
        text("Right to left inside left to right: the word שלום is Hebrew, مرحبا is Arabic.")
        text("Fonts borrowed per character: 日本語, 한국어, ελληνικά, кириллица, 😀 🎉")
        div {
            row(); wrap(); gap(16.px)
            text("underlined") { underline() }
            text("struck out") { lineThrough() }
            text("italic") { italic() }
            text("bold") { bold() }
        }
        text {
            append("One text, many looks: ")
            span("bold") { bold() }
            append(", ")
            span("italic") { italic() }
            append(", ")
            span("coloured") { textColor(theme.palette.accent) }
            append(" and ")
            span("marked") { bg(theme.palette.surfaceHover) }
            append(", wrapped as one paragraph, with ")
            span(if (linkClicks == 0) "a link" else "a link (clicked $linkClicks)") {
                id("text-link"); textColor(theme.palette.accent); underline()
                hover { bg(theme.palette.surfaceHover) }
                active { bg(theme.palette.surfacePressed) }
                onClick { linkClicks++ }
            }
            append(" in it.")
        }
        div {
            w(150.px); p(8.px); rounded(theme.metrics.radius)
            border(1.px, theme.palette.border)
            text("A long line is cut off with an ellipsis") { ellipsis() }
        }
    }

    private fun ParentElement.chartSection() = div {
        col(); gap(12.px)
        heading("Canvas", level = 2)
        caption("Custom drawing; the bars follow the volume slider.")
        val bar = theme.palette.accent
        val grid = theme.palette.border
        val level = volume
        canvas({ h(140.px) }) {
            val count = 12
            val gap = 6f
            val barWidth = (width - gap * (count - 1)) / count
            line(dev.kpui.Point(0f, height - 0.5f), dev.kpui.Point(width, height - 0.5f), grid)
            for (i in 0 until count) {
                val wave = 0.35f + 0.65f * kotlin.math.abs(kotlin.math.sin(i * 0.9f + level * 6f))
                val barHeight = (height - 8f) * wave * (0.25f + 0.75f * level)
                quad(Rect(i * (barWidth + gap), height - barHeight, barWidth, barHeight), bar.withAlpha(0.45f + 0.55f * wave), radius = 3f)
            }
        }
    }

    private fun ParentElement.threeDSection() = div {
        col(); gap(12.px)
        heading("3D", level = 2)
        caption("Meshes in a canvas, lit, sorted back to front and casting shadows. The house turns; the figure was made in Blender and walks and waves as its file says.")
        val degrees = turn
        val air = theme.palette.surface
        val along = walked
        val byItself = walking
        canvas({ h(180.px) }) {
            if (walker == null) {
                if (walkerAsked) walker = WalkerModel.model.pose() else { walkerAsked = true; nextFrame() }
            }
            var way = along
            if (byItself) {
                // From where the slider stands, once along the way every eight seconds.
                if (walkingSince == 0L) walkingSince = frameTimeNanos
                way = (along + (frameTimeNanos - walkingSince) / 8e9f) % 1f
                nextFrame()
            } else {
                walkingSince = 0L
            }
            val camera = Camera(Point3D(0.3f, 1.9f, 5f), target = Point3D(0.5f, 0.75f, 0f), fieldOfView = 34f)
            val lighting = Lighting(
                direction = Point3D(-0.6f, 1f, 0.5f),
                points = listOf(PointLight(Point3D(1.2f, 0.5f, 1.4f), rgb(0xFFC06A), range = 2.5f)),
                fog = Fog(air, 7f, 13f),
                shadows = CastShadows(softness = 0.3f),
            )
            scene3d(camera, lighting) {
                smoothEdges = true
                ground(Village.lawn)
                mesh(Village.walls, housePlace.reset().rotateY(degrees), castsShadow = true)
                // On the wall: sorted by their middles, the wall's large triangles could come out
                // in front of them, so they go in a layer above. Flat, they vanish with the wall
                // when it turns away.
                mesh(Village.doorAndWindows, housePlace, layer = 1)
                // Its eaves stand out over the walls, and are seen from above.
                mesh(Village.roof, housePlace, castsShadow = true, layer = 1)
                mesh(Village.tree, housePlace.reset().translate(1.9f, 0f, -0.6f), castsShadow = true)
                walker?.let { pose ->
                    val model = pose.model
                    val walk = model.animation("Walk") ?: return@let
                    // A walk cycle is two steps, which take the figure this far at its size.
                    val distance = way * WALK_WAY
                    pose.rest().animate(walk, distance / WALK_CYCLE * walk.duration)
                    // Passing the house it waves: the action moves only an arm and the head,
                    // and comes in and goes out over the walk's own swing of that arm.
                    val wave = model.animation("Wave")
                    val waving = (way - 0.3f) / 0.5f
                    if (wave != null && waving > 0f && waving < 1f) {
                        pose.animate(wave, waving * wave.duration, loop = false, weight = minOf(1f, waving * 8f, (1f - waving) * 8f))
                    }
                    // It passes in front of the house, so in front of the door on its layer too.
                    model(pose, walkerPlace.reset().translate(-1.3f + distance, 0f, 1.3f).rotateY(90f).scale(WALKER_SIZE), castsShadow = true, layer = 2)
                }
            }
        }
        div {
            row(); itemsCenter(); gap(12.px)
            slider(turn, range = 0f..360f, style = { flex1(); label("Turn") }) { turn = it }
            text("${turn.roundToInt()}°") { minW(48.px) }
        }
        div {
            row(); itemsCenter(); gap(12.px)
            slider(walked, range = 0f..1f, style = { id("walk"); flex1(); label("Walk") }) { walked = it }
            switch(walking, style = { id("walk-by-itself"); label("By itself") }) { walking = it }
        }
    }

    private companion object {
        // The figure is 1.8 high as Blender has it; beside the house it is a third of that.
        const val WALKER_SIZE = 0.42f

        // How far it walks past the house, and how far one cycle of its walk takes it.
        const val WALK_WAY = 3.5f
        const val WALK_CYCLE = 0.7f
    }
}

/** The models of the gallery's 3D section, built once. */
private object Village {
    val lawn = Mesh.plane(14f, 14f, rgb(0x8DBF6A), segments = 8)

    // Walls and a roof made from the outline of a gable.
    val walls: Mesh = Mesh.box(1.6f, 1f, 1.2f, rgb(0xEDE3D1))
    val roof: Mesh = Mesh().apply {
        val gable = Path().moveTo(-0.95f, 0f).lineTo(0.95f, 0f).lineTo(0f, -0.75f).close()
        add(Mesh.extrude(gable, 1.4f, rgb(0xB5523B)), Transform3D().translate(0f, 1f, 0f))
    }

    // A door and two windows on the front wall: flat rectangles, turned from lying to facing +z.
    val doorAndWindows: Mesh = Mesh().apply {
        add(Mesh.plane(0.3f, 0.55f, rgb(0x6B4A33)), Transform3D().translate(0f, 0.275f, 0.601f).rotateX(90f))
        for (x in listOf(-0.5f, 0.5f)) {
            add(Mesh.plane(0.3f, 0.28f, rgb(0x9CC7F0)), Transform3D().translate(x, 0.55f, 0.601f).rotateX(90f))
        }
    }

    val tree: Mesh = Mesh().apply {
        add(Mesh.cylinder(0.09f, 0.5f, rgb(0x7A5634), segments = 8))
        add(Mesh.cone(0.45f, 1.1f, rgb(0x3E8E4C), segments = 12), Transform3D().translate(0f, 0.45f, 0f))
        add(Mesh.cone(0.34f, 0.8f, rgb(0x4CA35A), segments = 12), Transform3D().translate(0f, 1.05f, 0f))
    }
}
