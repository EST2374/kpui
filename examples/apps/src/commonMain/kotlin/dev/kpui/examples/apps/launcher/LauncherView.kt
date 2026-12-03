package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.cover
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The launcher's look: dark, because it sits on a wallpaper, with a light blue accent. */
fun launcherThemes(): Themes {
    val dark = Theme.dark().withAccent(rgb(0x8AB4F8), onAccent = Color.Black)
    return Themes(light = dark, dark = dark, mode = ThemeMode.Dark)
}

/** How long a finger rests on an app before its menu opens, as Android's long press. */
private const val LONG_PRESS_MILLIS = 450L

/** How far a finger moves up on the home screen before the drawer opens. */
private const val SWIPE_UP_DISTANCE = 48f

/** How far a finger moves down on the drawer, with its list at the top, before it closes. */
private const val SWIPE_DOWN_DISTANCE = 64f

/** How far a finger may move before a press stops counting as a long press. */
private const val PRESS_SLOP = 10f

/**
 * A home screen for a phone: a clock, the dock, and an app drawer that a swipe up (a drag with
 * the mouse) or a tap on "All apps" opens, with a search field over a grid of every app; a swipe
 * down with the grid at its top, or back, closes it. A long press on an app, or a right click,
 * opens its menu: its shortcuts, into or out of the dock, the app's system page, uninstalling.
 *
 * With [systemWallpaper] the view draws no background of its own, so that an Android activity
 * with a wallpaper theme shows the user's wallpaper behind it; otherwise it paints one.
 */
