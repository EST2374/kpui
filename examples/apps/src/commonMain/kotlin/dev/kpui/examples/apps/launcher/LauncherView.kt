package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.Follows
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.KpuiGreen
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.cover
import dev.kpui.examples.apps.Moving
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.settings.lookPage
import dev.kpui.examples.apps.settings.settingsThemes
import dev.kpui.examples.apps.whatsNew
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * The launcher's own colours. It draws on a wallpaper rather than on a theme's window, so its
 * sheets and cards are always dark with white text; these are kept here, one name each,
 * instead of being written out wherever a sheet or a chip needs them.
 */
internal object LauncherColors {
    /** The light blue accent: the selected choice, primary buttons, notices that ask for access. */
    val Accent: Color get() = AppLook.color?.dark ?: OwnAccent

    /** The accent as designed, where the user picked no colour for all apps ([AppLook]). */
    val OwnAccent = rgb(0x8AB4F8)

    /** Sheets, dialogs and the kids mode's set-up page (white text on it, 16:1). */
    val Sheet = rgb(0x202027)

    /** An open folder's card, a little lighter than a sheet so it lifts off the home screen. */
    val Folder = rgb(0x2A2A33)

    /** The round corner buttons of the edit mode (remove, settings). */
    val Badge = rgb(0x3C3C44)

    /** A soft red for messages on the dark sheets, such as a wrong PIN (10.6:1 on [Sheet]). */
    val Error = rgb(0xF2B8B5)
}

/** The launcher's look: dark, because it sits on a wallpaper, with a light blue accent. */
fun launcherThemes(): Themes {
    val dark = Theme.dark().withAccent(LauncherColors.OwnAccent, onAccent = Color.Black)
    return AppThemes(light = dark, dark = dark, mode = ThemeMode.Dark, follows = Follows.ShapeAndColour)
}

/** The narrowest a settings row's choices get, the same in every row. */
private const val CHOICES_WIDTH = 176f

/** How far a finger pulls the drawer (up from the home screen, down from the drawer), in parts of the window's height, to move it all the way. */
private const val PULL_HEIGHT = 0.4f

/** How much of the way a pull must cover for the drawer to open or close when the finger lifts. */
private const val PULL_TURN = 0.2f

/**
 * How fast, in logical pixels a second, a finger must lift for its direction to decide over
 * [PULL_TURN]: a short flick up opens the drawer, a flick back down lets it fall closed. About
 * what Android's launcher takes for a fling (half a dp a millisecond).
 */
private const val PULL_FLING = 500f

/** The shortest glide of the drawer or a page after a flick, so that it is still seen to move. */
private const val MIN_GLIDE_MILLIS = 100

/** How far the drawer slides as it glides in or out. */
private const val DRAWER_SHIFT = 72f

/** The part of the drawer's way in which the home screen fades out, before the drawer's apps fade in. */
private const val CROSSFADE = 0.35f

/** How far a finger swipes down on the home screen before the notification shade comes. */
private const val SHADE_PULL = 48f

/** How far a finger may move before a press stops counting as a tap. */
private const val PRESS_SLOP = 10f

/** The part of a page's width a sideways swipe must cover to turn the page. */
private const val PAGE_TURN = 0.15f

/** How fast a finger must leave a page, in pixels a second, for a short flick to turn it too. */
private const val PAGE_FLING = 400f

/** How wide the strips at the screen's sides are that turn the page under a dragged app. */
private const val EDGE_WIDTH = 28f

/** How long a dragged app rests at the screen's side before the page turns, and turns again. */
private const val EDGE_MILLIS = 600L

/**
 * How long a dragged app rests over another app's cell, off its icon, before the apps make room:
 * a finger on its way to the icon, to make a folder, crosses the cell's edge first.
 */
private const val REORDER_MILLIS = 300L

/** How long an app glides from its old cell to its new one when the apps on a page make room. */
private const val SHIFT_MILLIS = 260

/** How many apps an open folder shows in a row. */
private const val FOLDER_COLUMNS = 4
private const val FOLDER_ROWS = 4
// An app with its label (78) and the gap below it (16), in the folder's panel.
private const val FOLDER_ROW_HEIGHT = 94
// Room above the folder's first row inside what scrolls: a badge stands over its icon's corner,
// and the edge of the scrolling would cut it off.
private const val FOLDER_TOP = 6

/**
 * How far a widget other than the clock is inset in its band, which has a border of 1 all the
 * time, so that the widget keeps its size in the edit mode; the remove badge sits in the corner
 * of that room, beside the widget.
 */
private const val WIDGET_INSET = 14f

/** How tall a row of the drawer's grid is at least. */
private const val DRAWER_ROW = 100f

/** The same on a phone on its side, where 100 leaves two rows: an icon and its label need 80. */
private const val DRAWER_ROW_LANDSCAPE = 84f

/** How high a row of the search's other results is. */
private const val RESULT_ROW = 44f

/** What a press on the launcher has turned into, once the finger moved. */
private enum class Gesture { None, PageSwipe, DrawerSwipe, PullUp, PullDown, ShadeDown, Drag, WidgetDrag, Ignored }

/**
 * A press in progress, kept in the view and not in state: nothing is drawn from it. The press
 * starts on an app ([app], [source]), on a widget ([widget], its id) or on a free place, in the
 * drawer or on the home screen.
 */
private class Press(
    val window: Window,
    val start: Point,
    val app: LauncherApp?,
    val source: DragSource?,
    val widget: String?,
    val inDrawer: Boolean,
    /** Whether a long press here starts the edit mode: on the home screen, off any app or control. */
    val onFreePlace: Boolean,
    /**
     * Whether the press is still the launcher coming back ([LauncherModel.arriving]): it started
     * right after, or the launcher came back while it was down ([LauncherModel.arrivals]).
     */
    val arriving: Boolean,
    val arrivals: Int,
) {
    var last = start
    var longPressed = false
    var gesture = Gesture.None

    /** How far sideways the finger was when it began to swipe: the page starts from there, without a jump. */
    var slop = 0f
}

/**
 * Pages side by side, the home screen's or the drawer's, of which one shows. The strip is a view
 * of its own and so is each page on it: a finger that swipes, and the glide after it, move the
 * strip and build none of the pages again (FEEDBACK.md, launcher 236).
 */
private abstract class PageStrip : View() {
    /** How wide a page is, and how many there are. */
    var width by state(0f)
    var count by state(1)

    // The strip's left side while a finger holds it; otherwise it is, or glides, where its page shows.
    private var held by state<Float?>(null)

    // Where the last frame drew the strip, and where the finger took hold of it, as if it had not
    // been past an end.
    private var shown = 0f
    private var grabbed = 0f

    /** A finger takes hold of the strip where it is, which may be on its way to a page. */
    fun grab() {
        grabbed = when {
            shown > 0f -> shown * OVERSCROLL
            shown < end -> end + (shown - end) * OVERSCROLL
            else -> shown
        }
        held = shown
    }

    /** The finger is [dx] beside where it took hold; past the ends the strip follows a third of the way. */
    fun follow(dx: Float) {
        val at = grabbed + dx
        held = when {
            at > 0f -> at / OVERSCROLL
            at < end -> end + (at - end) / OVERSCROLL
            else -> at
        }
    }

    /**
     * The finger is gone, at [velocityX] pixels a second: the strip glides to page [page], for as
     * many milliseconds as this returns and the caller tells the model.
     */
    fun letGo(page: Int, velocityX: Float): Int {
        held = null
        val way = -page * width - shown
        return settleMillis(abs(way), if (way < 0f) -velocityX else velocityX, LauncherModel.PAGE_MILLIS)
    }

    /** Puts the strip where the finger holds it, or lets it glide to [page] in [millis]. */
    protected fun Div.slide(page: Int, millis: Int) {
        // Absolute, because `left` moves nothing that is laid out in the flow (FEEDBACK.md,
        // launcher 10).
        absolute(); top(0.px); bottom(0.px); row(); w((width * count).px)
        val at = held
        // The glide starts as if it had begun a frame ago: from rest, the frame after the finger
        // lifted would show the pages where they were, a hitch in the middle of the motion.
        val lead = LEAD_MILLIS / millis
        animate(at ?: (-page * width), if (at == null) millis else 0, { t -> Easing.EaseOut.transform(lead + (1f - lead) * t) }) {
            shown = it
            left(it.px)
        }
    }

    private val end: Float get() = -(count - 1) * width

    private companion object {
        const val OVERSCROLL = 3f

        /** A frame at 120 Hz. */
        const val LEAD_MILLIS = 8f
    }
}

/**
 * How long something a finger let go of glides over the [distance] left, in pixels, when the
 * finger moved it there at [speed] pixels a second (H12): it goes on as fast as the finger, so
 * that it does not slow down as it is let go, but never takes longer than [longest]. The glide
 * eases out, starting at three times its mean speed.
 */
private fun settleMillis(distance: Float, speed: Float, longest: Int): Int =
    if (speed <= 0f) longest else (3000f * distance / speed).toInt().coerceIn(MIN_GLIDE_MILLIS, longest)

/** A number that views read to be built again when it changes. */
private class Counter : Entity() {
    var count by state(0)
}

/**
 * A home screen for a phone: pages of apps in a grid with a clock widget, the dock, and an app
 * drawer with a search field over pages of every app, which a swipe up (a drag with the mouse) or
 * a tap on "All apps" opens. The drawer follows the finger and glides the rest of the way; a swipe
 * down or back closes it. A swipe down on the home screen pulls down the system's notifications. A swipe sideways turns the pages, of the home screen and of the drawer;
 * the dots show where one is and turn them too.
 *
 * A long press on an app, or a right click, opens its menu: its shortcuts, onto or off the home
 * screen and the dock, the app's system page, uninstalling. Moving the finger after a long press
 * drags the app instead: onto any cell, free or not (an app there moves on to make room), into
 * the dock, onto the next page by resting at the screen's side, or onto "Remove" and "Uninstall"
 * at the top. From the drawer it carries the app onto the home screen. Icons show how many
 * notifications their app has.
 *
 * A long press on a free place or on the clock starts the edit mode: the pages get an outline,
 * apps and the clock a button that takes them off, a press that moves drags an app or the clock
 * right away, and a bar offers the wallpaper, adding and removing pages, the settings and "Done".
 * A tap on a free place or back ends it. Pages stay, empty or not, until "Remove page" takes them.
 * A double tap on a free place locks the screen, where the settings turn that on.
 *
 * With [systemWallpaper] the view draws no background of its own, so that an Android activity
 * with a wallpaper theme shows the user's wallpaper behind it; otherwise it paints one.
 */
