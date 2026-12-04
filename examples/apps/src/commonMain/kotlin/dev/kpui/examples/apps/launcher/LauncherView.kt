package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.cover
import kotlin.math.abs
import kotlin.math.hypot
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

/** How far a finger may move before a press stops counting as a tap or a long press. */
private const val PRESS_SLOP = 10f

/** The part of a page's width a sideways swipe must cover to turn the page. */
private const val PAGE_TURN = 0.2f

/** How wide the strips at the screen's sides are that turn the page under a dragged app. */
private const val EDGE_WIDTH = 28f

/** How long a dragged app rests at the screen's side before the page turns, and turns again. */
private const val EDGE_MILLIS = 600L

/** How long a page takes to settle after a swipe. */
private const val SETTLE_MILLIS = 260

/** What a press on the launcher has turned into, once the finger moved. */
private enum class Gesture { None, PageSwipe, SwipeUp, PullDown, Drag, Ignored }

/**
 * A press in progress, kept in the view and not in state: nothing is drawn from it. The press
 * starts on an app ([app], [source]) or on a free place, in the drawer or on the home screen.
 */
private class Press(
    val window: Window,
    val start: Point,
    val app: LauncherApp?,
    val source: DragSource?,
    val inDrawer: Boolean,
    /** In the drawer: whether its list was at its top, so a pull down closes it. */
    val listAtTop: Boolean,
    /** Whether a long press here starts the edit mode: on the home screen, off any app or control. */
    val onFreePlace: Boolean,
) {
    var last = start
    var longPressed = false
    var gesture = Gesture.None
}

/**
 * A home screen for a phone: a clock, pages of apps in a grid, the dock, and an app drawer that
 * a swipe up (a drag with the mouse) or a tap on "All apps" opens, with a search field over a
 * grid of every app; a swipe down with the grid at its top, or back, closes it. A swipe sideways
 * turns the pages; the dots above the dock show where one is and turn them too.
 *
 * A long press on an app, or a right click, opens its menu: its shortcuts, onto or off the home
 * screen and the dock, the app's system page, uninstalling. Moving the finger after a long press
 * drags the app instead: onto any cell, free or not (an app there moves on to make room), into
 * the dock, onto the next page by resting at the screen's side, or onto "Remove" and "Uninstall"
 * at the top. From the drawer it carries the app onto the home screen.
 *
 * A long press on a free place starts the edit mode: the pages get an outline, apps a button
 * that takes them off, a press that moves drags an app right away, and a bar offers the
 * wallpaper, adding and removing pages, and "Done". A tap on a free place or back ends it.
 * Pages stay, empty or not, until "Remove page" takes them.
 *
 * With [systemWallpaper] the view draws no background of its own, so that an Android activity
 * with a wallpaper theme shows the user's wallpaper behind it; otherwise it paints one.
 */
