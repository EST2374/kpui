package dev.kpui.shell

import dev.kpui.*

/** The pictures in the wallpaper folder; a click makes one the background, of one monitor or of all. Another folder is looked for in its place. */
class WallpaperPanel(private val model: ShellModel) : View() {
    /** The monitor to choose for, null for all of them. */
    private var chosenScreen by state<String?>(null)

    /** What is typed as a folder, null while it is the one that shows. */
    private var typed by state<String?>(null)

    override fun render(): Element = model.browsing?.let(::browser) ?: div {
        val screen = chosenScreen?.takeIf { name -> model.screens.size > 1 && model.screens.any { it.name == name } }
        val current = if (screen == null) model.wallpaper else model.wallpaperOn(screen)
        // Takes the keyboard itself, or the first button would look chosen.
        col(); gap(12.px); p(14.px); w(560.px); autoFocus()
        title("Wallpapers") {
            if (model.wallpapers.size > 1) iconButton(ShellIcons.Shuffle, "Random") {
                id("random"); onClick { model.nextWallpaper(screen) }
            }
        }
        if (model.screens.size > 1) segmentedButton(listOf(null) + model.screens.map { it.name }, screen, label = { it ?: "All monitors" }, style = { id("wallpaper screen"); wFull() }) { chosenScreen = it }
        if (model.wallpapers.isEmpty()) nothing(ShellIcons.Picture, if (model.wallpaperFolder.isEmpty()) "No folder with wallpapers" else "No pictures in this folder")
        div {
            // Room at the right for the scrollbar, which would lie on the last column.
            id("wallpapers"); grid(); gridCols(3); gap(8.px); maxH(420.px); pr(10.px); overflowYScroll()
            for (wallpaper in model.wallpapers) div {
                val palette = theme.palette
                val shown = wallpaper == current
                id(wallpaper.path); col(); gap(4.px); p(4.px); drop(14f); minW(0.px); cursorPointer(); role(Role.Button); label(wallpaper.name)
                if (shown) bg(palette.accent.withAlpha(0.35f)) else hover { bg(palette.surface) }
                val request = model.system.wallpaper(wallpaper.path)
                if (request != null) img(request) { wFull(); h(98.px); drop(11f); overflowHidden(); bg(palette.surface) }
                else div { h(98.px); drop(11f); bg(palette.surfaceHover) }
                muted(wallpaper.name) { size(11.px); ellipsis() }
                onClick { model.chooseWallpaper(wallpaper, screen) }
            }
        }
        if (model.wallpapers.size > 1) div {
            row(); itemsCenter(); gap(10.px)
            text("Another one after minutes") { flex1() }
            segmentedButton(WALLPAPER_MINUTES, model.wallpaperMinutes, label = { if (it == 0) "Off" else "$it" }, style = { id("wallpaper minutes"); label("Another one after minutes"); w(260.px) }) { model.changeWallpaperEvery(it) }
        }
        div {
            row(); itemsCenter(); gap(10.px)
            icon(ShellIcons.Folder) { size(18.px); stroke(1.6f); color(theme.palette.textMuted) }
            muted(model.wallpaperFolder.ifEmpty { "No folder" }) { flex1(); minW(0.px); ellipsis() }
            if (model.ownFolder) button("The usual one", ButtonVariant.Ghost) { id("usual folder"); onClick { model.takeWallpapersFrom(null) } }
            button("Another folder") { id("another folder"); onClick { typed = null; model.browse() } }
        }
    }

