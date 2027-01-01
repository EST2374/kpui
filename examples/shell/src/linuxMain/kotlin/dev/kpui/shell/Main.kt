package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.*
import dev.kpui.shell.phone.PhoneModel
import kotlin.math.ceil
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking

/**
 * The shell: a bar with its panels, the notifications and, with `--wallpaper` or once one is
 * chosen, the desktop's background. `--panel launcher` starts with that panel open. It ends with
 * Ctrl+C. `kpui-shell msg <command>` tells the one that runs to do something, for key bindings:
 * a panel's or a page's name opens and closes it, and [COMMANDS] are the others.
 * `kpui-shell lock` locks the session, see [lockSession].
 *
 * With `--phone` it is the shell of a phone instead, see [PhoneSurfaces]; `kpui-shell phone-demo`
 * shows that one in a window. `kpui-shell pin` sets the PIN it opens to beside the password.
 */
@OptIn(NativeRuntimeApi::class)
fun main(args: Array<String>) {
    if (args.firstOrNull() == "msg") return runBlocking {
        val command = args.drop(1).joinToString(" ")
        if (panelNamed(command) == null && command !in COMMANDS) return@runBlocking println("One of: ${(PANELS.keys + COMMANDS.keys).joinToString()}")
        if (Bus(system = false).call("dev.kpui.Shell", "/dev/kpui/Shell", "dev.kpui.Shell", "Do", "s", command) == null) println("kpui-shell is not running")
    }
    // Layers and the lock are Wayland's alone. SDL 3 takes X11 instead, where XWayland is there and
    // the compositor lacks fifo-v1 and commit-timing-v1 (Sway, labwc, Wayfire): then nothing opens.
    platform.posix.setenv("SDL_VIDEO_DRIVER", "wayland", 1)
    // _exit and not a return, as at the end.
    if (args.firstOrNull() == "lock") platform.posix._exit(lockSession(args.drop(1)))
    if (args.firstOrNull() == LOCK_SCREEN) platform.posix._exit(showLockScreen(args.drop(1)))
    if (args.firstOrNull() == "pin") platform.posix._exit(setPin(args.drop(1)))
    if (args.firstOrNull() == "phone-demo") { showPhoneDemo(); platform.posix._exit(0) }
    // Kotlin collects garbage every ten seconds even where nothing made any, which was most of what
    // the shell did while nothing happened. What does make some is collected by its amount, as before.
    // The lock screen's process keeps the ten seconds: what was typed there should not stay for long.
    GC.regularGCInterval = 10.minutes
    val look = shellThemes()
    val system = LinuxShell(phone = "--phone" in args)
    val model = ShellModel(system)
    // Its screens may all go for a while, as when the monitors are switched off.
    application(quitWithLastWindow = false) {
        system.restore(model, look)
        if ("--phone" in args) {
            val phone = PhoneModel(model, locked = true)
            val surfaces = PhoneSurfaces(this, phone, look, system)
            onScreensChange { surfaces.followScreens() }
            system.start { act(phone, it) }
            return@application
        }
        val surfaces = Surfaces(this, model, look, "--wallpaper" in args)
        onScreensChange { surfaces.followScreens() }
        system.start { act(model, it) }
        if ("--panel" in args) panelNamed(args.getOrNull(args.indexOf("--panel") + 1).orEmpty())?.invoke(model)
    }
    // Leaving main would wait for every stream to be free, and those that follow pactl and
    // wl-paste are read until they end, which is when this process does.
    platform.posix._exit(0)
}

private val PANELS: Map<String, (ShellModel) -> Unit> =
    (Panel.entries - setOf(Panel.Control, Panel.Tray, Panel.Widget)).associate { panel -> panel.name.lowercase() to { model: ShellModel -> model.toggle(panel) } } +
        Page.entries.associate { page -> page.name.lowercase() to { model: ShellModel -> model.toggle(page, if (page == Page.Calendar) "clock" else "status") } }

private fun panelNamed(name: String) = PANELS[name.lowercase()]

