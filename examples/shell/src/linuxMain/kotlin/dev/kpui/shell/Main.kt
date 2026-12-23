package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.*
import dev.kpui.native.sdl.*
import kotlin.math.ceil
import kotlinx.cinterop.*
import kotlinx.coroutines.runBlocking

/**
 * The shell: a bar with its panels, the notifications and, with `--wallpaper` or once one is
 * chosen, the desktop's background. `--panel launcher` starts with that panel open. It ends with
 * Ctrl+C. `kpui-shell msg <command>` tells the one that runs to do something, for key bindings:
 * a panel's or a page's name opens and closes it, and [COMMANDS] are the others.
 */
fun main(args: Array<String>) {
    if (args.firstOrNull() == "msg") return runBlocking {
        val command = args.drop(1).joinToString(" ")
        if (panelNamed(command) == null && command !in COMMANDS) return@runBlocking println("One of: ${(PANELS.keys + COMMANDS.keys).joinToString()}")
        if (Bus(system = false).call("dev.kpui.Shell", "/dev/kpui/Shell", "dev.kpui.Shell", "Do", "s", command) == null) println("kpui-shell is not running")
    }
    val look = shellThemes()
    val system = LinuxShell()
    val model = ShellModel(system)
    // A wallpaper as large as the screen has to fit beside the icons.
    Kpui.images.maxBytes = 160L * 1024 * 1024
    application {
        system.restore(model, look)
        val behind = { layer(LayerOptions("kpui-wallpaper", LayerLevel.Background, LayerEdge.entries.toSet(), reserve = -1), Color.Black) { WallpaperView(model, look) } }
        val bar = layer(
            LayerOptions(
                "kpui-bar", LayerLevel.Top, setOf(LayerEdge.Top, LayerEdge.Left, LayerEdge.Right),
                height = screenHeight(), reserve = BAR_HEIGHT,
            ),
        ) { BarView(model, look) }
        val toasts = { height: Int ->
            layer(LayerOptions("kpui-notifications", LayerLevel.Overlay, setOf(LayerEdge.Top, LayerEdge.Right), TOAST_WIDTH, height)) { ToastView(model, look) }
        }
        val osd = { layer(LayerOptions("kpui-osd", LayerLevel.Overlay, setOf(LayerEdge.Top), OSD_WIDTH, OSD_HEIGHT)) { OsdView(model, look) } }
        Surfaces(model, bar, toasts, osd, "--wallpaper" in args, behind)
        system.start { act(model, it) }
        if ("--panel" in args) panelNamed(args.getOrNull(args.indexOf("--panel") + 1).orEmpty())?.invoke(model)
    }
    // Leaving main would wait for every stream to be free, and those that follow pactl and
    // wl-paste are read until they end, which is when this process does.
    platform.posix._exit(0)
}

private val PANELS: Map<String, (ShellModel) -> Unit> =
    Panel.entries.filter { it != Panel.Control && it != Panel.Tray }.associate { panel -> panel.name.lowercase() to { model: ShellModel -> model.toggle(panel) } } +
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
    "screenshot-annotate" to { it.system.screenshot(Screenshot.Annotate) },
    "play-pause" to { it.media(MediaCommand.PlayPause) },
    "next" to { it.media(MediaCommand.Next) },
    "previous" to { it.media(MediaCommand.Previous) },
    "night-light" to { it.toggleNightLight() },
    "caffeine" to { it.toggleCaffeine() },
    "do-not-disturb" to { it.toggleQuiet() },
    "lock" to { it.session(SessionAction.Lock) },
)

private fun act(model: ShellModel, command: String) { (panelNamed(command) ?: COMMANDS[command])?.invoke(model) }

/** Wider than any screen. */
private const val WIDE = 100_000f

/**
 * Gives the surfaces what they show needs. The bar's is always as high as the screen, so that a
 * panel has room without a new size, at which the bar would flicker. While one is open it has the
 * keyboard, and a press anywhere closes the panel; else what is below the bar gets the pointer. The
 * notifications' is there only while there are some, and as tall as they are, so that everything
 * beside them stays clickable.
 */
private class Surfaces(
    private val model: ShellModel, private val bar: SdlWindow, private val openToasts: (Int) -> SdlWindow,
    private val openOsd: () -> SdlWindow,
    wallpaper: Boolean, private val openWallpaper: () -> SdlWindow,
) : Entity() {
    private var grown = false
    private var wallpaper: SdlWindow? = if (wallpaper) openWallpaper() else null
    private val first = model.wallpaper
    private var toasts: SdlWindow? = null
    private var shown = emptyList<Notice>()

    init {
        takeInput()
        observe(model) { followPanel(); followToasts(); followOsd(); followWallpaper() }
    }

    private fun followPanel() {
        val open = model.panel != null
        if (open == grown) return
        grown = open
        // Another screen may have come since.
        if (open) bar.resizeLayer(0, screenHeight())
        takeInput()
        bar.setLayerKeyboard(if (open) LayerKeyboard.Exclusive else LayerKeyboard.None)
    }

    private fun takeInput() = bar.setLayerInput(if (grown) null else Rect(0f, 0f, WIDE, BAR_HEIGHT.toFloat()))

    private fun followToasts() {
        if (model.shownToasts == shown) return
        shown = model.shownToasts
        // Not here: the press that closed the last one is still being handled by its window.
        launch { fitToasts() }
    }

    private suspend fun fitToasts() {
        if (shown.isEmpty()) {
            toasts?.close()
            toasts = null
            return
        }
        // A first guess, since the compositor would scale what it shows on the way from a small
        // window to the right size: most have one line of text and no buttons.
        val window = toasts ?: openToasts(8 + shown.sumOf { notice -> if (notice.actions.any { it.first != "default" }) 121 else 87 }).also { toasts = it }
        // The view has to lay them out before it knows how tall they are.
        kotlinx.coroutines.delay(40)
        if (window !== toasts) return
        val height = window.window.contentHeight(TOAST_WIDTH.toFloat())
        if (!height.isNaN()) window.resizeLayer(TOAST_WIDTH, ceil(height).toInt().coerceAtLeast(1))
    }

    private var osd: SdlWindow? = null

    private fun followOsd() {
        if (model.osd != null && osd == null) osd = openOsd()
        else if (model.osd == null) { osd?.close(); osd = null }
    }

    // One from the last time only shows when asked for; one chosen now always does.
    private fun followWallpaper() {
        if (wallpaper == null && model.wallpaper != first) wallpaper = openWallpaper()
    }
}

private fun screenHeight(): Int = memScoped {
    val bounds = alloc<SDL_Rect>()
    if (SDL_GetDisplayUsableBounds(SDL_GetPrimaryDisplay(), bounds.ptr)) bounds.h else 1080
}
