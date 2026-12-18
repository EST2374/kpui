package dev.kpui.examples.apps.logs

import dev.kpui.*
import dev.kpui.examples.apps.phone.drop

private val logsAccent = rgb(0x2E8B57)

/** The log viewer's light and dark theme, starting in [mode]. */
fun logsThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(logsAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0xF4F4F2), surface = Color.White, text = rgb(0x111111)))
    },
    dark = Theme.dark().withAccent(logsAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0x111111), surface = rgb(0x1F1F1F)))
    },
    mode = mode,
)

/** The colour a level's mark takes; the calm ones stay grey, so that what matters stands out. */
internal fun levelColor(level: LogLevel, dark: Boolean): Color = when (level) {
    LogLevel.Trace, LogLevel.Debug -> if (dark) rgb(0x8A8A86) else rgb(0x8A8A86)
    LogLevel.Info -> if (dark) rgb(0x5CC28A) else rgb(0x2E8B57)
    LogLevel.Warn -> if (dark) rgb(0xE6B450) else rgb(0xB7791F)
    LogLevel.Error -> if (dark) rgb(0xF07167) else rgb(0xC0392B)
}

internal object LogIcons {
    const val Follow = "M12 4v13M6.5 11.5 12 17l5.5-5.5M5 20h14"
    const val Clear = "M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13"
    const val Search = "M10.5 4a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM15.5 15.5 20 20"
}

/**
 * A log viewer: thousands of lines in a list that builds only the rows in view, a filter by words
 * and by level, colours per level, the newest line kept in view while the log grows, and the
 * whole of a line below the list. The kind of tool the README says kpui is for.
 */
class LogsView(val model: LogModel, val themes: Themes = logsThemes()) : View() {
    private val list = ScrollHandle()

    /** A phone's layout; asked in `render`, so the view renders again when the window crosses a breakpoint. */
    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact

    override fun render(): Element = surface(themes) {
        val palette = theme.palette
        col(); bg(palette.window); textColor(palette.text)
        topBar()
        filterBar()
        div {
            col(); flex1(); minH(0.px); mx(12.px); mb(12.px); drop(palette.surface, 14f)
            if (model.shown.isEmpty()) {
                div {
                    flex1(); center()
                    text(if (model.total == 0) "The log is empty" else "No line matches the filter") { color(palette.textMuted) }
                }
            } else {
                lines()
            }
        }
        val selected = model.selected
        if (selected in 0 until model.total) details(model.line(selected))
    }

    private fun Div.topBar() = div {
        val palette = theme.palette
        row(); itemsCenter(); h(56.px); pl(20.px); pr(8.px); gap(4.px); flexNone()
        text(model.title) { flex1(); size(22.px); weight(FontWeight.Normal); ellipsis() }
        text(if (model.shown.size == model.total) "${model.total} lines" else "${model.shown.size} of ${model.total}") {
            size(13.px); color(palette.textMuted); pr(8.px)
        }
        iconButton("follow", LogIcons.Follow, if (model.follow) "Stop following" else "Follow the newest line", model.follow) {
            model.follow = !model.follow
            if (model.follow) {
                model.selected = -1
                list.scrollToBottom()
            }
        }
        iconButton("clear", LogIcons.Clear, "Clear", false) { model.clear() }
    }

    private fun Div.filterBar() = div {
        val palette = theme.palette
        val narrow = compact
        if (narrow) col() else row()
        gap(8.px); px(12.px); pb(10.px); flexNone()
        if (!narrow) itemsCenter()
        div {
            id("filter"); row(); minW(180.px)
            if (!narrow) flex1()
            textField(model.query, placeholder = "Filter", style = {
                flex1(); h(40.px); rounded(12.px, 4.px, 12.px, 12.px)
            }) { model.filter(it) }
        }
        // On a phone the levels are a row of their own, to be swiped through.
        div {
            row(); itemsCenter(); gap(8.px); flexNone()
            if (narrow) overflowXScroll()
            levels()
        }
    }

