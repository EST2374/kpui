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
        "sliders" to ::SlidersDemo,
        "text-field" to ::TextFieldDemo,
        "containers" to ::ContainersDemo,
        "dialogs" to ::DialogsDemo,
        "menus" to ::MenusDemo,
        "command-palette" to ::CommandPaletteDemo,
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
        caption("Drawn by kpui with WebGPU, in this canvas")
    }
}
