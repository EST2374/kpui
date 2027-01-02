package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.Follows
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.KpuiGreen
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.sheetCorners
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.cover
import dev.kpui.examples.apps.noMatchWords
import dev.kpui.examples.apps.searchPill
import dev.kpui.examples.apps.tickCorners
import dev.kpui.skin.*
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * The launcher's own colours. It draws on a wallpaper rather than on a theme's window, so its
 * sheets and cards are dark with white text in its own look; these are kept here, one name each,
 * instead of being written out wherever a sheet or a chip needs them. In another skin the sheets have
 * the colours of that one.
 */
internal object LauncherColors {
    /** The light blue accent: the selected choice, primary buttons, notices that ask for access. */
    val Accent: Color get() = skinned()?.accent ?: AppLook.color?.dark ?: OwnAccent

    /** What is written on [Accent]. */
    val OnAccent: Color get() = skinned()?.onAccent ?: Color.Black

    /** The accent as designed, where the user picked no colour for all apps ([AppLook]). */
    val OwnAccent = rgb(0x8AB4F8)

    /** Sheets, dialogs and the kids mode's set-up page (white text on it, 16:1). */
    val Sheet: Color get() = skinned()?.surface ?: rgb(0x202027)

    /** What is written on a [Sheet], and with less of it its fields and quiet buttons. */
    val OnSheet: Color get() = skinned()?.text ?: Color.White

    /** A notice over the home screen, a little lighter than a sheet so it lifts off it. */
    val Notice: Color get() = skinned()?.surface ?: rgb(0x2A2A33).withAlpha(0.96f)

    /** The round corner buttons of the edit mode (remove, settings). */
    val Badge = rgb(0x3C3C44)

    /** A soft red for messages on the dark sheets, such as a wrong PIN (10.6:1 on [Sheet]). */
    val Error: Color get() = skinned()?.danger ?: rgb(0xF2B8B5)

    /** The red of what cannot be taken back: "Uninstall" in the drop bar and among the commands. */
    val Danger = rgb(0xFF8A80)

    /** The night behind the drawer and under the kids mode's glass, where no wallpaper shows. */
    val Night = rgb(0x101018)

    /** What stands for a weather widget where the platform draws none: a sky and its sun. */
    val SampleSky = rgb(0x2F6FB5)
    val SampleSun = rgb(0xFFD54F)

    /** The same for a music widget: its card and the cover on it. */
    val SampleMusic = rgb(0x3A2A4A)
    val SampleCover = rgb(0xE0679F)

    // The colours of the skin that is worn, if it is not the launcher's own look.
    private fun skinned(): Palette? = CurrentSkin.current?.takeUnless { it.skin.isDefault }?.theme?.palette
}

/**
 * The launcher's corners. What belongs to the home screen is round, as the icons on it are: the
 * dock, a folder's icon, a widget's place, chips and pills. What the launcher opens over the
 * home screen is cut with [drop], as the apps' surfaces are, in three sizes; a sheet that comes
 * up from the bottom is round at its top by [Panel].
 */
internal object LauncherShape {
    /** A panel over the home screen: a dialog, an open folder, a tile of the kids mode. */
    const val Panel = 28f

    /** A row, a card, a field or a button in a panel, in a sheet or in the bar of the edit mode. */
    const val Card = 16f

    /** What lies inside a card: a widget's preview. */
    const val Inset = 12f

    /** A widget's place on a page: its frame, where it lands, the outline of the cells. */
    val Place = 24.px

    /** A widget itself, inside its frame. */
    val Widget = 18.px
}

/** The launcher's look: dark, because it sits on a wallpaper, with a light blue accent. */
fun launcherThemes(): Themes {
    val dark = Theme.dark().withAccent(LauncherColors.OwnAccent, onAccent = Color.Black)
    return AppThemes(light = dark, dark = dark, mode = ThemeMode.Dark, follows = Follows.ShapeAndColour)
}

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

/** How far the drawer slides as it glides in or out. */
private const val DRAWER_SHIFT = 72f

/** The part of the drawer's way in which the home screen fades out, before the drawer's apps fade in. */
private const val CROSSFADE = 0.35f

/** How far a finger swipes down on the home screen before the notification shade comes. */
private const val SHADE_PULL = 48f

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

/** How far such a band stands from the sides of its cells. */
private const val WIDGET_MARGIN = 10f

/** The handles at a widget's sides in the edit mode: how long, and how far a finger may miss them. */
private const val HANDLE = 28f
private const val HANDLE_REACH = 14f

/** How much of a home page's cell an icon of the usual size fills at most, from side to side. */
private const val CELL_FILL = 0.72f

/** How much of its share of the dock an icon fills at most. */
private const val DOCK_FILL = 0.93f

/** What a page keeps free above and below its rows. */
private const val AROUND_ROWS = 24f

/** The same on a phone on its side. */
private const val LANDSCAPE_AROUND_ROWS = 18f

/** What an app's name takes of a home page's row, with the gap above it and some air. */
private const val LABEL_ROOM = 25f

/** The least a low screen makes of an icon: a finger still finds it. */
private const val LEAST_ICON = 36f

/** How tall a row of the drawer's grid is at least. */
private const val DRAWER_ROW = 100f

/** How tall the row with the drawer's tabs is, where there are work apps. */
private const val DRAWER_TABS = 44f

/** The same on a phone on its side, where 100 leaves two rows: an icon and its label need 80. */
private const val DRAWER_ROW_LANDSCAPE = 84f

/** How tall a row is where a skin makes lines of the apps, and the icon in it. */
private const val LINE_ROW = 60f
private const val LINE_ICON = 40f

/** What of a line takes the press: all of it but a little room to the next, not only as much as the icon is high. */
private const val LINE_PRESS = 56f

/** How high a row of the search's other results is. */
private const val RESULT_ROW = 44f

/** What a press on the launcher has turned into, once the finger moved. */
private enum class Gesture { None, PageSwipe, DrawerSwipe, PullUp, PullDown, ShadeDown, Drag, WidgetDrag, WidgetResize, Ignored }

/**
 * What a drop bar offers a dragged app: to take it off, in the words of [remove] (`null`: to carry
 * it onto the home screen instead), and to uninstall it. The finger is over [over].
 */
private data class DropOffer(val remove: String?, val canUninstall: Boolean, val over: DropSlot?)

/** An app's or a folder's [icon] as a place to drop an app onto, in the [cell] whose apps make room beside it. */
private class Onto(val icon: DropSlot, val cell: DropSlot)

/** Where a widget was last shown ([spot]) and where it glides there from. */
private class WidgetShown(val spot: WidgetSpot, var from: WidgetSpot)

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
    /** The side of [widget] that the press took, and how large a cell is there. */
    val edge: WidgetEdge?,
    val cell: Size,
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

    /** How many cells the [edge] was moved. */
    var edgeCells = 0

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

    // How fast the finger that let go of it was, in pixels a second.
    private var speed by state(0f)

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

    /** The finger is gone, at [velocityX] pixels a second: the strip goes on to the page that shows. */
    fun letGo(velocityX: Float) {
        // Past an end it moved a third as fast as the finger.
        speed = if (shown > 0f || shown < end) velocityX / OVERSCROLL else velocityX
        held = null
    }

    /** Puts the strip where the finger holds it, or lets it go to [page]. */
    protected fun Div.slide(page: Int) {
        // Absolute, because `left` moves nothing that is laid out in the flow (FEEDBACK.md,
        // launcher 10).
        absolute(); top(0.px); bottom(0.px); row(); w((width * count).px)
        val at = held
        animate(at ?: (-page * width), LauncherModel.PAGE_SPRING, held = at != null, velocity = speed) {
            shown = it
            left(it.px)
            standsAt(it)
        }
    }

    /** Told where the strip's left side is drawn, with every frame that moves it. */
    protected open fun standsAt(left: Float) {}

    private val end: Float get() = -(count - 1) * width

    private companion object {
        const val OVERSCROLL = 3f
    }
}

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
 *
 * Where everything is on the home screen and in the drawer, and how it looks, is up to the skin
 * that [skins] wear ([LauncherContract]). What a finger does is the launcher's own in all of them.
 */
