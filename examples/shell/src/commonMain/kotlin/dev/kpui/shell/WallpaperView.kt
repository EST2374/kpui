package dev.kpui.shell

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The background of the monitor [screen]: the picture chosen for it if there is one, else kpui's drops in the accent's colour. */
class WallpaperView(private val model: ShellModel, private val look: Themes, private val screen: String = "", private val widgets: Boolean = false) : View() {
    /** Where a widget was taken hold of, and where it was then. */
    private var held: Pair<Point, Pair<Float, Float>>? = null

    /** A background: a picture, or the drops without one. */
    private class Ground(val picture: Wallpaper?)

    private var ground by state(Ground(model.wallpaperOn(screen)))
    /** The one before, on top until the new one is read, and then while it fades. */
    private var leaving by state<Ground?>(null)
    private var fading by state(false)
    /** How many changes there were, so that each one's fade is an animation of its own. */
    private var changes = 0
    private var change: Job? = null

    /** Whether the wallpaper before is still there, on top of the new one. */
    internal val isChanging: Boolean get() = leaving != null

    init {
        observe(model) { follow() }
    }

    private fun follow() {
        // A change halfway through another would jump: the one that fades is over in a moment, and looks again.
        if (!fading && model.wallpaperOn(screen) != ground.picture) turnTo(Ground(model.wallpaperOn(screen)))
    }

    private fun turnTo(next: Ground) {
        change?.cancel()
        // One that never came up has nothing to show; what was there before it stays.
        if (leaving == null) { leaving = ground; changes++ }
        ground = next
        change = launch {
            // Large pictures take a while, and some cannot be read at all.
            val key = next.picture?.let { model.system.picture(it.path) }?.key
            if (key != null) {
                // Perhaps only the small one from the panel, which would be a blur over the whole screen.
                val before = Kpui.images.cached(key)
                var tries = 0
                while (!Kpui.images.hasFailed(key) && tries < 300) {
                    val now = Kpui.images.cached(key)
                    // It was large enough if nothing larger is on its way once it has been drawn.
                    if (now != null && (now !== before || tries >= 4 && Kpui.images.pendingCount == 0 || tries >= 60)) break
                    delay(33)
                    tries++
                }
            }
            fading = true
            delay(FADE_MILLIS + 50L)
            leaving = null
            fading = false
            follow()
        }
    }

    override fun render(): Element = themed(look) {
        sizeFull(); overflowHidden()
        background(ground)
        leaving?.let { last ->
            div {
                id("leaving-$changes"); absolute(); inset(0.px)
                // From 1 also where the new one was there at once, and this was never drawn before.
                animate(if (fading) 0f else 1f, FADE_MILLIS, from = 1f) { opacity(it) }
                background(last)
            }
        }
        if (!widgets) return@themed
        for ((widget, at) in model.desktop) widget(widget, at)
        if (model.arranging) arranging()
    }

    /** What the mode is, and the way out of it; between the places the widgets have at first. */
    private fun Div.arranging() = div {
        val palette = theme.palette
        absolute(); left(0.px); right(0.px); top((windowSize().height * 0.62f).px); row(); justifyCenter()
        div {
            id("arranging"); row(); itemsCenter(); gap(14.px); pl(18.px); pr(8.px); py(8.px); drop(18f)
            bg(palette.window); border(1.px, palette.border); textColor(palette.text); textSize(14.px)
            text("Drag the widgets where they should be")
            button("Done", ButtonVariant.Primary) { id("arranged"); onClick { model.arrangeWidgets(false) } }
        }
    }

    private fun Div.background(which: Ground) {
        val dark = theme.isDark
        val accent = theme.palette.accent
        val picture = which.picture?.let { model.system.picture(it.path) }
        if (picture != null) {
            img(picture) { absolute(); inset(0.px) }
        } else div {
            absolute(); inset(0.px); overflowHidden()
            val ground = theme.palette.window
            bg(linearGradient(60f, ground.mix(accent, 0.02f), ground.mix(accent, if (dark) 0.11f else 0.14f)))
            // Large drops that run out of the lower right corner.
            for ((index, size) in listOf(900f, 640f, 400f).withIndex()) div {
                absolute(); right((-120f + index * 60f).px); bottom((-200f + index * 70f).px)
                size(size.px); drop(size * 0.32f)
                bg(accent.withAlpha(if (dark) 0.07f + index * 0.03f else 0.10f + index * 0.04f))
            }
        }
    }

    private fun Div.widget(which: DesktopWidget, at: Pair<Float, Float>) {
        val size = windowSize()
        val media = model.media
        val weather = model.weather
        val arranging = model.arranging
        // Nothing to show is nothing at all, not an empty box; but its place can be chosen.
        val empty = which == DesktopWidget.Media && media == null || which == DesktopWidget.Weather && weather == null
        if (empty && !arranging) return
        div {
            val palette = theme.palette
            id("desktop-${which.name}"); placeWidget(which, at, size)
            textColor(palette.text); textSize(14.px)
            if (arranging) {
                cursor(Cursor.Grab); shadow(palette.accent, blur = 0.px, spread = 2.px); drop(20f)
                onMouseDown { held = it.position to at }
                onMouseMove { event ->
                    val (from, was) = held ?: return@onMouseMove
                    if (event.isDragging) model.move(which, moved(was, event.position.x - from.x, event.position.y - from.y, size.width, size.height))
                }
                onMouseUp { if (held != null) { held = null; model.saveDesktop() } }
                onPressCancel { held = null }
            } else {
                held = null
                // The bar shows it: this surface has no keyboard for Escape, and does not see a press anywhere else.
                onContextMenu { model.openWidgetMenu(which, screen) }
            }
            if (empty) {
                row(); center(); bg(palette.window.withAlpha(0.85f)); text(which.label)
                return@div
            }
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

/** Puts this where the widget [which] is on a screen of [size], its middle [at] these shares of it. */
internal fun Div.placeWidget(which: DesktopWidget, at: Pair<Float, Float>, size: Size) {
    val (width, height) = when (which) {
        DesktopWidget.Clock -> 420f to 150f
        DesktopWidget.Weather -> 260f to 72f
        DesktopWidget.Media -> 360f to 72f
    }
    absolute(); w(width.px); h(height.px)
    left((at.first * size.width - width / 2).px); top((at.second * size.height - height / 2).px)
}

/** How long one wallpaper takes to fade into the next. */
internal const val FADE_MILLIS = 600