class LauncherView(
    val model: LauncherModel,
    val themes: Themes = launcherThemes(),
    val systemWallpaper: Boolean = false,
) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Launcher")
    // What the page for the shape and the colour wears; dark, as all that opens over the wallpaper.
    private val lookThemes = settingsThemes(ThemeMode.Dark)

    private var press: Press? = null
    // Set by the element a press starts on, read by the root's handler that the press reaches
    // last: an app, a widget, or a control whose long press means nothing.
    private var pressedApp: Pair<LauncherApp, DragSource>? = null
    private var pressedWidget: String? = null
    private var pressedControl = false
    // The click that follows a drag or a swipe is not a tap (the window drops the one after a
    // long press).
    private var swallowClick = false
    // How many presses in a row ended as taps on a free place of the home screen outside the
    // edit mode: a double tap locks only when both of its taps were such, and not when the
    // first one ended the edit mode.
    private var freeTaps = 0
    private var edgeJob: Job? = null
    private var edgeDirection = 0
    // The page's cell a dragged app is over, the icon in it if the app is over that, and the
    // wait before the apps there make room.
    private var hoveredSlot: DropSlot? = null
    private var hoveredIcon: DropSlot.Folder? = null
    private var reorderJob: Job? = null
    // Where the open folder's apps are scrolled to, for the mark beside them.
    private val folderScroll = ScrollHandle()
    // Each app's cell on its page as last shown, and the cell it came from, so that an app the
    // others push aside glides there instead of jumping. Keyed by app id: cells are keyed by place.
    // One map per place an icon can glide in: the home screen's pages, the dock, the drawer.
    private val shownAt = HashMap<String, IntArray>()
    private val dockShownAt = HashMap<String, IntArray>()
    private val drawerShownAt = HashMap<String, IntArray>()
    // The same for widgets: page, row and column as last shown, then the row and column they
    // glide from, so that a widget another one pushes aside glides like an app (FEEDBACK.md,
    // launcher: widgets jumped while apps glided).
    private val widgetShownAt = HashMap<String, IntArray>()
    // Counts the times the glides above ended and their old cells were forgotten: the icons are
    // built again then, without a glide, so that building them anew later starts none. An entity
    // of its own, read by the views that show icons: one of the launcher view's would build them
    // with every change of the launcher's (FEEDBACK.md, launcher 15).
    private val glidesEnded = Counter()
    private var glideJob: Job? = null
    private var overPager = false
    private var overDrawerPages = false
    // What the last frame measured, for the gestures: the window's size and the drawer's pages.
    private var pageWidth = 0f
    private var windowHeight = 0f

    // The home screen's and the drawer's contents are views of their own, kept while the launcher
    // lives and in the tree even where they do not show: a finger pulling the drawer, or the
    // drawer opening, renders only what moves them, not their apps (LAUNCHER-ROADMAP.md, drawer
    // cache).
    private val homeContent = HomeContent()
    private val drawerContent = DrawerContent()
    private val homeStrip = HomeStrip()
    private val drawerStrip = DrawerStrip()
    private val drawerPages: Int get() = drawerStrip.count

    // The drawer's page as it is shown. The model's may be past the last one: a window that
    // grew or an app that was uninstalled leaves fewer pages than when it was set, and a swipe
    // counted from there would first walk back over pages that no longer exist.
    private val drawerPage: Int get() = model.drawerPage.coerceIn(0, (drawerPages - 1).coerceAtLeast(0))

    /** Whether the settings show the list of search engines. */
    private var enginesOpen by state(false)

    /** How far a finger has pulled the drawer in (0 closed, 1 open), or -1 while none does. */
    private var pull by state(-1f)

    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact

    /**
     * A phone on its side: too short for the pages' rows over the dock, so the dock stands at
     * the side and a page shows its rows in two halves beside each other, as Samsung's launcher
     * does, where the icons and widgets keep the size they have upright.
     */
    private val landscape: Boolean
        get() {
            val size = windowSize()
            return size.width > size.height && size.height < LANDSCAPE_MAX_HEIGHT
        }

    override fun render(): Element = surface(themes) {
        id("launcher")
        col(); relative()
        val size = windowSize()
        pageWidth = size.width
        windowHeight = size.height
        val lightWallpaper = model.wallpaperTone == WallpaperTone.Light
        val drawerShown = model.drawerOpen || model.drawerMoving || pull >= 0f
        // The drawer darkens the wallpaper, so it always has light text; the home screen
        // follows the wallpaper.
        val darkInk = model.darkSigns
        if (systemWallpaper) {
            bg(Color.Transparent)
            // The wallpaper is behind the bars too: their icons follow it, as the text does.
            reportContentBehindBars(dark = !darkInk, color = Color.Transparent)
        } else {
            bg(if (lightWallpaper) LightWallpaper else DarkWallpaper)
            reportContentBehindBars(dark = !darkInk, color = if (darkInk) rgb(0xF4EDF2) else rgb(0x101018))
        }
        textColor(ink(lightWallpaper))
        // The kids mode replaces the whole launcher: none of its gestures reach the tiles.
        if (model.kids.active) {
            onBack { model.kids.closePad() }
            kidsHome()
            if (model.kids.pad != PinPad.Closed) pinPad()
            return@surface
        }
        // Back closes what is open; on the home screen itself a launcher ignores it.
        onBack {
            when {
                model.kids.pad != PinPad.Closed -> model.kids.closePad()
                model.kids.setupOpen -> model.kids.closeSetup()
                model.lookOpen -> model.closeLook()
                model.settingsOpen -> model.closeSettings()
                model.menu != null -> model.closeMenu()
                model.openFolder != null -> model.closeFolder()
                model.drag != null || model.widgetDrag != null -> model.cancelDrag()
                model.drawerOpen -> model.closeDrawer()
                model.editing -> model.stopEditing()
                else -> model.guide.back()
            }
        }
        // Every press ends here, after the app or control it started on has said what it is:
        // this decides between a tap, a swipe and a drag. The window times a finger's long
        // press; a right click is the mouse's.
        onMouseDown { event ->
            when (event.button) {
                MouseButton.Left -> beginPress(event)
                MouseButton.Right -> rightPress()
                else -> forgetPressedElement()
            }
        }
        onMouseMove { event -> if (event.isDragging) movePress(event.position) }
        onMouseUp { event -> if (event.button == MouseButton.Left) endPress(event.velocityX, event.velocityY) }
        // The system can take a finger away mid-gesture (a widget under it keeps the touch, the
        // activity pauses): without this a pull stayed half done and the home screen half faded.
        onPressCancel { endPress(cancelled = true) }
        onLongPress { event -> longPress(event) }
        onDoubleTap {
            if (freeTaps >= 2) model.doubleTapped()
            freeTaps = 0
        }

        drawerShade(drawerShown)
        home()
        drawer(drawerShown)
        model.openFolder?.let { id -> model.folders[id]?.let { folderSheet(it) } }
        model.drag?.let { dragged(it) }
        model.widgetDrag?.let { draggedWidget(it) }
        if (model.guide.step != null) firstGuide(drawerShown)
        settingsSheet()
        if (model.lookOpen) lookSheet()
        if (model.widgetPickerOpen) widgetPicker()
        if (model.lockHintShown) lockHint()
        model.pendingRemoval?.let { removalQuestion(it) }
        if (model.kids.setupOpen) kidsSetup()
        if (model.kids.pad != PinPad.Closed) pinPad()
    }

    // -----------------------------------------------------------------------------------------
    // Kids mode
    // -----------------------------------------------------------------------------------------

    /**
     * The kids mode's home screen: the time, the chosen apps as large tiles two to a row, and a
     * quiet button for the parents that asks for the PIN.
     */
    private fun ParentElement.kidsHome() = div {
        id("kids")
        // In the surface's flow, which keeps it out of the system bars already.
        flex1(); col(); gap(20.px); px(20.px); pt(24.px); pb(16.px)
        if (model.wallpaperTone != WallpaperTone.Light) textShadow(LabelShadow)
        div {
            col(); gap(2.px); flexNone()
            text(model.time) { size(56.px); weight(FontWeight.Light) }
            text(model.date) { size(16.px); opacity(0.82f) }
        }
        div {
            id("kids-tiles")
            flex1(); minH(0.px); col(); gap(14.px); overflowYScroll()
            for (pair in model.kidsApps.chunked(2)) {
                div {
                    row(); gap(14.px); flexNone()
                    for (app in pair) kidsTile(app)
                    if (pair.size == 1) div { flex1() }
                }
            }
        }
        div {
            row(); justifyEnd(); flexNone()
            div {
                id("kids-leave")
                row(); itemsCenter(); gap(6.px); px(14.px); py(8.px); roundedFull(); cursorPointer()
                bg(KidsGlass); textColor(Color.White); active { opacity(0.6f) }
                onClick { model.kids.askToLeave() }
                text("Parents") { size(13.px); opacity(0.8f) }
            }
        }
    }

    /** One app of the kids mode: a large drop-shaped tile with its icon and name. */
    private fun ParentElement.kidsTile(app: LauncherApp) = div {
        id("kids-" + app.id)
        flex1(); minW(0.px); col(); itemsCenter(); justifyCenter(); gap(12.px); py(24.px); cursorPointer()
        // Dark glass with white labels, whatever the wallpaper: Samsung's live wallpapers do
        // not say whether they are light, and dark ink on the glass would not read.
        drop(32f); bg(KidsGlass); textColor(Color.White)
        active { opacity(0.6f) }
        onClick { event -> model.open(app, event.bounds) }
        appGlyph(app, 80.px)
        text(app.label) { size(18.px); ellipsis(); textCenter(); maxW(Fraction(1f)) }
    }

    /**
     * Where a parent picks the kids mode's apps, before choosing its PIN: every app, each a row
     * that a tap turns on or off.
     */
    private fun ParentElement.kidsSetup() = div {
        id("kids-setup")
        val safe = SystemAppearance.safeArea
        absolute(); top(0.px); left(0.px); right(0.px); bottom(0.px)
        col(); gap(14.px); px(20.px); pt((20f + safe.top).px); pb((16f + safe.bottom).px)
        bg(LauncherColors.Sheet); textColor(Color.White)
        animate(1f, 200, Easing.EaseOut, from = 0f) { t -> opacity(t) }
        control()
        onClick {}
        role(Role.Dialog)
        text("Kids mode") { size(22.px); weight(FontWeight.Medium); flexNone() }
        text("Choose the apps a child may open. The home screen then shows only these, until your PIN ends it.") {
            size(14.px); color(Color.White.withAlpha(0.7f)); flexNone()
        }
        div {
            id("kids-apps")
            flex1(); minH(0.px); col(); gap(4.px); overflowYScroll()
            for (app in model.apps) {
                val on = model.kids.allows(app.id)
                div {
                    id("kids-app-" + app.id)
                    row(); itemsCenter(); gap(14.px); px(10.px); py(8.px); drop(18f); cursorPointer(); flexNone()
                    if (on) bg(KidsGreen.withAlpha(0.16f))
                    active { opacity(0.6f) }
                    onClick { model.kids.toggle(app.id) }
                    appGlyph(app, 40.px)
                    text(app.label) { size(15.px); flex1(); minW(0.px); ellipsis() }
                    div {
                        size(22.px); roundedFull(); flexNone()
                        if (on) bg(KidsGreen) else border(2.px, Color.White.withAlpha(0.4f))
                    }
                }
            }
        }
        div {
            row(); gap(8.px); justifyEnd(); flexNone()
            dialogButton("kids-cancel", "Cancel", primary = false) { model.kids.closeSetup() }
            if (model.kids.apps.isNotEmpty()) {
                dialogButton("kids-next", "Choose PIN", primary = true) { model.kids.choosePin() }
            }
        }
    }

    /** The PIN pad over everything: dots for the digits typed, a line for what went wrong, the keys. */
    private fun ParentElement.pinPad() = div {
        id("pin-pad")
        val kids = model.kids
        absolute(); top(0.px); left(0.px); right(0.px); bottom(0.px)
        col(); itemsCenter(); justifyCenter(); p(24.px)
        bg(Color.Black.withAlpha(0.6f)); textColor(Color.White)
        animate(1f, 160, Easing.EaseOut, from = 0f) { t -> opacity(t) }
        control()
        onClick { kids.closePad() }
        div {
            col(); itemsCenter(); gap(18.px); p(24.px); w(Fraction(1f)); maxW(320.px)
            drop(28f); bg(LauncherColors.Sheet)
            shadow(Color.Black.withAlpha(0.5f), 24.px)
            control()
            onClick {}
            role(Role.Dialog)
            val title = when (kids.pad) {
                PinPad.Choose -> "Choose a PIN"
                PinPad.Confirm -> "Enter the PIN again"
                else -> "Enter the parents' PIN"
            }
            text(title) { size(18.px); weight(FontWeight.Medium) }
            div {
                id("pin-dots")
                row(); gap(14.px)
                for (i in 0 until KidsMode.PIN_LENGTH) {
                    div {
                        size(14.px); roundedFull()
                        if (i < kids.entry.length) bg(Color.White) else border(2.px, Color.White.withAlpha(0.5f))
                    }
                }
            }
            text(kids.message ?: " ") { size(13.px); color(if (kids.message == null) Color.Transparent else LauncherColors.Error) }
            div {
                col(); gap(10.px); w(Fraction(1f))
                if (kids.waiting) opacity(0.35f)
                for (row in listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9))) {
                    div {
                        row(); gap(10.px)
                        for (d in row) pinKey("pin-$d", d.toString()) { kids.digit(d) }
                    }
                }
                div {
                    row(); gap(10.px)
                    pinKey("pin-cancel", "Cancel", small = true) { kids.closePad() }
                    pinKey("pin-0", "0") { kids.digit(0) }
                    pinKey("pin-erase", "Delete", small = true) { kids.erase() }
                }
            }
        }
    }

    private fun ParentElement.pinKey(key: String, label: String, small: Boolean = false, action: () -> Unit) = div {
        id(key)
        flex1(); row(); justifyCenter(); itemsCenter(); h(56.px); roundedFull(); cursorPointer()
        bg(Color.White.withAlpha(if (small) 0.04f else 0.10f)); active { opacity(0.6f) }
        onClick { action() }
        text(label) { size(if (small) 14.px else 22.px); if (!small) weight(FontWeight.Light) }
    }

    /** Asks before a minus takes something off the home screen. */
    private fun ParentElement.removalQuestion(removal: Removal) = div {
        id("removal")
        absolute(); top(0.px); left(0.px); right(0.px); bottom(0.px)
        col(); itemsCenter(); justifyCenter(); p(24.px)
        bg(Color.Black.withAlpha(0.45f))
        animate(1f, 160, Easing.EaseOut, from = 0f) { t -> opacity(t) }
        // A tap beside the card says no, as on Android's dialogs.
        control()
        onClick { model.cancelRemoval() }
        div {
            col(); gap(18.px); p(22.px); w(Fraction(1f)); maxW(340.px)
            drop(28f); bg(LauncherColors.Sheet); textColor(Color.White)
            shadow(Color.Black.withAlpha(0.5f), 24.px)
            control()
            onClick {}
            role(Role.Dialog)
            val question = when (removal) {
                is Removal.App -> "Remove ${removal.label} from the home screen?"
                is Removal.Widget -> "Remove ${removal.label} from the home screen?"
                is Removal.Page -> "Remove page ${removal.index + 1}?"
            }
            text(question) { size(18.px); weight(FontWeight.Medium) }
            if (removal is Removal.Page) {
                val (apps, widgets) = model.pageContents(removal.index)
                val parts = listOfNotNull(
                    if (apps > 0) "$apps ${if (apps == 1) "app" else "apps"}" else null,
                    if (widgets > 0) "$widgets ${if (widgets == 1) "widget" else "widgets"}" else null,
                )
                val note = when {
                    parts.isEmpty() -> "The page is empty."
                    apps > 0 -> "Its ${parts.joinToString(" and ")} leave the home screen. The apps stay installed and in All apps."
                    else -> "Its ${parts.joinToString(" and ")} leave the home screen."
                }
                text(note) { size(14.px); color(Color.White.withAlpha(0.7f)) }
            } else if (removal is Removal.App && model.isPin(removal.id)) {
                text("The shortcut is deleted; its app stays installed.") { size(14.px); color(Color.White.withAlpha(0.7f)) }
            } else if (removal is Removal.App && !model.isFolder(removal.id)) {
                text("The app stays installed and in All apps.") { size(14.px); color(Color.White.withAlpha(0.7f)) }
            }
            div {
                row(); gap(8.px); justifyEnd()
                dialogButton("removal-cancel", "Cancel", primary = false) { model.cancelRemoval() }
                dialogButton("removal-confirm", "Remove", primary = true) { model.confirmRemoval() }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Home screen
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.home() = div {
        id("home")
        // The home screen fades out in the first part of the drawer's way, the drawer's apps
        // come in the rest, so that the icons of the two never show through each other.
        animate(drawerTarget(), drawerMillis(), Easing.EaseOut) { t -> fade(1f - t / CROSSFADE) }
        // The keyboard (a folder's name being edited) covers the pages and the dock as the
        // wallpaper does: they keep the height they have without it, instead of being squeezed
        // into what is left above it.
        val keyboard = SystemAppearance.keyboardHeight
        if (keyboard > 0f) {
            flexNone(); col(); h((windowHeight - SystemAppearance.safeArea.vertical + keyboard).px)
        } else {
            flex1(); col()
        }
        // Light text gets a soft dark shadow, as on Android's launchers, so that it reads on a
        // light wallpaper too: Samsung's live wallpapers do not tell whether they are light.
        if (model.wallpaperTone != WallpaperTone.Light) textShadow(LabelShadow)
        // A tap on a free place ends the edit mode, as on Android's launchers.
        onClick { if (!swallowClick && model.editing) model.stopEditing() }
        // An element that takes clicks is read as one button, everything inside it merged into
        // its label and its apps, folders and clock lost to a screen reader: the home screen is
        // a group whose elements are read one by one.
        role(Role.None)
        child(homeContent)
    }

    /** What the home screen shows: its pages, the dots, the dock and the bars of the edit mode. */
    private inner class HomeContent : View() {
        override fun render(): Element = div { homeParts() }
    }

    private fun Div.homeParts() {
        val ink = ink(model.wallpaperTone == WallpaperTone.Light)
        flex1(); relative()
        // No onScrollWheel for the mouse wheel: on Android it would turn every swipe here into
        // scroll events, and the rest of the swipe would scroll the drawer that just opened
        // (FEEDBACK.md, launcher 2).
        // The surface keeps out of the bars and a camera's cutout: on a phone on its side they
        // are at the sides, and a page as wide as the window would reach under the dock.
        val width = windowSize().width - SystemAppearance.safeArea.horizontal
        if (landscape) {
            // The pages take the room the dock leaves at the side.
            row(); py(4.px)
            val dockWidth = LANDSCAPE_DOCK_WIDTH + 16f
            div {
                flex1(); col(); minW(0.px)
                pager(width - dockWidth, ink)
                homeDots(ink)
                if (model.editing) editBar(ink) else allApps(ink)
            }
            dock(ink)
        } else {
            col(); py(if (compact) 12.px else 24.px)
            pager(width, ink)
            homeDots(ink)
            if (model.editing) editBar(ink) else allApps(ink)
            dock(ink)
        }
        model.drag?.let { dropBar(it.source == DragSource.Drawer, it.canUninstall, it.over) }
        model.widgetDrag?.let { dropBar(fromDrawer = false, canUninstall = false, over = if (it.removing) DropSlot.Remove else null) }
    }

    private fun ParentElement.pager(width: Float, ink: Color) = div {
        id("pager")
        flex1(); col(); relative(); overflowHidden()
        // Where a dragged app is, for the strips at the sides that turn the page.
        onHover { inside -> overPager = inside }
        child("strip", { homeStrip }) {
            it.width = width
            it.count = model.pages.size
            it.ink = ink
        }
    }

    /** The home screen's pages, on the strip a swipe moves. */
    private inner class HomeStrip : PageStrip() {
        var ink by state(Color.White)

        override fun render(): Element = div {
            // Keyed by the visits, so that the first page shows at once when the launcher comes
            // back, instead of gliding there from where the user left.
            id("strip-${model.visits}")
            slide(model.page, model.pageGlideMillis)
            for (i in 0 until count) child(i, { HomePage(i) }) {
                it.width = width
                it.ink = ink
            }
        }
    }

    /** Page [index] of the home screen: built again when what it shows changes, not when it moves. */
    private inner class HomePage(private val index: Int) : View() {
        var width by state(0f)
        var ink by state(Color.White)

        override fun render(): Element = div { page(index, width, ink) }
    }

    /** The dots under the pages. A view of their own: turning a page builds only them. */
    private fun ParentElement.homeDots(ink: Color) = child("dots", { HomeDots() }) {
        it.count = model.pages.size
        it.ink = ink
        it.always = model.editing
    }

    private inner class HomeDots : View() {
        var count by state(1)
        var ink by state(Color.White)
        var always by state(false)

        override fun render(): Element =
            pageDots("dot", count, model.page, ink, always) { model.showPage(it) }
    }

    private fun Div.page(index: Int, width: Float, ink: Color) {
        id("page-$index")
        w(width.px); flexNone(); col(); relative(); py(4.px)
        if (model.editing) {
            // An outline behind the grid, which itself reaches the screen's sides: a finger
            // resting at the side, to turn the page, is over a cell.
            div {
                absolute(); top(0.px); bottom(0.px); left(8.px); right(8.px)
                rounded(24.px); border(1.px, Color.White.withAlpha(0.45f)); bg(Color.White.withAlpha(0.06f))
            }
        }
        val cells = model.pageCells(index)
        if (landscape) {
            // Both halves have room for the same number of rows, so that all rows are as high.
            val split = landscapeSplit(index)
            val slots = maxOf(split, LauncherModel.ROWS - split)
            div {
                flex1(); row(); py(4.px)
                for ((from, to) in listOf(0 to split, split to LauncherModel.ROWS)) div {
                    flex1(); col(); minW(0.px)
                    pageRows(index, from, to, cells, ink, split)
                    val empty = slots - (to - from)
                    if (empty > 0) div { grow(empty.toFloat()); basis(Px.Zero) }
                }
            }
        } else {
            div {
                flex1(); col(); py(4.px)
                pageRows(index, 0, LauncherModel.ROWS, cells, ink, LauncherModel.ROWS)
            }
        }
    }

    /**
     * Rows [from] until [to] of page [index]: rows of apps, and widgets as high as their rows.
     * [split] is the row where the second half begins on a phone on its side.
     */
    private fun ParentElement.pageRows(index: Int, from: Int, to: Int, cells: List<HomeCell>, ink: Color, split: Int) {
        val items = bandItems(index)
        var row = from
        while (row < to) {
            val end = bandEnd(items, row).coerceAtMost(to)
            val inBand = items.filter { it.second.row in row until end }
            val single = inBand.singleOrNull()?.takeIf { (_, spot) -> spot.wide && spot.row == row && spot.rows == end - row }
            when {
                inBand.isEmpty() -> gridRow(index, row, cells, split)
                single != null -> when (val id = single.first) {
                    null -> widgetLanding(index, row, end - row, cells, split)
                    else -> placedWidget(id, index, single.second, ink).grow((end - row).toFloat()).basis(Px.Zero)
                }
                else -> widgetBand(index, row, end, inBand, cells, ink, split)
            }
            row = end
        }
    }

    /**
     * The widgets of page [page] as this frame shows them, by id: all but the dragged one, and
     * (with a `null` id) the place it would land on.
     */
    private fun bandItems(page: Int): List<Pair<String?, WidgetSpot>> {
        val dragged = model.widgetDrag
        // The widgets the dragged one pushes aside stand where they would go.
        val items = model.shownWidgets(page).entries.map { (id, spot) -> id as String? to spot }
        val landing = dragged?.over?.takeIf { it.page == page }
        return if (landing == null) items else items + (null to landing)
    }

    /**
     * Where the band that begins at [row] ends: a row of apps ends after itself, rows that a
     * widget spans end with it, and widgets side by side whose rows overlap make one band.
     */
    private fun bandEnd(items: List<Pair<String?, WidgetSpot>>, row: Int): Int {
        var end = row + 1
        var grown = true
        while (grown) {
            grown = false
            for ((_, spot) in items) {
                if (spot.row < end && spot.row + spot.rows > row && spot.row + spot.rows > end) {
                    end = spot.row + spot.rows
                    grown = true
                }
            }
        }
        return end
    }

    /**
     * Rows [from] until [to] of page [page] where narrower widgets stand ([items]): the rows of
     * cells as everywhere, which take apps beside the widgets, and each widget over its cells
     * in a box of its columns and rows.
     */
    private fun ParentElement.widgetBand(
        page: Int,
        from: Int,
        to: Int,
        items: List<Pair<String?, WidgetSpot>>,
        cells: List<HomeCell>,
        ink: Color,
        split: Int,
    ) = div {
        grow((to - from).toFloat()); basis(Px.Zero); col(); relative()
        for (r in from until to) gridRow(page, r, cells, split)
        val rows = (to - from).toFloat()
        for ((id, spot) in items) {
            val box = Div()
            box.apply {
                absolute(); col()
                left(Fraction(spot.col.toFloat() / LauncherModel.COLUMNS)); w(Fraction(spot.cols.toFloat() / LauncherModel.COLUMNS))
                top(Fraction((spot.row - from) / rows)); h(Fraction(spot.rows / rows))
            }
            when (id) {
                null -> box.apply {
                    // Only an outline: the cells under it keep taking the finger.
                    div { id("widget-landing"); flex1(); mx(8.px); rounded(24.px); border(2.px, Color.White.withAlpha(0.7f)); bg(Color.White.withAlpha(0.12f)) }
                }
                else -> box.placedWidget(id, page, spot, ink).flex1()
            }
            add(box)
        }
    }

    /**
     * On a phone on its side, the row where a page's second half begins: the middle, or the
     * nearest place beside it that cuts through no widget. A widget as high as the page leaves
     * the second half empty.
     */
    private fun landscapeSplit(page: Int): Int {
        // The rows where a band begins: a row of apps, or the rows of widgets.
        val starts = BooleanArray(LauncherModel.ROWS + 1)
        val items = bandItems(page)
        var row = 0
        while (row < LauncherModel.ROWS) {
            starts[row] = true
            row = bandEnd(items, row)
        }
        val middle = (LauncherModel.ROWS + 1) / 2
        for (distance in 0 until LauncherModel.ROWS) {
            if (middle - distance > 0 && starts[middle - distance]) return middle - distance
            if (middle + distance < LauncherModel.ROWS && starts[middle + distance]) return middle + distance
        }
        return LauncherModel.ROWS
    }

    /**
     * Where cell [index] of a page shows, as the cell of a grid [shownColumns] wide that the glide
     * of [shifting] measures in: on a phone on its side the two halves stand as one grid twice
     * as wide.
     */
    private fun shownCell(index: Int, split: Int): Int {
        if (!landscape) return index
        val row = index / LauncherModel.COLUMNS
        val column = index % LauncherModel.COLUMNS
        return if (row < split) {
            row * 2 * LauncherModel.COLUMNS + column
        } else {
            (row - split) * 2 * LauncherModel.COLUMNS + LauncherModel.COLUMNS + column
        }
    }

    /** How wide the grid of [shownCell] is. */
    private val shownColumns: Int get() = if (landscape) 2 * LauncherModel.COLUMNS else LauncherModel.COLUMNS

    private fun ParentElement.gridRow(page: Int, row: Int, cells: List<HomeCell>, split: Int) = div {
        flex1(); row()
        for (column in 0 until LauncherModel.COLUMNS) {
            val cell = row * LauncherModel.COLUMNS + column
            cell(DropSlot.Page(page, cell), "cell-$page-$cell", cells[cell], DragSource.Home, split)
                .w(Fraction(1f / LauncherModel.COLUMNS))
        }
    }

    /** Where the dragged widget would land: its rows, outlined, whose cells still take the finger. */
    private fun ParentElement.widgetLanding(page: Int, row: Int, rows: Int, cells: List<HomeCell>, split: Int) = div {
        id("widget-landing")
        grow(rows.toFloat()); basis(Px.Zero); col(); mx(8.px)
        rounded(24.px); border(2.px, Color.White.withAlpha(0.7f)); bg(Color.White.withAlpha(0.12f))
        for (r in row until row + rows) gridRow(page, r, cells, split)
    }

    /**
     * A place an app can be dropped on, a page's cell or a dock's slot, showing [content]: an
     * app, the outline of the place the dragged app would land on, or nothing. A page's cell
     * stands in the half that [split] gives it on a phone on its side.
     */
    private fun ParentElement.cell(slot: DropSlot, key: String, content: HomeCell, source: DragSource, split: Int = LauncherModel.ROWS) = div {
        id(key)
        col(); itemsCenter(); justifyCenter(); minW(0.px)
        // An app or a folder on a page is a place to drop onto, by its icon, too.
        val onto = (slot as? DropSlot.Page)?.let { DropSlot.Folder(it.page, it.index) }
        val occupied = onto != null && (content is HomeCell.App || content is HomeCell.Folder)
        onHover { inside -> hoverCell(slot, occupied, inside) }
        when (content) {
            is HomeCell.App if slot is DropSlot.Page -> shifting(shownAt, content.app.id, slot.page, shownCell(slot.index, split), shownColumns) {
                appIcon(content.app, source, label = model.settings.homeLabels, onto = onto)
            }
            // The dock is one row (a column on a phone on its side): its apps glide along it.
            is HomeCell.App if slot is DropSlot.Dock -> shifting(dockShownAt, content.app.id, 0, slot.index, DOCK_LINE, vertical = landscape) {
                appIcon(content.app, source, label = false, onto = onto)
            }
            is HomeCell.App -> appIcon(content.app, source, label = source == DragSource.Home && model.settings.homeLabels, onto = onto)
            is HomeCell.Folder if slot is DropSlot.Page -> shifting(shownAt, content.folder.id, slot.page, shownCell(slot.index, split), shownColumns) {
                folderIcon(content, source, onto)
            }
            is HomeCell.Folder -> folderIcon(content, source, onto)
            HomeCell.Landing -> landingGap(source)
            HomeCell.Free, is HomeCell.Widget, is HomeCell.WidgetLanding -> {}
        }
    }

    /**
     * Holds an icon (an app's or a folder's, [itemId]) in cell [index] of page [page] of a grid
     * [columns] wide; when it moved there from another cell of the same page, it glides over from
     * the old one. [shown] remembers where each icon was, for one place (pages, dock, drawer).
     * The offset is in parts of the cell's size, which all cells of a grid row share, so it needs
     * no measurement. A [vertical] grid has its cells one under the other.
     */
    private fun ParentElement.shifting(
        shown: HashMap<String, IntArray>,
        itemId: String,
        page: Int,
        index: Int,
        columns: Int,
        vertical: Boolean = false,
        icon: ParentElement.() -> Unit,
    ) = div {
        // The dragged app lands where the finger leaves it, not from where it started: while it
        // is lifted, where it was is forgotten.
        model.drag?.let { shown.remove(it.app.id) }
        // Where the icon is (page, cell) and the cell it glides from. A move starts a glide; once
        // that is over, the old cell is forgotten: an icon built anew later (the edit mode's
        // outline moves the grid in the tree, coming back keys the pages anew) must not glide
        // over again from where it was before (apps moved on a long press, for no reason;
        // FEEDBACK.md, launcher 19).
        var record = shown[itemId]
        if (record == null || record[0] != page || record[1] != index) {
            val from = if (record == null || record[0] != page) index else record[1]
            val placed = intArrayOf(page, index, from)
            shown[itemId] = placed
            record = placed
            if (from != index) forgetGlidesLater()
        }
        // Read, so that the views that show icons are built again once the glides are over.
        glidesEnded.count
        val from = record[2]
        var dx = (from % columns - index % columns).toFloat()
        var dy = (from / columns - index / columns).toFloat()
        if (vertical) dx = dy.also { dy = dx }
        // A new id for every move, so that the glide starts over from the old cell.
        id("at-$from")
        absolute(); top(0.px); bottom(0.px); left(0.px); right(0.px)
        col(); itemsCenter(); justifyCenter()
        if (dx != 0f || dy != 0f) {
            animate(0f, SHIFT_MILLIS, Easing.EaseOut, from = 1f) { t ->
                left(Fraction(dx * t)); right(Fraction(-dx * t))
                top(Fraction(dy * t)); bottom(Fraction(-dy * t))
            }
        }
        icon()
    }

    /**
     * Forgets, once the icons that started to glide now have arrived, the cells they came from:
     * one wait for all icons that a move pushed aside, restarted by the next move.
     */
    private fun forgetGlidesLater() {
        glideJob?.cancel()
        glideJob = launch {
            delay(SHIFT_MILLIS.toLong())
            glideJob = null
            for (shown in arrayOf(shownAt, dockShownAt, drawerShownAt)) {
                for (record in shown.values) record[2] = record[1]
            }
            for (record in widgetShownAt.values) {
                record[3] = record[1]
                record[4] = record[2]
            }
            glidesEnded.count++
        }
    }

    /**
     * A dragged app or the clock entered or left [slot]. Over an app's cell ([occupied]), the
     * apps make room only once the finger rests there: it may be on its way to the icon.
     */
    private fun hoverCell(slot: DropSlot, occupied: Boolean, inside: Boolean) {
        if (model.drag == null && model.widgetDrag == null) return
        if (inside) {
            if (occupied && model.drag != null) {
                // The icon's enter may come before its cell's, and a cell may hear it again when
                // it is built anew: a wait that runs goes on, and none starts over the icon.
                hoveredSlot = slot
                if (reorderJob == null && hoveredIcon == null && model.drag?.over != slot) {
                    reorderJob = launch {
                        delay(REORDER_MILLIS)
                        reorderJob = null
                        if (hoveredSlot == slot && hoveredIcon == null && model.drag != null) model.dragOver(slot)
                    }
                }
            } else {
                hoveredSlot = slot
                reorderJob?.cancel()
                reorderJob = null
                model.dragOver(slot)
            }
        } else {
            if (hoveredSlot == slot) {
                hoveredSlot = null
                reorderJob?.cancel()
                reorderJob = null
            }
            model.dragOut(slot)
        }
    }

    /** A dragged app is over the icon of the app or folder that [onto] names, or left it. */
    private fun hoverIcon(onto: DropSlot.Folder, inside: Boolean) {
        if (model.drag == null) return
        val cell = DropSlot.Page(onto.page, onto.index)
        if (inside) {
            hoveredIcon = onto
            reorderJob?.cancel()
            reorderJob = null
            model.dragOver(onto)
        } else if (hoveredIcon == onto) {
            hoveredIcon = null
            model.dragOut(onto)
            // Still in the icon's cell: the apps there make room after a rest, as on entering it.
            if (hoveredSlot == cell) hoverCell(cell, occupied = true, inside = true)
        }
    }

    /** Where the dragged app would land: an outline of its size. */
    private fun ParentElement.landingGap(source: DragSource, label: Boolean = source == DragSource.Home) = div {
        col(); itemsCenter(); gap(6.px)
        div {
            size(iconSide(label)); rounded(18.px)
            border(2.px, Color.White.withAlpha(0.7f)); bg(Color.White.withAlpha(0.12f))
        }
        if (label) div { h(15.px) }
    }

    /**
     * The clock widget: the time, which opens the clock app, and the date, which opens the
     * calendar. A long press starts the edit mode, where it can be dragged and taken off.
     */
    private fun ParentElement.clockWidget(ink: Color) = div {
        id("clock")
        val settings = model.settings
        col(); justifyCenter(); gap(2.px); px(if (compact) 20.px else 32.px); relative(); minH(0.px)
        if (settings.clockAlign == ClockAlign.Center) itemsCenter() else itemsStart()
        onMouseDown { event ->
            event.propagate()
            pressedWidget = LauncherModel.CLOCK
        }
        // Under the drop bar while an app is dragged.
        if (model.drag != null) opacity(0.2f)
        if (model.editing) {
            mx(8.px); rounded(24.px); bg(Color.White.withAlpha(0.08f)); border(1.px, Color.White.withAlpha(0.3f))
        }
        val large = settings.clockSize == ClockSize.Large
        // The time opens the clock app, the date the calendar, as on Android's launchers.
        div {
            id("time"); cursorPointer(); active { opacity(0.6f) }
            onClick { if (!takeSwallowedClick() && !model.editing) model.openClock() }
            text(model.time) { size((if (large) 96 else 72).px); weight(FontWeight.Light) }
        }
        div {
            id("date"); cursorPointer(); active { opacity(0.6f) }
            onClick { if (!takeSwallowedClick() && !model.editing) model.openCalendar() }
            text(model.date) { size((if (large) 19 else 17).px); color(ink.withAlpha(0.82f)) }
        }
        if (model.editing) {
            removeBadge("remove-clock", "Clock") { model.askRemoval(Removal.Widget(LauncherModel.CLOCK, "Clock")) }.absolute().top(6.px).left(6.px)
        }
    }

    /**
     * Widget [widgetId] at [spot] of page [page]: the clock or a hosted widget, in a box that
     * fills the place its parent gives it. When the widget stood elsewhere on the same page in
     * the last frame (another widget pushed it aside), it glides over from there, as
     * [shifting] moves an app; the offset is in parts of its own size, so it needs no
     * measurement.
     */
    private fun ParentElement.placedWidget(widgetId: String, page: Int, spot: WidgetSpot, ink: Color) = div {
        // The dragged widget lands where the finger leaves it, not from where it started.
        model.widgetDrag?.let { widgetShownAt.remove(it.id) }
        var record = widgetShownAt[widgetId]
        if (record == null || record[0] != page || record[1] != spot.row || record[2] != spot.col) {
            val samePage = record != null && record[0] == page
            val placed = intArrayOf(
                page, spot.row, spot.col,
                if (samePage) record!![1] else spot.row, if (samePage) record!![2] else spot.col,
            )
            widgetShownAt[widgetId] = placed
            record = placed
            if (placed[3] != spot.row || placed[4] != spot.col) forgetGlidesLater()
        }
        // Read, so that the widgets are built again once the glides are over.
        glidesEnded.count
        val dy = (record[3] - spot.row).toFloat() / spot.rows
        val dx = (record[4] - spot.col).toFloat() / spot.cols
        col(); relative(); minH(0.px)
        val inner = Div()
        inner.apply {
            // A new id for every move, so that the glide starts over from the old place.
            id("at-${record[3]}-${record[4]}")
            absolute(); top(0.px); bottom(0.px); left(0.px); right(0.px); col()
            if (dx != 0f || dy != 0f) {
                animate(0f, SHIFT_MILLIS, Easing.EaseOut, from = 1f) { t ->
                    left(Fraction(dx * t)); right(Fraction(-dx * t))
                    top(Fraction(dy * t)); bottom(Fraction(-dy * t))
                }
            }
        }
        if (widgetId == LauncherModel.CLOCK) inner.clockWidget(ink).flex1() else inner.hostedWidget(widgetId).flex1()
        add(inner)
    }

    /** The widget under the finger while it is dragged: the clock, or what stands for another. */
    private fun ParentElement.draggedWidget(drag: WidgetDrag) = div {
        absolute(); left((drag.at.x - 110f).px); top((drag.at.y - 50f).px); w(220.px)
        col(); itemsCenter(); p(8.px); opacity(0.9f); rounded(24.px)
        bg(Color.Black.withAlpha(0.35f)); shadow(Color.Black.withAlpha(0.45f), 18.px, offsetY = 6.px)
        if (drag.id == LauncherModel.CLOCK) {
            text(model.time) { size(56.px); weight(FontWeight.Light); color(Color.White) }
            text(model.date) { size(13.px); color(Color.White.withAlpha(0.82f)) }
        } else {
            val info = model.widgetInfo(drag.id)
            val rows = model.widgets[drag.id]?.rows ?: 1
            div {
                w(204.px); h((rows * 44).px); flexNone(); col(); rounded(18.px); overflowHidden()
                widgetFace(info)
            }
        }
    }

    /**
     * A widget other than the clock: a band of the page's width whose middle is a platform view
     * (K2) that shows an Android widget, or what kpui draws in its place: a sample widget, or the
     * widget's name while its native view is hidden. A long press starts the edit mode, where it
     * is dragged and taken off like the clock.
     */
    private fun ParentElement.hostedWidget(id: String) = div {
        id("widget-$id")
        // The badge sits in this padding, at the corner, beside the widget and not over it: a
        // native view under kpui content is hidden as a whole.
        val inset = WIDGET_INSET
        col(); relative(); minH(0.px); mx(10.px); p(inset.px)
        onMouseDown { event ->
            event.propagate()
            pressedWidget = id
        }
        if (model.drag != null) opacity(0.2f)
        rounded(24.px)
        if (model.editing) {
            bg(Color.White.withAlpha(0.08f)); border(1.px, Color.White.withAlpha(0.3f))
        } else {
            border(1.px, Color.Transparent)
        }
        val info = model.widgetInfo(id)
        platformView(LauncherModel.widgetKey(id)) {
            flex1(); col(); minH(0.px); rounded(18.px); overflowHidden()
            // An app's widget is drawn by its native view, above this, and a transparent widget
            // would show whatever is painted here: only the samples are painted.
            if (info?.sample != null) widgetFace(info)
        }
        if (model.editing) {
            val offset = (inset - 24f)
            removeBadge("remove-$id", info?.label ?: "Widget") { model.askRemoval(Removal.Widget(id, info?.label ?: "Widget")) }
                .absolute().top(offset.px).left(offset.px)
            if (info?.configurable == true) {
                cornerBadge("configure-$id", SlidersIcon, "Set up ${info.label}") { model.configureWidget(id) }
                    .absolute().top(offset.px).right(offset.px)
            }
        }
    }

    /** What kpui draws for a widget: a sample widget, or the widget's name in a frame (while dragged). */
    private fun Div.widgetFace(info: WidgetInfo?) {
        when (info?.sample) {
            SampleWidget.Weather -> {
                p(14.px); col(); justifyCenter(); gap(2.px); bg(rgb(0x2F6FB5).withAlpha(0.85f)); textColor(Color.White)
                div {
                    row(); itemsCenter(); gap(10.px)
                    div { size(30.px); roundedFull(); bg(rgb(0xFFD54F)); flexNone() }
                    text("18°") { size(40.px); weight(FontWeight.Light) }
                }
                text("Partly cloudy · Berlin") { size(13.px); color(Color.White.withAlpha(0.85f)) }
                text("H 21°  L 12°") { size(12.px); color(Color.White.withAlpha(0.7f)) }
            }
            SampleWidget.SmallWeather -> {
                p(12.px); col(); justifyCenter(); gap(4.px); bg(rgb(0x2F6FB5).withAlpha(0.85f)); textColor(Color.White)
                div { size(26.px); roundedFull(); bg(rgb(0xFFD54F)); flexNone() }
                text("18°") { size(34.px); weight(FontWeight.Light) }
                text("Berlin") { size(12.px); color(Color.White.withAlpha(0.85f)); ellipsis() }
            }
            SampleWidget.StripWeather -> {
                px(12.px); row(); itemsCenter(); gap(8.px); bg(rgb(0x2F6FB5).withAlpha(0.85f)); textColor(Color.White)
                div { size(22.px); roundedFull(); bg(rgb(0xFFD54F)); flexNone() }
                text("18°") { size(26.px); weight(FontWeight.Light); flexNone() }
                text("Berlin") { size(12.px); color(Color.White.withAlpha(0.85f)); ellipsis(); minW(0.px) }
            }
            SampleWidget.NowPlaying -> {
                px(14.px); row(); itemsCenter(); gap(12.px); bg(rgb(0x3A2A4A).withAlpha(0.9f)); textColor(Color.White)
                div { size(40.px); rounded(10.px); bg(rgb(0xE0679F)); flexNone() }
                div {
                    col(); flex1(); minW(0.px)
                    text("Golden Hour") { size(14.px); weight(FontWeight.Medium); ellipsis() }
                    text("The Midnight Bus") { size(12.px); color(Color.White.withAlpha(0.7f)); ellipsis() }
                }
                icon(PlayIcon) { size(22.px); stroke(2.2f); color(Color.White) }
            }
            null -> {
                col(); itemsCenter(); justifyCenter(); p(12.px)
                bg(Color.Black.withAlpha(0.3f)); border(1.px, Color.White.withAlpha(0.25f))
                text(info?.label ?: "Widget") { size(13.px); color(Color.White.withAlpha(0.85f)); ellipsis() }
            }
        }
    }

    /** The dots that show the pages, [count] of them with [current] filled; a tap shows that one. */
    private fun pageDots(key: String, count: Int, current: Int, ink: Color, always: Boolean, show: (Int) -> Unit) = div {
        if (count < 2 && !always) return@div
        id("$key-dots")
        row(); justifyCenter(); itemsCenter(); flexNone()
        for (i in 0 until count) div {
            id("$key-$i")
            p(6.px); cursorPointer()
            control()
            onClick { if (!takeSwallowedClick()) show(i) }
            div {
                size(if (i == current) 8.px else 6.px); roundedFull()
                bg(ink.withAlpha(if (i == current) 0.95f else 0.45f))
            }
        }
    }

    private fun ParentElement.allApps(ink: Color) = div {
        id("all-apps")
        col(); itemsCenter(); gap(2.px); py(if (landscape) 0.px else 6.px); cursorPointer(); flexNone()
        control()
        // A sideways swipe that starts and ends on it turns the page; it is no tap.
        onClick { if (!takeSwallowedClick()) model.openDrawer() }
        icon(ChevronUp) { size(22.px); stroke(2.4f); color(ink.withAlpha(0.85f)) }
        if (!landscape) text("All apps") { size(12.px); color(ink.withAlpha(0.85f)) }
    }

    private fun ParentElement.editBar(ink: Color) = div {
        id("edit-bar")
        row(); justifyCenter(); gap(4.px); py(8.px); px(if (compact) 10.px else 28.px); flexNone()
        editButton("wallpaper", "Wallpaper", WallpaperIcon, ink) { model.pickWallpaper() }
        editButton("add-page", "Add page", PlusIcon, ink) { model.addPage() }
        editButton("open-widgets", "Widgets", WidgetsIcon, ink) { model.openWidgetPicker() }
        editButton("remove-page", "Remove page", TrashIcon, ink) { model.askRemoval(Removal.Page(model.page)) }
        editButton("open-settings", "Settings", SlidersIcon, ink) { model.openSettings() }
        editButton("done", "Done", CheckIcon, ink) { model.stopEditing() }
    }

    private fun ParentElement.editButton(key: String, label: String, path: String, ink: Color, action: () -> Unit) = div {
        id(key)
        flex1(); col(); itemsCenter(); gap(4.px); py(8.px); rounded(16.px); cursorPointer(); minW(0.px)
        // Dark under light text, light under dark text: it reads on a busy wallpaper too.
        bg(if (ink == Color.White) Color.Black.withAlpha(0.38f) else Color.White.withAlpha(0.5f))
        active { opacity(0.6f) }
        control()
        // A swipe over the bar turns the page and presses no button, "Remove page" least of all.
        onClick { if (!takeSwallowedClick()) action() }
        icon(path) { size(20.px); stroke(2f); color(ink) }
        // Six buttons share a phone's width: a long label takes a second line rather than an ellipsis.
        text(label) { size(10.px); color(ink); textCenter(); maxW(Fraction(1f)) }
    }

    private fun ParentElement.dock(ink: Color) = div {
        id("dock")
        if (landscape) {
            col(); itemsCenter(); p(6.px, 8.px); my(8.px); mr(8.px); ml(8.px); flexNone(); w(LANDSCAPE_DOCK_WIDTH.px)
        } else {
            row(); itemsCenter(); p(12.px, 6.px); mt(8.px); mx(if (compact) 16.px else 28.px); flexNone(); minH(80.px)
        }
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
            // Across the dock's full depth: the icon inside lies over the slot (it glides), so
            // the slot itself has no height of its own.
            cell(DropSlot.Dock(i), "dock-slot-$i", content, DragSource.Dock).flex1().selfStretch().relative()
        }
        // While dragging, the dock's free room takes an app at its end.
        if (drag != null && entries.size < LauncherModel.DOCK_SIZE) {
            cell(DropSlot.Dock(entries.size), "dock-end", HomeCell.Free, DragSource.Dock).flex1().h(iconSide(false))
        }
    }

    /** At the top while an app or the clock is dragged: where to drop it to take it off or uninstall it. */
    private fun ParentElement.dropBar(fromDrawer: Boolean, canUninstall: Boolean, over: DropSlot?) = div {
        id("drop-bar")
        absolute(); top(0.px); left(0.px); right(0.px)
        row(); gap(12.px); p(if (compact) 20.px else 32.px)
        dropZone("drop-remove", if (fromDrawer) "Cancel" else "Remove", CloseIcon, DropSlot.Remove, over, Color.White)
        if (canUninstall) dropZone("drop-uninstall", "Uninstall", TrashIcon, DropSlot.Uninstall, over, rgb(0xFF8A80))
    }

    private fun ParentElement.dropZone(key: String, label: String, path: String, slot: DropSlot, over: DropSlot?, ink: Color) = div {
        id(key)
        flex1(); row(); itemsCenter(); justifyCenter(); gap(8.px); h(56.px); rounded(18.px)
        val here = over == slot
        bg(Color.Black.withAlpha(if (here) 0.55f else 0.35f))
        if (here) border(2.px, ink)
        onHover { inside -> if (inside) model.dragOver(slot) else model.dragOut(slot) }
        icon(path) { size(20.px); stroke(2.2f); color(ink) }
        text(label) { size(15.px); color(ink); weight(FontWeight.Medium) }
    }

    /** The dragged app under the finger, over everything. It takes no input, so the places under it do. */
    private fun ParentElement.dragged(drag: AppDrag) = div {
        val side = 64f
        absolute(); left((drag.at.x - side / 2).px); top((drag.at.y - side / 2).px)
        opacity(0.95f); rounded((side * 0.3f).px); shadow(Color.Black.withAlpha(0.45f), 18.px, offsetY = 6.px)
        val folder = model.folders[drag.app.id]
        if (folder != null) folderGlyph(model.appsOf(folder), side.px) else appGlyph(drag.app, side.px)
    }

    // -----------------------------------------------------------------------------------------
    // App drawer
    // -----------------------------------------------------------------------------------------

    /**
     * The drawer, over the home screen and the bars: a search field (at the top or the bottom, as
     * the settings say) and pages of apps. It glides in and out, and follows a finger that pulls
     * it. Closed, it stays in the tree, hidden, so that its apps are ready when it opens.
     */
    /**
     * The shade over the wallpaper, which comes with the drawer from the start: in its colour,
     * which costs nothing, where an opacity would draw the whole screen into a layer of its own.
     * It lies under the home screen, which fades out over it anyway: over it, it would cover the
     * home screen's Android widgets, which then showed only once the drawer had gone completely.
     */
    private fun ParentElement.drawerShade(shown: Boolean) = div {
        id("drawer-shade")
        absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px)
        if (!shown) hidden()
        animate(drawerTarget(), drawerMillis(), Easing.EaseOut) { t ->
            bg(if (systemWallpaper) Color.Black.withAlpha(0.55f * t) else rgb(0x101018).withAlpha(t))
        }
    }

    private fun ParentElement.drawer(shown: Boolean) = div {
        id("drawer")
        absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px)
        textColor(Color.White)
        if (!shown) hidden()
        val safe = SystemAppearance.safeArea
        div {
            id("drawer-content")
            absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px); col()
            pt(safe.top.px); pb(safe.bottom.px); pl(safe.left.px); pr(safe.right.px)
            // Its apps only once the home screen's are gone: the two grids never show through
            // each other.
            animate(drawerTarget(), drawerMillis(), Easing.EaseOut) { t ->
                fade((t - CROSSFADE) / (1f - CROSSFADE))
                val shift = (1f - t) * DRAWER_SHIFT
                top(shift.px); bottom((-shift).px)
            }
            child(drawerContent)
        }
    }

    /** What the drawer shows: the search field and the pages of apps. */
    private inner class DrawerContent : View() {
        override fun render(): Element = div {
            flex1(); col(); minH(0.px); relative()
            val safe = SystemAppearance.safeArea
            val size = windowSize()
            val bottomSearch = model.settings.searchBar == SearchBarPlace.Bottom
            val results = model.searchResults
            if (!bottomSearch) searchBar()
            if (!bottomSearch) searchResults(results)
            val resultsHeight = results.size * RESULT_ROW + if (results.isEmpty()) 0f else 8f
            drawerPager(size.width - safe.horizontal, size.height - safe.vertical - resultsHeight)
            if (bottomSearch) searchResults(results)
            if (bottomSearch) searchBar()
            model.drag?.takeIf { model.dragInDrawer }?.let { drawerDropBar(it, bottomSearch) }
        }
    }

    /**
     * Over the drawer's search field while an app is moved about it: a place that carries it
     * onto the home screen, and "Uninstall" for apps that are not the system's. [bottom] when the
     * field is at the bottom: at the top the bar would cover the first row of apps.
     */
    private fun ParentElement.drawerDropBar(drag: AppDrag, bottom: Boolean) = div {
        id("drawer-drop-bar")
        absolute(); left(0.px); right(0.px)
        if (bottom) bottom(0.px) else top(0.px)
        row(); gap(12.px); px(16.px); py(8.px)
        div {
            id("drop-home")
            flex1(); row(); itemsCenter(); justifyCenter(); gap(8.px); h(56.px); rounded(18.px)
            bg(Color.Black.withAlpha(0.45f))
            // Reaching it is enough: the drawer goes, and the app is placed on a page.
            onHover { inside -> if (inside) model.carryHome() }
            icon(HomeIcon) { size(20.px); stroke(2.2f); color(Color.White) }
            text("Home screen") { size(15.px); color(Color.White); weight(FontWeight.Medium) }
        }
        if (drag.canUninstall) dropZone("drop-uninstall", "Uninstall", TrashIcon, DropSlot.Uninstall, drag.over, rgb(0xFF8A80))
    }

    /**
     * [value] as the opacity, clamped. Fully transparent, the element is hidden instead: it is
     * not drawn into a layer for nothing, and it takes no taps (FEEDBACK.md, launcher 12).
     */
    private fun StyleScope.fade(value: Float) {
        if (value <= 0f) hidden() else opacity(value.coerceAtMost(1f))
    }

    /** Where the drawer is going: 1 open, 0 closed, or where the finger pulled it. */
    private fun drawerTarget(): Float = if (pull >= 0f) pull else if (model.drawerOpen) 1f else 0f

    /**
     * A finger moves the drawer at once, and so does leaving the launcher; otherwise it glides,
     * as fast as the finger left it.
     */
    private fun drawerMillis(): Int = if (pull >= 0f || !model.drawerMoving) 0 else model.drawerGlideMillis

    private fun ParentElement.searchBar() = div {
        id("search")
        row(); itemsCenter(); gap(8.px); p(12.px, 16.px); flexNone()
        // Under the drop bar while an app is moved about the drawer; it keeps its room, so that
        // the apps stay where the finger found them.
        if (model.dragInDrawer) opacity(0f)
        control()
        onKey("enter") { model.launchFirstMatch() }
        textField(model.query, placeholder = "Search apps", style = {
            includeComposition(); flex1(); h(44.px); px(18.px); roundedFull()
            bg(Color.White.withAlpha(0.14f)); border(0.px, Color.Transparent)
            textColor(Color.White); placeholderColor(Color.White.withAlpha(0.6f))
        }) { model.search(it) }
    }

    /**
     * What the search finds besides apps, one row each: the answer to a calculation, settings
     * pages and the web. Beside the search field, so that the thumb finds them where it typed.
     */
    private fun ParentElement.searchResults(results: List<SearchResult>) {
        if (results.isEmpty()) return
        div {
            id("search-results")
            col(); flexNone(); px(12.px); pb(8.px)
            for ((i, result) in results.withIndex()) div {
                id("result-$i")
                row(); itemsCenter(); gap(12.px); h(RESULT_ROW.px); px(10.px); rounded(14.px)
                val (mark, label) = when (result) {
                    is SearchResult.Calculation -> "=" to result.text
                    is SearchResult.Person -> "" to result.contact.name
                    is SearchResult.AllowContacts -> "+" to "Find contacts too: allow access"
                    is SearchResult.Settings -> "⚙" to result.page.label
                    // Says who gets the words before they are sent.
                    is SearchResult.Web -> "↗" to when (val engine = model.settings.searchEngine) {
                        SearchEngine.Phone -> "Search the web for “${result.query}”"
                        else -> "Search ${engine.label} for “${result.query}”"
                    }
                }
                if (result !is SearchResult.Calculation) {
                    cursorPointer(); active { bg(Color.White.withAlpha(0.12f)) }
                    onClick { model.open(result) }
                }
                if (result is SearchResult.Person) {
                    avatar(result.contact.name, result.contact.hue, 24.px).ml((-2).px).mr((-2).px)
                } else {
                    text(mark) { w(20.px); color(Color.White.withAlpha(0.7f)); size(16.px) }
                }
                text(label) {
                    flex1(); color(Color.White)
                    size(if (result is SearchResult.Calculation) 22.px else 15.px)
                }.ellipsis()
            }
        }
    }

    /** The drawer's pages of apps and their dots. */
    private fun ParentElement.drawerPager(width: Float, height: Float) {
        val apps = model.drawerEntries()
        val columns = if (compact) 4 else (width / 104f).toInt().coerceAtLeast(4)
        // The search field and the dots take the rest. With the keyboard up and results above it
        // only a row or two fit: never more than fit, or the rows squeeze and the icons overlap.
        val rows = ((height - 100f) / (if (landscape) DRAWER_ROW_LANDSCAPE else DRAWER_ROW)).toInt().coerceIn(1, 8)
        val perPage = columns * rows
        // Out of a drag the drawer's cells are plain: where its apps were is of no use any more.
        if (!model.dragInDrawer) drawerShownAt.clear()
        val count = ((apps.size + perPage - 1) / perPage).coerceAtLeast(1)
        div {
            id("apps")
            flex1(); col(); relative(); overflowHidden()
            // Where a moved app is, for the strips at the sides that turn the drawer's page.
            onHover { inside -> overDrawerPages = inside }
            if (apps.isEmpty()) {
                div {
                    flex1(); col(); itemsCenter(); py(48.px)
                    text("No apps match “${model.query.trim()}”") { color(Color.White.withAlpha(0.75f)) }
                }
            }
            child("strip", { drawerStrip }) {
                it.width = width
                it.count = count
                it.columns = columns
                it.rows = rows
            }
        }
        div {
            h(28.px); flexNone(); col(); justifyCenter()
            child("dots", { DrawerDots() }) { it.count = count }
        }
    }

    /** The drawer's pages, on the strip a swipe moves. */
    private inner class DrawerStrip : PageStrip() {
        var columns by state(4)
        var rows by state(1)

        override fun render(): Element = div {
            id("drawer-strip-${model.visits}")
            val current = model.drawerPage.coerceAtMost(count - 1)
            slide(current, model.drawerPageGlideMillis)
            for (p in 0 until count) {
                // Only the page shown and its neighbours, which a swipe brings into sight:
                // the frame that opens the drawer builds a fraction of the apps.
                if (abs(p - current) > 1) {
                    div { w(width.px); flexNone() }
                } else {
                    child(p, { DrawerPage(p) }) {
                        it.width = width
                        it.columns = columns
                        it.rows = rows
                    }
                }
            }
        }
    }

    /** Page [page] of the drawer: built again when what it shows changes, not when it moves. */
    private inner class DrawerPage(private val page: Int) : View() {
        var width by state(0f)
        var columns by state(4)
        var rows by state(1)

        override fun render(): Element = div {
            id("drawer-page-$page")
            w(width.px); flexNone(); col(); px(8.px); py(4.px)
            val apps = model.drawerEntries()
            // While an app is moved about the drawer, each cell is a place for it.
            val arranging = model.dragInDrawer
            val perPage = columns * rows
            for (r in 0 until rows) div {
                flex1(); row(); itemsCenter()
                for (c in 0 until columns) {
                    val index = page * perPage + r * columns + c
                    val app = apps.getOrNull(index)
                    when {
                        arranging -> drawerCell(DropSlot.Drawer(index.coerceAtMost(apps.size)), app, index < apps.size, columns, perPage)
                            .w(Fraction(1f / columns))
                        // The whole cell takes the press, not only the icon and its label.
                        app != null -> appIcon(app, DragSource.Drawer, label = true).w(Fraction(1f / columns)).px(4.px)
                        else -> div { w(Fraction(1f / columns)) }
                    }
                }
            }
        }
    }

    private inner class DrawerDots : View() {
        var count by state(1)

        override fun render(): Element =
            pageDots("drawer-dot", count, model.drawerPage.coerceAtMost(count - 1), Color.White, always = false) { model.showDrawerPage(it) }
    }

    /**
     * A cell of the drawer while an app is moved about it: the place [slot], showing [app], the
     * gap where the moved one would land ([filled] without an app), or nothing past the last app.
     */
    private fun ParentElement.drawerCell(slot: DropSlot.Drawer, app: LauncherApp?, filled: Boolean, columns: Int, perPage: Int) = div {
        id("drawer-cell-${slot.index}-${app?.id ?: if (filled) "gap" else "end"}")
        col(); itemsCenter(); justifyCenter(); minW(0.px); selfStretch(); relative()
        onHover { inside -> hoverCell(slot, occupied = false, inside = inside) }
        when {
            // The apps the moved one pushes aside glide to their new cells.
            app != null -> shifting(drawerShownAt, app.id, slot.index / perPage, slot.index % perPage, columns) {
                appIcon(app, DragSource.Drawer, label = true).px(4.px)
            }
            filled -> landingGap(DragSource.Drawer, label = true)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Settings
    // -----------------------------------------------------------------------------------------

    /**
     * A bottom sheet over the edit mode with what the user can change: the clock, the drawer, the
     * badges. As kpui's [sheet] it dims the home screen, and a tap there, Back or Escape closes it.
     */
    private fun ParentElement.settingsSheet() = sheet(
        model.settingsOpen,
        onClose = { model.closeSettings() },
        style = {
            id("settings")
            gap(14.px); px(20.px)
            roundedT(28.px); bg(LauncherColors.Sheet); textColor(Color.White)
        },
    ) {
        div {
            row(); itemsCenter(); flexNone()
            text("Settings") { size(20.px); weight(FontWeight.Medium); flex1() }
            child(feedback)
            div {
                id("close-settings"); px(14.px); py(8.px); roundedFull(); cursorPointer(); bg(Color.White.withAlpha(0.12f))
                active { opacity(0.6f) }
                onClick { model.closeSettings() }
                text("Close") { size(14.px) }
            }
        }
        // On its side the phone has less height than the rows need: they scroll under the title.
        div {
            id("settings-rows")
            col(); gap(14.px); minH(0.px); shrink(1f); overflowYScroll()
            whatsNew { bg(Color.White.withAlpha(0.12f)); textColor(Color.White) }
            moving { bg(Color.White.withAlpha(0.12f)); textColor(Color.White) }
            settingRows()
        }
    }

    /** The rows of the [settingsSheet], each a label and its choices. */
    private fun ParentElement.settingRows() {
        val settings = model.settings
        settingRow("Clock widget") {
            choice("clock-shown", "Shown", model.clockSpot != null) { model.addClock() }
            choice("clock-hidden", "Hidden", model.clockSpot == null) { model.removeClock() }
        }
        settingRow("Clock") {
            choice("clock-start", "Left", settings.clockAlign == ClockAlign.Start) { model.changeSettings { it.copy(clockAlign = ClockAlign.Start) } }
            choice("clock-center", "Centred", settings.clockAlign == ClockAlign.Center) { model.changeSettings { it.copy(clockAlign = ClockAlign.Center) } }
        }
        settingRow("Clock size") {
            choice("clock-normal", "Normal", settings.clockSize == ClockSize.Normal) { model.changeSettings { it.copy(clockSize = ClockSize.Normal) } }
            choice("clock-large", "Large", settings.clockSize == ClockSize.Large) { model.changeSettings { it.copy(clockSize = ClockSize.Large) } }
        }
        settingRow("Search in all apps") {
            choice("search-top", "Top", settings.searchBar == SearchBarPlace.Top) { model.changeSettings { it.copy(searchBar = SearchBarPlace.Top) } }
            choice("search-bottom", "Bottom", settings.searchBar == SearchBarPlace.Bottom) { model.changeSettings { it.copy(searchBar = SearchBarPlace.Bottom) } }
        }
        div {
            row(); itemsCenter(); gap(8.px); flexNone()
            text("Web search") { size(15.px); flex1(); minW(0.px); ellipsis(); color(Color.White.withAlpha(0.9f)) }
            select(
                SearchEngine.entries, settings.searchEngine, enginesOpen, { enginesOpen = it },
                label = { it.label }, name = "Web search",
                style = {
                    id("search-engine")
                    w(CHOICES_WIDTH.px); h(38.px); roundedFull(); pl(16.px); pr(12.px)
                    bg(Color.White.withAlpha(0.08f)); border(0.px, Color.Transparent); textSize(13.px)
                },
            ) { engine -> model.changeSettings { it.copy(searchEngine = engine) } }
        }
        settingRow("Order in all apps") {
            choice("drawer-alphabetical", "A–Z", settings.drawerOrder == DrawerOrder.Alphabetical) {
                model.changeSettings { it.copy(drawerOrder = DrawerOrder.Alphabetical) }
            }
            choice("drawer-custom", "Custom", settings.drawerOrder == DrawerOrder.Custom) {
                model.changeSettings { it.copy(drawerOrder = DrawerOrder.Custom) }
            }
        }
        settingRow("App names") {
            choice("labels-on", "Shown", settings.homeLabels) { model.changeSettings { it.copy(homeLabels = true) } }
            choice("labels-off", "Hidden", !settings.homeLabels) { model.changeSettings { it.copy(homeLabels = false) } }
        }
        settingRow("Icon size") {
            for (size in IconSize.entries) {
                choice("icon-size-${size.name.lowercase()}", size.name, settings.iconSize == size) { model.changeSettings { it.copy(iconSize = size) } }
            }
        }
        settingRow("Notification badges") {
            choice("badges-on", "Count", settings.badges && settings.badgeStyle == BadgeStyle.Count) {
                model.changeSettings { it.copy(badges = true, badgeStyle = BadgeStyle.Count) }
            }
            choice("badges-dot", "Dot", settings.badges && settings.badgeStyle == BadgeStyle.Dot) {
                model.changeSettings { it.copy(badges = true, badgeStyle = BadgeStyle.Dot) }
            }
            choice("badges-off", "Off", !settings.badges) { model.changeSettings { it.copy(badges = false) } }
        }
        if (settings.badges && !model.notificationAccess) {
            div {
                id("allow-notifications")
                row(); itemsCenter(); gap(10.px); p(12.px, 14.px); drop(16f); cursorPointer(); flexNone()
                bg(LauncherColors.Accent.withAlpha(0.18f)); active { opacity(0.6f) }
                onClick { model.requestNotificationAccess() }
                text("Badges need access to notifications. Allow it…") { size(13.px); flex1() }
            }
        }
        settingRow("Double tap to lock") {
            choice("double-tap-lock", "On", settings.doubleTapLock) { model.changeSettings { it.copy(doubleTapLock = true) } }
            choice("double-tap-off", "Off", !settings.doubleTapLock) { model.changeSettings { it.copy(doubleTapLock = false) } }
        }
        if (settings.doubleTapLock && !model.lockAccess) {
            div {
                id("allow-lock")
                row(); itemsCenter(); gap(10.px); p(12.px, 14.px); drop(16f); cursorPointer(); flexNone()
                bg(LauncherColors.Accent.withAlpha(0.18f)); active { opacity(0.6f) }
                onClick { model.requestLockAccess() }
                // On but stopped looks the same from here: after an update Android stops the
                // service until it is turned off and on again.
                text("Only an accessibility service may lock the screen. Turn on kpui Launcher's, or off and on again after an update…") { size(13.px); flex1() }
            }
        }
        model.statusBar?.let { on ->
            settingRow("kpui status bar") {
                choice("status-bar-on", "On", on) { model.chooseStatusBar(true) }
                choice("status-bar-off", "Off", !on) { model.chooseStatusBar(false) }
            }
            if (on && !model.lockAccess) {
                div {
                    id("allow-status-bar")
                    row(); itemsCenter(); gap(10.px); p(12.px, 14.px); drop(16f); cursorPointer(); flexNone()
                    bg(LauncherColors.Accent.withAlpha(0.18f)); active { opacity(0.6f) }
                    onClick { model.requestLockAccess() }
                    text("Only an accessibility service may draw over the phone's bar. Turn on kpui Launcher's, or off and on again after an update…") { size(13.px); flex1() }
                }
            }
        }
        settingRow("Shape and colour") {
            choice("look-open", "Choose…", false) { model.openLook() }
        }
        settingRow("Kids mode") {
            choice("kids-setup-open", "Set up…", false) { model.openKidsSetup() }
        }
        settingRow("Guide") {
            choice("guide-again", "Show again", false) { model.startGuide() }
        }
        if (Moving.exports) moveOut()
    }

    /** Only in the test build: its settings, and those of the other apps in it, for the apps of their own (R4). */
    private fun ParentElement.moveOut() {
        settingRow("Move to the new apps") {
            div {
                id("move-export"); flex1(); row(); justifyCenter(); py(8.px); roundedFull(); cursorPointer()
                role(Role.Button); active { opacity(0.6f) }
                onClick { event -> Moving.export(event.window) }
                text("Export…") { size(13.px); color(Color.White) }
            }
        }
        val said = Moving.problem ?: if (Moving.exported) "Saved. Each new app asks for the file on its first screen, the new launcher here." else return
        text(said) { size(13.px); color(Color.White.withAlpha(0.7f)) }
    }

    /**
     * The page for the shape and the colour of the apps, the one kpui Settings has, over the
     * whole home screen. It wears the apps' dark look and not the launcher's own, which leaves
     * out Material's surfaces: its sample shows what the apps will look like.
     */
    private fun ParentElement.lookSheet() = themed(lookThemes) {
        val palette = theme.palette
        val safe = SystemAppearance.safeArea
        id("launcher-look")
        absolute(); top(0.px); left(0.px); right(0.px); bottom(0.px)
        col(); pt(safe.top.px); pr(safe.right.px); pb(safe.bottom.px); pl(safe.left.px)
        bg(palette.window); textColor(palette.text)
        animate(1f, 200, Easing.EaseOut, from = 0f) { t -> opacity(t) }
        // Neither a swipe nor a tap here is for the home screen under it. As a group and not a
        // button, so that a screen reader reads what is in it.
        control()
        onClick {}
        role(Role.None)
        topBar("Shape and colour", onBack = { model.closeLook() })
        div { lookPage("For the launcher and every kpui app installed with it. Open apps change right away.") }
    }

    /**
     * The first start's guide, where the home screen is at rest: whatever the user opened from
     * it has the screen to itself, but the drawer, which its step still has a word about.
     */
    private fun ParentElement.firstGuide(drawerShown: Boolean) {
        val resting = model.menu == null && model.openFolder == null && model.drag == null && model.widgetDrag == null &&
            !model.editing && !model.kids.setupOpen && model.kids.pad == PinPad.Closed
        val visible = resting && (!drawerShown || model.guide.step == GuideStep.AllApps)
        // Over the dock, whose apps are there to be held, and "All apps".
        val bottom = SystemAppearance.safeArea.bottom + if (landscape) 12f else 160f
        guideCard(model, visible, bottom) { control() }
    }

    /**
     * Over the dock, for a few seconds: a double tap could not lock the screen, and a tap here
     * opens the setting that lets it.
     */
    private fun ParentElement.lockHint() = div {
        id("lock-hint")
        absolute(); left(16.px); right(16.px); bottom((150f + SystemAppearance.safeArea.bottom).px)
        row(); itemsCenter(); gap(10.px); p(12.px, 16.px); drop(16f); cursorPointer()
        bg(LauncherColors.Folder.withAlpha(0.96f)); textColor(Color.White)
        shadow(Color.Black.withAlpha(0.4f), 16.px)
        val fade = LauncherModel.LOCK_HINT_FADE_MILLIS.toInt()
        animate(if (model.lockHint) 1f else 0f, fade, Easing.EaseOut, from = 0f) { t -> opacity(t); translate(0.px, ((1f - t) * 12f).px) }
        control()
        active { opacity(0.6f) }
        onClick { model.fixLockAccess() }
        text("Double tap can't lock: the lock service isn't running. Tap to turn it on.") { size(13.px); flex1() }
    }

    /** A sheet over the edit mode that lists the widgets there are; a tap adds one to the page shown. */
    private fun ParentElement.widgetPicker() = div {
        id("widget-picker")
        absolute(); left(0.px); right(0.px); bottom(0.px); maxH(Fraction(0.75f))
        col(); gap(10.px); p(20.px); pb((20f + SystemAppearance.safeArea.bottom).px)
        roundedT(28.px); bg(LauncherColors.Sheet); textColor(Color.White)
        shadow(Color.Black.withAlpha(0.5f), 24.px)
        animate(1f, 220, Easing.EaseOut, from = 0f) { t -> opacity(t); bottom((-(1f - t) * 48f).px) }
        control()
        val shownApp = model.widgetPickerApp
        div {
            row(); itemsCenter(); gap(8.px); flexNone()
            if (shownApp != null) {
                div {
                    id("widgets-back"); size(36.px); roundedFull(); cursorPointer(); col(); itemsCenter(); justifyCenter()
                    bg(Color.White.withAlpha(0.12f)); active { opacity(0.6f) }
                    onClick { model.closeWidgetApp() }
                    icon(BackIcon) { size(18.px); stroke(2.4f); color(Color.White) }
                }
            }
            text(shownApp ?: "Widgets") { size(20.px); weight(FontWeight.Medium); flex1(); ellipsis() }
            div {
                id("close-widgets"); px(14.px); py(8.px); roundedFull(); cursorPointer(); bg(Color.White.withAlpha(0.12f))
                active { opacity(0.6f) }
                onClick { model.closeWidgetPicker() }
                text("Close") { size(14.px) }
            }
        }
        val apps = model.widgetApps
        if (apps.isEmpty()) text("No widgets to add") { size(14.px); color(Color.White.withAlpha(0.7f)) }
        div {
            // A new list for every app opened, so it starts at its top and not where the last one
            // was scrolled to; the list of apps keeps its place.
            id(if (shownApp == null) "widget-list" else "widget-list-${model.widgetAppVisits}")
            col(); gap(6.px); minH(0.px); shrink(1f); overflowYScroll()
            if (shownApp == null) {
                // First the apps, as Android's launchers list them; their widgets one tap further.
                for ((app, providers) in apps) div {
                    id("widget-app-$app")
                    row(); itemsCenter(); gap(12.px); p(10.px); rounded(16.px); cursorPointer(); flexNone()
                    bg(Color.White.withAlpha(0.06f)); active { opacity(0.6f) }
                    onClick { model.openWidgetApp(app) }
                    val image = providers.firstNotNullOfOrNull { it.icon }
                    if (image != null) img(image) { size(36.px); flexNone() }
                    else cover(app, 220f, 260f, 36.px, radius = 10.px)
                    div {
                        col(); flex1(); minW(0.px)
                        text(app) { size(15.px); ellipsis() }
                        text(if (providers.size == 1) "1 widget" else "${providers.size} widgets") {
                            size(12.px); color(Color.White.withAlpha(0.6f)); ellipsis()
                        }
                    }
                }
            } else {
                for (provider in model.widgetProviders.filter { it.app == shownApp }) div {
                    id("pick-${provider.id}")
                    col(); gap(8.px); p(12.px); rounded(18.px); cursorPointer(); flexNone()
                    bg(Color.White.withAlpha(0.06f)); active { opacity(0.6f) }
                    onClick { model.pickWidget(provider) }
                    widgetPreview(provider, model.widgetPreviews[provider.id])
                    div {
                        row(); itemsCenter(); gap(8.px)
                        text(provider.label) { size(15.px); flex1(); ellipsis() }
                        text("${provider.cols} × ${provider.rows}") { size(12.px); color(Color.White.withAlpha(0.6f)) }
                    }
                }
            }
        }
    }

    /**
     * What a widget will look like: its preview at its width and height, or, where its app
     * gives none, its icon in a frame of its size.
     */
    private fun ParentElement.widgetPreview(provider: WidgetProvider, preview: Image?) = div {
        col(); itemsCenter(); justifyCenter(); w(Fraction(1f)); minH(64.px); p(8.px)
        rounded(14.px); bg(Color.White.withAlpha(0.05f))
        if (preview != null) {
            // As wide as it fits, in the preview's own proportions.
            val width = (pageWidth - 88f).coerceAtLeast(120f)
            val height = (width * preview.height / preview.width.coerceAtLeast(1)).coerceAtMost(240f)
            img(preview) { w((height * preview.width / preview.height.coerceAtLeast(1)).px); h(height.px); flexNone() }
        } else {
            h((provider.rows * 44).px)
            val image = provider.icon
            if (image != null) img(image) { size(40.px); flexNone() } else cover(provider.app, 220f, 260f, 40.px, radius = 12.px)
        }
    }

    private fun ParentElement.settingRow(label: String, choices: Div.() -> Unit) = div {
        row(); itemsCenter(); gap(8.px); flexNone()
        text(label) { size(15.px); flex1(); minW(0.px); ellipsis(); color(Color.White.withAlpha(0.9f)) }
        // Every row's choices are at least as wide as the others and split it evenly, so they
        // line up in one column down the sheet, wide enough for "Centred" and "Custom"; with a
        // large font they grow instead of cutting their labels.
        div {
            row(); gap(2.px); p(3.px); minW(CHOICES_WIDTH.px); flexNone(); roundedFull(); bg(Color.White.withAlpha(0.08f))
            choices()
        }
    }

    private fun Div.choice(key: String, label: String, selected: Boolean, pick: () -> Unit) {
        val chip = Div()
        chip.apply {
            id(key); selected(selected)
            flex1(); minW(0.px); row(); justifyCenter(); py(8.px); roundedFull(); cursorPointer()
            if (selected) bg(LauncherColors.Accent) else active { opacity(0.6f) }
            onClick { if (!selected) pick() }
            text(label) {
                size(13.px); color(if (selected) Color.Black else Color.White)
                if (selected) weight(FontWeight.Medium)
            }
        }
        add(chip)
    }

    // -----------------------------------------------------------------------------------------
    // One app
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.appIcon(app: LauncherApp, source: DragSource, label: Boolean, onto: DropSlot.Folder? = null) = div {
        id(app.id)
        col(); itemsCenter(); gap(6.px); cursorPointer(); minW(0.px); maxW(Fraction(1f)); relative()
        active { opacity(0.6f) }
        onMouseDown { event ->
            // The root sees the press too and decides what it becomes.
            event.propagate()
            pressedApp = app to source
        }
        fun tap(from: Rect?) {
            when {
                model.editing && source != DragSource.Drawer -> {}
                // The drawer gliding out takes no taps.
                source == DragSource.Drawer && !model.drawerOpen -> {}
                else -> model.open(app, from)
            }
        }
        onClick { event -> if (!takeSwallowedClick()) tap(event.bounds) }
        // A screen reader's double tap comes without a press of its own: what the last swipe or
        // drag left to swallow is not for it.
        onAccessibilityAction(AccessibilityAction.Default) { swallowClick = false; tap(null) }
        onContextMenu { model.openMenu(app, it.position) }
        val count = model.badge(app)
        // Read by its name alone, also in the dock, where no name shows, and not as the letter
        // of a glyph followed by the name.
        this.label(if (count > 0) "${app.label}, $count new" else app.label)

        val side = iconSide(label)
        div {
            relative(); flexNone()
            if (onto != null) dropOntoIcon(onto, side)
            appGlyph(app, side)
            if (count > 0) countBadge(count)
        }
        if (label) {
            // In the colour of the text around it: dark on a light wallpaper, white in the drawer.
            text(app.label) { size(12.px); ellipsis(); textCenter(); maxW(Fraction(1f)) }
        }
        if (model.editing && source != DragSource.Drawer) {
            removeBadge("remove", app.label) { model.askRemoval(Removal.App(app.id, app.label, fromDock = source == DragSource.Dock)) }.absolute().top((-6).px).left((-2).px)
        }
        val at = model.menu?.takeIf { it.first == app.id }?.second
        contextMenu(at, onClose = { model.closeMenu() }) {
            val shortcuts = model.menuShortcuts
            for (shortcut in shortcuts) item(shortcut.label) { model.startShortcut(app, shortcut) }
            if (shortcuts.isNotEmpty()) separator()
            when {
                model.isOnHome(app) -> item("Remove from home") { model.removeFromHome(app) }
                else -> item("Add to home") { model.addToHome(app) }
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

    /**
     * Makes the icon box it is called in a place to drop an app onto ([onto]), with a halo behind
     * the icon while the dragged app would land there.
     */
    private fun Div.dropOntoIcon(onto: DropSlot.Folder, side: Px) {
        onHover { inside -> hoverIcon(onto, inside) }
        if (model.drag?.over == onto) {
            div {
                id("onto")
                absolute(); left((-8).px); top((-8).px); size((side.value + 16f).px)
                rounded(((side.value + 16f) * 0.3f).px); bg(Color.White.withAlpha(0.35f))
            }
        }
    }

    /**
     * A folder on a page: up to four of its apps small, in a frosted square, and its name. A tap
     * opens it, a long press lifts it as an app would be.
     */
    private fun ParentElement.folderIcon(cell: HomeCell.Folder, source: DragSource, onto: DropSlot.Folder?) = div {
        val folder = cell.folder
        id(folder.id)
        col(); itemsCenter(); gap(6.px); cursorPointer(); minW(0.px); maxW(Fraction(1f)); relative()
        active { opacity(0.6f) }
        onMouseDown { event ->
            event.propagate()
            pressedApp = model.asApp(folder) to source
        }
        onClick { if (!takeSwallowedClick()) model.openFolder(folder.id) }
        onAccessibilityAction(AccessibilityAction.Default) { swallowClick = false; model.openFolder(folder.id) }
        val name = folder.name.ifBlank { LauncherModel.DEFAULT_FOLDER_NAME }
        val count = model.badge(folder)
        val what = "folder with ${cell.apps.size} apps"
        label((if (name == LauncherModel.DEFAULT_FOLDER_NAME) what.replaceFirstChar { it.uppercase() } else "$name, $what") +
            if (count > 0) ", $count new" else "")
        val side = iconSide(true)
        div {
            relative(); flexNone()
            if (onto != null) dropOntoIcon(onto, side)
            folderGlyph(cell.apps, side)
            if (count > 0) countBadge(count)
        }
        if (model.settings.homeLabels) text(name) { size(12.px); ellipsis(); textCenter(); maxW(Fraction(1f)) }
        if (model.editing) {
            removeBadge("remove", name) { model.askRemoval(Removal.App(folder.id, folder.name)) }.absolute().top((-6).px).left((-2).px)
        }
    }

    /** A folder's icon: the first four of [apps] small, two by two, in a frosted square. */
    private fun ParentElement.folderGlyph(apps: List<LauncherApp>, side: Px) = div {
        val inset = side.value * 0.12f
        val gap = side.value * 0.06f
        val mini = Px((side.value - 2f * inset - gap) / 2f)
        size(side); flexNone(); col(); gap(gap.px); p(inset.px)
        rounded((side.value * 0.3f).px); bg(Color.White.withAlpha(0.28f))
        for (row in 0 until 2) div {
            row(); gap(gap.px)
            for (column in 0 until 2) {
                val app = apps.getOrNull(row * 2 + column)
                if (app != null) appGlyph(app, mini) else div { size(mini) }
            }
        }
    }

    /**
     * An open folder, over the home screen: its name, which can be edited, and its apps. A tap
     * beside it or back closes it; a long press lifts an app out of it.
     */
    private fun ParentElement.folderSheet(folder: LauncherFolder) = div {
        id("folder-open")
        absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px)
        col(); itemsCenter(); px(20.px)
        // With the keyboard up (its name being edited) the panel goes to the top of the room
        // above it, so the name and the first apps stay in sight; else it sits in the middle.
        if (SystemAppearance.keyboardHeight > 0f) justifyStart() else justifyCenter()
        // The safe area's bottom counts the keyboard in.
        pt((12f + SystemAppearance.safeArea.top).px); pb((12f + SystemAppearance.safeArea.bottom).px)
        bg(Color.Black.withAlpha(0.45f)); textColor(Color.White)
        // A swipe here turns no page and pulls no drawer.
        control()
        onClick { if (!takeSwallowedClick()) model.closeFolder() }
        val apps = model.appsOf(folder)
        div {
            id("folder-panel")
            // On a phone on its side, or above the keyboard, it is as high as there is room.
            col(); gap(16.px); p(20.px); w(Fraction(1f)); maxW(380.px); minH(0.px)
            rounded(28.px); bg(LauncherColors.Folder.withAlpha(0.96f))
            shadow(Color.Black.withAlpha(0.5f), 24.px)
            animate(1f, 180, Easing.EaseOut, from = 0f) { t -> top(((1f - t) * 24f).px) }
            // A tap on the panel, between its apps, leaves it open.
            onClick {}
            role(Role.Dialog); label(folder.name.ifBlank { LauncherModel.DEFAULT_FOLDER_NAME })
            textField(folder.name, placeholder = LauncherModel.DEFAULT_FOLDER_NAME, style = {
                id("folder-name"); h(44.px); flexNone(); px(16.px); rounded(14.px)
                bg(Color.White.withAlpha(0.1f)); border(0.px, Color.Transparent)
                textColor(Color.White); placeholderColor(Color.White.withAlpha(0.6f))
                textSize(18.px); fontWeight(FontWeight.Medium)
            }) { model.renameFolder(folder.id, it) }
            // A folder holds as many apps as one puts in, and its panel never grows past four
            // rows: the rest is reached by scrolling, and a mark at the side says where one is.
            div {
                relative(); col(); minH(0.px); mt((-FOLDER_TOP).px)
                // Larger icons (the setting) make taller rows, not a taller panel.
                val rowHeight = maxOf(FOLDER_ROW_HEIGHT - 16f, iconSide(true).value + 22f)
                div {
                    id("folder-apps")
                    col(); gap(16.px); pt(FOLDER_TOP.px); minH(0.px); overflowYScroll()
                    maxH((FOLDER_ROWS * FOLDER_ROW_HEIGHT - 16 + FOLDER_TOP).px)
                    scrollbars(false); trackScroll(folderScroll)
                    for (row in apps.chunked(FOLDER_COLUMNS)) div {
                        // Of one height whatever the font gives the names, so that four rows
                        // are exactly what fits and a folder of sixteen has nothing to scroll.
                        row(); flexNone(); h(rowHeight.px)
                        for (app in row) appIcon(app, DragSource.Folder, label = true).w(Fraction(1f / FOLDER_COLUMNS)).px(4.px)
                    }
                }
                // Painted after the apps, so it reads where this frame has scrolled them to.
                // Nothing to scroll, nothing drawn: that depends on the room, not on how many apps.
                div {
                    id("folder-scroll"); absolute(); top(FOLDER_TOP.px); bottom(0.px); right((-13).px); w(4.px)
                    canvas({ sizeFull() }) {
                        val most = folderScroll.maxScrollY
                        if (most <= 0f) return@canvas
                        val long = (height * height / (height + most)).coerceAtLeast(28f)
                        val at = (height - long) * (folderScroll.scrollY / most).coerceIn(0f, 1f)
                        quad(Rect(0f, 0f, width, height), Color.White.withAlpha(0.08f), radius = width / 2f)
                        quad(Rect(0f, at, width, long), Color.White.withAlpha(0.55f), radius = width / 2f)
                    }
                }
            }
        }
    }

    /** How many notifications an app has, at its icon's corner, as Android's launchers show it. */
    private fun ParentElement.countBadge(count: Int) = div {
        id("badge")
        if (model.settings.badgeStyle == BadgeStyle.Dot) {
            // Only that there is something, as Pixel's launcher shows it; the label still says how much.
            absolute(); top((-2).px); right((-2).px); size(12.px); roundedFull()
            bg(BadgeColor); border(1.5.px, Color.Black.withAlpha(0.25f))
            return@div
        }
        absolute(); top((-5).px); right((-7).px); minW(20.px); h(20.px); px(5.px); roundedFull()
        row(); itemsCenter(); justifyCenter()
        bg(BadgeColor); border(1.5.px, Color.Black.withAlpha(0.25f))
        text(if (count > 99) "99+" else count.toString()) { size(11.px); weight(FontWeight.Bold); color(Color.White) }
    }

    /** In the edit mode: the button at a corner that takes an app or the clock off the home screen. */
    private fun ParentElement.removeBadge(key: String, name: String, remove: () -> Unit) = cornerBadge(key, MinusIcon, "Remove $name", remove)

    /** In the edit mode: a round button at a corner of an item, such as remove or settings. */
    private fun ParentElement.cornerBadge(key: String, path: String, name: String, action: () -> Unit) = div {
        id(key); label(name)
        size(24.px); roundedFull(); cursorPointer()
        col(); itemsCenter(); justifyCenter()
        bg(LauncherColors.Badge); border(1.5.px, Color.White.withAlpha(0.85f))
        control()
        onClick { action() }
        icon(path) { size(14.px); stroke(2.6f); color(Color.White) }
    }

    private fun ParentElement.appGlyph(app: LauncherApp, side: Px) {
        val image = app.icon
        if (image != null) {
            img(image) { size(side); flexNone() }
        } else {
            cover(app.label, app.hue, app.hue + 40f, side, radius = Px(side.value * 0.3f))
        }
    }

    private fun iconSide(label: Boolean): Px {
        // A phone on its side is wide, not large: its cells are a little narrower than upright.
        val base = if (compact || landscape || !label) 56f else 60f
        return Px(kotlin.math.round(base * model.settings.iconSize.scale))
    }

    /** Marks a press on this element as one on a control: holding it starts no edit mode. */
    private fun Div.control() {
        onMouseDown { event ->
            event.propagate()
            pressedControl = true
        }
    }

    /** Whether this click ends a long press, a drag or a swipe and is no tap; it is taken. */
    private fun takeSwallowedClick(): Boolean {
        if (!swallowClick) return false
        swallowClick = false
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Presses: tap, long press, swipes and drags
    // -----------------------------------------------------------------------------------------

    private fun forgetPressedElement() {
        pressedApp = null
        pressedWidget = null
        pressedControl = false
    }

    private fun beginPress(event: MouseEvent) {
        swallowClick = false
        val app = pressedApp
        val widget = pressedWidget.takeIf { !model.drawerOpen }
        val control = pressedControl
        forgetPressedElement()
        val p = Press(
            window = event.window,
            start = event.position,
            app = app?.first,
            source = app?.second,
            widget = widget.takeIf { app == null },
            inDrawer = model.drawerOpen,
            onFreePlace = app == null && widget == null && !control && !model.drawerOpen && model.openFolder == null,
            arriving = model.arriving,
            arrivals = model.arrivals,
        )
        press = p
    }

    /**
     * A finger stayed on the press: an app's menu, a lifted app or the edit mode. The window
     * holds the press from here on, so moving the finger drags (even out of the drawer, which
     * would otherwise take the move as a scroll; an Android widget's own view lets go of it, K2),
     * and lifting it is no click.
     */
    private fun longPress(event: MouseEvent) {
        val p = press
        // A finger that unlocked the phone on the sensor under the screen rests on the home
        // screen as it appears: that is no long press (it started the edit mode by itself).
        val stillArriving = p != null && (p.arriving || p.arrivals != model.arrivals)
        val wanted = p != null && p.gesture == Gesture.None && !stillArriving &&
            (p.app != null || (!model.editing && (p.widget != null || p.onFreePlace)))
        if (p == null || !wanted) {
            // A long press here means nothing: the touch goes on as if it had none.
            event.propagate()
            return
        }
        p.longPressed = true
        val app = p.app
        when {
            // As on Android's launchers: the widget is lifted once the finger moves.
            app == null -> model.startEditing()
            // In the edit mode a long press lifts the app at once.
            model.editing && p.source != DragSource.Drawer -> startDrag(p, app, p.last)
            // A folder has no menu: moving the finger lifts it.
            model.isFolder(app.id) -> {}
            else -> model.openMenu(app, p.start)
        }
    }

    /**
     * A right click: on an app its own handler opens the menu; on a free place of the home
     * screen, the clock or a widget it starts the edit mode, as a finger's long press does.
     */
    private fun rightPress() {
        val onFreePlace = pressedApp == null && !pressedControl && !model.drawerOpen && model.openFolder == null
        forgetPressedElement()
        if (onFreePlace && !model.editing) model.startEditing()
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
        val pullHeight = (windowHeight * PULL_HEIGHT).coerceAtLeast(1f)
        when (p.gesture) {
            Gesture.Drag, Gesture.WidgetDrag -> {
                model.dragTo(at)
                followEdge(at)
            }
            Gesture.PageSwipe -> homeStrip.follow(dx - p.slop)
            Gesture.DrawerSwipe -> drawerStrip.follow(dx - p.slop)
            Gesture.PullUp -> pull = (-dy / pullHeight).coerceIn(0f, 1f)
            Gesture.PullDown -> pull = (1f - dy / pullHeight).coerceIn(0f, 1f)
            // Once, as soon as the swipe is clearly one: the system's shade follows the finger
            // no further, it opens on its own.
            Gesture.ShadeDown -> if (dy > SHADE_PULL) {
                p.gesture = Gesture.Ignored
                model.showNotifications()
            }
            Gesture.Ignored -> {}
            Gesture.None -> {
                if (hypot(dx, dy) <= PRESS_SLOP) return
                swallowClick = true
                val app = p.app
                when {
                    app != null && (p.longPressed || (model.editing && p.source != DragSource.Drawer)) ->
                        startDrag(p, app, at)
                    p.widget != null && (p.longPressed || model.editing) -> {
                        p.window.holdPress()
                        p.gesture = Gesture.WidgetDrag
                        model.startWidgetDrag(at, p.widget)
                    }
                    p.longPressed -> p.gesture = Gesture.Ignored
                    model.openFolder != null -> p.gesture = Gesture.Ignored
                    p.inDrawer -> p.gesture = when {
                        abs(dx) > abs(dy) -> {
                            p.slop = dx.coerceIn(-PRESS_SLOP, PRESS_SLOP)
                            drawerStrip.grab()
                            Gesture.DrawerSwipe
                        }
                        dy > 0 -> Gesture.PullDown
                        else -> Gesture.Ignored
                    }
                    abs(dx) > abs(dy) -> {
                        p.slop = dx.coerceIn(-PRESS_SLOP, PRESS_SLOP)
                        homeStrip.grab()
                        p.gesture = Gesture.PageSwipe
                    }
                    dy < 0 && !model.editing -> p.gesture = Gesture.PullUp
                    !model.editing -> p.gesture = Gesture.ShadeDown
                    else -> p.gesture = Gesture.Ignored
                }
                // A swipe or a pull is the launcher's: an Android widget under the finger lets go
                // of the press (K2), so that its buttons do not take the release.
                if (p.gesture != Gesture.Ignored) p.window.holdPress()
                if (p.gesture != Gesture.Drag && p.gesture != Gesture.WidgetDrag) movePress(at)
            }
        }
    }

    /**
     * Ends the press; [velocityX] and [velocityY] are how fast a finger lifted, to the left and
     * upwards negative, or 0. A [cancelled] press was taken away: it is no tap, and a drag puts
     * its app back.
     */
    private fun endPress(velocityX: Float = 0f, velocityY: Float = 0f, cancelled: Boolean = false) {
        val p = press ?: return
        press = null
        // Before the tap's click, which may end the edit mode.
        val freeTap = !cancelled && p.onFreePlace && p.gesture == Gesture.None && !p.longPressed && !model.editing
        freeTaps = if (freeTap) freeTaps + 1 else 0
        stopEdgeTurn()
        reorderJob?.cancel()
        reorderJob = null
        hoveredSlot = null
        hoveredIcon = null
        val dx = p.last.x - p.start.x
        when (p.gesture) {
            Gesture.Drag, Gesture.WidgetDrag -> if (cancelled) {
                model.cancelDrag()
            } else {
                // Felt where it lands, as the lift was by the long press (K4); a drop on no
                // place goes back and is not.
                val lands = model.drag?.over != null || model.widgetDrag?.let { it.over != null || it.removing } == true
                model.drop()
                if (lands) p.window.performHaptic(Haptic.Drop)
            }
            Gesture.PageSwipe -> {
                val before = model.page
                val page = if (cancelled) before else pageAfter(before, homeStrip.count, dx, velocityX)
                model.showPage(page, homeStrip.letGo(page, velocityX))
                // The launcher turns its pages itself, not with a pager: the snap ticks here.
                if (model.page != before) p.window.performHaptic(Haptic.Tick)
            }
            Gesture.DrawerSwipe -> {
                val page = if (cancelled) drawerPage else pageAfter(drawerPage, drawerPages, dx, velocityX)
                model.showDrawerPage(page, drawerStrip.letGo(page, velocityX))
            }
            Gesture.PullUp, Gesture.PullDown -> {
                // A flick decides by its direction, whichever way the pull started; a slow lift
                // by how far the drawer came.
                val open = when {
                    // Taken away, the drawer goes back to where it was.
                    cancelled -> model.drawerOpen
                    velocityY <= -PULL_FLING -> true
                    velocityY >= PULL_FLING -> false
                    p.gesture == Gesture.PullUp -> pull > PULL_TURN
                    else -> pull >= 1f - PULL_TURN
                }
                val millis = glideMillis(if (open) 1f - pull else pull, if (open) -velocityY else velocityY)
                when {
                    open == model.drawerOpen -> model.settleDrawer(millis)
                    open -> model.openDrawer(millis)
                    else -> model.closeDrawer(millis)
                }
                pull = -1f
            }
            else -> {}
        }
    }

    /** How long the drawer glides over [remaining] of its way (0 to 1), let go of at [speed] towards where it goes. */
    private fun glideMillis(remaining: Float, speed: Float): Int =
        settleMillis(remaining * windowHeight * PULL_HEIGHT, speed, LauncherModel.DRAWER_MILLIS)

    /**
     * The page of [count] to show when a finger that swiped [dx] sideways over page [page] lifts at
     * [velocityX]: a flick turns the page however short it was, and one back the way it came stays;
     * a slow finger turns it once it went far enough.
     */
    private fun pageAfter(page: Int, count: Int, dx: Float, velocityX: Float): Int {
        val turn = pageWidth * PAGE_TURN
        val step = when {
            velocityX <= -PAGE_FLING -> if (dx < 0f) 1 else 0
            velocityX >= PAGE_FLING -> if (dx > 0f) -1 else 0
            dx < -turn -> 1
            dx > turn -> -1
            else -> 0
        }
        return (page + step).coerceIn(0, count - 1)
    }

    /** Turns the page while a dragged app or the clock rests at the screen's side, over the pages. */
    private fun followEdge(at: Point) {
        val over = if (model.dragInDrawer) overDrawerPages else overPager
        val direction = when {
            !over -> 0
            at.x < EDGE_WIDTH -> -1
            at.x > pageWidth - EDGE_WIDTH -> 1
            else -> 0
        }
        if (direction == edgeDirection) return
        stopEdgeTurn()
        if (direction != 0) startEdgeTurn(direction)
    }

    private fun startEdgeTurn(direction: Int) {
        edgeDirection = direction
        edgeJob = launch {
            while (model.drag != null || model.widgetDrag != null) {
                delay(EDGE_MILLIS)
                if (model.dragInDrawer) model.dragToDrawerPage(direction, drawerPages) else model.dragToPage(direction)
            }
        }
    }

    private fun stopEdgeTurn() {
        edgeJob?.cancel()
        edgeJob = null
        edgeDirection = 0
    }

    /** The text colour on the home screen: near black on a light wallpaper, white on a dark one. */
    private fun ink(dark: Boolean): Color = if (dark) rgb(0x1B1B1F) else Color.White

    private companion object {
        const val ChevronUp = "M5 15l7-7 7 7"
        /** The height under which a window wider than high gets the side-by-side home screen. */
        const val LANDSCAPE_MAX_HEIGHT = 520f
        const val LANDSCAPE_DOCK_WIDTH = 72f
        /** Wider than the dock ever gets, so that its slots count as one line of a grid. */
        const val DOCK_LINE = LauncherModel.DOCK_SIZE + 1
        const val BackIcon = "M15 5l-7 7 7 7"
        const val HomeIcon = "M4 11l8-7 8 7M6 9.5V20h12V9.5"
        const val PlusIcon = "M12 5v14M5 12h14"
        const val WidgetsIcon = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
        const val PlayIcon = "M8 5l11 7-11 7z"
        const val MinusIcon = "M6 12h12"
        const val CloseIcon = "M6 6l12 12M18 6L6 18"
        const val CheckIcon = "M5 12.5l4.5 4.5L19 7"
        const val TrashIcon = "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"
        const val WallpaperIcon = "M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4"
        const val SlidersIcon = "M4 7h9M17 7h3M15 5v4M4 17h3M11 17h9M9 15v4"

        /** The badges' red, as on Android's own launchers. */
        val BadgeColor = rgb(0xE5453A)

        /** The shadow under the home screen's light text: the clock, the date and the labels. */
        val LabelShadow = TextShadow(Color.Black.withAlpha(0.55f), offsetY = 1f, blur = 4f)

        /** The kids mode's green, kpui's own dark-theme green: the apps a parent picked. */
        val KidsGreen = KpuiGreen.Dark

        /** Behind the kids mode's tiles: dark enough for white labels on any wallpaper. */
        val KidsGlass = rgb(0x101018).withAlpha(0.38f)

        /** The view's own wallpapers, where there is no system one (the desktop, the tests). */
        val DarkWallpaper = linearGradient(160f, 0f to hsla(262f, 0.42f, 0.34f), 0.55f to hsla(228f, 0.48f, 0.22f), 1f to hsla(200f, 0.60f, 0.14f))
        val LightWallpaper = linearGradient(160f, 0f to hsla(330f, 0.55f, 0.90f), 0.55f to hsla(280f, 0.45f, 0.86f), 1f to hsla(210f, 0.55f, 0.84f))
    }
}