private val COMMANDS: Map<String, (ShellModel) -> Unit> = mapOf(
    "close" to { it.close() },
    "volume-up" to { it.changeVolume((it.volume ?: 0f) + 0.05f); it.show(Osd.Volume) },
    "volume-down" to { it.changeVolume((it.volume ?: 0f) - 0.05f); it.show(Osd.Volume) },
    "volume-mute" to { it.toggleMuted(); it.show(Osd.Volume) },
    "mic-mute" to { it.toggleMicrophone(); it.show(Osd.Microphone) },
    "brightness-up" to { it.changeBrightness((it.brightness ?: 0f) + 0.05f); it.show(Osd.Brightness) },
    "brightness-down" to { it.changeBrightness((it.brightness ?: 0f) - 0.05f); it.show(Osd.Brightness) },
    "screenshot" to { it.system.screenshot(Screenshot.Screen) },
    "screenshot-region" to { it.system.screenshot(Screenshot.Region) },
    "screenshot-copy" to { it.system.screenshot(Screenshot.Copy) },
    "screenshot-annotate" to { it.system.screenshot(Screenshot.Annotate) },
    "color-picker" to { it.system.pickColor() },
    "windows" to { it.nextWindow(1) },
    "windows-back" to { it.nextWindow(-1) },
    "dock" to { it.toggleDock() },
    "arrange-widgets" to { it.arrangeWidgets(!it.arranging) },
    "wallpaper-next" to { it.nextWallpaper() },
    "keyboard-layout" to { it.system.nextLayout() },
    "play-pause" to { it.media(MediaCommand.PlayPause) },
    "next" to { it.media(MediaCommand.Next) },
    "previous" to { it.media(MediaCommand.Previous) },
    "night-light" to { it.toggleNightLight() },
    "caffeine" to { it.toggleCaffeine() },
    "do-not-disturb" to { it.toggleQuiet() },
    "lock" to { it.session(SessionAction.Lock) },
)

private fun act(model: ShellModel, command: String) { (panelNamed(command) ?: COMMANDS[command])?.invoke(model) }

/** What `kpui-shell msg` can do on a phone, before what it does everywhere. */
private fun act(phone: PhoneModel, command: String) = when (command) {
    "home" -> phone.goHome()
    "notifications" -> phone.shade.show()
    "launcher" -> { phone.goHome(); phone.drawer.show() }
    "windows" -> phone.showOverview()
    "close" -> { phone.shade.hide(); phone.leaveDrawer(); phone.overview.hide() }
    "lock" -> phone.lockNow()
    else -> COMMANDS[command]?.invoke(phone.shell) ?: Unit
}

/** Wider than any screen. */
private const val WIDE = 100_000f

/**
 * The shell's surfaces: a bar and, where there is one, the background on every monitor, following
 * those that come and go; the notifications and the level a key changed on the monitor in use.
 *
 * A bar's is always as high as its screen, so that a panel has room without a new size, at which
 * the bar would flicker. While a panel is open they all take the pointer, so that a press anywhere
 * closes it, and the one it hangs from has the keyboard; else what is below the bars gets the
 * pointer. The notifications' is there only while there are some, and as tall as they are, so that
 * everything beside them stays clickable.
 */
private class Surfaces(private val scope: ApplicationScope, private val model: ShellModel, private val look: Themes, wallpaper: Boolean) : Entity() {
    private class Bar(val window: SdlWindow, var height: Int)

    /** By the monitor's name; an empty one where the compositor does not tell them. */
    private val bars = HashMap<String, Bar>()
    private val backgrounds = HashMap<String, SdlWindow>()
    private val docks = HashMap<String, SdlWindow>()
    private var dockMenu = false
    private var switcher: SdlWindow? = null
    // One from the last time only shows when asked for; one chosen now always does.
    private var hasBackground = wallpaper || model.desktop.isNotEmpty()
    private val first = model.wallpaper to model.ownWallpapers
    private var grown = false
    private var keyboard: String? = null
    private var toasts: SdlWindow? = null
    private var osd: SdlWindow? = null
    private var shown = emptyList<Notice>()
    private var corner = model.toastCorner

    init {
        followScreens()
        observe(model) { followPanel(); followToasts(); followOsd(); followWallpaper(); followDock(); followSwitcher() }
    }