    /** Looks for a folder: into those in it, up, or where the path that is typed leads. */
    private fun browser(at: Folder): Div = div {
        val palette = theme.palette
        fun go(path: String) { typed = null; model.browse(path) }
        id("browser"); col(); gap(12.px); p(14.px); w(560.px); autoFocus()
        title("Folder for wallpapers")
        div {
            row(); itemsCenter(); gap(8.px)
            iconButton(ShellIcons.Up, "Folder above", enabled = at.above != null) { id("folder above"); onClick { at.above?.let(::go) } }
            // Enter leaves what was typed in the field: it may lead nowhere, and is there to be corrected.
            textField(typed ?: at.path, placeholder = "~/Pictures", style = {
                id("folder path"); flex1(); minW(0.px); label("Folder"); onSubmit { typed?.let(model::browse) }
                if (model.noFolder && typed != null) border(1.px, palette.danger)
            }) { typed = it }
        }
        if (model.noFolder && typed != null) text("There is no such folder") { size(12.px); color(palette.danger) }
        if (at.folders.isEmpty()) nothing(ShellIcons.Folder, "No folders in it")
        else div {
            id("folders"); col(); gap(2.px); maxH(330.px); overflowYScroll()
            for (name in at.folders) div {
                id("folder-$name"); row(); itemsCenter(); gap(10.px); px(10.px); py(7.px); drop(10f); flexNone(); cursorPointer(); focusable(); role(Role.Button); label(name)
                hover { bg(palette.surface) }
                focusVisible { bg(palette.surface) }
                icon(ShellIcons.Folder) { size(18.px); stroke(1.6f); color(palette.accent) }
                text(name) { flex1(); minW(0.px); ellipsis() }
                onClick { go(at.inside(name)) }
            }
        }
        div {
            row(); itemsCenter(); gap(8.px)
            muted(when (at.pictures) { 0 -> "No pictures in this folder"; 1 -> "One picture in this folder"; else -> "${at.pictures} pictures in this folder" }) { flex1() }
            button("Cancel") { id("folder cancel"); onClick { model.stopBrowsing() } }
            button("Use this folder", ButtonVariant.Primary, enabled = at.pictures > 0) { id("folder use"); onClick { model.takeWallpapersFrom(at.path) } }
        }
    }
}

/** What was copied, newest first; a click copies it again. */
class ClipboardPanel(private val model: ShellModel) : View() {
    private var query by state("")

    // Whether the panel asks before it forgets everything: in its title, since a dialog would stand
    // in the middle of the screen, far from the panel.
    private var clearing by state(false)

    init {
        observe(model) {
            if (it.panel != Panel.Clipboard) {
                if (query.isNotEmpty()) query = ""
                if (clearing) clearing = false
            }
        }
    }

    override fun render(): Element {
        val palette = theme.palette
        val found = model.clips.filter { query.isBlank() || it.text.contains(query.trim(), ignoreCase = true) }
        return div {
            col(); gap(10.px); p(14.px); w(400.px)
            if (model.clips.isEmpty()) autoFocus()
            title("Clipboard") {
                if (model.clips.isEmpty()) return@title
                if (!clearing) iconButton(ShellIcons.Trash, "Clear") { id("clear clipboard"); onClick { clearing = true } }
                else {
                    button("Keep") { id("keep clipboard"); onClick { clearing = false } }
                    button("Forget all", ButtonVariant.Danger) { id("clear clipboard for good"); onClick { clearing = false; model.clearClips() } }
                }
            }
            // The keyboard goes to the search, not to the button before it.
            if (model.clips.isNotEmpty()) searchField(query, placeholder = "Search what was copied", onSubmit = { found.firstOrNull()?.let(model::copy) }, field = { autoFocus() }) { query = it }
            if (found.isEmpty()) nothing(ShellIcons.Clipboard, if (query.isBlank()) "Nothing copied yet" else "Nothing found")
            div {
                id("clips"); col(); gap(6.px); maxH(420.px); overflowYScroll()
                for ((index, clip) in found.withIndex()) div {
                    id("clip-$index"); row(); itemsCenter(); gap(8.px); pl(12.px); pr(4.px); py(6.px); drop(12f); flexNone()
                    bg(palette.surface); hover { bg(palette.surfaceHover) }; cursorPointer(); role(Role.Button)
                    val request = clip.picture?.let { model.system.picture(it, PictureKind.Passing) }
                    if (request != null) div { flex1(); img(request) { w(160.px); h(84.px); fit(ObjectFit.Contain) } }
                    else text(clip.text.trim()) { flex1(); minW(0.px); maxLines(3); size(12.px) }
                    iconButton(Icons.Close, "Forget") { id("forget-$index"); size(26.px); p(6.px); onClick { model.forget(clip) } }
                    onClick { model.copy(clip) }
                }
            }
        }
    }
}