class LauncherView(
    val model: LauncherModel,
    val themes: Themes = launcherThemes(),
    val systemWallpaper: Boolean = false,
) : View() {
    private var press: Press? = null
    // Set by the element a press starts on, read by the root's handler that the press reaches
    // last: an app, or a control whose long press means nothing.
    private var pressedApp: Pair<LauncherApp, DragSource>? = null
    private var pressedControl = false
    // The click that follows a long press, a drag or a swipe is not a tap.
    private var swallowClick = false
    private var longPressJob: Job? = null
    private var edgeJob: Job? = null
    private var pageWidth = 0f
    private val appsScroll = ScrollHandle()

    /** How far a sideways swipe has moved the pages, while the finger is down. */
    private var swipe by state(0f)
    private var swiping by state(false)

    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact

    override fun render(): Element = surface(themes) {
        id("launcher")
        col(); relative()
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
            when {
                model.menu != null -> model.closeMenu()
                model.drag != null -> model.cancelDrag()
                model.drawerOpen -> model.closeDrawer()
                model.editing -> model.stopEditing()
            }
        }
        // Every press ends here, after the app or control it started on has said what it is:
        // this decides between a tap, a long press, a swipe and a drag.
        onMouseDown { event -> if (event.button == MouseButton.Left) beginPress(event) else forgetPressedElement() }
        onMouseMove { event -> if (event.isDragging) movePress(event.position) }
        onMouseUp { event -> if (event.button == MouseButton.Left) endPress() }

        if (model.drawerOpen) drawer() else home()
        model.drag?.let { dragged(it) }
    }

    // -----------------------------------------------------------------------------------------
    // Home screen
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.home() = div {
        val ink = ink(model.wallpaperTone == WallpaperTone.Light)
        val width = windowSize().width
        pageWidth = width
        id("home")
        flex1(); col(); relative(); py(if (compact) 20.px else 32.px)
        // A tap on a free place ends the edit mode, as on Android's launchers.
        onClick { if (!swallowClick && model.editing) model.stopEditing() }
        // No onScrollWheel for the mouse wheel: on Android it would turn every swipe here into
        // scroll events, and the rest of the swipe would scroll the drawer that just opened
        // (FEEDBACK.md, launcher 2).

        div {
            id("clock")
            // Only as wide as the text, so a tap beside it stays a tap on the wallpaper.
            col(); itemsStart(); gap(2.px); mt(24.px); mx(if (compact) 20.px else 32.px)
            // Under the drop bar while an app is dragged.
            if (model.drag != null) opacity(0.2f)
            // The time opens the clock app, the date the calendar, as on Android's launchers.
            div {
                id("time"); cursorPointer(); active { opacity(0.6f) }
                control()
                onClick { model.openClock() }
                text(model.time) { size(72.px); weight(FontWeight.Light) }
            }
            div {
                id("date"); cursorPointer(); active { opacity(0.6f) }
                control()
                onClick { model.openCalendar() }
                text(model.date) { size(17.px); color(ink.withAlpha(0.82f)) }
            }
        }
        pager(width)
        pageDots(ink)
        if (model.editing) editBar(ink) else allApps(ink)
        dock(ink)
        model.drag?.let { dropBar(it) }
    }

    private fun ParentElement.pager(width: Float) = div {
        id("pager")
        flex1(); col(); relative(); overflowHidden(); mt(12.px)
        val pages = model.pages
        div {
            id("strip")
            // Absolute, because `left` moves nothing that is laid out in the flow (FEEDBACK.md,
            // launcher 10). The strip follows the finger while it swipes and glides to the page after.
            absolute(); top(0.px); bottom(0.px); row(); w((width * pages.size).px)
            animate(-model.page * width + swipe, if (swiping) 0 else SETTLE_MILLIS) { left(it.px) }
            for (i in pages.indices) page(i, width)
        }
        if (model.drag != null) {
            edge(-1)
            edge(1)
        }
    }

    private fun ParentElement.page(index: Int, width: Float) = div {
        id("page-$index")
        w(width.px); flexNone(); col(); px(if (compact) 8.px else 24.px); py(4.px)
        div {
            flex1(); col()
            if (model.editing) {
                rounded(24.px); border(1.px, Color.White.withAlpha(0.45f)); bg(Color.White.withAlpha(0.06f)); py(4.px)
            }
            val cells = model.pageCells(index)
            for (row in 0 until LauncherModel.ROWS) div {
                flex1(); row()
                for (column in 0 until LauncherModel.COLUMNS) {
                    val cell = row * LauncherModel.COLUMNS + column
                    cell(DropSlot.Page(index, cell), "cell-$index-$cell", cells[cell], DragSource.Home)
                        .w(Fraction(1f / LauncherModel.COLUMNS))
                }
            }
        }
    }

    /**
     * A place an app can be dropped on, a page's cell or a dock's slot, showing [content]: an
     * app, the outline of the place the dragged app would land on, or nothing.
     */
    private fun ParentElement.cell(slot: DropSlot, key: String, content: HomeCell, source: DragSource) = div {
        id(key)
        col(); itemsCenter(); justifyCenter(); minW(0.px)
        onHover { inside ->
            if (model.drag != null) if (inside) model.dragOver(slot) else model.dragOut(slot)
        }
        when (content) {
            is HomeCell.App -> appIcon(content.app, source, label = source == DragSource.Home)
            HomeCell.Landing -> landingGap(source)
            HomeCell.Free -> {}
        }
    }

    /** Where the dragged app would land: an outline of its size. */
    private fun ParentElement.landingGap(source: DragSource) = div {
        col(); itemsCenter(); gap(6.px)
        div {
            size(iconSide(source == DragSource.Home)); rounded(18.px)
            border(2.px, Color.White.withAlpha(0.7f)); bg(Color.White.withAlpha(0.12f))
        }
        if (source == DragSource.Home) div { h(15.px) }
    }

    /** A strip at the pager's side: a dragged app resting there turns the page. */
    private fun ParentElement.edge(direction: Int) = div {
        id(if (direction < 0) "edge-left" else "edge-right")
        absolute(); top(0.px); bottom(0.px); w(EDGE_WIDTH.px)
        if (direction < 0) left(0.px) else right(0.px)
        onHover { inside -> if (inside) startEdgeTurn(direction) else stopEdgeTurn() }
    }

    private fun ParentElement.pageDots(ink: Color) {
        val pages = model.pages
        if (pages.size < 2 && !model.editing) return
        div {
            id("dots")
            row(); justifyCenter(); itemsCenter(); flexNone()
            for (i in pages.indices) div {
                id("dot-$i")
                p(6.px); cursorPointer()
                control()
                onClick { model.showPage(i) }
                div {
                    size(if (i == model.page) 8.px else 6.px); roundedFull()
                    bg(ink.withAlpha(if (i == model.page) 0.95f else 0.45f))
                }
            }
        }
    }

    private fun ParentElement.allApps(ink: Color) = div {
        id("all-apps")
        col(); itemsCenter(); gap(2.px); py(6.px); cursorPointer(); flexNone()
        control()
        onClick { model.openDrawer() }
        icon(ChevronUp) { size(22.px); stroke(2.4f); color(ink.withAlpha(0.85f)) }
        text("All apps") { size(12.px); color(ink.withAlpha(0.85f)) }
    }

    private fun ParentElement.editBar(ink: Color) = div {
        id("edit-bar")
        row(); justifyCenter(); gap(8.px); py(8.px); px(if (compact) 16.px else 28.px); flexNone()
        editButton("wallpaper", "Wallpaper", WallpaperIcon, ink) { model.pickWallpaper() }
        editButton("add-page", "Add page", PlusIcon, ink) { model.addPage() }
        editButton("remove-page", "Remove page", TrashIcon, ink) { model.removePage() }
        editButton("done", "Done", CheckIcon, ink) { model.stopEditing() }
    }

    private fun ParentElement.editButton(key: String, label: String, path: String, ink: Color, action: () -> Unit) = div {
        id(key)
        flex1(); col(); itemsCenter(); gap(4.px); py(8.px); rounded(16.px); cursorPointer()
        // Dark under light text, light under dark text: it reads on a busy wallpaper too.
        bg(if (ink == Color.White) Color.Black.withAlpha(0.38f) else Color.White.withAlpha(0.5f))
        active { opacity(0.6f) }
        control()
        onClick { action() }
        icon(path) { size(20.px); stroke(2f); color(ink) }
        text(label) { size(11.px); color(ink) }
    }

    private fun ParentElement.dock(ink: Color) = div {
        id("dock")
        row(); itemsCenter(); p(12.px, 6.px); mt(8.px); mx(if (compact) 16.px else 28.px); flexNone(); minH(80.px)
        // Frosted on any wallpaper: a light one takes more white before it shows.
        rounded(28.px); bg(Color.White.withAlpha(if (ink == Color.White) 0.16f else 0.32f))
        val entries = model.dockEntries()
        val drag = model.drag
        if (entries.isEmpty() && drag == null) {
            div {
                flex1(); col(); itemsCenter()
                text("Long-press an app to add it here") { size(13.px); color(ink.withAlpha(0.7f)) }
            }
        }
        for ((i, app) in entries.withIndex()) {
            val content = if (app == null) HomeCell.Landing else HomeCell.App(app)
            cell(DropSlot.Dock(i), "dock-slot-$i", content, DragSource.Dock).flex1()
        }
        // While dragging, the dock's free room takes an app at its end.
        if (drag != null && entries.size < LauncherModel.DOCK_SIZE) {
            cell(DropSlot.Dock(entries.size), "dock-end", HomeCell.Free, DragSource.Dock).flex1().h(56.px)
        }
    }

    /** At the top while an app is dragged: where to drop it to take it off or uninstall it. */
    private fun ParentElement.dropBar(drag: AppDrag) = div {
        id("drop-bar")
        absolute(); top(0.px); left(0.px); right(0.px)
        row(); gap(12.px); p(if (compact) 20.px else 32.px)
        val fromDrawer = drag.source == DragSource.Drawer
        dropZone("drop-remove", if (fromDrawer) "Cancel" else "Remove", CloseIcon, DropSlot.Remove, drag, Color.White)
        if (drag.canUninstall) dropZone("drop-uninstall", "Uninstall", TrashIcon, DropSlot.Uninstall, drag, rgb(0xFF8A80))
    }

    private fun ParentElement.dropZone(key: String, label: String, path: String, slot: DropSlot, drag: AppDrag, ink: Color) = div {
        id(key)
        flex1(); row(); itemsCenter(); justifyCenter(); gap(8.px); h(56.px); rounded(18.px)
        val over = drag.over == slot
        bg(Color.Black.withAlpha(if (over) 0.55f else 0.35f))
        if (over) border(2.px, ink)
        onHover { inside -> if (inside) model.dragOver(slot) else model.dragOut(slot) }
        icon(path) { size(20.px); stroke(2.2f); color(ink) }
        text(label) { size(15.px); color(ink); weight(FontWeight.Medium) }
    }

    /** The dragged app under the finger, over everything. It takes no input, so the places under it do. */
    private fun ParentElement.dragged(drag: AppDrag) = div {
        val side = 64f
        absolute(); left((drag.at.x - side / 2).px); top((drag.at.y - side / 2).px)
        opacity(0.95f); rounded((side * 0.3f).px); shadow(Color.Black.withAlpha(0.45f), 18.px, offsetY = 6.px)
        appGlyph(drag.app, side.px)
    }

    // -----------------------------------------------------------------------------------------
    // App drawer
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.drawer() = div {
        id("drawer")
        flex1(); col()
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
                appIcon(app, DragSource.Drawer, label = true).apply {
                    if (compact) w(Fraction(0.25f)) else w(104.px)
                    py(10.px); px(4.px)
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // One app
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.appIcon(app: LauncherApp, source: DragSource, label: Boolean) = div {
        id(app.id)
        col(); itemsCenter(); gap(6.px); cursorPointer(); minW(0.px); maxW(Fraction(1f)); relative()
        active { opacity(0.6f) }
        onMouseDown { event ->
            // The root sees the press too and decides what it becomes.
            event.propagate()
            if (event.button == MouseButton.Left) pressedApp = app to source
        }
        // A press that turns into a scroll of the drawer ends the hover; on a touch screen that
        // is the only sign of it.
        onHover { inside -> if (!inside) cancelLongPress() }
        onClick {
            when {
                swallowClick -> swallowClick = false
                model.editing && source != DragSource.Drawer -> {}
                else -> model.open(app)
            }
        }
        onContextMenu { model.openMenu(app, it.position) }

        appGlyph(app, iconSide(label))
        if (label) {
            // In the colour of the text around it: dark on a light wallpaper, white in the drawer.
            text(app.label) { size(12.px); ellipsis(); textCenter(); maxW(Fraction(1f)) }
        }
        if (model.editing && source != DragSource.Drawer) removeBadge(app)
        val at = model.menu?.takeIf { it.first == app.id }?.second
        contextMenu(at, onClose = { model.closeMenu() }) {
            val shortcuts = model.menuShortcuts
            for (shortcut in shortcuts) item(shortcut.label) { model.startShortcut(app, shortcut) }
            if (shortcuts.isNotEmpty()) separator()
            when {
                model.isOnHome(app) -> item("Remove from home") { model.removeFromHome(app) }
                !model.isInDock(app) -> item("Add to home") { model.addToHome(app) }
            }
            when {
                model.isInDock(app) -> item("Remove from dock") { model.toggleDock(app) }
                model.dockIsFull -> item("Dock is full", enabled = false) {}
                else -> item("Add to dock") { model.toggleDock(app) }
            }
            item("App info") { model.showDetails(app) }
            if (model.menuCanUninstall) item("Uninstall", danger = true) { model.uninstall(app) }
        }
    }

    /** In the edit mode: the button at an app's corner that takes it off the home screen. */
    private fun ParentElement.removeBadge(app: LauncherApp) = div {
        id("remove")
        absolute(); top((-6).px); left((-2).px); size(24.px); roundedFull(); cursorPointer()
        col(); itemsCenter(); justifyCenter()
        bg(rgb(0x3C3C44)); border(1.5.px, Color.White.withAlpha(0.85f))
        onClick { model.removeFromHome(app) }
        icon(MinusIcon) { size(14.px); stroke(2.6f); color(Color.White) }
    }

    private fun ParentElement.appGlyph(app: LauncherApp, side: Px) {
        val image = app.icon
        if (image != null) {
            img(image) { size(side); flexNone() }
        } else {
            cover(app.label, app.hue, app.hue + 40f, side, radius = Px(side.value * 0.3f))
        }
    }

    private fun iconSide(label: Boolean): Px = if (compact || !label) 56.px else 60.px

    /** Marks a press on this element as one on a control: holding it starts no edit mode. */
    private fun Div.control() {
        onMouseDown { event ->
            event.propagate()
            pressedControl = true
        }
    }

    // -----------------------------------------------------------------------------------------
    // Presses: tap, long press, swipes and drags
    // -----------------------------------------------------------------------------------------

    private fun forgetPressedElement() {
        pressedApp = null
        pressedControl = false
    }

    private fun beginPress(event: MouseEvent) {
        cancelLongPress()
        swallowClick = false
        val app = pressedApp
        val control = pressedControl
        forgetPressedElement()
        val p = Press(
            window = event.window,
            start = event.position,
            app = app?.first,
            source = app?.second,
            inDrawer = model.drawerOpen,
            listAtTop = appsScroll.scrollY <= 0f,
            onFreePlace = app == null && !control && !model.drawerOpen,
        )
        press = p
        if (p.app != null || (p.onFreePlace && !model.editing)) startLongPress(p)
    }

    private fun startLongPress(p: Press) {
        longPressJob = launch {
            delay(LONG_PRESS_MILLIS)
            longPressJob = null
            if (press !== p || p.gesture != Gesture.None) return@launch
            p.longPressed = true
            swallowClick = true
            val app = p.app
            when {
                app == null -> model.startEditing()
                // In the edit mode a long press lifts the app at once.
                model.editing && p.source != DragSource.Drawer -> startDrag(p, app, p.last)
                else -> {
                    // Moving the finger now drags the app, even out of the drawer's list,
                    // which would otherwise take the move as a scroll.
                    p.window.holdPress()
                    model.openMenu(app, p.start)
                }
            }
        }
    }

    private fun cancelLongPress() {
        longPressJob?.cancel()
        longPressJob = null
    }

    private fun startDrag(p: Press, app: LauncherApp, at: Point) {
        p.window.holdPress()
        p.gesture = Gesture.Drag
        swallowClick = true
        model.startDrag(app, p.source ?: DragSource.Home, at)
    }

    private fun movePress(at: Point) {
        val p = press ?: return
        p.last = at
        val dx = at.x - p.start.x
        val dy = at.y - p.start.y
        when (p.gesture) {
            Gesture.Drag -> model.dragTo(at)
            Gesture.PageSwipe -> swipe = rubberBand(dx)
            Gesture.SwipeUp -> if (-dy > SWIPE_UP_DISTANCE) {
                p.gesture = Gesture.Ignored
                model.openDrawer()
            }
            Gesture.PullDown -> if (dy > SWIPE_DOWN_DISTANCE) {
                p.gesture = Gesture.Ignored
                model.closeDrawer()
            }
            Gesture.Ignored -> {}
            Gesture.None -> {
                if (hypot(dx, dy) <= PRESS_SLOP) return
                cancelLongPress()
                swallowClick = true
                val app = p.app
                when {
                    app != null && (p.longPressed || (model.editing && p.source != DragSource.Drawer)) ->
                        startDrag(p, app, at)
                    p.longPressed -> p.gesture = Gesture.Ignored
                    // In the drawer: a pull down at the list's top closes it. On a touch screen
                    // it arrives here only then; anywhere else the window scrolls the list.
                    p.inDrawer -> p.gesture = if (dy > abs(dx) && p.listAtTop) Gesture.PullDown else Gesture.Ignored
                    abs(dx) > abs(dy) -> {
                        swiping = true
                        p.gesture = Gesture.PageSwipe
                    }
                    dy < 0 && !model.editing -> p.gesture = Gesture.SwipeUp
                    else -> p.gesture = Gesture.Ignored
                }
                if (p.gesture != Gesture.Drag) movePress(at)
            }
        }
    }

    private fun endPress() {
        val p = press ?: return
        press = null
        cancelLongPress()
        stopEdgeTurn()
        when (p.gesture) {
            Gesture.Drag -> model.drop()
            Gesture.PageSwipe -> {
                val dx = p.last.x - p.start.x
                val turn = pageWidth * PAGE_TURN
                when {
                    dx < -turn -> model.showPage(model.page + 1)
                    dx > turn -> model.showPage(model.page - 1)
                }
                swiping = false
                swipe = 0f
            }
            else -> {}
        }
    }

    /** Past the first and the last page the pages follow the finger only a third of the way. */
    private fun rubberBand(dx: Float): Float {
        val atStart = model.page == 0 && dx > 0
        val atEnd = model.page == model.pages.lastIndex && dx < 0
        return if (atStart || atEnd) dx / 3f else dx
    }

    private fun startEdgeTurn(direction: Int) {
        edgeJob?.cancel()
        edgeJob = launch {
            while (model.drag != null) {
                delay(EDGE_MILLIS)
                model.dragToPage(direction)
            }
        }
    }

    private fun stopEdgeTurn() {
        edgeJob?.cancel()
        edgeJob = null
    }

    /** The text colour on the home screen: near black on a light wallpaper, white on a dark one. */
    private fun ink(dark: Boolean): Color = if (dark) rgb(0x1B1B1F) else Color.White

    private companion object {
        const val ChevronUp = "M5 15l7-7 7 7"
        const val PlusIcon = "M12 5v14M5 12h14"
        const val MinusIcon = "M6 12h12"
        const val CloseIcon = "M6 6l12 12M18 6L6 18"
        const val CheckIcon = "M5 12.5l4.5 4.5L19 7"
        const val TrashIcon = "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"
        const val WallpaperIcon = "M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4"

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
