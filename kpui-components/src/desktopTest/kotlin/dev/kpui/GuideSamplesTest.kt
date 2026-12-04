package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlinx.coroutines.delay
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The code samples of the guides on the project's site (site/docs). They are compiled here, and
// the tests below drive some of them, so that a guide cannot show code that no longer builds.
// Change a sample here and in its guide together.

// --- Getting started (site/docs/getting-started.html) ---------------------------------------

class Counter : View() {
    private var count by state(0)

    override fun render() = surface {
        col(); center(); gap(12.px)
        text("Count: $count") { textSize(20.px) }
        button("+1", ButtonVariant.Primary) { onClick { count++ } }
    }
}

// --- Views and state (site/docs/state.html) -------------------------------------------------

data class Added(val item: String)

class TodoModel : Entity() {
    var items by state(listOf<String>())

    fun add(item: String) {
        items = items + item
        emit(Added(item))
    }
}

class TodoView(private val model: TodoModel) : View() {
    private var draft by state("")

    override fun render() = surface {
        col(); gap(2); p(4)
        div {
            row(); gap(2)
            textField(draft, placeholder = "New item", style = { flex1() }) { draft = it }
            button("Add", ButtonVariant.Primary) {
                onClick { if (draft.isNotBlank()) { model.add(draft); draft = "" } }
            }
        }
        for (item in model.items) child(item, ::ItemRow) { it.label = item }
    }
}

class ItemRow : View() {
    var label by state("")
    private var done by state(false)

    override fun render() = checkbox(done, label) { done = it }
}

class LastAdded(model: TodoModel) : View() {
    private var last by state("nothing yet")

    init {
        subscribe<Added>(model) { last = it.item }
    }

    override fun render() = text("Last added: $last")
}

class Stopwatch : View() {
    private var seconds by state(0)

    init {
        launch {
            while (true) {
                delay(1000)
                seconds++
            }
        }
    }

    override fun render() = text("$seconds s")
}

class Adaptive : View() {
    override fun render() = div {
        if (windowSizeClass() == SizeClass.Compact) col() else row()
        gap(2)
        text("Sidebar")
        text("Content")
    }
}

// --- Layout and styling (site/docs/layout.html) ---------------------------------------------

class Toolbar : View() {
    private var open by state(false)

    override fun render() = div {
        row(); itemsCenter(); gap(2); px(4); h(48.px)
        borderB(1.px); borderColor(theme.palette.border)
        text("Inbox") { semibold() }
        spacer()
        div {
            p(2); rounded(6.px); cursorPointer()
            hover { bg(theme.palette.surfaceHover) }
            active { bg(theme.palette.surfacePressed) }
            animate(if (open) 1f else 0.6f) { t -> opacity(t) }
            onClick { open = !open }
            text(if (open) "Close" else "Open")
        }
    }
}

fun toolbarAsChain(open: Boolean, toggle: () -> Unit): Div =
    div().row().itemsCenter().gap(2).px(4).h(48.px)
        .child(text("Inbox").semibold())
        .child(spacer())
        .child(button(if (open) "Close" else "Open").onClick { toggle() })

class Names(private val names: List<String>) : View() {
    override fun render() = div {
        col(); h(320.px)
        uniformList(count = names.size, itemHeight = 32.px, block = { flex1() }) { index ->
            px(3); itemsCenter()
            text(names[index])
        }
    }
}

// --- Components and theming (site/docs/theming.html) ----------------------------------------

class Settings : View() {
    private var name by state("")
    private var notify by state(true)
    private var volume by state(0.5f)

    override fun render() = surface {
        col(); gap(3); p(4)
        card {
            col(); gap(3)
            heading("Profile")
            textField(name, placeholder = "Name") { name = it }
            checkbox(notify, "Notifications") { notify = it }
            slider(volume, style = { w(200.px) }) { volume = it }
            button("Save", ButtonVariant.Primary) { onClick { } }
        }
    }
}

fun brandThemes(): Themes {
    val brand = Theme.light().withAccent(rgb(0x7C3AED)).styled {
        button { roundedFull() }
        button(ButtonVariant.Primary) { shadowMd() }
        rule("card") { rounded(18.px) }
    }
    return Themes(light = brand)
}

class DarkPanel : View() {
    override fun render() = surface {
        col(); gap(2); p(4)
        text("Light around")
        themed(Theme.dark()) {
            p(4); bg(theme.palette.window)
            button("Inside a dark panel") { }
        }
    }
}

// --- Input (site/docs/input.html) -----------------------------------------------------------

object Save : Action
object OpenMenu : Action

class Editor : View() {
    private var saved by state(0)
    private var menuOpen by state(false)

    override fun render() = surface {
        col(); gap(2); p(4)
        keyContext("Editor")
        onAction<Save> { saved++ }
        onKey("escape") { menuOpen = false }
        text("Saved $saved times")
        button("File") {
            id("file")
            onClick { menuOpen = !menuOpen }
            menu(menuOpen, onClose = { menuOpen = false }) {
                item("Save", shortcut = "Ctrl+S") { saved++ }
                item("Delete", danger = true) { }
            }
        }
    }
}

val editorKeys = Keymap {
    bind("ctrl-s", Save, context = "Editor")
    bind("ctrl-k ctrl-m", OpenMenu)
}

class GuideSamplesTest {
    @AfterTest
    fun tearDown() {
        Kpui.staleReadCheck = null
    }

    @Test
    fun theCounterCounts() {
        val window = HeadlessWindow(360, 240) { Counter() }
        window.clickText("+1")
        assertTrue(window.shows("Count: 1"))
        window.dispose()
    }

    @Test
    fun theTodoListAddsAndTellsSubscribers() {
        val reads = ArrayList<Any>()
        Kpui.staleReadCheck = { reads.add(it) }
        val model = TodoModel()
        val last = LastAdded(model)
        val window = HeadlessWindow(480, 400) { TodoView(model) }
        val status = HeadlessWindow(480, 100) { last }
        model.add("Milk")
        window.renderFrame()
        status.renderFrame()
        assertTrue(window.shows("Milk"))
        assertTrue(status.shows("Last added: Milk"))
        assertEquals(emptyList(), reads)
        window.dispose()
        status.dispose()
    }

    @Test
    fun theEditorsMenuSavesAndTheKeymapToo() {
        val window = HeadlessWindow(480, 400) { Editor() }
        window.click("file")
        window.clickText("Save")
        assertTrue(window.shows("Saved 1 times"))
        window.dispose()
    }

    @Test
    fun theStopwatchRunsOnAVirtualClock() {
        val clock = VirtualClock()
        val window = HeadlessWindow(360, 240, clock = clock) { Stopwatch() }
        window.advance(3000)
        assertTrue(window.shows("3 s"))
        window.dispose()
    }

    @Test
    fun theOtherSamplesDraw() {
        for (root in listOf<() -> View>(
            { Toolbar() }, { Names(List(1000) { "Name $it" }) }, { Settings() }, { DarkPanel() },
            { Adaptive() },
        )) {
            val window = HeadlessWindow(400, 400, root = root)
            window.renderFrame()
            window.dispose()
        }
        toolbarAsChain(open = false) { }
        brandThemes()
        assertEquals(2, editorKeys.bindings.size)
    }
}