/** Ends the session one way or another: by click, or by the number keys. What loses work asks once more. */
class SessionPanel(private val model: ShellModel) : View() {
    private var asked by state<SessionAction?>(null)

    init {
        observe(model) { if (it.panel != Panel.Session && asked != null) asked = null }
    }

    private fun choose(action: SessionAction) {
        if (action.sure && asked != action) asked = action else model.session(action)
    }

    override fun render(): Element = div {
        row(); gap(8.px); p(12.px); focusable(); autoFocus()
        onKeyDown { event ->
            val action = event.key.toIntOrNull()?.let { SessionAction.entries.getOrNull(it - 1) }
            if (action != null) choose(action) else event.propagate()
        }
        for (action in SessionAction.entries) div {
            val palette = theme.palette
            val sure = asked == action
            id("session-${action.name}"); col(); center(); gap(8.px); size(104.px, 92.px); drop(16f); cursorPointer(); role(Role.Button); label(action.label)
            if (sure) { bg(palette.danger); textColor(Color.White) } else { bg(palette.surface); hover { bg(palette.surfaceHover) } }
            icon(
                when (action) {
                    SessionAction.Lock -> ShellIcons.Lock
                    SessionAction.LogOut -> ShellIcons.LogOut
                    SessionAction.Suspend -> ShellIcons.Moon
                    SessionAction.Reboot -> ShellIcons.Restart
                    SessionAction.ShutDown -> ShellIcons.Power
                },
            ) { size(22.px); stroke(1.8f) }
            text(if (sure) "Really?" else action.label) { size(12.px) }
            text("${action.ordinal + 1}") { absolute(); top(6.px); left(10.px); size(10.px); opacity(0.6f) }
            onClick { choose(action) }
        }
    }
}

/** A panel's name with what can be done to all of it at the right. */
fun ParentElement.title(name: String, block: Div.() -> Unit = {}): Div = div {
    row(); itemsCenter(); gap(4.px); h(32.px); flexNone()
    text(name) { size(16.px); weight(FontWeight.Medium); flex1() }
    block()
}

/**
 * Size, rate, scale, place and rotation of each monitor. Changes are collected until Apply writes
 * them to Hyprland's configuration, or elsewhere makes them while the compositor runs; then the new picture has to be confirmed, or the old one
 * comes back: a mode the screen cannot show must not lock anybody out.
 */
class MonitorPanel(private val model: ShellModel) : View() {
    private var chosen by state<String?>(null)
    private var openField by state<String?>(null)
    private var changed by state<Map<String, MonitorRule>>(emptyMap())

    init {
        observe(model) { if (it.panel != Panel.Monitors && it.confirmSeconds == 0) { if (changed.isNotEmpty()) changed = emptyMap(); if (openField != null) openField = null } }
    }

    private fun rule(monitor: Monitor): MonitorRule =
        changed[monitor.name] ?: model.monitorRules.find { it.output == monitor.name } ?: ruleOf(monitor)

    private fun set(monitor: Monitor, key: String, value: String?) { changed = changed + (monitor.name to rule(monitor).with(key, value)) }

