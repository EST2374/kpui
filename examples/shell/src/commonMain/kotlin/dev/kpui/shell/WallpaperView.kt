package dev.kpui.shell

import dev.kpui.*
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The background of the monitor [screen]: the picture chosen for it if there is one, else kpui's drops in the accent's colour. */
class WallpaperView(private val model: ShellModel, private val look: Themes, private val screen: String = "", private val widgets: Boolean = false) : View() {
    /** Where a widget was taken hold of, and where it was then. */
    private var held: Pair<Point, Pair<Float, Float>>? = null

    /** A background: [picture] read as [image] for a screen of [width] by [height] pixels, or the drops without one or where it cannot be read. */
    private class Ground(val picture: Wallpaper?, val image: Image? = null, val width: Int = 0, val height: Int = 0)

    /** Null until the first one is read. */
    private var ground by state(if (model.wallpaperOn(screen) == null) Ground(null) else null)
    /** The one before, on top while it fades. */
    private var leaving by state<Ground?>(null)
    private var fading by state(false)
    /** How many changes there were, so that each one's fade is an animation of its own. */
    private var changes = 0
    private var change: Job? = null

    /** The screen in its own pixels, which pictures are read for. Known once it is drawn. */
    private var width = 0
    private var height = 0

    /** Whether another wallpaper is being read, or fades in. */
    internal val isChanging: Boolean get() = change != null

    init {
        model.wallpaperIsDrawn(screen, true)
        observe(model) { follow() }
    }

    override fun release() {
        model.wallpaperIsDrawn(screen, false)
        super.release()
    }

    /** Goes to the wallpaper that is chosen now, one change after the other: one halfway through another would jump. */
    private fun follow() {
        if (change != null || width == 0) return
        val there = ground
        val chosen = model.wallpaperOn(screen)
        if (there != null && there.picture == chosen && (chosen == null || there.width == width && there.height == height)) return
        change = launch {
            // Never through what the panel shows, which is small and would be a blur over the whole screen.
            val image = try { chosen?.let { model.system.wallpaper(it.path) }?.load(width, height) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val next = Ground(chosen, image, width, height)
            // The first one is there at once, and so is the same one for a screen that is larger now.
            if (there == null || there.picture == chosen) ground = next else fade(there, next)
            change = null
            follow()
            if (widgets) model.system.prepareWallpapers(width, height)
        }
    }

    private suspend fun fade(from: Ground, to: Ground) {
        changes++
        leaving = from
        ground = to
        // Large as it is, it takes the graphics card a moment, which is not to be one of the fade's.
        delay(50)
        model.wallpaperComes(to.picture, screen)
        fading = true
        delay(FADE_MILLIS + 50L)
        leaving = null
        fading = false
    }

    override fun render(): Element = themed(look) {
        sizeFull(); overflowHidden()
        val scale = Kpui.currentWindow()?.scale ?: 1f
        val size = windowSize()
        width = ceil(size.width * scale).toInt()
        height = ceil(size.height * scale).toInt()
        follow()
        ground?.let { background(it) }
        leaving?.let { last ->
            div {
                id("leaving-$changes"); absolute(); inset(0.px)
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
        if (which.image != null) img(which.image) { absolute(); inset(0.px) }
        else div {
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
        val empty = which == DesktopWidget.Media && media == null || (which == DesktopWidget.Weather || which == DesktopWidget.Scene) && weather == null ||
            which == DesktopWidget.Sound && media?.playing != true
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
            val ground = model.widgetGround
            // The wallpaper may be as light, or as dark, as the letters are.
            if (ground != WidgetGround.Full) textShadow(palette.window.withAlpha(0.8f), blur = 6.px)
            if (which == DesktopWidget.Clock) {
                val now = model.clock
                col(); itemsCenter(); justifyCenter()
                text(now.time) { size(96.px); weight(FontWeight.Light); lineHeight(1.05f) }
                text("${WEEKDAYS[now.weekday]}, ${now.day} ${MONTHS[now.month - 1]}") { size(18.px) }
                return@div
            }
            if (which == DesktopWidget.Scene) {
                child("scene", { SceneView(model, screen) })
                return@div
            }
            if (which == DesktopWidget.Animation) {
                child("animation", { AnimationView(model, screen) })
                return@div
            }
            row(); itemsCenter(); gap(14.px); px(14.px); drop(20f)
            if (ground != WidgetGround.None) { bg(palette.window.withAlpha(ground.alpha)); border(1.px, palette.border.withAlpha(ground.alpha * 0.8f)) }
            if (which == DesktopWidget.Sound) {
                if (model.soundSaves && media?.playing == true) text("The bars rest to spare the battery") { flex1(); textCenter(); size(13.px); color(if (ground == WidgetGround.None) palette.text else palette.textMuted) }
                else child("sound", { SoundView(model) })
                return@div
            }
            // Without a ground only the strongest colour is sure to be seen.
            val quiet = if (ground == WidgetGround.None) palette.text else palette.textMuted
            if (which == DesktopWidget.Weather && weather != null) {
                icon(weatherIcon(weather.code, weather.day)) { size(36.px); stroke(1.4f); color(if (ground == WidgetGround.None) palette.text else palette.accent) }
                div { col(); flex1(); minW(0.px); text("${weather.temperature} °C, ${weatherText(weather.code).lowercase()}") { weight(FontWeight.Medium); ellipsis() }; muted(weather.place) { color(quiet); ellipsis() } }
            }
            if (which == DesktopWidget.Media && media != null) {
                picture(model.system, media.art, PictureKind.Cover, media.title, 46f)
                div { col(); flex1(); minW(0.px); text(media.title) { weight(FontWeight.Medium); ellipsis() }; muted(media.artist) { color(quiet); ellipsis() } }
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
        DesktopWidget.Scene -> 520f to 300f
        DesktopWidget.Animation -> 280f to 280f
        DesktopWidget.Sound -> 360f to 110f
    }
    absolute(); w(width.px); h(height.px)
    left((at.first * size.width - width / 2).px); top((at.second * size.height - height / 2).px)
}

/** How long one wallpaper takes to fade into the next, and the colours it gives into its own. */
internal const val FADE_MILLIS = 600