    private fun layer(options: LayerOptions, background: Color = Color.Transparent, view: () -> View): SdlWindow? =
        // A monitor can go again before its surface is there; the next change of the screens finds it if it comes back.
        try { scope.layer(options, background, view) } catch (error: IllegalStateException) { println("kpui-shell: ${error.message}"); null }

    fun followScreens() {
        val screens = scope.screens.ifEmpty { listOf(DesktopScreen("", "", 0, 1080)) }
        for (gone in bars.keys - screens.map { it.name }.toSet()) {
            bars.remove(gone)?.window?.close()
            backgrounds.remove(gone)?.close()
            docks.remove(gone)?.close()
            if (model.panelScreen == gone) model.close()
        }
        // Until the compositor says which one is in use, and where it never does: a panel opened with a key needs one to be on.
        if (screens.none { it.name == model.focusedScreen }) model.focusedScreen = screens.first().name
        for (screen in screens) {
            // One that is only being set up has no size yet.
            if (screen.height <= 0) continue
            val bar = bars[screen.name]
            if (bar == null) openBar(screen) else if (bar.height != screen.height) { bar.height = screen.height; bar.window.resizeLayer(0, screen.height) }
            if (hasBackground && screen.name !in backgrounds) openBackground(screen.name)
            if (model.dock && screen.name !in docks) openDock(screen.name)
        }
    }

    private fun openBar(screen: DesktopScreen) {
        val name = screen.name
        val options = LayerOptions(
            "kpui-bar", LayerLevel.Top, setOf(LayerEdge.Top, LayerEdge.Left, LayerEdge.Right),
            height = screen.height, reserve = BAR_HEIGHT, screen = name.ifEmpty { null },
        )
        val window = layer(options) { BarView(model, look, name) } ?: return
        bars[name] = Bar(window, screen.height)
        takeInput(window)
        window.onClosed = { if (bars[name]?.window === window) { bars.remove(name); lookAgain() } }
    }

    private fun openBackground(name: String) {
        val options = LayerOptions("kpui-wallpaper", LayerLevel.Background, LayerEdge.entries.toSet(), reserve = -1, screen = name.ifEmpty { null })
        val window = layer(options, Color.Black) { WallpaperView(model, look, name, widgets = true) } ?: return
        backgrounds[name] = window
        window.onClosed = { if (backgrounds[name] === window) { backgrounds.remove(name); lookAgain() } }
    }

    /** The compositor took a surface away: with its monitor, or while it set up that anew. */
    private fun lookAgain() { launch { kotlinx.coroutines.delay(500); followScreens() } }

    private fun followPanel() {
        val open = model.panel != null
        if (open != grown) {
            grown = open
            for (bar in bars.values) takeInput(bar.window)
        }
        val holder = if (!open) null else model.panelScreen.takeIf { it in bars } ?: bars.keys.firstOrNull()
        if (holder == keyboard) return
        keyboard?.let { bars[it]?.window?.setLayerKeyboard(LayerKeyboard.None) }
        holder?.let { bars[it]?.window?.setLayerKeyboard(LayerKeyboard.Exclusive) }
        keyboard = holder
    }

    private fun takeInput(bar: SdlWindow) = bar.setLayerInput(if (grown) null else Rect(0f, 0f, WIDE, BAR_HEIGHT.toFloat()))

    /** The monitor in use, for what comes up by itself; null leaves it to the compositor. */
    private val inUse: String? get() = model.focusedScreen.takeIf { it.isNotEmpty() && it in bars }

    private fun followToasts() {
        if (model.shownToasts == shown && model.toastCorner == corner) return
        shown = model.shownToasts
        // Not here: the press that closed the last one is still being handled by its window.
        launch { fitToasts() }
    }