class LauncherView(
    val model: LauncherModel,
    val themes: Themes = launcherThemes(),
    val systemWallpaper: Boolean = false,
) : View() {
    // A press in progress, not state: nothing is drawn from it.
    private var pressJob: Job? = null
    private var pressStart = Point(0f, 0f)
    private var longPressed = false
    private var swipeStartY = Float.NaN
    private var pullStartY = Float.NaN
    private val appsScroll = ScrollHandle()

    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact

    override fun render(): Element = surface(themes) {
        col()
        val lightWallpaper = model.wallpaperTone == WallpaperTone.Light
        // The drawer darkens the wallpaper, so it always has light text; the home screen
        // follows the wallpaper.
        val darkInk = lightWallpaper && !model.drawerOpen
        if (systemWallpaper) {
            val shaded = model.wallpaperTone == WallpaperTone.Unknown && !model.drawerOpen
            bg(if (shaded) Shade else Color.Transparent)
            // The wallpaper is behind the bars too: their icons follow it, as the text does.
            reportContentBehindBars(dark = !darkInk, color = Color.Transparent)
        } else {
            bg(if (lightWallpaper) LightWallpaper else DarkWallpaper)
            reportContentBehindBars(dark = !darkInk, color = if (darkInk) rgb(0xF4EDF2) else rgb(0x101018))
        }
        textColor(ink(darkInk))
        // The drawer darkens the wallpaper behind the status bar too, so the bar reads on it.
        if (model.drawerOpen) {
            if (systemWallpaper) bg(Color.Black.withAlpha(0.5f)) else bg(rgb(0x101018))
        }
        // Back closes what is open; on the home screen itself a launcher ignores it.
        onBack {
            if (model.menu != null) model.closeMenu() else if (model.drawerOpen) model.closeDrawer()
        }
        if (model.drawerOpen) drawer() else home()
    }

    // -----------------------------------------------------------------------------------------
    // Home screen
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.home() = div {
        val ink = ink(model.wallpaperTone == WallpaperTone.Light)
        id("home")
        flex1(); col(); p(if (compact) 20.px else 32.px)
        onMouseDown { swipeStartY = it.position.y }
        onMouseMove { event ->
            if (!event.isDragging || swipeStartY.isNaN()) return@onMouseMove
            if (swipeStartY - event.position.y > SWIPE_UP_DISTANCE) {
                swipeStartY = Float.NaN
                cancelLongPress()
                model.openDrawer()
            }
        }
        onMouseUp { swipeStartY = Float.NaN }
        // No onScrollWheel for the mouse wheel: on Android it would turn every swipe here into
        // scroll events, and the rest of the swipe would scroll the drawer that just opened
        // (FEEDBACK.md, launcher 2).

        div {
            id("clock")
            // Only as wide as the text, so a tap beside it stays a tap on the wallpaper.
            col(); itemsStart(); gap(2.px); mt(24.px)
            // The time opens the clock app, the date the calendar, as on Android's launchers.
            div {
                id("time"); cursorPointer(); active { opacity(0.6f) }
                onClick { model.openClock() }
                text(model.time) { size(72.px); weight(FontWeight.Light) }
            }
            div {
                id("date"); cursorPointer(); active { opacity(0.6f) }
                onClick { model.openCalendar() }
                text(model.date) { size(17.px); color(ink.withAlpha(0.82f)) }
            }
        }
        div { flex1() }
        div {
            id("all-apps")
            col(); itemsCenter(); gap(2.px); py(10.px); cursorPointer()
            onClick { model.openDrawer() }
            icon(ChevronUp) { size(22.px); stroke(2.4f); color(ink.withAlpha(0.85f)) }
            text("All apps") { size(12.px); color(ink.withAlpha(0.85f)) }
        }
        div {
            id("dock")
            row(); justifyAround(); itemsCenter(); p(12.px); mt(8.px)
            // Frosted on any wallpaper: a light one takes more white before it shows.
            rounded(28.px); bg(Color.White.withAlpha(if (ink == Color.White) 0.16f else 0.32f))
            val dock = model.dock
            if (dock.isEmpty()) {
                text("Long-press an app to add it here") { size(13.px); color(ink.withAlpha(0.7f)); py(18.px) }
            }
            for (app in dock) appIcon(app, label = false)
        }
    }

    // -----------------------------------------------------------------------------------------
    // App drawer
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.drawer() = div {
        id("drawer")
        flex1(); col()
        // A swipe down with the list at its top goes back to the home screen, as on Android's
        // launchers. On a touch screen it arrives here as a drag only then: while the list can
        // still scroll up, the window scrolls it instead. A mouse drag is checked here.
        onMouseDown { pullStartY = if (appsScroll.scrollY <= 0f) it.position.y else Float.NaN }
        onMouseMove { event ->
            if (!event.isDragging || pullStartY.isNaN()) return@onMouseMove
            if (event.position.y - pullStartY > SWIPE_DOWN_DISTANCE) {
                pullStartY = Float.NaN
                cancelLongPress()
                model.closeDrawer()
            }
        }
        onMouseUp { pullStartY = Float.NaN }
        div {
            row(); itemsCenter(); gap(8.px); p(12.px, 16.px); flexNone()
            onKey("enter") { model.launchFirstMatch() }
            textField(model.query, placeholder = "Search apps", style = {
                flex1(); h(44.px); px(18.px); roundedFull()
                bg(Color.White.withAlpha(0.14f)); border(0.px, Color.Transparent)
                textColor(Color.White); placeholderColor(Color.White.withAlpha(0.6f))
            }) { model.query = it }
        }
        val apps = model.visibleApps
        div {
            id("apps")
            trackScroll(appsScroll)
            flex1(); overflowYScroll(); row(); wrap(); p(4.px, 8.px); pb(24.px)
            if (apps.isEmpty()) {
                div {
                    flex1(); col(); itemsCenter(); py(48.px)
                    text("No apps match “${model.query.trim()}”") { color(Color.White.withAlpha(0.75f)) }
                }
            }
            for (app in apps) {
                // The whole cell takes the press, not only the icon and its label. Four to a row
                // on a phone, as many as fit on anything wider.
                appIcon(app, label = true).apply {
                    if (compact) w(Fraction(0.25f)) else w(104.px)
                    py(10.px); px(4.px)
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // One app
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.appIcon(app: LauncherApp, label: Boolean) = div {
        id(app.id)
        col(); itemsCenter(); gap(6.px); cursorPointer(); minW(0.px); maxW(Fraction(1f))
        active { opacity(0.6f) }
        onMouseDown { event ->
            // The home screen around it sees the press too: a swipe may start on an icon.
            event.propagate()
            longPressed = false
            if (event.button == MouseButton.Left) startLongPress(app, event.position)
        }
        onMouseMove { event ->
            event.propagate()
            val p = event.position
            if (event.isDragging && kotlin.math.hypot(p.x - pressStart.x, p.y - pressStart.y) > PRESS_SLOP) cancelLongPress()
        }
        onMouseUp { event ->
            event.propagate()
            cancelLongPress()
        }
        // A press that turns into a scroll ends the hover; on a touch screen that is the only sign of it.
        onHover { inside -> if (!inside) cancelLongPress() }
        onClick { if (longPressed) longPressed = false else model.open(app) }
        onContextMenu { model.openMenu(app, it.position) }

        appGlyph(app, if (compact || !label) 56.px else 60.px)
        if (label) {
            text(app.label) {
                size(12.px); ellipsis(); textCenter(); maxW(Fraction(1f))
                color(Color.White.withAlpha(0.92f))
            }
        }
        val at = model.menu?.takeIf { it.first == app.id }?.second
        contextMenu(at, onClose = { model.closeMenu() }) {
            val shortcuts = model.menuShortcuts
            for (shortcut in shortcuts) item(shortcut.label) { model.startShortcut(app, shortcut) }
            if (shortcuts.isNotEmpty()) separator()
            when {
                model.isInDock(app) -> item("Remove from dock") { model.toggleDock(app) }
                model.dockIsFull -> item("Dock is full", enabled = false) {}
                else -> item("Add to dock") { model.toggleDock(app) }
            }
            item("App info") { model.showDetails(app) }
            if (model.menuCanUninstall) item("Uninstall", danger = true) { model.uninstall(app) }
        }
    }

    private fun ParentElement.appGlyph(app: LauncherApp, side: Px) {
        val image = app.icon
        if (image != null) {
            img(image) { size(side); flexNone() }
        } else {
            cover(app.label, app.hue, app.hue + 40f, side, radius = Px(side.value * 0.3f))
        }
    }

    private fun startLongPress(app: LauncherApp, at: Point) {
        pressJob?.cancel()
        pressStart = at
        pressJob = launch {
            delay(LONG_PRESS_MILLIS)
            pressJob = null
            longPressed = true
            swipeStartY = Float.NaN
            model.openMenu(app, at)
        }
    }

    private fun cancelLongPress() {
        pressJob?.cancel()
        pressJob = null
    }

    /** The text colour on the home screen: near black on a light wallpaper, white on a dark one. */
    private fun ink(dark: Boolean): Color = if (dark) rgb(0x1B1B1F) else Color.White

    private companion object {
        const val ChevronUp = "M5 15l7-7 7 7"

        /** Darkens the top (the status bar and the clock) and the bottom (the dock) of a wallpaper of unknown tone. */
        val Shade = linearGradient(
            90f,
            0f to Color.Black.withAlpha(0.32f), 0.28f to Color.Transparent,
            0.72f to Color.Transparent, 1f to Color.Black.withAlpha(0.32f),
        )

        /** The view's own wallpapers, where there is no system one (the desktop, the tests). */
        val DarkWallpaper = linearGradient(160f, 0f to hsla(262f, 0.42f, 0.34f), 0.55f to hsla(228f, 0.48f, 0.22f), 1f to hsla(200f, 0.60f, 0.14f))
        val LightWallpaper = linearGradient(160f, 0f to hsla(330f, 0.55f, 0.90f), 0.55f to hsla(280f, 0.45f, 0.86f), 1f to hsla(210f, 0.55f, 0.84f))
    }
}