class LauncherView(
    val model: LauncherModel,
    val themes: Themes = launcherThemes(),
    val systemWallpaper: Boolean = false,
    val skins: SkinHost = launcherSkins(),
) : View() {
    // The launcher is dark in its own look, whatever the phone is; a skin goes by the phone.
    private val look = SkinThemes(skins, themes, skinned = Themes(LauncherContract.light, LauncherContract.dark, ThemeMode.System))

    private val settings = LauncherSettingsView(model, skins) { app, side -> appGlyph(app, side) }

    private var press: Press? = null
    // Set by the element a press starts on, read by the root's handler that the press reaches
    // last: an app, a widget, or a control whose long press means nothing.
    private var pressedApp: Pair<LauncherApp, DragSource>? = null
    private var pressedWidget: String? = null
    private var pressedEdge: WidgetEdge? = null
    private var pressedCell = Size(0f, 0f)
    private var pressedControl = false
    // How many presses in a row ended as taps on a free place of the home screen outside the
    // edit mode: a double tap locks only when both of its taps were such, and not when the
    // first one ended the edit mode.
    private var freeTaps = 0
    private var edgeJob: Job? = null
    private var edgeDirection = 0
    // The page's cell a dragged app is over, the icon in it if the app is over that, and the
    // wait before the apps there make room.
    private var hoveredSlot: DropSlot? = null
    private var hoveredIcon: DropSlot? = null
    private var reorderJob: Job? = null
    // Where the open folder's apps are scrolled to, for the mark beside them.
    private val folderScroll = ScrollHandle()
    // Each app's cell on its page as last shown, and the cell it came from, so that an app the
    // others push aside glides there instead of jumping. Keyed by app id: cells are keyed by place.
    // One map per place an icon can glide in: the home screen's pages, the dock, the drawer.
    private val shownAt = HashMap<String, IntArray>()
    private val dockShownAt = HashMap<String, IntArray>()
    private val drawerShownAt = HashMap<String, IntArray>()
    // The same for widgets, so that one that another pushes aside, or that gets another size,
    // glides like an app (FEEDBACK.md, launcher: widgets jumped while apps glided).
    private val widgetShownAt = HashMap<String, WidgetShown>()
    // Counts the times the glides above ended and their old cells were forgotten: the icons are
    // built again then, without a glide, so that building them anew later starts none. An entity
    // of its own, read by the views that show icons: one of the launcher view's would build them
    // with every change of the launcher's (FEEDBACK.md, launcher 15).
    private val glidesEnded = Counter()
    private var glideJob: Job? = null
    private var overPager = false
    private var overDrawerPages = false
    // What the last frame measured, for the gestures: the window's height, and where the skin has the
    // home screen's pages and the drawer's, from the window's left side.
    private var windowHeight = 0f
    private var homeBox = Rect(0f, 0f, 0f, 0f)
    private var drawerBox = Rect(0f, 0f, 0f, 0f)
    // The height that the pages have whether the home screen is arranged or not: an icon keeps its size.
    private var pagesHeight = 0f
    private var dockBox = Rect(0f, 0f, 0f, 0f)

    // The home screen's and the drawer's contents are views of their own, kept while the launcher
    // lives and in the tree even where they do not show: a finger pulling the drawer, or the
    // drawer opening, renders only what moves them, not their apps (LAUNCHER-ROADMAP.md, drawer
    // cache).
    private val homeContent = HomeContent()
    private val drawerContent = DrawerContent()
    private val homeStrip = HomeStrip()
    private val drawerStrip = DrawerStrip()
    private val drawerPages: Int get() = drawerStrip.count
    // The same for the dots, which a skin may have anywhere: the strip itself changes with every move of a finger.
    private val drawerCount = Counter()

    // The drawer's page as it is shown. The model's may be past the last one: a window that
    // grew or an app that was uninstalled leaves fewer pages than when it was set, and a swipe
    // counted from there would first walk back over pages that no longer exist.
    private val drawerPage: Int get() = model.drawerPage.coerceIn(0, (drawerPages - 1).coerceAtLeast(0))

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

    override fun render(): Element = surface(look) {
        id("launcher")
        col(); relative()
        windowHeight = windowSize().height
        val lightWallpaper = model.homeTone.darkText
        val drawerShown = model.drawerOpen || model.drawerMoving || pull >= 0f
        val darkInk = darkSigns
        if (systemWallpaper) {
            bg(Color.Transparent)
            // The wallpaper is behind the bars too: their icons follow it, as the text does.
            reportContentBehindBars(dark = !darkInk, darkBehindButtons = !(homeGround()?.let(::isLight) ?: model.darkButtons), color = Color.Transparent)
        } else {
            bg(if (lightWallpaper) LightWallpaper else DarkWallpaper)
            reportContentBehindBars(dark = !darkInk, color = homeGround() ?: if (darkInk) LightGround else LauncherColors.Night)
        }
        textColor(ink(lightWallpaper))
        // The kids mode replaces the whole launcher: none of its gestures reach the tiles.
        if (model.kids.active) {
            onBack { model.kids.closePad() }
            kidsHome()
            pinPad()
            return@surface
        }
        // Back closes what is open; on the home screen itself a launcher ignores it.
        onBack {
            when {
                model.kids.pad != PinPad.Closed -> model.kids.closePad()
                model.kids.setupOpen -> model.kids.closeSetup()
                skins.isOpen -> skins.back()
                model.settingsOpen -> model.closeSettings()
                model.menu != null -> model.closeMenu()
                model.openFolder != null -> model.closeFolder()
                model.drag != null || model.widgetDrag != null || model.widgetResize != null -> model.cancelDrag()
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
        // From here on nothing under the finger is tapped, and an Android widget there lets go of
        // the press (K2), so that its buttons do not take the release.
        onDrag { drag ->
            when (drag.phase) {
                GesturePhase.Start -> if (press == null) drag.propagate()
                GesturePhase.Move -> movePress(drag.position)
                GesturePhase.End -> endPress(drag.velocityX, drag.velocityY, drag.cancelled)
            }
        }
        onMouseUp { event -> if (event.button == MouseButton.Left) endPress() }
        // The system can take a finger away mid-gesture (a widget under it keeps the touch, the
        // activity pauses): without this a pull stayed half done and the home screen half faded.
        onPressCancel { endPress(cancelled = true) }
        onLongPress { event -> longPress(event) }
        onDoubleTap {
            if (freeTaps >= 2) model.doubleTapped()
            freeTaps = 0
        }

        if (systemWallpaper && model.shadesStatusBar && homeGround() == null) statusBarShade()
        homeShade()
        drawerShade(drawerShown)
        home()
        drawer(drawerShown)
        val folder = model.openFolder?.let { model.folder(it) }
        (folder ?: model.closingFolder)?.let { folderSheet(it, open = folder != null) }
        model.drag?.let { dragged(it) }
        model.widgetDrag?.let { draggedWidget(it) }
        if (model.guide.step != null) firstGuide(drawerShown)
        settingsPage()
        skinSheet(look, LauncherContract.home, LauncherContract.drawer)
        onFileDrop { event -> event.files.firstOrNull()?.let(skins::offer) }
        widgetPicker()
        if (model.lockHintShown) lockHint()
        removalQuestion()
        kidsSetup()
        pinPad()
    }

    // -----------------------------------------------------------------------------------------
    // What is behind it all
    // -----------------------------------------------------------------------------------------

    /** The colour that stands for the wallpaper, which the launcher is told no more about than whether it is light. */
    private fun wallpaperColor(tone: WallpaperTone = model.homeTone): Color = if (tone.darkText) LightGround else LauncherColors.Night

    /** What the skin has between the wallpaper and the home screen or the drawer ([role]), if anything. */
    private fun fillOf(role: String): Color? = look.worn.over(wallpaperColor()).look(role).fill

    /** The home screen's ground where the skin covers the wallpaper, which nothing has to go by then. */
    private fun homeGround(): Color? = fillOf("home")?.takeIf { it.alpha > 0x80 }?.let { over(it, wallpaperColor()) }

    private fun over(fill: Color, ground: Color): Color = ground.mix(fill.withAlpha(1f), fill.alpha / 255f)

    private fun isLight(ground: Color): Boolean = ground.tone > 60f

    /**
     * Whether the status bar's signs are dark ([LauncherModel.darkSigns]) with the skin that is worn, which may
     * cover the wallpaper they go by, and have a light ground under all apps.
     */
    val darkSigns: Boolean get() = when {
        model.settingsOpen || look.worn.skin.isDefault -> model.darkSigns
        model.drawerOpen -> isLight(fillOf("drawer")?.let { over(it, wallpaperColor()) } ?: wallpaperColor())
        else -> homeGround()?.let(::isLight) ?: model.darkSigns
    }

    /** Whether those signs need a shade under them ([LauncherModel.signsNeedShade]): on the bare wallpaper only. */
    val signsNeedShade: Boolean get() = model.signsNeedShade && homeGround() == null

    /** The skin's ground over the wallpaper, bars included; it gives way to the drawer's. */
    private fun ParentElement.homeShade() {
        val fill = fillOf("home") ?: return
        div {
            id("home-shade"); absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px)
            animateDrawer { t -> bg(fill.withAlpha(fill.alpha / 255f * (1f - t))) }
        }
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
        textShadow(groundOfText(model.homeTone))
        div {
            col(); gap(2.px); flexNone()
            clockText(model.time, 56f)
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
        drop(LauncherShape.Panel); bg(KidsGlass); textColor(Color.White)
        active { opacity(0.6f) }
        onClick { event -> model.open(app, event.bounds) }
        appGlyph(app, 80.px)
        text(app.label) { size(18.px); ellipsis(); textCenter(); maxW(Fraction(1f)) }
    }

    /**
     * Where a parent picks the kids mode's apps, before choosing its PIN: every app, each a row
     * that a tap turns on or off.
     */
    private fun ParentElement.kidsSetup() = popover(
        // From edge to edge, and back stays with this view, as with the settings.
        model.kids.setupOpen, onClose = { model.kids.closeSetup() }, Placement.Start, modal = true, dismissible = false,
    ) {
        id("kids-setup")
        val safe = SystemAppearance.safeArea
        w(windowSize().width.px)
        col(); gap(14.px); pt((20f + safe.top).px); pb((16f + safe.bottom).px)
        // Held sideways, the camera is at one side and the system's buttons at the other.
        pl((20f + safe.left).px); pr((20f + safe.right).px)
        bg(LauncherColors.Sheet); textColor(LauncherColors.OnSheet)
        role(Role.Dialog); label("Kids mode")
        text("Kids mode") { size(22.px); weight(FontWeight.Medium); flexNone() }
        text("Choose the apps a child may open. The home screen then shows only these, until your PIN ends it.") {
            size(14.px); color(LauncherColors.OnSheet.withAlpha(0.7f)); flexNone()
        }
        div {
            id("kids-apps")
            flex1(); minH(0.px); col(); gap(4.px); overflowYScroll()
            for (app in model.apps) {
                val on = model.kids.allows(app.id)
                div {
                    id("kids-app-" + app.id)
                    row(); itemsCenter(); gap(14.px); px(10.px); py(8.px); drop(LauncherShape.Card); cursorPointer(); flexNone()
                    if (on) bg(KidsGreen.withAlpha(0.16f))
                    active { opacity(0.6f) }
                    onClick { model.kids.toggle(app.id) }
                    appGlyph(app, 40.px)
                    text(app.label) { size(15.px); flex1(); minW(0.px); ellipsis() }
                    div {
                        size(22.px); tickCorners(22f); flexNone()
                        if (on) bg(KidsGreen) else border(2.px, LauncherColors.OnSheet.withAlpha(0.4f))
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
    }.id("kids-page").motion(PopoverMotion.fade(200, 150))

    /** The PIN pad over everything: dots for the digits typed, a line for what went wrong, the keys. */
    private fun ParentElement.pinPad() = launcherDialog(
        "pin-pad", model.kids.pad != PinPad.Closed, width = 320f, scrim = 0.6f, onClose = { model.kids.closePad() },
    ) {
        val kids = model.kids
        itemsCenter(); gap(18.px); p(24.px)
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
                    if (i < kids.entry.length) bg(LauncherColors.OnSheet) else border(2.px, LauncherColors.OnSheet.withAlpha(0.5f))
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

    private fun ParentElement.pinKey(key: String, label: String, small: Boolean = false, action: () -> Unit) = div {
        id(key)
        flex1(); row(); justifyCenter(); itemsCenter(); h(56.px); roundedFull(); cursorPointer()
        bg(LauncherColors.OnSheet.withAlpha(if (small) 0.04f else 0.10f)); active { opacity(0.6f) }
        onClick { action() }
        text(label) { size(if (small) 14.px else 22.px); if (!small) weight(FontWeight.Light) }
    }

    /** Asks before a minus takes something off the home screen. */
    private fun ParentElement.removalQuestion() = launcherDialog(
        "removal", model.pendingRemoval != null, width = 340f, scrim = 0.45f, onClose = { model.cancelRemoval() },
    ) {
        val removal = model.pendingRemoval ?: return@launcherDialog
        gap(18.px); p(22.px)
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
            text(note) { size(14.px); color(LauncherColors.OnSheet.withAlpha(0.7f)) }
        } else if (removal is Removal.App && model.isPin(removal.id)) {
            text("The shortcut is deleted; its app stays installed.") { size(14.px); color(LauncherColors.OnSheet.withAlpha(0.7f)) }
        } else if (removal is Removal.App && !model.isFolder(removal.id)) {
            text("The app stays installed and in All apps.") { size(14.px); color(LauncherColors.OnSheet.withAlpha(0.7f)) }
        }
        div {
            row(); gap(8.px); justifyEnd()
            dialogButton("removal-cancel", "Cancel", primary = false) { model.cancelRemoval() }
            dialogButton("removal-confirm", "Remove", primary = true) { model.confirmRemoval() }
        }
    }

    /**
     * A question or a pad in the middle of the screen, over all of it, up to [width] wide: the
     * card [block] fills. A tap beside it and back say no.
     */
    private fun ParentElement.launcherDialog(
        key: String, open: Boolean, width: Float, scrim: Float, onClose: () -> Unit, block: Div.() -> Unit,
    ) = popover(open, onClose, Placement.Center, modal = true, scrimColor = Color.Black.withAlpha(scrim)) {
        id(key); role(Role.Dialog)
        col(); w(minOf(width, windowSize().width - 48f).px)
        drop(LauncherShape.Panel); bg(LauncherColors.Sheet); textColor(LauncherColors.OnSheet)
        shadow(Color.Black.withAlpha(0.5f), 24.px)
        block()
    }.id("$key-dialog").motion(theme.motion.dialog)

    // -----------------------------------------------------------------------------------------
    // Home screen
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.home() = div {
        id("home")
        // The home screen fades out in the first part of the drawer's way, the drawer's apps
        // come in the rest, so that the icons of the two never show through each other.
        animateDrawer { t -> fade(1f - t / CROSSFADE) }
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
        if (fillOf("home") == null) textShadow(groundOfText(model.homeTone))
        // A tap on a free place ends the edit mode, as on Android's launchers.
        onClick { if (model.editing) model.stopEditing() }
        // An element that takes clicks is read as one button, everything inside it merged into
        // its label and its apps, folders and clock lost to a screen reader: the home screen is
        // a group whose elements are read one by one.
        role(Role.None)
        child(homeContent)
    }

    /** What the home screen shows: its pages, the dots, the dock and the buttons of the edit mode, where the skin has them. */
    private inner class HomeContent : View() {
        override fun render(): Element = div { homeParts() }
    }

    private val home = LauncherContract.home.bind {
        homeSlots()
        // While it is arranged they are there for a single page too.
        LauncherContract.dots isThereWhen { model.pages.size > 1 }
        LauncherContract.apps does { model.openDrawer() }
        LauncherContract.apps holds { control() }
    }

    private val edit = LauncherContract.edit.bind {
        homeSlots()
        LauncherContract.pickWallpaper does { model.pickWallpaper() }
        LauncherContract.addPage does { model.addPage() }
        LauncherContract.addWidget does { model.openWidgetPicker() }
        LauncherContract.removePage does { model.askRemoval(Removal.Page(model.page)) }
        LauncherContract.settings does { model.openSettings() }
        LauncherContract.done does { model.stopEditing() }
        // A swipe over them turns the page and presses none, "Remove page" least of all.
        for (slot in LauncherContract.edit.slots) if (slot is ActionSlot) slot holds { control() }
    }

    private fun Bindings.homeSlots() {
        LauncherContract.pages draws { pager() }
        LauncherContract.dots draws { row(); center(); homeDots() }
        LauncherContract.dock draws { look -> dock(look) }
        LauncherContract.dock isThereWhen { model.dockShown }
        LauncherContract.dock isAsHighAs { maxOf(DOCK_HEIGHT, dockIcon().value + 24f) }
    }

    /** Which of a skin's arrangements the home screen has: that for a phone on its side, or the usual one. */
    private fun homeSize(): SizeRule? = if (landscape) SizeRule.Wide else null

    /** What the home screen leaves free above and below itself on a large window. */
    private fun homeAir(): Float = if (compact || landscape) 0f else 12f

    /** The room of the home screen. The keyboard covers it and takes none of it. */
    private fun homeRoom(): Size = Size(
        windowSize().width - SystemAppearance.safeArea.horizontal,
        windowHeight - SystemAppearance.safeArea.vertical + SystemAppearance.keyboardHeight - 2 * homeAir(),
    )

    /** How high what the skin has at the foot of the home screen is, for what comes up over it. */
    private fun footHeight(): Float {
        if (look.worn.skin.isDefault) return 160f
        val room = homeRoom()
        val at = listOf(LauncherContract.apps, LauncherContract.dots, LauncherContract.dock).mapNotNull { home.boxOf(it, look.worn, room, homeSize())?.y }
        return room.height + homeAir() + 8f - (at.filter { it > room.height * 0.6f }.minOrNull() ?: room.height)
    }

    private fun Div.homeParts() {
        flex1(); col(); relative(); py(homeAir().px)
        // No onScrollWheel for the mouse wheel: on Android it would turn every swipe here into
        // scroll events, and the rest of the swipe would scroll the drawer that just opened
        // (FEEDBACK.md, launcher 2).
        val room = homeRoom()
        val boxes = listOf(if (model.editing) edit else home, if (model.editing) home else edit).mapNotNull { it.boxOf(LauncherContract.pages, look.worn, room, homeSize()) }
        boxes.firstOrNull()?.let { homeBox = Rect(it.x + SystemAppearance.safeArea.left, it.y, it.width, it.height) }
        pagesHeight = boxes.minOfOrNull { it.height } ?: 0f
        skinned(if (model.editing) edit else home, look.worn, homeSize(), wallpaperColor(), room)
        // At the top while an app or a widget is dragged: where to drop it to take it off or uninstall it.
        val app = model.drag
        val widget = model.widgetDrag
        child("drops", { DropBar(inDrawer = false) }) {
            it.show(
                when {
                    app != null -> DropOffer(if (app.source == DragSource.Drawer) "Cancel" else "Remove", app.canUninstall, app.over)
                    widget != null -> DropOffer("Remove", canUninstall = false, if (widget.removing) DropSlot.Remove else null)
                    else -> null
                },
            )
        }
    }

    private fun ParentElement.pager() = div {
        id("pager")
        flex1(); col(); relative(); overflowHidden()
        // On its side the phone has its bars at the sides. A box that ends right at one shows what
        // is in it there too (Window.intoBars), here the pages beside this one: a hair of a margin.
        if (landscape) mx(1.px)
        // Where a dragged app is, for the strips at the sides that turn the page.
        onHover { inside -> overPager = inside }
        child("strip", { homeStrip }) {
            it.width = homeBox.width
            it.height = pagesHeight
            it.count = model.pages.size
        }
    }

    /** The home screen's pages, on the strip a swipe moves. */
    private inner class HomeStrip : PageStrip() {
        var height by state(0f)

        // The wallpaper moves with the pages, as far as they have come.
        override fun standsAt(left: Float) {
            // From nought, which has no sign: the first page is 0 and not -0.
            if (width > 0f) model.pagesShownAt((0f - left) / width, count)
        }

        override fun render(): Element = div {
            // Keyed by the visits, so that the first page shows at once when the launcher comes
            // back, instead of gliding there from where the user left.
            id("strip-${model.visits}")
            slide(model.page)
            for (i in 0 until count) child(i, { HomePage(i) }) {
                it.width = width
                it.height = height
            }
        }
    }

    /** Page [index] of the home screen: built again when what it shows changes, not when it moves. */
    private inner class HomePage(private val index: Int) : View() {
        var width by state(0f)
        var height by state(0f)

        override fun render(): Element {
            // Its icons are as large as that leaves them.
            height
            return div { page(index, width) }
        }
    }

    /** The dots of the pages. A view of their own: turning a page builds only them. */
    private fun ParentElement.homeDots() = child("dots", { HomeDots() }) {
        it.count = model.pages.size
        it.always = model.editing
    }

    private inner class HomeDots : View() {
        var count by state(1)
        var always by state(false)

        override fun render(): Element = pageDots("dot", count, model.page, always) { model.showPage(it) }
    }

    private fun Div.page(index: Int, width: Float) {
        id("page-$index")
        w(width.px); flexNone(); col(); relative(); py(4.px)
        if (model.editing) {
            // An outline behind the grid, which itself reaches the screen's sides: a finger
            // resting at the side, to turn the page, is over a cell.
            div {
                absolute(); top(0.px); bottom(0.px); left(8.px); right(8.px)
                rounded(LauncherShape.Place); border(1.px, markColor().withAlpha(0.45f)); bg(markColor().withAlpha(0.06f))
            }
        }
        val cells = model.pageCells(index)
        // While something is arranged every cell shows where it is, the free ones at the side too.
        val arranging = model.editing || model.drag != null || model.widgetDrag != null
        val inset = if (arranging) PageInset.None else PageInset.of(model.grid, cells, bandItems(index).map { it.second })
        if (landscape) {
            // Both halves have room for the same number of rows, so that all rows are as high.
            val split = landscapeSplit(index)
            val slots = maxOf(split, model.grid.rows - split)
            div {
                flex1(); row(); py(4.px)
                for ((from, to) in listOf(0 to split, split to model.grid.rows)) div {
                    flex1(); col(); minW(0.px)
                    pageRows(index, from, to, cells, split, inset)
                    val empty = slots - (to - from)
                    if (empty > 0) div { flexWeight(empty.toFloat()) }
                }
            }
        } else {
            div {
                // The outline above moves it in the tree: without an id the inset would jump.
                id("cells"); flex1(); col(); py(4.px)
                div { animate(inset.rows, SHIFT_MILLIS) { rows -> flexWeight(rows) } }
                pageRows(index, 0, model.grid.rows, cells, model.grid.rows, inset)
            }
        }
    }

    /**
     * Rows [from] until [to] of page [index]: rows of apps, and widgets as high as their rows.
     * [split] is the row where the second half begins on a phone on its side. The page stands in
     * by [inset], which the last column and the last row give up.
     */
    private fun ParentElement.pageRows(index: Int, from: Int, to: Int, cells: List<HomeCell>, split: Int, inset: PageInset) {
        val items = bandItems(index)
        var row = from
        while (row < to) {
            val end = bandEnd(items, row).coerceAtMost(to)
            val inBand = items.filter { it.second.row in row until end }
            val single = inBand.singleOrNull()?.takeIf { (_, spot) -> spot.spans(model.grid.columns) && spot.row == row && spot.rows == end - row }
            when {
                inBand.isEmpty() -> gridRow(index, row, cells, split, inset)
                single != null -> when (val id = single.first) {
                    null -> widgetLanding(index, row, end - row, cells, split)
                    else -> placedWidget(id, index, single.second).flexWeight((end - row).toFloat())
                }
                else -> widgetBand(index, row, end, inBand, cells, split, inset)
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
        split: Int,
        inset: PageInset,
    ) = div {
        flexWeight((to - from).toFloat()); col(); relative()
        for (r in from until to) gridRow(page, r, cells, split, inset)
        val rows = (to - from).toFloat()
        val columns = model.grid.columns.toFloat()
        for ((id, spot) in items) {
            val box = Div()
            box.apply {
                absolute(); col()
                w(Fraction(spot.cols / columns))
                animate(if (spot.spans(model.grid.columns)) 0f else inset.columns, SHIFT_MILLIS) { by -> left(Fraction((spot.col + by) / columns)) }
                top(Fraction((spot.row - from) / rows)); h(Fraction(spot.rows / rows))
            }
            when (id) {
                null -> box.apply {
                    // Only an outline: the cells under it keep taking the finger.
                    div { id("widget-landing"); flex1(); mx(8.px); rounded(LauncherShape.Place); border(2.px, markColor().withAlpha(0.7f)); bg(markColor().withAlpha(0.12f)) }
                }
                else -> box.placedWidget(id, page, spot).flex1()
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
        val rows = model.grid.rows
        val starts = BooleanArray(rows + 1)
        val items = bandItems(page)
        var row = 0
        while (row < rows) {
            starts[row] = true
            row = bandEnd(items, row)
        }
        val middle = (rows + 1) / 2
        for (distance in 0 until rows) {
            if (middle - distance > 0 && starts[middle - distance]) return middle - distance
            if (middle + distance < rows && starts[middle + distance]) return middle + distance
        }
        return rows
    }

    /**
     * Where cell [index] of a page shows, as the cell of a grid [shownColumns] wide that the glide
     * of [shifting] measures in: on a phone on its side the two halves stand as one grid twice
     * as wide.
     */
    private fun shownCell(index: Int, split: Int): Int {
        if (!landscape) return index
        val columns = model.grid.columns
        val row = index / columns
        val column = index % columns
        return if (row < split) {
            row * 2 * columns + column
        } else {
            (row - split) * 2 * columns + columns + column
        }
    }

    /** How wide the grid of [shownCell] is. */
    private val shownColumns: Int get() = if (landscape) 2 * model.grid.columns else model.grid.columns

    private fun ParentElement.gridRow(page: Int, row: Int, cells: List<HomeCell>, split: Int, inset: PageInset = PageInset.None) = div {
        val columns = model.grid.columns
        flex1(); row()
        if (!landscape && row == model.grid.rows - 1) animate(inset.rows, SHIFT_MILLIS) { rows -> flexWeight(1f - rows) }
        div { flexNone(); animate(inset.columns, SHIFT_MILLIS) { by -> w(Fraction(by / columns)) } }
        for (column in 0 until columns) {
            val cell = row * columns + column
            val slot = cell(DropSlot.Page(page, cell), "cell-$page-$cell", cells[cell], DragSource.Home, split)
            if (column < columns - 1) slot.w(Fraction(1f / columns))
            else slot.animate(inset.columns, SHIFT_MILLIS) { by -> w(Fraction((1f - by) / columns)) }
        }
    }

    /** Where the dragged widget would land: its rows, outlined, whose cells still take the finger. */
    private fun ParentElement.widgetLanding(page: Int, row: Int, rows: Int, cells: List<HomeCell>, split: Int) = div {
        id("widget-landing")
        flexWeight(rows.toFloat()); col(); mx(8.px)
        rounded(LauncherShape.Place); border(2.px, markColor().withAlpha(0.7f)); bg(markColor().withAlpha(0.12f))
        for (r in row until row + rows) gridRow(page, r, cells, split)
    }

    /**
     * A place an app can be dropped on, a page's cell or a dock's slot, showing [content]: an
     * app, the outline of the place the dragged app would land on, or nothing. A page's cell
     * stands in the half that [split] gives it on a phone on its side; an [upright] dock has its slots one under the other.
     */
    private fun ParentElement.cell(slot: DropSlot, key: String, content: HomeCell, source: DragSource, split: Int = model.grid.rows, upright: Boolean = false) = div {
        id(key)
        col(); itemsCenter(); justifyCenter(); minW(0.px)
        // An app or a folder on a page is a place to drop onto, by its icon, too.
        val onto = (slot as? DropSlot.Page)?.let { Onto(DropSlot.Folder(it.page, it.index), it) }
        val occupied = onto != null && (content is HomeCell.App || content is HomeCell.Folder)
        onHover { inside -> hoverCell(slot, occupied, inside) }
        val side = if (slot is DropSlot.Page) pageIconSide(split) else dockIconSide(upright)
        when (content) {
            is HomeCell.App if slot is DropSlot.Page -> shifting(shownAt, content.app.id, slot.page, shownCell(slot.index, split), shownColumns) {
                appIcon(content.app, source, label = model.settings.homeLabels, onto = onto, side = side)
            }
            // The dock is one row, or a column where the skin has it at a side: its apps glide along it.
            is HomeCell.App if slot is DropSlot.Dock -> shifting(dockShownAt, content.app.id, 0, slot.index, DOCK_LINE, vertical = upright) {
                appIcon(content.app, source, label = false, onto = onto, side = side)
            }
            is HomeCell.App -> appIcon(content.app, source, label = source == DragSource.Home && model.settings.homeLabels, onto = onto, side = side)
            is HomeCell.Folder if slot is DropSlot.Page -> shifting(shownAt, content.folder.id, slot.page, shownCell(slot.index, split), shownColumns) {
                folderIcon(content, source, onto, side)
            }
            is HomeCell.Folder -> folderIcon(content, source, onto, side)
            HomeCell.Landing -> landingGap(source, side = side)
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
        // Where the icon is (page, cell), the cell it glides from and how wide the grid was: in
        // another grid (the settings, a phone turned) the same number is another place. A move starts a glide; once
        // that is over, the old cell is forgotten: an icon built anew later (the edit mode's
        // outline moves the grid in the tree, coming back keys the pages anew) must not glide
        // over again from where it was before (apps moved on a long press, for no reason;
        // FEEDBACK.md, launcher 19).
        var record = shown[itemId]
        if (record == null || record[0] != page || record[1] != index || record[3] != columns) {
            val from = if (record == null || record[0] != page || record[3] != columns) index else record[1]
            val placed = intArrayOf(page, index, from, columns)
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
            for (record in widgetShownAt.values) record.from = record.spot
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
    private fun hoverIcon(onto: Onto, inside: Boolean) {
        if (model.drag == null) return
        if (inside) {
            hoveredIcon = onto.icon
            reorderJob?.cancel()
            reorderJob = null
            model.dragOver(onto.icon)
        } else if (hoveredIcon == onto.icon) {
            hoveredIcon = null
            model.dragOut(onto.icon)
            // Still in the icon's cell: the apps there make room after a rest, as on entering it.
            if (hoveredSlot == onto.cell) hoverCell(onto.cell, occupied = true, inside = true)
        }
    }

    /** Where the dragged app would land: an outline of its size. */
    private fun ParentElement.landingGap(source: DragSource, label: Boolean = source == DragSource.Home, side: Px = iconSide(label)) = div {
        col(); itemsCenter(); gap(6.px)
        div {
            size(side); iconCorners(side)
            border(2.px, markColor().withAlpha(0.7f)); bg(markColor().withAlpha(0.12f))
        }
        if (label) div { h(15.px) }
    }

    /**
     * The clock widget: the time, which opens the clock app, and the date, which opens the
     * calendar. A long press starts the edit mode, where it can be dragged and taken off.
     * [atTop] is a clock on a page's first row, which can have a colour of its own
     * ([LauncherModel.topTone]).
     */
    private fun ParentElement.clockWidget(atTop: Boolean) = div {
        id("clock")
        val tone = if (atTop && fillOf("home") == null) model.topTone else model.homeTone
        val worn = if (tone == model.homeTone) null else look.worn.over(wallpaperColor(tone))
        if (worn != null) textShadow(groundOfText(tone))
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
            mx(8.px); rounded(LauncherShape.Place); bg(markColor().withAlpha(0.08f)); border(1.px, markColor().withAlpha(0.3f))
        }
        val large = settings.clockSize == ClockSize.Large
        // The time opens the clock app, the date the calendar, as on Android's launchers.
        div {
            id("time"); cursorPointer(); active { opacity(0.6f) }
            onClick { if (!model.editing) model.openClock() }
            val time = worn?.look("clock") ?: lookOf("clock")
            clockText(model.time, minOf(time.size * if (large) LARGE_CLOCK else 1f, homeBox.width * CLOCK_FILL)) { weight(time.weight); color(time.text); time.font?.let { fontFamily(it) } }
        }
        div {
            id("date"); cursorPointer(); active { opacity(0.6f) }
            onClick { if (!model.editing) model.openCalendar() }
            val date = worn?.look("date") ?: lookOf("date")
            text(model.date) { written(date); if (large) size((date.size + 2f).px) }
        }
        if (model.editing) {
            removeBadge("remove-clock", "Clock") { model.askRemoval(Removal.Widget(LauncherModel.CLOCK, "Clock")) }.absolute().top(6.px).left(6.px)
        }
    }

    /**
     * Widget [widgetId] at [spot] of page [page]: the clock or a hosted widget, in a box that
     * fills the place its parent gives it. When the widget stood elsewhere on the same page in
     * the last frame (another widget pushed it aside, or it was given another size), it glides
     * over from there, as [shifting] moves an app; the offset is in parts of its own size, so it needs no
     * measurement.
     */
    private fun ParentElement.placedWidget(widgetId: String, page: Int, spot: WidgetSpot) = div {
        // The dragged widget lands where the finger leaves it, not from where it started.
        model.widgetDrag?.let { widgetShownAt.remove(it.id) }
        var record = widgetShownAt[widgetId]
        if (record == null || record.spot != spot) {
            record = WidgetShown(spot, record?.spot?.takeIf { it.page == page } ?: spot)
            widgetShownAt[widgetId] = record
            if (record.from != spot) forgetGlidesLater()
        }
        // Read, so that the widgets are built again once the glides are over.
        glidesEnded.count
        val from = record.from
        var dLeft = (from.col - spot.col).toFloat() / spot.cols
        var dTop = (from.row - spot.row).toFloat() / spot.rows
        var dRight = (spot.col + spot.cols - from.col - from.cols).toFloat() / spot.cols
        var dBottom = (spot.row + spot.rows - from.row - from.rows).toFloat() / spot.rows
        if (from.rows != spot.rows || from.cols != spot.cols) {
            // It grows into its new cells. The cells it gave up are the apps' at once: over them
            // its native view would be hidden (K2).
            dLeft = dLeft.coerceAtLeast(0f); dTop = dTop.coerceAtLeast(0f)
            dRight = dRight.coerceAtLeast(0f); dBottom = dBottom.coerceAtLeast(0f)
        }
        col(); relative(); minH(0.px)
        val inner = Div()
        inner.apply {
            // A new id for every move, so that the glide starts over from the old place.
            id("at-${from.row}-${from.col}-${from.rows}-${from.cols}")
            absolute(); top(0.px); bottom(0.px); left(0.px); right(0.px); col()
            if (dLeft != 0f || dTop != 0f || dRight != 0f || dBottom != 0f) {
                animate(0f, SHIFT_MILLIS, Easing.EaseOut, from = 1f) { t ->
                    left(Fraction(dLeft * t)); right(Fraction(dRight * t))
                    top(Fraction(dTop * t)); bottom(Fraction(dBottom * t))
                }
            }
        }
        if (widgetId == LauncherModel.CLOCK) inner.clockWidget(atTop = spot.row == 0).flex1() else inner.hostedWidget(widgetId, page).flex1()
        add(inner)
    }

    /** The widget under the finger while it is dragged: the clock, or what stands for another. */
    private fun ParentElement.draggedWidget(drag: WidgetDrag) = div {
        absolute(); left((drag.at.x - 110f).px); top((drag.at.y - 50f).px); w(220.px)
        col(); itemsCenter(); p(8.px); opacity(0.9f); rounded(LauncherShape.Place)
        bg(Color.Black.withAlpha(0.35f)); shadow(Color.Black.withAlpha(0.45f), 18.px, offsetY = 6.px)
        if (drag.id == LauncherModel.CLOCK) {
            clockText(model.time, 56f) { color(Color.White) }
            text(model.date) { size(13.px); color(Color.White.withAlpha(0.82f)) }
        } else {
            val info = model.widgetInfo(drag.id)
            val rows = model.widgets[drag.id]?.rows ?: 1
            div {
                w(204.px); h((rows * 44).px); flexNone(); col(); rounded(LauncherShape.Widget); overflowHidden()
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
    private fun ParentElement.hostedWidget(id: String, page: Int) = div {
        id("widget-$id")
        // The badge sits in this padding, at the corner, beside the widget and not over it: a
        // native view under kpui content is hidden as a whole.
        val inset = WIDGET_INSET
        col(); relative(); minH(0.px); mx(WIDGET_MARGIN.px); p(inset.px)
        val spot = model.shownWidgets(page)[id]
        onMouseDown { event ->
            event.propagate()
            pressedWidget = id
            if (spot != null) {
                pressedCell = Size((event.bounds.width + 2 * WIDGET_MARGIN) / spot.cols, event.bounds.height / spot.rows)
            }
        }
        if (model.drag != null) opacity(0.2f)
        rounded(LauncherShape.Place)
        if (model.editing) {
            bg(markColor().withAlpha(0.08f)); border(1.px, markColor().withAlpha(0.3f))
        } else {
            border(1.px, Color.Transparent)
        }
        val info = model.widgetInfo(id)
        platformView(LauncherModel.widgetKey(id)) {
            flex1(); col(); minH(0.px); rounded(LauncherShape.Widget); overflowHidden()
            // An app's widget is drawn by its native view, above this, and a transparent widget
            // would show whatever is painted here: only the samples are painted.
            if (info?.sample != null) widgetFace(info)
        }
        if (model.editing) {
            if (info?.resizesWide != false) {
                resizeHandle(id, WidgetEdge.Left)
                resizeHandle(id, WidgetEdge.Right)
            }
            if (info?.resizesHigh != false) {
                resizeHandle(id, WidgetEdge.Top)
                resizeHandle(id, WidgetEdge.Bottom)
            }
            val offset = (inset - 24f)
            removeBadge("remove-$id", info?.label ?: "Widget") { model.askRemoval(Removal.Widget(id, info?.label ?: "Widget")) }
                .absolute().top(offset.px).left(offset.px)
            if (info?.configurable == true) {
                cornerBadge("configure-$id", LauncherIcons.Sliders, "Set up ${info.label}") { model.configureWidget(id) }
                    .absolute().top(offset.px).right(offset.px)
            }
        }
    }

    /**
     * In the edit mode: the handle in the middle of a widget's [edge], which gives it another
     * size when it is pulled. It is drawn in the widget's padding, beside its native view; the
     * place that takes the finger reaches further.
     */
    private fun ParentElement.resizeHandle(widget: String, edge: WidgetEdge) = div {
        id("resize-${edge.name.lowercase()}-$widget")
        val upright = edge == WidgetEdge.Left || edge == WidgetEdge.Right
        val long = HANDLE + 2 * HANDLE_REACH
        val wide = WIDGET_INSET + 2 * HANDLE_REACH
        absolute(); col(); itemsCenter(); justifyCenter()
        if (upright) {
            top(Fraction(0.5f)); mt((-long / 2).px); w(wide.px); h(long.px); cursor(Cursor.ResizeHorizontal)
            if (edge == WidgetEdge.Left) left((-HANDLE_REACH).px) else right((-HANDLE_REACH).px)
            // A widget as wide as the page has these where Android's back gesture starts.
            systemGestureExclusion()
        } else {
            left(Fraction(0.5f)); ml((-long / 2).px); w(long.px); h(wide.px); cursor(Cursor.ResizeVertical)
            if (edge == WidgetEdge.Top) top((-HANDLE_REACH).px) else bottom((-HANDLE_REACH).px)
        }
        onMouseDown { event ->
            event.propagate()
            pressedEdge = edge
        }
        val held = model.widgetResize?.let { it.id == widget && it.edge == edge } == true
        div {
            if (upright) { w(6.px); h(HANDLE.px) } else { w(HANDLE.px); h(6.px) }
            roundedFull(); bg(if (held) LauncherColors.Accent else Color.White.withAlpha(0.95f)); border(1.px, Color.Black.withAlpha(0.3f))
        }
    }

    /** What kpui draws for a widget: a sample widget, or the widget's name in a frame (while dragged). */
    private fun Div.widgetFace(info: WidgetInfo?) {
        when (info?.sample) {
            SampleWidget.Weather -> {
                p(14.px); col(); justifyCenter(); gap(2.px); bg(LauncherColors.SampleSky.withAlpha(0.85f)); textColor(Color.White)
                div {
                    row(); itemsCenter(); gap(10.px)
                    div { size(30.px); roundedFull(); bg(LauncherColors.SampleSun); flexNone() }
                    text("18°") { size(40.px); weight(FontWeight.Light) }
                }
                text("Partly cloudy · Berlin") { size(13.px); color(Color.White.withAlpha(0.85f)) }
                text("H 21°  L 12°") { size(12.px); color(Color.White.withAlpha(0.7f)) }
            }
            SampleWidget.SmallWeather -> {
                p(12.px); col(); justifyCenter(); gap(4.px); bg(LauncherColors.SampleSky.withAlpha(0.85f)); textColor(Color.White)
                div { size(26.px); roundedFull(); bg(LauncherColors.SampleSun); flexNone() }
                text("18°") { size(34.px); weight(FontWeight.Light) }
                text("Berlin") { size(12.px); color(Color.White.withAlpha(0.85f)); ellipsis() }
            }
            SampleWidget.StripWeather -> {
                px(12.px); row(); itemsCenter(); gap(8.px); bg(LauncherColors.SampleSky.withAlpha(0.85f)); textColor(Color.White)
                div { size(22.px); roundedFull(); bg(LauncherColors.SampleSun); flexNone() }
                text("18°") { size(26.px); weight(FontWeight.Light); flexNone() }
                text("Berlin") { size(12.px); color(Color.White.withAlpha(0.85f)); ellipsis(); minW(0.px) }
            }
            SampleWidget.NowPlaying -> {
                px(14.px); row(); itemsCenter(); gap(12.px); bg(LauncherColors.SampleMusic.withAlpha(0.9f)); textColor(Color.White)
                div { size(40.px); rounded(10.px); bg(LauncherColors.SampleCover); flexNone() }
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
    private fun pageDots(key: String, count: Int, current: Int, always: Boolean, show: (Int) -> Unit) = div {
        if (count < 2 && !always) return@div
        val ink = lookOf("dots").text
        id("$key-dots")
        row(); justifyCenter(); itemsCenter(); flexNone()
        for (i in 0 until count) div {
            id("$key-$i")
            label("Page ${i + 1} of $count"); selected(i == current)
            p(6.px); cursorPointer()
            control()
            onClick { show(i) }
            div {
                size(if (i == current) 8.px else 6.px); roundedFull()
                bg(ink.withAlpha(if (i == current) 0.95f else 0.45f))
            }
        }
    }

    private fun Div.dock(look: SlotLook) {
        val upright = look.columns == 1
        look.box?.let { dockBox = it }
        div {
            id("dock")
            flex1(); minH(0.px); itemsCenter()
            if (upright) { col(); p(6.px, 8.px) } else { row(); px(6.px) }
            val entries = model.dockEntries()
            val drag = model.drag
            if (entries.isEmpty() && drag == null) {
                div {
                    flex1(); col(); itemsCenter()
                    text("Long-press an app to add it here") { size(13.px); color(look.text.withAlpha(0.7f)) }
                }
            }
            for ((i, app) in entries.withIndex()) {
                val content = if (app == null) HomeCell.Landing else HomeCell.App(app)
                // Across the dock's full depth: the icon inside lies over the slot (it glides), so
                // the slot itself has no height of its own.
                cell(DropSlot.Dock(i), "dock-slot-$i", content, DragSource.Dock, upright = upright).flex1().selfStretch().relative()
            }
            // While dragging, the dock's free room takes an app at its end.
            if (drag != null && entries.size < model.settings.dockSize) {
                cell(DropSlot.Dock(entries.size), "dock-end", HomeCell.Free, DragSource.Dock, upright = upright).flex1().h(dockIconSide(upright))
            }
        }
    }

    /**
     * The places over the home screen, or the drawer's search field, that take a dragged app off,
     * carry it onto the home screen or uninstall it. They glide in as something is lifted and out
     * once it is dropped; on their way out they keep what they said and take nothing.
     */
    private inner class DropBar(private val inDrawer: Boolean) : View() {
        private var offer by state<DropOffer?>(null)
        private var open by state(false)

        /** At the bottom of the drawer, where its search field is. */
        var atBottom by state(false)

        /** What there is to drop onto now, or `null` when nothing is dragged. */
        fun show(new: DropOffer?) {
            open = new != null
            if (new != null) offer = new
        }

        override fun render(): Element = div {
            val offer = offer
            id(if (inDrawer) "drawer-drop-bar" else "drop-bar")
            absolute(); left(0.px); right(0.px)
            if (atBottom) bottom(0.px) else top(0.px)
            row(); gap(12.px)
            if (inDrawer) { px(16.px); py(8.px) } else p(if (compact) 20.px else 32.px)
            if (offer == null) {
                hidden()
                return@div
            }
            glideDropBar(open)
            when {
                offer.remove != null -> dropZone(if (inDrawer) "drop-ungroup" else "drop-remove", offer.remove, CloseIcon, DropSlot.Remove, offer.over, Color.White, open)
                else -> div {
                    id("drop-home")
                    flex1(); row(); itemsCenter(); justifyCenter(); gap(8.px); h(56.px); drop(LauncherShape.Card)
                    bg(Color.Black.withAlpha(0.45f))
                    // Reaching it is enough: the drawer goes, and the app is placed on a page.
                    if (open) onHover { inside -> if (inside) model.carryHome() }
                    icon(HomeIcon) { size(20.px); stroke(2.2f); color(Color.White) }
                    text("Home screen") { size(15.px); color(Color.White); weight(FontWeight.Medium) }
                }
            }
            if (offer.canUninstall) dropZone("drop-uninstall", "Uninstall", LauncherIcons.Trash, DropSlot.Uninstall, offer.over, LauncherColors.Danger, open)
        }
    }

    /** Fades a drop bar in or, not [shown], out. What lies under it in the drawer does the opposite. */
    private fun Div.glideDropBar(shown: Boolean) =
        animate(if (shown) 1f else 0f, if (shown) 150 else 100, if (shown) Easing.EaseOut else Easing.EaseIn, from = 0f) { t ->
            if (t <= 0f && !shown) hidden() else opacity(t)
        }

    /** Hides the drawer's search field or tabs under its drop bar; they keep their room. */
    private fun Div.underDropBar() =
        animate(if (model.dragInDrawer) 0f else 1f, if (model.dragInDrawer) 100 else 150) { t -> opacity(t) }

    private fun ParentElement.dropZone(key: String, label: String, path: String, slot: DropSlot, over: DropSlot?, ink: Color, open: Boolean) = div {
        id(key)
        flex1(); row(); itemsCenter(); justifyCenter(); gap(8.px); h(56.px); drop(LauncherShape.Card)
        val here = over == slot
        bg(Color.Black.withAlpha(if (here) 0.55f else 0.35f))
        if (here) border(2.px, ink)
        if (open) onHover { inside -> if (inside) model.dragOver(slot) else model.dragOut(slot) }
        icon(path) { size(20.px); stroke(2.2f); color(ink) }
        text(label) { size(15.px); color(ink); weight(FontWeight.Medium) }
    }

    /** The dragged app under the finger, over everything. It takes no input, so the places under it do. */
    private fun ParentElement.dragged(drag: AppDrag) = div {
        val side = 64f
        absolute(); left((drag.at.x - side / 2).px); top((drag.at.y - side / 2).px)
        opacity(0.95f); iconCorners(side.px); shadow(Color.Black.withAlpha(0.45f), 18.px, offsetY = 6.px)
        val folder = model.folder(drag.app.id)
        if (folder != null) folderGlyph(model.appsOf(folder), side.px) else appGlyph(drag.app, side.px)
    }

    // -----------------------------------------------------------------------------------------
    // App drawer
    // -----------------------------------------------------------------------------------------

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
        // The launcher's own look lets only the user's own wallpaper through, not the one it stands in with.
        val fill = if (systemWallpaper || !look.worn.skin.isDefault) fillOf("drawer") else LauncherColors.Night
        animateDrawer { t ->
            fill?.let { bg(it.withAlpha(it.alpha / 255f * t)) }
            // Where the system can, the wallpaper goes out of focus as the shade comes. Under a
            // skin's ground that hides it, that would be work for nothing.
            model.wallpaperCoveredBy(if (fill?.alpha == 0xFF) 0f else t)
        }
    }

    /**
     * A light shade behind the status bar's white signs, just enough to read them on a white
     * sky: a stronger one is seen as a dark band on the wallpaper.
     */
    private fun ParentElement.statusBarShade() = div {
        id("status-bar-shade")
        absolute(); left(0.px); right(0.px); top(0.px); h((SystemAppearance.safeArea.top * 1.25f).px)
        bg(linearGradient(90f, 0f to Color.Black.withAlpha(0.2f), 0.5f to Color.Black.withAlpha(0.14f), 1f to Color.Black.withAlpha(0f)))
    }

    /**
     * The drawer, over the home screen and the bars: a search field (at the top or the bottom, as
     * the settings say) and pages of apps. It glides in and out, and follows a finger that pulls
     * it. Closed, it stays in the tree, hidden, so that its apps are ready when it opens.
     */
    private fun ParentElement.drawer(shown: Boolean) = div {
        id("drawer")
        absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px)
        // On its way out it is only seen: a tap must not open an app that is already fading.
        inert(!model.drawerOpen && pull < 0f)
        if (!shown) hidden()
        val safe = SystemAppearance.safeArea
        div {
            id("drawer-content")
            absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px); col()
            pt(safe.top.px); pb(safe.bottom.px); pl(safe.left.px); pr(safe.right.px)
            // Its apps only once the home screen's are gone: the two grids never show through
            // each other.
            animateDrawer { t ->
                fade((t - CROSSFADE) / (1f - CROSSFADE))
                val shift = (1f - t) * DRAWER_SHIFT
                top(shift.px); bottom((-shift).px)
            }
            child(drawerContent)
        }
    }

    private val drawer = LauncherContract.drawer.bind { drawerSlots() }
    private val drawerFoot = LauncherContract.drawerFoot.bind { drawerSlots() }

    /** The command that is typed in the search field, where there are commands. */
    private fun typedCommand(): String? = model.typedCommand.takeIf { model.commands != null }

    // The search looks through all apps, so it has no use for the tabs.
    private fun hasTabs(): Boolean = model.hasWork && model.query.isBlank() && typedCommand() == null

    private fun isPaused(): Boolean = hasTabs() && model.drawerWork && model.workPaused == true

    private fun Bindings.drawerSlots() {
        LauncherContract.search draws { look -> searchBar(look) }
        LauncherContract.results draws { look -> searchResults(model.searchResults, look) }
        LauncherContract.results isThereWhen { typedCommand() == null && model.searchResults.isNotEmpty() }
        LauncherContract.results isAsHighAs { model.searchResults.size * RESULT_ROW }
        LauncherContract.tabs draws { look -> drawerTabs(look) }
        LauncherContract.tabs isThereWhen { hasTabs() }
        LauncherContract.tabs isAsHighAs { DRAWER_TABS }
        LauncherContract.list draws { look ->
            val commands = model.commands
            val typed = typedCommand()
            when {
                commands != null && typed != null -> commandPanel(commands, typed) { model.search("${LauncherCommands.PREFIX} $it") }
                isPaused() -> workIsPaused(look.text)
                else -> drawerPager(look)
            }
        }
        LauncherContract.drawerDots draws { row(); center(); child("dots", { DrawerDots() }) }
        LauncherContract.drawerDots isThereWhen { typedCommand() == null && !isPaused() }
    }

    /**
     * The arrangement of the drawer: with the search field at the foot, where the user wants it there, in the
     * launcher's own. A skin that arranges the drawer has one place for the field, unless it says otherwise.
     */
    private fun drawerScreen(): BoundScreen {
        val skin = look.worn.skin
        val atFoot = model.settings.searchBar == SearchBarPlace.Bottom && (skin.arranges(LauncherContract.drawerFoot) || !skin.arranges(LauncherContract.drawer))
        return if (atFoot) drawerFoot else drawer
    }

    /** What the drawer shows: the search field and the pages of apps. */
    private inner class DrawerContent : View() {
        override fun render(): Element = div {
            flex1(); col(); minH(0.px); relative()
            val room = contentSize()
            val screen = drawerScreen()
            val field = screen.boxOf(LauncherContract.search, look.worn, room)
            skinned(screen, look.worn, ground = if (systemWallpaper || !look.worn.skin.isDefault) wallpaperColor() else LauncherColors.Night, room = room)
            // While an app is moved about the drawer: a place that carries it onto the home
            // screen, and "Uninstall" for apps that are not the system's. Over the search field:
            // at the top, with the field at the bottom, it would cover the first row of apps.
            val drag = model.drag?.takeIf { model.dragInDrawer }
            child("drops", { DropBar(inDrawer = true) }) {
                it.atBottom = field != null && field.y > room.height / 2
                it.show(
                    when {
                        drag == null -> null
                        model.isFolder(drag.app.id) -> DropOffer("Remove folder", canUninstall = false, drag.over)
                        else -> DropOffer(null, drag.canUninstall, drag.over)
                    },
                )
            }
        }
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
     * Moves part of the drawer's way in and out, from 0, closed, to 1. A finger moves the drawer
     * at once, and so does leaving the launcher; otherwise it goes on as fast as the finger left it.
     */
    private fun Div.animateDrawer(apply: StyleScope.(Float) -> Unit) = animate(
        drawerTarget(), LauncherModel.DRAWER_SPRING,
        held = pull >= 0f || !model.drawerMoving, velocity = model.drawerSpeed, apply = apply,
    )

    private fun Div.searchBar(look: SlotLook) {
        // Under the drop bar while an app is moved about the drawer; it keeps its room, so that
        // the apps stay where the finger found them.
        underDropBar()
        // The glass and the button that clears are in the ink of what is written.
        themed(theme.copy(palette = theme.palette.copy(text = look.text, textMuted = look.text.withAlpha(0.7f)))) {
            id("search"); col(); justifyCenter(); flex1(); minH(0.px)
            control()
            onKey("enter") { model.launchFirstMatch() }
            // Back closes the drawer, and the search with it.
            searchPill(model.query, "Search apps", "drawer-search", backEmpties = false, style = { minW(0.px) }, field = {
                // The ground is the skin's: over a wallpaper there is no page to float over, and no edge.
                corners(look.radius.px, look.corners); textSize(look.size.px)
                look.font?.let { fontFamily(it) }
                // A command is run as it was typed: no keyboard makes "of" out of its "df".
                literal(model.typedCommand != null)
                shadowNone(); bg(Color.Transparent); border(0.px, Color.Transparent)
                textColor(look.text); placeholderColor(look.text.withAlpha(if (look.text.alpha < 255) 0.7f else 0.6f))
            }) { model.search(it) }
        }
    }

    /**
     * What the search finds besides apps, one row each: the answer to a calculation, settings
     * pages and the web. Beside the search field, so that the thumb finds them where it typed.
     */
    private fun Div.searchResults(results: List<SearchResult>, look: SlotLook) {
        val ink = look.text
        div {
            id("search-results")
            col(); flex1(); minH(0.px)
            // Of a skin that gives them less room than they need.
            if ((look.box?.height ?: 0f) < results.size * RESULT_ROW - 1f) overflowYScroll()
            for ((i, result) in results.withIndex()) div {
                id("result-$i")
                row(); itemsCenter(); gap(12.px); h(RESULT_ROW.px); flexNone(); px(10.px); corners(look.radius.px, look.corners)
                val (mark, label) = when (result) {
                    is SearchResult.Calculation -> "=" to result.text
                    is SearchResult.Device -> "" to result.value.label
                    is SearchResult.Person -> "" to result.contact.name
                    is SearchResult.AllowContacts -> "+" to "Find contacts too: allow access"
                    is SearchResult.Settings -> "" to result.page.label
                    // Says who gets the words before they are sent.
                    is SearchResult.Web -> "" to when (val engine = model.settings.searchEngine) {
                        SearchEngine.Phone -> "Search the web for “${result.query}”"
                        else -> "Search ${engine.label} for “${result.query}”"
                    }
                }
                if (result !is SearchResult.Calculation) {
                    cursorPointer(); active { bg(ink.withAlpha(0.12f)) }
                    onClick { if (result is SearchResult.Device) it.window.clipboardText = result.value.value else model.open(result) }
                }
                if (result is SearchResult.Device) { role(Role.Button); label("Copy ${result.value.label}, ${result.value.value}") }
                if (result is SearchResult.Person) {
                    avatar(result.contact.name, result.contact.hue, 24.px).ml((-2).px).mr((-2).px)
                } else if (result is SearchResult.Device) {
                    icon(AppIcons.Copy) { size(18.px); mr(2.px); stroke(1.8f); color(ink.withAlpha(0.7f)); flexNone() }
                } else if (result is SearchResult.Settings || result is SearchResult.Web) {
                    icon(if (result is SearchResult.Web) AppIcons.Outgoing else AppIcons.Settings) { size(18.px); mr(2.px); stroke(1.8f); color(ink.withAlpha(0.7f)); flexNone() }
                } else {
                    text(mark) { w(20.px); color(ink.withAlpha(0.7f)); size(16.px) }
                }
                text(label) {
                    flex1()
                    written(look)
                    if (result is SearchResult.Calculation) size((look.size * 1.47f).px)
                }.ellipsis()
                if (result is SearchResult.Device) text(result.value.value) { flexNone(); written(look) }
            }
        }
    }

    /** The user's own apps or the work profile's, which can be paused here. */
    private fun Div.drawerTabs(look: SlotLook) {
        // As the search field: under the drop bar where that is at the top, and of no use to a moved app.
        underDropBar()
        val ink = look.text
        div {
            id("drawer-tabs"); row(); itemsCenter(); flex1(); gap(8.px)
            div {
                role(Role.TabList); row(); gap(8.px); flex1()
                for (work in listOf(false, true)) div {
                    val shown = model.drawerWork == work
                    id(if (work) "work" else "personal"); role(Role.Tab); selected(shown)
                    row(); itemsCenter(); h(36.px); px(16.px); corners(look.radius.px, look.corners); cursorPointer()
                    if (shown) bg(look.fillOn ?: ink.withAlpha(0.22f)) else active { bg(ink.withAlpha(0.12f)) }
                    onClick { model.showWork(work) }
                    text(if (work) "Work" else "Personal") {
                        written(look); color(if (shown) look.textOn ?: ink else ink.withAlpha(0.7f))
                    }
                }
            }
            if (model.drawerWork && model.workPaused == false) div {
                id("pause-work"); role(Role.Button); label("Pause work apps")
                row(); itemsCenter(); justifyCenter(); size(36.px); roundedFull(); cursorPointer()
                active { bg(ink.withAlpha(0.12f)) }
                onClick { model.pauseWork(true) }
                icon(PauseIcon) { size(20.px); stroke(2.2f); color(ink.withAlpha(0.8f)) }
            }
        }
    }

    /** In place of the work profile's apps while they are paused. */
    private fun ParentElement.workIsPaused(ink: Color) = div {
        id("work-paused")
        flex1(); col(); itemsCenter(); justifyCenter(); gap(16.px); px(32.px)
        text("Work apps are paused") { size(16.px); color(ink) }
        div {
            id("resume-work"); role(Role.Button)
            row(); itemsCenter(); h(44.px); px(24.px); roundedFull(); cursorPointer()
            bg(ink.withAlpha(0.22f)); active { opacity(0.6f) }
            onClick { model.pauseWork(false) }
            text("Turn on") { size(15.px); weight(FontWeight.Medium); color(ink) }
        }
    }

    /** The drawer's pages of apps. */
    private fun Div.drawerPager(look: SlotLook) {
        val box = look.box ?: return
        drawerBox = Rect(box.x + SystemAppearance.safeArea.left, box.y, box.width, box.height)
        val apps = model.drawerEntries()
        // A line as wide as a phone on its side is mostly empty: two share it.
        val columns = look.columns?.let { if (it == 1 && box.width > 560f) LIST_COLUMNS else it } ?: if (compact) 4 else (box.width / 104f).toInt().coerceAtLeast(4)
        // With the keyboard up and results above it only a row or two fit: never more than fit, or the
        // rows squeeze and the icons overlap.
        val least = if (columns <= LIST_COLUMNS) LINE_ROW else if (landscape) DRAWER_ROW_LANDSCAPE else DRAWER_ROW
        val rows = ((box.height - 4f) / least).toInt().coerceIn(1, if (columns <= LIST_COLUMNS) 14 else 8)
        val perPage = columns * rows
        // Out of a drag the drawer's cells are plain: where its apps were is of no use any more.
        if (!model.dragInDrawer) drawerShownAt.clear()
        val count = ((apps.size + perPage - 1) / perPage).coerceAtLeast(1)
        drawerCount.count = count
        div {
            id("apps")
            flex1(); col(); relative(); overflowHidden()
            if (landscape) mx(1.px) // As the home screen's pager.
            // Where a moved app is, for the strips at the sides that turn the drawer's page.
            onHover { inside -> overDrawerPages = inside }
            if (apps.isEmpty() && model.query.isNotBlank()) {
                div {
                    flex1(); col(); itemsCenter(); py(48.px)
                    text(noMatchWords("app")) { color(look.text.withAlpha(0.75f)) }
                }
            }
            child("strip", { drawerStrip }) {
                it.width = box.width
                it.count = count
                it.columns = columns
                it.rows = rows
            }
        }
    }

    /** The drawer's pages, on the strip a swipe moves. */
    private inner class DrawerStrip : PageStrip() {
        var columns by state(4)
        var rows by state(1)

        override fun render(): Element = div {
            // Another strip for each tab: gliding to its first page would go through the other's.
            id("drawer-strip-${model.visits}-${if (model.drawerWork) "work" else "own"}")
            val current = model.drawerPage.coerceAtMost(count - 1)
            slide(current)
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
                val inLines = columns <= LIST_COLUMNS
                for (c in 0 until columns) {
                    val index = page * perPage + r * columns + c
                    val cell = apps.getOrNull(index)
                    when {
                        arranging -> drawerCell(DropSlot.Drawer(index.coerceAtMost(apps.size)), cell, columns, perPage)
                            .w(Fraction(1f / columns))
                        // The whole cell takes the press, not only the icon and its label.
                        cell is HomeCell.App -> appIcon(cell.app, DragSource.Drawer, label = true, side = drawerIconSide(columns), inLine = inLines).w(Fraction(1f / columns)).px((if (inLines) 12 else 4).px)
                        cell is HomeCell.Folder -> folderIcon(cell, DragSource.Drawer, null, drawerIconSide(columns), inLines).w(Fraction(1f / columns)).px((if (inLines) 12 else 4).px)
                        else -> div { w(Fraction(1f / columns)) }
                    }
                }
            }
        }
    }

    private inner class DrawerDots : View() {
        override fun render(): Element = drawerCount.count.coerceAtLeast(1).let { count ->
            pageDots("drawer-dot", count, model.drawerPage.coerceAtMost(count - 1), always = false) { model.showDrawerPage(it) }
        }
    }

    /**
     * A cell of the drawer while an app is moved about it: the place [slot], showing [content],
     * which may be the gap where the moved one would land, or nothing past the last app.
     */
    private fun ParentElement.drawerCell(slot: DropSlot.Drawer, content: HomeCell?, columns: Int, perPage: Int) = div {
        val itemId = when (content) {
            is HomeCell.App -> content.app.id
            is HomeCell.Folder -> content.folder.id
            else -> null
        }
        id("drawer-cell-${slot.index}-${itemId ?: if (content != null) "gap" else "end"}")
        col(); itemsCenter(); justifyCenter(); minW(0.px); selfStretch(); relative()
        // An app may go into a folder here, as on a page; a folder only between the others.
        val onto = itemId?.takeIf { model.drag?.let { model.isFolder(it.app.id) } == false }?.let { Onto(DropSlot.DrawerFolder(it), slot) }
        onHover { inside -> hoverCell(slot, occupied = onto != null, inside = inside) }
        val inLines = columns <= LIST_COLUMNS
        val side = drawerIconSide(columns)
        // The apps the moved one pushes aside glide to their new cells.
        if (itemId != null) shifting(drawerShownAt, itemId, slot.index / perPage, slot.index % perPage, columns) {
            if (content is HomeCell.App) appIcon(content.app, DragSource.Drawer, label = true, onto = onto, side = side, inLine = inLines).px((if (inLines) 12 else 4).px)
            if (content is HomeCell.Folder) folderIcon(content, DragSource.Drawer, onto, side, inLines).px((if (inLines) 12 else 4).px)
        }
        if (content == HomeCell.Landing) landingGap(DragSource.Drawer, label = !inLines, side = side)
    }

    // -----------------------------------------------------------------------------------------
    // Settings
    // -----------------------------------------------------------------------------------------

    /**
     * The settings over the whole home screen ([LauncherSettingsView]). A [page] for its motion
     * in and out and because nothing of what is under it can be reached meanwhile; back stays
     * with the pages in it and then with this view, so the back gesture can show where it leads.
     */
    private fun ParentElement.settingsPage() = page(
        // The settings lie under the system's bars and keep clear of them on their own.
        model.settingsOpen, onClose = { model.closeSettings() }, dismissible = false, style = { p(0.px) },
    ) {
        id("settings"); label("Settings")
        child(settings)
    }.id("settings-page")

    /**
     * The first start's guide, where the home screen is at rest: whatever the user opened from
     * it has the screen to itself, but the drawer, which its step still has a word about.
     */
    private fun ParentElement.firstGuide(drawerShown: Boolean) {
        val resting = model.menu == null && model.openFolder == null && model.drag == null && model.widgetDrag == null &&
            !model.editing && !model.settingsOpen && !model.kids.setupOpen && model.kids.pad == PinPad.Closed
        val visible = resting && (!drawerShown || model.guide.step == GuideStep.AllApps)
        // Over the dock, whose apps are there to be held, and "All apps".
        val bottom = SystemAppearance.safeArea.bottom + if (landscape) 12f else footHeight()
        guideCard(model, visible, bottom) { control() }
    }

    /**
     * Over the dock, for a few seconds: a double tap could not lock the screen, and a tap here
     * opens the setting that lets it.
     */
    private fun ParentElement.lockHint() = div {
        id("lock-hint")
        absolute(); left(16.px); right(16.px); bottom((footHeight() - 10f + SystemAppearance.safeArea.bottom).px)
        row(); itemsCenter(); gap(10.px); p(12.px, 16.px); drop(LauncherShape.Card); cursorPointer()
        bg(LauncherColors.Notice); textColor(LauncherColors.OnSheet)
        shadow(Color.Black.withAlpha(0.4f), 16.px)
        val fade = LauncherModel.LOCK_HINT_FADE_MILLIS.toInt()
        animate(if (model.lockHint) 1f else 0f, fade, Easing.EaseOut, from = 0f) { t -> opacity(t); translate(0.px, ((1f - t) * 12f).px) }
        control()
        active { opacity(0.6f) }
        onClick { model.fixLockAccess() }
        text("Double tap can't lock: the lock service isn't running. Tap to turn it on.") { size(13.px); flex1() }
    }

    /** A sheet over the edit mode that lists the widgets there are; a tap adds one to the page shown. */
    private fun ParentElement.widgetPicker() = popover(
        model.widgetPickerOpen, onClose = { model.closeWidgetPicker() }, Placement.Bottom, modal = true,
    ) {
        id("widget-picker"); role(Role.Dialog); label("Widgets")
        maxH((windowSize().height * 0.75f).px)
        col(); gap(10.px); p(20.px); pb((20f + SystemAppearance.safeArea.bottom).px)
        sheetCorners(); bg(LauncherColors.Sheet); textColor(LauncherColors.OnSheet)
        shadow(Color.Black.withAlpha(0.5f), 24.px)
        val shownApp = model.widgetPickerApp
        div {
            row(); itemsCenter(); gap(8.px); flexNone()
            if (shownApp != null) {
                div {
                    id("widgets-back"); size(36.px); roundedFull(); cursorPointer(); col(); itemsCenter(); justifyCenter()
                    bg(LauncherColors.OnSheet.withAlpha(0.12f)); active { opacity(0.6f) }
                    onClick { model.closeWidgetApp() }
                    icon(BackIcon) { size(18.px); stroke(2.4f); color(LauncherColors.OnSheet) }
                }
            }
            text(shownApp ?: "Widgets") { size(20.px); weight(FontWeight.Medium); flex1(); ellipsis() }
            div {
                id("close-widgets"); px(14.px); py(8.px); roundedFull(); cursorPointer(); bg(LauncherColors.OnSheet.withAlpha(0.12f))
                active { opacity(0.6f) }
                onClick { model.closeWidgetPicker() }
                text("Close") { size(14.px) }
            }
        }
        val apps = model.widgetApps
        if (apps.isEmpty()) text("No widgets to add. They come with apps: install one that has a widget, and it shows up here.") { size(14.px); color(LauncherColors.OnSheet.withAlpha(0.7f)) }
        div {
            // A new list for every app opened, so it starts at its top and not where the last one
            // was scrolled to; the list of apps keeps its place.
            id(if (shownApp == null) "widget-list" else "widget-list-${model.widgetAppVisits}")
            col(); gap(6.px); minH(0.px); shrink(1f); overflowYScroll()
            if (shownApp == null) {
                // First the apps, as Android's launchers list them; their widgets one tap further.
                for ((app, providers) in apps) div {
                    id("widget-app-$app")
                    row(); itemsCenter(); gap(12.px); p(10.px); drop(LauncherShape.Card); cursorPointer(); flexNone()
                    bg(LauncherColors.OnSheet.withAlpha(0.06f)); active { opacity(0.6f) }
                    onClick { model.openWidgetApp(app) }
                    val image = providers.firstNotNullOfOrNull { it.icon }
                    if (image != null) img(image) { size(36.px); flexNone() }
                    else cover(app, 220f, 260f, 36.px, radius = 10.px)
                    div {
                        col(); flex1(); minW(0.px)
                        text(app) { size(15.px); ellipsis() }
                        text(if (providers.size == 1) "1 widget" else "${providers.size} widgets") {
                            size(12.px); color(LauncherColors.OnSheet.withAlpha(0.6f)); ellipsis()
                        }
                    }
                }
            } else {
                for (provider in model.widgetProviders.filter { it.app == shownApp }) div {
                    id("pick-${provider.id}")
                    col(); gap(8.px); p(12.px); drop(LauncherShape.Card); cursorPointer(); flexNone()
                    bg(LauncherColors.OnSheet.withAlpha(0.06f)); active { opacity(0.6f) }
                    onClick { model.pickWidget(provider) }
                    widgetPreview(provider, model.widgetPreviews[provider.id])
                    div {
                        row(); itemsCenter(); gap(8.px)
                        text(provider.label) { size(15.px); flex1(); ellipsis() }
                        text("${model.columnsOf(provider)} × ${provider.rows}") { size(12.px); color(LauncherColors.OnSheet.withAlpha(0.6f)) }
                    }
                }
            }
        }
    }.id("widget-sheet").motion(theme.motion.sheet)

    /**
     * What a widget will look like: its preview at its width and height, or, where its app
     * gives none, its icon in a frame of its size.
     */
    private fun ParentElement.widgetPreview(provider: WidgetProvider, preview: Image?) = div {
        col(); itemsCenter(); justifyCenter(); w(Fraction(1f)); minH(64.px); p(8.px)
        drop(LauncherShape.Inset); bg(LauncherColors.OnSheet.withAlpha(0.05f))
        if (preview != null) {
            // As wide as it fits, in the preview's own proportions.
            val width = (windowSize().width - 88f).coerceAtLeast(120f)
            val height = (width * preview.height / preview.width.coerceAtLeast(1)).coerceAtMost(240f)
            img(preview) { w((height * preview.width / preview.height.coerceAtLeast(1)).px); h(height.px); flexNone() }
        } else {
            h((provider.rows * 44).px)
            val image = provider.icon
            if (image != null) img(image) { size(40.px); flexNone() } else cover(provider.app, 220f, 260f, 40.px, radius = 12.px)
        }
    }

    // -----------------------------------------------------------------------------------------
    // One app
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.appIcon(app: LauncherApp, source: DragSource, label: Boolean, onto: Onto? = null, side: Px = iconSide(label), inLine: Boolean = false, ink: Color? = null) = div {
        id(app.id)
        stands(inLine); cursorPointer(); minW(0.px); maxW(Fraction(1f)); relative()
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
        onClick { event -> tap(event.bounds) }
        onAccessibilityAction(AccessibilityAction.Default) { tap(null) }
        onContextMenu { model.openMenu(app, it.position) }
        val count = model.badge(app)
        // Read by its name alone, also in the dock, where no name shows, and not as the letter
        // of a glyph followed by the name.
        val name = if (app.isWork) "${app.label}, work" else app.label
        this.label(if (count > 0) "$name, $count new" else name)

        div {
            relative(); flexNone()
            if (onto != null) dropOntoIcon(onto, side)
            // Paused with its profile: a tap asks whether to turn it on.
            if (app.isWork && model.workPaused == true) div { opacity(0.45f); appGlyph(app, side) } else appGlyph(app, side)
            if (count > 0) countBadge(count)
        }
        if (label) name(app.label, inLine, ink)
        if (model.editing && source != DragSource.Drawer) {
            removeBadge("remove", app.label) { model.askRemoval(Removal.App(app.id, app.label, fromDock = source == DragSource.Dock)) }.absolute().top((-6).px).left((-2).px)
        }
        val at = model.menu?.takeIf { it.first == app.id }?.second
        contextMenu(at, onClose = { model.closeMenu() }) {
            val shortcuts = model.menuShortcuts
            for (shortcut in shortcuts) {
                item(shortcut.label, icon = { appGlyph(app, 24.px, shortcut.icon ?: app.icon) }) { model.startShortcut(app, shortcut) }
            }
            if (shortcuts.isNotEmpty()) separator()
            when {
                model.isOnHome(app) -> item("Remove from home", icon = menuIcon(HomeIcon)) { model.removeFromHome(app) }
                else -> item("Add to home", icon = menuIcon(HomeIcon)) { model.addToHome(app) }
            }
            when {
                !model.dockShown -> {}
                model.isInDock(app) -> item("Remove from dock", icon = menuIcon(DockIcon)) { model.toggleDock(app) }
                model.dockIsFull -> item("Dock is full", enabled = false, icon = menuIcon(DockIcon)) {}
                else -> item("Add to dock", icon = menuIcon(DockIcon)) { model.toggleDock(app) }
            }
            if (!model.isPin(app.id) && !model.isAbsent(app.id)) item("Name and icon", icon = menuIcon(AppIcons.Edit)) { model.openAppLook(app) }
            item("App info", icon = menuIcon(InfoIcon)) { model.showDetails(app) }
            if (model.menuCanUninstall) item("Uninstall", danger = true, icon = menuIcon(LauncherIcons.Trash)) { model.uninstall(app) }
        }
    }

    /** An icon's name is under it, or beside it where the skin makes lines of the apps. */
    private fun Div.stands(inLine: Boolean) {
        itemsCenter()
        if (inLine) { row(); gap(14.px); minH(LINE_PRESS.px) } else { col(); gap(6.px) }
    }

    /** The name of an app or a folder, in [ink] where it is not on the home screen's or the drawer's ground. */
    private fun ParentElement.name(name: String, inLine: Boolean, ink: Color?) = text(name) {
        val look = lookOf("label")
        written(look); ink?.let { color(it) }; ellipsis()
        if (inLine) { size((look.size + 3f).px); flex1(); minW(0.px) }
        // The room at its sides keeps two long names beside each other apart.
        else { textCenter(); px(2.px); maxW(Fraction(1f)) }
    }

    /**
     * Makes the icon box it is called in a place to drop an app onto ([onto]), with a halo behind
     * the icon while the dragged app would land there.
     */
    private fun Div.dropOntoIcon(onto: Onto, side: Px) {
        onHover { inside -> hoverIcon(onto, inside) }
        if (model.drag?.over == onto.icon) {
            div {
                id("onto")
                absolute(); left((-8).px); top((-8).px); size((side.value + 16f).px)
                rounded(((side.value + 16f) * 0.3f).px); bg(markColor().withAlpha(0.35f))
            }
        }
    }

    /**
     * A folder on a page or in the drawer: up to four of its apps small, in a frosted square, and
     * its name. A tap opens it, a long press lifts it as an app would be.
     */
    private fun ParentElement.folderIcon(cell: HomeCell.Folder, source: DragSource, onto: Onto?, side: Px, inLine: Boolean = false) = div {
        val folder = cell.folder
        val inDrawer = source == DragSource.Drawer
        id(folder.id)
        stands(inLine); cursorPointer(); minW(0.px); maxW(Fraction(1f)); relative()
        active { opacity(0.6f) }
        onMouseDown { event ->
            event.propagate()
            pressedApp = model.asApp(folder) to source
        }
        // The drawer gliding out takes no taps.
        onClick { if (!inDrawer || model.drawerOpen) model.openFolder(folder.id) }
        onAccessibilityAction(AccessibilityAction.Default) { model.openFolder(folder.id) }
        val name = folder.name.ifBlank { LauncherModel.DEFAULT_FOLDER_NAME }
        val count = model.badge(folder)
        val what = "folder with ${cell.apps.size} apps"
        label((if (name == LauncherModel.DEFAULT_FOLDER_NAME) what.replaceFirstChar { it.uppercase() } else "$name, $what") +
            if (count > 0) ", $count new" else "")
        div {
            relative(); flexNone()
            if (onto != null) dropOntoIcon(onto, side)
            folderGlyph(cell.apps, side)
            if (count > 0) countBadge(count)
        }
        if (inDrawer || model.settings.homeLabels) name(name, inLine, null)
        if (model.editing && !inDrawer) {
            removeBadge("remove", name) { model.askRemoval(Removal.App(folder.id, folder.name)) }.absolute().top((-6).px).left((-2).px)
        }
    }

    /** A folder's icon: the first four of [apps] small, two by two, in a frosted square. */
    private fun ParentElement.folderGlyph(apps: List<LauncherApp>, side: Px) = div {
        val inset = side.value * 0.12f
        val gap = side.value * 0.06f
        val mini = Px((side.value - 2f * inset - gap) / 2f)
        size(side); flexNone(); col(); gap(gap.px); p(inset.px)
        iconCorners(side); lookOf("folder").let { look -> look.fill?.let { bg(it) }; look.border?.let { border(1.5.px, it) } }
        for (row in 0 until 2) div {
            row(); gap(gap.px)
            for (column in 0 until 2) {
                val app = apps.getOrNull(row * 2 + column)
                if (app != null) appGlyph(app, mini) else div { size(mini) }
            }
        }
    }

    /**
     * An open folder, over the home screen or the drawer: its name, which can be edited, and its apps. A tap
     * beside it or back closes it; a long press lifts an app out of it.
     *
     * No popover, whose presses would end in it: the finger that lifts an app here goes on over
     * the pages. So it goes out by itself, not [open] any more: the same picture, in which
     * nothing takes a press, so that one goes to what is below.
     */
    private fun ParentElement.folderSheet(folder: LauncherFolder, open: Boolean) = div {
        val panel = lookOf("panel")
        id("folder-open"); if (open) modal()
        absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px)
        col(); itemsCenter(); px(20.px)
        // With the keyboard up (its name being edited) the panel goes to the top of the room
        // above it, so the name and the first apps stay in sight; else it sits in the middle.
        if (SystemAppearance.keyboardHeight > 0f) justifyStart() else justifyCenter()
        // The safe area's bottom counts the keyboard in.
        pt((12f + SystemAppearance.safeArea.top).px); pb((12f + SystemAppearance.safeArea.bottom).px)
        bg(Color.Black.withAlpha(0.45f)); textColor(panel.text)
        val millis = if (open) 180 else LauncherModel.FOLDER_OUT_MILLIS.toInt()
        val easing = if (open) Easing.EaseOut else Easing.EaseIn
        animate(if (open) 1f else 0f, millis, easing, from = 0f) { t -> if (t <= 0f && !open) hidden() else opacity(t) }
        if (open) {
            // A swipe here turns no page and pulls no drawer.
            control()
            onClick { model.closeFolder() }
        }
        val apps = model.appsOf(folder)
        val source = if (model.isInDrawer(folder)) DragSource.Drawer else DragSource.Folder
        div {
            id("folder-panel")
            // On a phone on its side, or above the keyboard, it is as high as there is room.
            col(); gap(16.px); p(20.px); w(Fraction(1f)); maxW(380.px); minH(0.px)
            corners(panel.radius.px, panel.corners); bg(panel.fill ?: LauncherColors.Notice); panel.border?.let { border(1.5.px, it) }
            shadow(Color.Black.withAlpha(0.5f), 24.px)
            animate(if (open) 1f else 0f, millis, easing, from = 0f) { t -> top(((1f - t) * 24f).px) }
            // A tap on the panel, between its apps, leaves it open.
            if (open) {
                onClick {}
                role(Role.Dialog); label(folder.name.ifBlank { LauncherModel.DEFAULT_FOLDER_NAME })
                onAccessibilityAction(AccessibilityAction.Dismiss) { model.closeFolder() }
            }
            if (open) textField(folder.name, placeholder = LauncherModel.DEFAULT_FOLDER_NAME, style = {
                id("folder-name"); h(44.px); flexNone(); px(16.px); corners((panel.radius * 0.57f).px, panel.corners)
                bg(panel.text.withAlpha(0.1f)); border(0.px, Color.Transparent)
                textColor(panel.text); placeholderColor(panel.text.withAlpha(0.6f))
                textSize(panel.size.px); fontWeight(panel.weight); panel.font?.let { fontFamily(it) }
            }) { model.renameFolder(folder.id, it) } else div {
                h(44.px); flexNone(); px(16.px); corners((panel.radius * 0.57f).px, panel.corners); row(); itemsCenter()
                bg(panel.text.withAlpha(0.1f))
                text(folder.name.ifEmpty { LauncherModel.DEFAULT_FOLDER_NAME }) {
                    written(panel); ellipsis()
                    if (folder.name.isEmpty()) color(panel.text.withAlpha(0.6f))
                }
            }
            // A folder holds as many apps as one puts in, and its panel never grows past four
            // rows: the rest is reached by scrolling, and a mark at the side says where one is.
            div {
                relative(); col(); minH(0.px); mt((-FOLDER_TOP).px)
                // Larger icons (the setting) make taller rows, not a taller panel.
                val rowHeight = maxOf(FOLDER_ROW_HEIGHT - 16f, iconSide(true).value + 22f)
                div {
                    id("folder-apps")
                    col(); gap(16.px); pt(FOLDER_TOP.px); minH(0.px)
                    maxH((FOLDER_ROWS * FOLDER_ROW_HEIGHT - 16 + FOLDER_TOP).px)
                    if (open) {
                        overflowYScroll(); scrollbars(false); trackScroll(folderScroll)
                    } else {
                        overflowHidden()
                    }
                    for ((at, row) in apps.chunked(FOLDER_COLUMNS).withIndex()) div {
                        // Where it was scrolled to, without what scrolls.
                        if (at == 0 && !open) mt((-folderScroll.scrollY).px)
                        // Of one height whatever the font gives the names, so that four rows
                        // are exactly what fits and a folder of sixteen has nothing to scroll.
                        row(); flexNone(); h(rowHeight.px)
                        for (app in row) (if (open) appIcon(app, source, label = true, ink = panel.text) else restingIcon(app, source, panel.text)).w(Fraction(1f / FOLDER_COLUMNS)).px(4.px)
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
                        quad(Rect(0f, 0f, width, height), panel.text.withAlpha(0.08f), radius = width / 2f)
                        quad(Rect(0f, at, width, long), panel.text.withAlpha(0.55f), radius = width / 2f)
                    }
                }
            }
        }
    }

    /** An app of a folder that is closing, as [appIcon] draws it; one just lifted out of it is under the finger already. */
    private fun ParentElement.restingIcon(app: LauncherApp, source: DragSource, ink: Color) = div {
        col(); itemsCenter(); gap(6.px); minW(0.px); relative()
        if (model.drag?.app?.id == app.id) opacity(0f)
        div {
            relative(); flexNone()
            if (app.isWork && model.workPaused == true) opacity(0.45f)
            appGlyph(app, iconSide(true))
            val count = model.badge(app)
            if (count > 0) countBadge(count)
        }
        name(app.label, inLine = false, ink)
        if (model.editing && source != DragSource.Drawer) removeBadge("remove", app.label, null).absolute().top((-6).px).left((-2).px)
    }

    /** How many notifications an app has, at its icon's corner, as Android's launchers show it. */
    private fun ParentElement.countBadge(count: Int) = div {
        id("badge")
        val look = lookOf("badge")
        if (model.settings.badgeStyle == BadgeStyle.Dot) {
            // Only that there is something, as Pixel's launcher shows it; the label still says how much.
            absolute(); top((-2).px); right((-2).px); size(12.px); roundedFull()
            look.fill?.let { bg(it) }; border(1.5.px, Color.Black.withAlpha(0.25f))
            return@div
        }
        absolute(); top((-5).px); right((-7).px); minW(20.px); h(20.px); px(5.px); roundedFull()
        row(); itemsCenter(); justifyCenter()
        look.fill?.let { bg(it) }; border(1.5.px, Color.Black.withAlpha(0.25f))
        text(if (count > 99) "99+" else count.toString()) { written(look) }
    }

    /** In the edit mode: the button at a corner that takes an app or the clock off the home screen. */
    private fun ParentElement.removeBadge(key: String, name: String, remove: (() -> Unit)?) = cornerBadge(key, MinusIcon, "Remove $name", remove)

    /** In the edit mode: a round button at a corner of an item, such as remove or settings. */
    private fun ParentElement.cornerBadge(key: String, path: String, name: String, action: (() -> Unit)?) = div {
        id(key)
        size(24.px); roundedFull()
        col(); itemsCenter(); justifyCenter()
        bg(LauncherColors.Badge); border(1.5.px, Color.White.withAlpha(0.85f))
        // Without an action it is only a picture, in what is on its way out.
        if (action != null) {
            label(name); cursorPointer(); control(); touchOutset(8.px)
            onClick { action() }
        }
        icon(path) { size(14.px); stroke(2.6f); color(Color.White) }
    }

    /** The picture in front of one of the launcher's own entries of an app's menu, as wide as the shortcuts' icons. */
    private fun menuIcon(path: String): Div.() -> Unit =
        { minW(24.px); icon(path) { size(20.px); stroke(2f) } }

    private fun ParentElement.appGlyph(app: LauncherApp, side: Px, image: Image? = app.icon) {
        if (image != null) {
            img(image) { size(side); flexNone() }
        } else if (model.isAbsent(app.id)) {
            div {
                size(side); flexNone(); center(); iconCorners(side); bg(Color.White.withAlpha(0.2f))
                icon(CardIcon) { size((side.value * 0.5f).px); stroke(1.8f); color(Color.White) }
            }
        } else if (app.sign != null) {
            // A made-up app's tile takes a little of the drop where the phone would cut it: the
            // corner at the top right is half as round. A shape the user picked stays as picked.
            val shape = model.settings.iconShape
            val corners = shape.corners(side.value)
            val topRight = if (shape == IconShape.System) side.value * SIGN_CORNER else corners.topRight
            cover(app.label, app.hue, app.hue + 40f, side, sign = app.sign)
                .rounded(corners.topLeft.px, topRight.px, corners.bottomRight.px, corners.bottomLeft.px)
        } else {
            cover(app.label, app.hue, app.hue + 40f, side).iconCorners(side)
        }
    }

    /** The corners of an icon [side] wide, as the settings cut icons. */
    private fun <S : Styled> S.iconCorners(side: Px): S {
        val corners = model.settings.iconShape.corners(side.value)
        return rounded(corners.topLeft.px, corners.topRight.px, corners.bottomRight.px, corners.bottomLeft.px)
    }

    private fun iconSide(label: Boolean): Px {
        // A phone on its side is wide, not large: its cells are a little narrower than upright.
        val base = if (compact || landscape || !label) 56f else 60f
        return Px(kotlin.math.round(base * model.settings.iconSize.scale))
    }

    /** [iconSide] in the drawer: what fits beside each other, and in a line its name is what one reads. */
    private fun drawerIconSide(columns: Int): Px =
        if (columns <= LIST_COLUMNS) Px(kotlin.math.round(LINE_ICON * model.settings.iconSize.scale))
        else if (drawerBox.width == 0f) iconSide(true)
        else Px(kotlin.math.round(minOf(iconSide(true).value, drawerBox.width / columns * CELL_FILL * model.settings.iconSize.scale)))

    /** How large the dock's icons would be if it had the room, which says how high it is where the skin does not. */
    private fun dockIcon(): Px =
        Px(minOf(iconSide(label = !compact && !landscape).value, windowSize().width / shownColumns * CELL_FILL * model.settings.iconSize.scale))

    /**
     * [homeIconSide] in the dock: smaller where it takes so many apps that they would touch, or where the skin made it
     * slim. By how many it takes and not by how many are in it, so that no icon changes its size while
     * one is dragged in.
     */
    private fun dockIconSide(upright: Boolean): Px {
        val (length, depth) = if (upright) dockBox.height - 8f to dockBox.width else dockBox.width - 24f to dockBox.height
        return Px(kotlin.math.floor(minOf(homeIconSide().value, length / maxOf(model.settings.dockSize, 1) * DOCK_FILL, maxOf(depth - 8f, LEAST_ICON))))
    }

    /**
     * [iconSide] on the home pages: smaller where the grid's columns are narrow,
     * so that five icons beside each other keep the room between them that four have.
     */
    private fun homeIconSide(): Px {
        val side = iconSide(label = !compact && !landscape)
        val room = homeBox.width / shownColumns * CELL_FILL * model.settings.iconSize.scale
        return Px(kotlin.math.round(minOf(side.value, room)))
    }

    /**
     * [homeIconSide] in a page's cell, where the name stands below: no higher than the row
     * leaves it, on a low screen with six rows. [split] as in [pageRows].
     */
    private fun pageIconSide(split: Int): Px {
        val rows = if (landscape) maxOf(split, model.grid.rows - split) else model.grid.rows
        val room = (pagesHeight - if (landscape) LANDSCAPE_AROUND_ROWS else AROUND_ROWS) / rows - if (model.settings.homeLabels) LABEL_ROOM else 4f
        return Px(kotlin.math.round(minOf(homeIconSide().value, maxOf(room, LEAST_ICON))))
    }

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
        pressedWidget = null
        pressedEdge = null
        pressedControl = false
    }

    private fun beginPress(event: MouseEvent) {
        val app = pressedApp
        val widget = pressedWidget.takeIf { !model.drawerOpen }
        val edge = pressedEdge
        val control = pressedControl
        forgetPressedElement()
        val p = Press(
            window = event.window,
            start = event.position,
            app = app?.first,
            source = app?.second,
            widget = widget.takeIf { app == null },
            edge = edge.takeIf { app == null && model.editing },
            cell = pressedCell,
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
        p.gesture = Gesture.Drag
        model.startDrag(app, p.source ?: DragSource.Home, at)
    }

    /** Takes [widget] by its [edge]: it gets no smaller than its app says it can be drawn, in cells of [cell]. */
    private fun startResize(widget: String, edge: WidgetEdge, cell: Size) {
        val info = model.widgetInfo(widget)
        val around = 2 * WIDGET_INSET
        model.startWidgetResize(
            widget, edge,
            leastRows = ceil(((info?.leastHeight ?: 0f) + around) / cell.height).toInt(),
            leastCols = ceil(((info?.leastWidth ?: 0f) + around + 2 * WIDGET_MARGIN) / cell.width).toInt(),
        )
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
            Gesture.WidgetResize -> {
                val sideways = p.edge == WidgetEdge.Left || p.edge == WidgetEdge.Right
                val moved = if (sideways) dx / p.cell.width else dy / p.cell.height
                // A little past the middle of a cell, so that a finger resting there does not
                // have the widget change with every tremble.
                if (abs(moved - p.edgeCells) > 0.6f) {
                    p.edgeCells = kotlin.math.round(moved).toInt()
                    if (model.resizeWidget(p.edgeCells)) p.window.performHaptic(Haptic.Tick)
                }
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
                val slop = p.window.touchSettings.slop
                val app = p.app
                when {
                    app != null && (p.longPressed || (model.editing && p.source != DragSource.Drawer)) ->
                        startDrag(p, app, at)
                    p.widget != null && p.edge != null -> {
                        p.gesture = Gesture.WidgetResize
                        startResize(p.widget, p.edge, p.cell)
                    }
                    p.widget != null && (p.longPressed || model.editing) -> {
                        p.gesture = Gesture.WidgetDrag
                        model.startWidgetDrag(at, p.widget)
                    }
                    p.longPressed -> p.gesture = Gesture.Ignored
                    model.openFolder != null -> p.gesture = Gesture.Ignored
                    p.inDrawer -> p.gesture = when {
                        abs(dx) > abs(dy) -> {
                            p.slop = dx.coerceIn(-slop, slop)
                            drawerStrip.grab()
                            Gesture.DrawerSwipe
                        }
                        dy > 0 -> Gesture.PullDown
                        else -> Gesture.Ignored
                    }
                    abs(dx) > abs(dy) -> {
                        p.slop = dx.coerceIn(-slop, slop)
                        homeStrip.grab()
                        p.gesture = Gesture.PageSwipe
                    }
                    dy < 0 && !model.editing -> p.gesture = Gesture.PullUp
                    !model.editing -> p.gesture = Gesture.ShadeDown
                    else -> p.gesture = Gesture.Ignored
                }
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
        if (freeTap) model.tappedFreePlace(p.last)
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
                // A live wallpaper hears of what lands on the home screen, as of a tap there.
                val onHome = when (model.drag?.over) {
                    is DropSlot.Page, is DropSlot.Dock, is DropSlot.Folder -> true
                    else -> model.widgetDrag?.let { it.over != null && !it.removing } == true
                }
                model.drop()
                if (lands) p.window.performHaptic(Haptic.Drop)
                if (onHome) model.droppedAt(p.last)
            }
            Gesture.WidgetResize -> if (cancelled) model.cancelDrag() else model.drop()
            Gesture.PageSwipe -> {
                val before = model.page
                val page = if (cancelled) before else pageAfter(before, homeStrip.count, homeBox.width, dx, velocityX)
                homeStrip.letGo(velocityX)
                model.showPage(page)
                // The launcher turns its pages itself, not with a pager: the snap ticks here.
                if (model.page != before) p.window.performHaptic(Haptic.Tick)
            }
            Gesture.DrawerSwipe -> {
                val page = if (cancelled) drawerPage else pageAfter(drawerPage, drawerPages, drawerBox.width, dx, velocityX)
                drawerStrip.letGo(velocityX)
                model.showDrawerPage(page)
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
                val speed = -velocityY / (windowHeight * PULL_HEIGHT).coerceAtLeast(1f)
                when {
                    open == model.drawerOpen -> model.settleDrawer(speed)
                    open -> model.openDrawer(speed)
                    else -> model.closeDrawer(speed)
                }
                pull = -1f
            }
            else -> {}
        }
    }

    /**
     * The page of [count], each [width] wide, to show when a finger that swiped [dx] sideways over page [page] lifts at
     * [velocityX]: a flick turns the page however short it was, and one back the way it came stays;
     * a slow finger turns it once it went far enough.
     */
    private fun pageAfter(page: Int, count: Int, width: Float, dx: Float, velocityX: Float): Int {
        val turn = width * PAGE_TURN
        val step = when {
            velocityX <= -PAGE_FLING -> if (dx < 0f) 1 else 0
            velocityX >= PAGE_FLING -> if (dx > 0f) -1 else 0
            dx < -turn -> 1
            dx > turn -> -1
            else -> 0
        }
        return (page + step).coerceIn(0, count - 1)
    }

    /** Turns the page while a dragged app or the clock rests at the side of the pages, over them. */
    private fun followEdge(at: Point) {
        val over = if (model.dragInDrawer) overDrawerPages else overPager
        val box = if (model.dragInDrawer) drawerBox else homeBox
        val direction = when {
            !over -> 0
            at.x < box.x + EDGE_WIDTH -> -1
            at.x > box.right - EDGE_WIDTH -> 1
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

    /**
     * What the home screen's text has around it to read on the wallpaper: nothing where dark text
     * reads all over, a light glow around dark text where it may come over a dark place, and a
     * dark shadow under light text, as on Android's launchers. Samsung's live wallpapers do not
     * tell whether they are light, and a picture that is neither light nor dark as a whole can be
     * light where the clock is: there the shadow is a stronger one.
     */
    private fun groundOfText(tone: WallpaperTone): TextShadow = when (tone) {
        WallpaperTone.Light -> TextShadow.None
        WallpaperTone.Bright -> LabelGlow
        WallpaperTone.Dark -> LabelShadow
        WallpaperTone.Unknown -> StrongShadow
    }

    /** The text colour on the home screen: near black on a light wallpaper, white on a dark one. */
    private fun ink(dark: Boolean): Color = if (dark) rgb(0x1B1B1F) else Color.White

    private companion object {
        /** The height under which a window wider than high gets the side-by-side home screen. */
        const val LANDSCAPE_MAX_HEIGHT = 520f
        /** The least a dock is high where the skin does not say. */
        const val DOCK_HEIGHT = 80f
        /** How much larger the clock is where the user wants it large, and how much of a page's width it takes at most. */
        const val LARGE_CLOCK = 4f / 3f
        const val CLOCK_FILL = 0.27f
        /** Wider than the dock ever gets, so that its slots count as one line of a grid. */
        const val DOCK_LINE = LauncherModel.MAX_DOCK_SIZE + 1
        const val BackIcon = AppIcons.Back
        const val HomeIcon = "M4 11l8-7 8 7M6 9.5V20h12V9.5"
        const val DockIcon = "M6 3h12v18H6zM9 17h6"
        const val InfoIcon = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 11v6M12 7.5V8"
        const val CardIcon = "M7 21h10a2 2 0 0 0 2-2V8l-5-5H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2zM9 7v3M12 7v3"
        const val PauseIcon = "M9 5v14M15 5v14"
        const val PlayIcon = "M8 5l11 7-11 7z"
        const val MinusIcon = "M6 12h12"
        const val CloseIcon = "M6 6l12 12M18 6L6 18"

        /** The top right corner of a made-up app's tile, in parts of its side; the other three have 0.3. */
        const val SIGN_CORNER = 0.15f

        /** The shadow under the home screen's light text: the clock, the date and the labels. */
        val LabelShadow = TextShadow(Color.Black.withAlpha(0.55f), offsetY = 1f, blur = 4f)
        /** Under light text on a wallpaper that may be light there ([groundOfText]). */
        val StrongShadow = TextShadow(Color.Black.withAlpha(0.8f), offsetY = 1f, blur = 6f)
        /** Around dark text on a wallpaper that is light for the most part. */
        val LabelGlow = TextShadow(Color.White.withAlpha(0.9f), blur = 5f)

        /** The kids mode's green, kpui's own dark-theme green: the apps a parent picked. */
        val KidsGreen = KpuiGreen.Dark

        /** Behind the kids mode's tiles: dark enough for white labels on any wallpaper. */
        val KidsGlass = LauncherColors.Night.withAlpha(0.38f)

        /** The colour that stands for a light wallpaper. */
        val LightGround = rgb(0xF4EDF2)
    }
}

/** The view's own wallpapers, where there is no system one (the desktop, the tests). */
internal val DarkWallpaper = linearGradient(160f, 0f to hsla(262f, 0.42f, 0.34f), 0.55f to hsla(228f, 0.48f, 0.22f), 1f to hsla(200f, 0.60f, 0.14f))
private val LightWallpaper = linearGradient(160f, 0f to hsla(330f, 0.55f, 0.90f), 0.55f to hsla(280f, 0.45f, 0.86f), 1f to hsla(210f, 0.55f, 0.84f))