    private fun Div.levels() {
        val palette = theme.palette
        for (level in LogLevel.entries) {
            val on = level >= model.minLevel
            val count = model.counts[level.ordinal]
            div {
                id("level-${level.label.lowercase()}")
                row(); itemsCenter(); gap(6.px); h(32.px); px(10.px); cursorPointer(); flexNone()
                role(Role.Button); label("From ${level.label} on")
                drop(if (on) palette.surface else Color.Transparent, 10f)
                border(1.px, if (on) palette.border else palette.border.withAlpha(0.5f))
                onClick { model.showFrom(level) }
                div { size(8.px); roundedFull(); bg(levelColor(level, theme.isDark).withAlpha(if (on) 1f else 0.35f)) }
                text(level.label) { size(12.px); weight(FontWeight.Medium); color(if (on) palette.text else palette.textMuted) }
                text(count.toString()) { size(12.px); color(palette.textMuted) }
            }
        }
    }

    private fun Div.lines() {
        val palette = theme.palette
        val dark = theme.isDark
        val digits = model.total.toString().length
        val selected = model.selected
        val narrow = compact
        uniformList(model.shown.size, ROW.px, block = {
            id("log-lines"); flex1(); py(6.px)
            trackScroll(list)
            stickToBottom(model.follow)
        }) { row ->
            val line = model.shownLine(row)
            val index = model.shown[row]
            row(); itemsCenter(); gap(10.px); px(10.px); cursorPointer()
            fontFamily("monospace"); textSize(12.5.px)
            if (index == selected) bg(palette.selection) else hover { bg(palette.surfaceHover) }
            onClick { model.select(row) }
            text(line.number.toString().padStart(digits)) { color(palette.textMuted.withAlpha(0.7f)); flexNone() }
            if (line.continued) {
                div { w((if (narrow) TIME_SHORT else TIME).px); flexNone() }
                div { w(LEVEL.px); flexNone() }
            } else {
                val clock = line.time.substringAfter(' ').ifEmpty { line.time }
                text(if (narrow) clock.substringBefore('.') else clock) { w((if (narrow) TIME_SHORT else TIME).px); flexNone(); color(palette.textMuted); ellipsis() }
                text(line.level.label) {
                    w(LEVEL.px); flexNone(); weight(FontWeight.Medium); color(levelColor(line.level, dark))
                }
            }
            if (line.source.isNotEmpty() && !line.continued && !narrow) {
                text(line.source) { maxW(150.px); flexNone(); color(palette.textMuted); ellipsis() }
            }
            text(line.message) {
                flex1(); ellipsis()
                if (line.level == LogLevel.Error) color(levelColor(LogLevel.Error, dark))
                else if (line.continued) color(palette.textMuted)
            }
        }
    }

    private fun Div.details(line: LogLine) = div {
        val palette = theme.palette
        id("line-details")
        col(); gap(6.px); mx(12.px); mb(12.px); p(14.px); flexNone(); maxH(220.px)
        drop(palette.surface, 14f)
        div {
            row(); itemsCenter(); gap(10.px)
            text("Line ${line.number}") { weight(FontWeight.Medium) }
            text(line.level.label) { size(12.px); weight(FontWeight.Medium); color(levelColor(line.level, theme.isDark)) }
            if (line.source.isNotEmpty()) text(line.source) { size(12.px); color(palette.textMuted) }
            div { flex1() }
            text(line.time) { size(12.px); color(palette.textMuted) }
        }
        div {
            overflowYScroll(); minH(0.px)
            selectableText(line.raw) { fontFamily("monospace"); textSize(12.5.px) }
        }
    }

    private fun Div.iconButton(key: String, path: String, label: String, active: Boolean, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); size(44.px); center(); roundedFull(); cursorPointer(); flexNone()
        role(Role.Button); label(label)
        if (active) bg(palette.accent.withAlpha(0.14f))
        hover { bg(palette.surfaceHover) }
        onClick { onTap() }
        icon(path) { size(22.px); stroke(1.8f); color(if (active) palette.accent else palette.text) }
    }

    private companion object {
        const val ROW = 24f
        const val TIME = 92f
        const val TIME_SHORT = 68f
        const val LEVEL = 44f
    }
}