    override fun render(): Element = div {
        val palette = theme.palette
        col(); gap(12.px); p(14.px); w(420.px); autoFocus()
        title("Monitors")
        val monitor = model.monitors.find { it.name == chosen } ?: model.monitors.firstOrNull()
        if (monitor == null) { nothing(ShellIcons.Monitor, model.monitorTrouble.ifEmpty { "No monitors found" }); return@div }
        div {
            row(); gap(8.px)
            for (each in model.monitors) toggle("monitor-${each.name}", ShellIcons.Monitor, each.name, each == monitor) { chosen = each.name }
        }
        muted(listOf(monitor.description, "${monitor.width}×${monitor.height}", "${fixed(monitor.rate)} Hz").filter { it.isNotBlank() }.joinToString(" · ")) { ellipsis() }
        val rule = rule(monitor)
        val mode = rule.fields["mode"].orEmpty()
        val size = mode.substringBefore('@')
        val rates = monitor.sizes.find { it.first == size }?.second.orEmpty()
        val off = rule.fields["disabled"] == "true"
        box {
            // The last monitor that is on stays on.
            val others = model.monitors.any { it != monitor && !it.disabled && changed[it.name]?.fields?.get("disabled") != "true" }
            switchRow("enabled", "Enabled", !off, enabled = off || others) { set(monitor, "disabled", if (off) null else "true") }
            choice("Resolution", monitor.sizes.map { it.first } + "preferred", size) { to ->
                val rate = monitor.sizes.find { it.first == to }?.second?.firstOrNull()
                set(monitor, "mode", if (rate.isNullOrEmpty()) to else "$to@$rate")
            }
            if (rates.isNotEmpty()) choice("Refresh rate", rates, mode.substringAfter('@', "")) { set(monitor, "mode", "$size@$it") }
            choice("Scale", listOf("auto", "1", "1.25", "1.5", "1.6", "1.75", "2", "2.5", "3"), rule.fields["scale"] ?: "auto") { set(monitor, "scale", it) }
            choice("Position", listOf("auto", "auto-left", "auto-right", "auto-up", "auto-down", "0x0"), rule.fields["position"] ?: "auto") { set(monitor, "position", it) }
            choice("Rotation", ROTATIONS, ROTATIONS.getOrNull(rule.fields["transform"]?.toIntOrNull() ?: 0) ?: ROTATIONS[0]) {
                set(monitor, "transform", ROTATIONS.indexOf(it).takeIf { turn -> turn > 0 }?.toString())
            }
            val rest = model.monitors.filter { it != monitor }.map { it.name }
            if (rest.isNotEmpty()) choice("Mirror", listOf(NONE) + rest, rule.fields["mirror"] ?: NONE) { set(monitor, "mirror", it.takeIf { to -> to != NONE }) }
            val vrr = rule.fields["vrr"] == "1"
            switchRow("vrr", "Variable refresh rate", vrr) { set(monitor, "vrr", if (vrr) null else "1") }
        }
        if (model.monitorNote.isNotEmpty()) muted(model.monitorNote)
        if (model.monitorTrouble.isNotEmpty()) text(model.monitorTrouble) { size(12.px); color(palette.danger) }
        div {
            row(); itemsCenter(); gap(8.px); justifyEnd()
            if (model.confirmSeconds > 0) {
                muted("Back in ${model.confirmSeconds} s") { flex1() }
                button("Revert") { id("revert"); onClick { changed = emptyMap(); model.system.keepMonitors(false) } }
                button("Keep", ButtonVariant.Primary) { id("keep"); onClick { changed = emptyMap(); model.system.keepMonitors(true) } }
            } else {
                button("Discard", enabled = changed.isNotEmpty()) { id("discard"); onClick { changed = emptyMap() } }
                button("Apply", ButtonVariant.Primary, enabled = changed.isNotEmpty()) {
                    id("apply")
                    onClick {
                        val known = model.monitorRules.map { it.output }
                        model.system.applyMonitors(model.monitorRules.map { changed[it.output] ?: it } + changed.filterKeys { it !in known }.values)
                    }
                }
            }
        }
    }

    private fun Div.choice(name: String, options: List<String>, value: String, onChange: (String) -> Unit) = div {
        row(); itemsCenter(); gap(10.px)
        text(name) { flex1() }
        // What the file says may be none of the usual values.
        val all = if (value in options || value.isEmpty()) options else listOf(value) + options
        select(all, value, open = openField == name, onOpenChange = { openField = if (it) name else null }, name = name, style = { id(name); w(200.px) }, onChange = onChange)
    }

    private companion object {
        const val NONE = "None"
        val ROTATIONS = listOf("Normal", "90°", "180°", "270°", "Flipped", "Flipped 90°", "Flipped 180°", "Flipped 270°")
    }
}
