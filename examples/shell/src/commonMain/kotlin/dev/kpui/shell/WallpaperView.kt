package dev.kpui.shell

import dev.kpui.*

/** The background of the monitor [screen]: the picture chosen for it if there is one, else kpui's drops in the accent's colour. */
class WallpaperView(private val model: ShellModel, private val look: Themes, private val screen: String = "", private val widgets: Boolean = false) : View() {
    /** Where a widget was taken hold of, and where it was then. */
    private var held: Pair<Point, Pair<Float, Float>>? = null

    override fun render(): Element = themed(look) {
        val dark = theme.isDark
        val accent = theme.palette.accent
        sizeFull(); overflowHidden()
        val picture = model.wallpaperOn(screen)?.let { model.system.picture(it.path) }
        if (picture != null) {
            img(picture) { sizeFull() }
        } else {
            val ground = theme.palette.window
            bg(linearGradient(60f, ground.mix(accent, 0.02f), ground.mix(accent, if (dark) 0.11f else 0.14f)))
            // Large drops that run out of the lower right corner.
            for ((index, size) in listOf(900f, 640f, 400f).withIndex()) div {
                absolute(); right((-120f + index * 60f).px); bottom((-200f + index * 70f).px)
                size(size.px); drop(size * 0.32f)
                bg(accent.withAlpha(if (dark) 0.07f + index * 0.03f else 0.10f + index * 0.04f))
            }
        }
        if (widgets) for ((widget, at) in model.desktop) widget(widget, at)
    }

    private fun Div.widget(which: DesktopWidget, at: Pair<Float, Float>) {
        val screen = windowSize()
        val (width, height) = when (which) {
            DesktopWidget.Clock -> 420f to 150f
            DesktopWidget.Weather -> 260f to 72f
            DesktopWidget.Media -> 360f to 72f
        }
        val media = model.media
        val weather = model.weather
        // Nothing to show is nothing at all, not an empty box.
        if (which == DesktopWidget.Media && media == null || which == DesktopWidget.Weather && weather == null) return
        div {
            val palette = theme.palette
            id("desktop-${which.name}"); absolute(); w(width.px); h(height.px); cursor(Cursor.Grab)
            left((at.first * screen.width - width / 2).px); top((at.second * screen.height - height / 2).px)
            textColor(palette.text); textSize(14.px)
            onMouseDown { held = it.position to at }
            onMouseMove { event ->
                val (from, was) = held ?: return@onMouseMove
                if (event.isDragging) model.move(which, moved(was, event.position.x - from.x, event.position.y - from.y, screen.width, screen.height))
            }
            onMouseUp { if (held != null) { held = null; model.saveDesktop() } }
            onPressCancel { held = null }
            if (which == DesktopWidget.Clock) {
                val now = model.clock
                col(); itemsCenter(); justifyCenter()
                text(now.time) { size(96.px); weight(FontWeight.Light); lineHeight(1.05f) }
                text("${WEEKDAYS[now.weekday]}, ${now.day} ${MONTHS[now.month - 1]}") { size(18.px) }
                return@div
            }
            row(); itemsCenter(); gap(14.px); px(14.px); drop(20f); bg(palette.window.withAlpha(0.85f)); border(1.px, palette.border.withAlpha(0.7f))
            if (which == DesktopWidget.Weather && weather != null) {
                icon(weatherIcon(weather.code, weather.day)) { size(36.px); stroke(1.4f); color(palette.accent) }
                div { col(); flex1(); minW(0.px); text("${weather.temperature} °C, ${weatherText(weather.code).lowercase()}") { weight(FontWeight.Medium); ellipsis() }; muted(weather.place) { ellipsis() } }
            }
            if (which == DesktopWidget.Media && media != null) {
                picture(model.system, media.art, media.title, 46f)
                div { col(); flex1(); minW(0.px); text(media.title) { weight(FontWeight.Medium); ellipsis() }; muted(media.artist) { ellipsis() } }
                iconButton(if (media.playing) ShellIcons.Pause else ShellIcons.Play, if (media.playing) "Pause" else "Play", filled = true) { id("desktop play"); onClick { model.media(MediaCommand.PlayPause) } }
                iconButton(ShellIcons.Next, "Next", filled = true) { id("desktop next"); onClick { model.media(MediaCommand.Next) } }
            }
        }
    }
}