    private suspend fun fitToasts() {
        if (shown.isEmpty() && model.toasts.isNotEmpty()) {
            // A panel is in their place now. The compositor may fade a surface out as it was last drawn, and that
            // would be over the panel: so they are drawn away before it goes.
            kotlinx.coroutines.delay(50)
            if (shown.isNotEmpty()) return
        }
        if (shown.isEmpty() || model.toastCorner != corner) {
            toasts?.close()
            toasts = null
            corner = model.toastCorner
            // A window that is gone does not tell that the pointer left it.
            model.holdToasts(false)
        }
        if (shown.isEmpty()) return
        // A first guess, since the compositor would scale what it shows on the way from a small
        // window to the right size: most have one line of text and no buttons.
        val window = toasts ?: openToasts(8 + shown.sumOf { notice -> if (notice.actions.any { it.first != "default" }) 121 else 87 }) ?: return
        // The view has to lay them out before it knows how tall they are.
        kotlinx.coroutines.delay(40)
        if (window !== toasts) return
        val height = window.window.contentHeight(TOAST_WIDTH.toFloat())
        if (!height.isNaN()) window.resizeLayer(TOAST_WIDTH, ceil(height).toInt().coerceAtLeast(1))
    }

    private fun openToasts(height: Int): SdlWindow? {
        val edges = setOf(if (corner.bottom) LayerEdge.Bottom else LayerEdge.Top, if (corner.side == BarSide.Start) LayerEdge.Left else LayerEdge.Right)
        val options = LayerOptions("kpui-notifications", LayerLevel.Overlay, edges, TOAST_WIDTH, height, screen = inUse)
        return layer(options) { ToastView(model, look) }?.also { window ->
            toasts = window
            window.onClosed = { if (toasts === window) toasts = null }
        }
    }

    private fun followOsd() {
        if (model.osd == null) { osd?.close(); osd = null; return }
        if (osd != null) return
        osd = layer(LayerOptions("kpui-osd", LayerLevel.Overlay, setOf(LayerEdge.Top), OSD_WIDTH, OSD_HEIGHT, screen = inUse)) { OsdView(model, look) }?.also { window ->
            window.onClosed = { if (osd === window) osd = null }
        }
    }

    private fun followWallpaper() {
        if (hasBackground || model.wallpaper to model.ownWallpapers == first && model.desktop.isEmpty()) return
        hasBackground = true
        followScreens()
    }

    private fun openDock(name: String) {
        val options = LayerOptions(
            "kpui-dock", LayerLevel.Top, setOf(LayerEdge.Bottom, LayerEdge.Left, LayerEdge.Right),
            height = DOCK_SURFACE, reserve = DOCK_HEIGHT, screen = name.ifEmpty { null },
        )
        val window = layer(options) { DockView(model, look, name) } ?: return
        docks[name] = window
        takeDockInput(window)
        window.onClosed = { if (docks[name] === window) { docks.remove(name); lookAgain() } }
    }

    // As the bar's: what is above the dock is somebody else's, but for a menu, which any press closes.
    private fun takeDockInput(dock: SdlWindow) = dock.setLayerInput(if (dockMenu) null else Rect(0f, (DOCK_SURFACE - DOCK_HEIGHT).toFloat(), WIDE, DOCK_HEIGHT.toFloat()))

    private fun followDock() {
        if (!model.dock && docks.isNotEmpty()) {
            val open = docks.values.toList()
            docks.clear()
            for (dock in open) dock.close()
        } else if (model.dock && docks.isEmpty()) followScreens()
        val menu = model.dockMenu != null
        if (menu == dockMenu) return
        dockMenu = menu
        for (dock in docks.values) takeDockInput(dock)
    }

    private fun followSwitcher() {
        if (model.switching == null) {
            // Not here: the press or key that chose is still being handled by its window.
            val open = switcher ?: return
            switcher = null
            launch { open.close() }
            return
        }
        if (switcher != null) return
        val options = LayerOptions("kpui-switcher", LayerLevel.Overlay, LayerEdge.entries.toSet(), reserve = -1, keyboard = LayerKeyboard.Exclusive, screen = inUse)
        val window = layer(options) { SwitcherView(model, look) } ?: return model.cancelSwitch()
        switcher = window
        window.onClosed = { if (switcher === window) { switcher = null; model.cancelSwitch() } }
        fun letGo(held: Modifiers) { if (switcher === window && !held.meta && !held.alt && !held.control) model.takeWindow() }
        window.onModifiers = ::letGo
        // Let go of before the switcher had the keyboard: whoever is that quick wants the window before.
        launch { kotlinx.coroutines.delay(150); letGo(window.heldModifiers) }
    }
}
