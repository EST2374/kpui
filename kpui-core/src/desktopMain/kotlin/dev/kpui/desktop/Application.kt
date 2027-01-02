package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.Modifiers
import dev.kpui.MotionPreference
import dev.kpui.MouseButton
import dev.kpui.PickFilesAnswer
import dev.kpui.PickFilesRequest
import dev.kpui.PickedFile
import dev.kpui.PlatformRequest
import dev.kpui.Subscription
import dev.kpui.SystemAppearance
import dev.kpui.TextStyle
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.knownExtensionsOf
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.InternalKpuiApi
import dev.kpui.filterNameOf
import dev.kpui.onReadThread
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.awt.event.InputEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.im.InputMethodRequests
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.accessibility.AccessibleContext
import javax.swing.JFrame
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.WindowConstants
import javax.swing.filechooser.FileFilter
import kotlin.math.roundToInt
import kotlin.system.exitProcess
import org.jetbrains.skia.Canvas
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate

/**
 * Starts a desktop application. Open windows inside the block:
 *
 * ```
 * fun main() = application {
 *     window(title = "Counter", width = 420, height = 300) { CounterView() }
 * }
 * ```
 *
 * The process ends when the last window is closed, unless it was told to go on without one
 * ([ApplicationScope.keepRunning]).
 */
fun application(block: ApplicationScope.() -> Unit) {
    detectSystemAppearance()
    prepareText()
    SwingUtilities.invokeLater { ApplicationScope().block() }
}

// The first text of the first window needs Skia's library, the system's fonts and the shaper:
// tens of milliseconds on the window's thread, more the more fonts are installed (fontconfig
// goes through them all). Begun here on a thread of its own they are there when AWT is, which
// takes as long to start on this one; the fonts are the process's ([SkiaFonts]), and the rest
// is loaded once.
private fun prepareText() {
    val work = Runnable {
        try {
            SkiaTextSystem().layout("kpui", TextStyle())
        } catch (failure: Throwable) {
            // The window's own text system meets the same and says so where it is seen.
        }
    }
    Thread(work, "kpui-text").apply { isDaemon = true }.start()
}

class ApplicationScope internal constructor() {
    private var openWindows = 0
    private var keepers = 0

    /**
     * Opens a window showing the view created by [root]. Sizes are in logical pixels, which
     * [desktopScale] turns into the screen's.
     * [background] is what shows before the first frame and behind a transparent root.
     */
    fun window(
        title: String = "kpui",
        width: Int = 960,
        height: Int = 640,
        resizable: Boolean = true,
        background: Color = Color.White,
        root: () -> View,
    ): DesktopWindow {
        openWindows++
        return DesktopWindow(title, width, height, resizable, background, root()) {
            openWindows--
            exitSoon()
        }
    }

    /**
     * Keeps the program running without a window, for one that has something to do or to wait for
     * while nobody looks: a messenger that tells of new messages. [window] opens the next one at
     * any time. Once every subscription this gave is cancelled, the program ends with its last
     * window again, or at once if there is none. Call it, and cancel it, on the UI thread.
     */
    fun keepRunning(): Subscription {
        keepers++
        // AWT ends its own threads once there is no window to show, and the JVM ends with the last
        // thread that is no daemon.
        val held = CountDownLatch(1)
        Thread({ held.await() }, "kpui-keep-running").start()
        var cancelled = false
        return Subscription {
            if (!cancelled) {
                cancelled = true
                keepers--
                exitSoon()
                held.countDown()
            }
        }
    }

    private val unused get() = openWindows == 0 && keepers == 0

    // Once a window takes drops, AWT's X11 thread looks at the windows around a window that is
    // going: the window manager's frame, which is gone by then. A process that ends in that
    // moment stops the thread while it holds the X display's lock, and waits for the lock
    // itself in Mesa's exit handler: it hangs for good. So the end waits until the window
    // manager has let go of the window, which nobody sees any more.
    private fun exitSoon() {
        if (!unused) return
        Timer(EXIT_DELAY_MILLIS) { if (unused) exitProcess(0) }.apply { isRepeats = false }.start()
    }
}

/** How long after the last window the program ends, see `ApplicationScope.exitSoon`. */
private const val EXIT_DELAY_MILLIS = 250

/**
 * Where a [DesktopWindow] draws its frames: an AWT component that shows them and takes the
 * window's input. The default draws with Skia ([SkiaDesktopSurface]); another module can bring
 * its own through a [DesktopSurfaceFactory], as `kpui-wgpu` does with WebGPU.
 */
interface DesktopSurface {
    /** The component that shows the frames; the window puts it into its frame and listens to it. */
    val component: java.awt.Component

    /**
     * What [component] returns from `getInputMethodRequests`; the window sets it before it shows
     * the component. With it, input methods compose in the focused field. A surface whose
     * component cannot return it keeps this default, and input methods then compose in a window
     * of their own and only commit into the field.
     */
    var inputMethodRequests: InputMethodRequests?
        get() = null
        set(@Suppress("UNUSED_PARAMETER") value) {}

    /**
     * What [component] returns from `getAccessibleContext`: the window's semantics, for screen
     * readers (roadmap M8). The window sets it before it shows the component. A surface whose
     * component cannot return it keeps this default, and screen readers then see an empty
     * component.
     */
    var accessibleContext: AccessibleContext?
        get() = null
        set(@Suppress("UNUSED_PARAMETER") value) {}

    /** Whether it draws triangles by their depths, see [dev.kpui.WindowHost.hasDepthBuffer]. */
    val hasDepthBuffer: Boolean get() = false

    /**
     * Draws a frame soon, on the UI thread. The surface asks [Window.draw] for the scene, at the
     * size of its component and the scale of the screen it is on.
     */
    fun requestFrame()

    /** Releases what the surface holds; the window is closed. */
    fun dispose()
}

/**
 * Makes [DesktopSurface]s of one kind. Factories are found with [java.util.ServiceLoader] and
 * picked by [name] with the environment variable `KPUI_RENDERER` or the system property
 * `kpui.renderer`; without either, windows draw with Skia.
 */
interface DesktopSurfaceFactory {
    /** What `KPUI_RENDERER` names this kind by, `gpu` for instance. */
    val name: String

    /**
     * A surface for [window], filled with [background] where nothing is drawn, or `null` if this
     * kind cannot draw here: no GPU, or a platform it does not know yet.
     */
    fun create(window: Window, background: Color): DesktopSurface?
}

/** The surface windows draw with unless `KPUI_RENDERER` names another: Skia through Skiko. */
class SkiaDesktopSurface(private val window: Window, private val background: Color) : DesktopSurface {
    override var inputMethodRequests: InputMethodRequests? = null
    override var accessibleContext: AccessibleContext? = null

    // Skiko's layer passes both questions on from the canvas inside it that has the focus.
    private val layer = object : SkiaLayer(accessibleContextProvider = { accessibleContext ?: EmptyAccessibleContext }) {
        override fun getInputMethodRequests(): InputMethodRequests? = this@SkiaDesktopSurface.inputMethodRequests
    }
    override val component: java.awt.Component get() = layer
    private val triangles = SkiaTriangles()
    private val frames = SkiaFrames(layer)
    // One for the window's life: made for each frame, it made its paint and every filter again
    // sixty times a second.
    private var renderer: SkiaSceneRenderer? = null

    init {
        layer.renderDelegate = object : SkikoRenderDelegate {
            override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
                // Skiko sizes the canvas by AWT's scale; kpui's can be larger (see desktopScale).
                val scale = desktopScale(layer)
                canvas.clear(background.argb)
                canvas.save()
                canvas.scale(scale, scale)
                val scene = window.draw(width / scale, height / scale, scale)
                (renderer?.drawOn(canvas) ?: SkiaSceneRenderer(canvas, triangles).also { renderer = it }).render(scene)
                canvas.restore()
                frames.drawn()
            }
        }
    }

    override fun requestFrame() {
        if (SwingUtilities.isEventDispatchThread()) redraw()
        else SwingUtilities.invokeLater { redraw() }
    }

    // Skiko's layer disposes itself the moment it leaves its window (`removeNotify`, inside
    // `Frame.dispose`) and throws when it is asked for a frame after that. Its window hears of
    // the closing only in a later event; a picture that finished loading or an animation's
    // next step in between still asks. Out of a window there is nothing to draw on anyway.
    private fun redraw() {
        if (layer.isDisplayable) frames.request()
    }

    override fun dispose() {
        frames.dispose()
        layer.dispose()
    }
}

/**
 * The surface `KPUI_RENDERER` (or the system property `kpui.renderer`) asks for, if a factory of
 * that name is on the class path and can draw here; Skia otherwise.
 */
private fun surfaceFor(window: Window, background: Color): DesktopSurface {
    val wanted = System.getenv("KPUI_RENDERER") ?: System.getProperty("kpui.renderer")
    if (wanted != null && wanted != "skia") {
        val factory = java.util.ServiceLoader.load(DesktopSurfaceFactory::class.java).firstOrNull { it.name == wanted }
        val surface = try {
            factory?.create(window, background)
        } catch (failure: Throwable) {
            System.err.println("kpui: the renderer '$wanted' failed to start: $failure")
            null
        }
        if (surface != null) return surface
        val reason = if (factory == null) "no renderer named '$wanted' is on the class path" else "'$wanted' cannot draw here"
        System.err.println("kpui: $reason; drawing with Skia")
    }
    return SkiaDesktopSurface(window, background)
}

/** A native window: an AWT frame with a [DesktopSurface], driving a platform-independent [Window]. */
class DesktopWindow internal constructor(
    title: String,
    width: Int,
    height: Int,
    resizable: Boolean,
    private val background: Color,
    root: View,
    private val onClosed: () -> Unit,
) : WindowHost {
    override val textSystem = SkiaTextSystem()

    val frame = JFrame(title)
    val window = Window(this, root)

    /** What the frames are drawn with. */
    val surface: DesktopSurface = surfaceFor(window, background)
    private val layer = surface.component

    private var timer: Timer? = null
    private var timerDeadline = Long.MAX_VALUE

    // The time asked for last while the timer waited for an earlier one, for a timer of its own
    // once that fired.
    private var laterDeadline = Long.MAX_VALUE

    // Once the frame is closed, nothing draws any more: what still runs for a view of this
    // window, in a program that goes on with other windows, asks for frames in vain.
    private var closed = false
    private val inputMethod = AwtInputMethod(layer, window, ::unitsPerPixel)

    /** AWT units per logical pixel: AWT's coordinates are divided by it, see [desktopScale]. */
    private fun unitsPerPixel(): Float = awtUnitsPerPixel(layer)

    init {
        installInput()
        surface.accessibleContext = AwtAccessibility(window, focusTarget(layer), unitsPerPixel = ::unitsPerPixel).root

        frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        // The frame acts on its close operation after every listener heard of the request, so
        // the answer of the views goes there, and a program's own listeners still hear of it.
        frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosing(event: WindowEvent) {
                val goes = closingUnasked || window.closeRequested()
                closingUnasked = false
                frame.defaultCloseOperation = if (goes) WindowConstants.DISPOSE_ON_CLOSE else WindowConstants.DO_NOTHING_ON_CLOSE
            }
        })
        frame.isResizable = resizable
        val units = unitsPerPixel()
        frame.contentPane.preferredSize = Dimension((width * units).roundToInt(), (height * units).roundToInt())
        frame.contentPane.layout = java.awt.BorderLayout()
        frame.contentPane.add(layer, java.awt.BorderLayout.CENTER)
        val listener = object : WindowAdapter() {
            override fun windowClosed(event: WindowEvent) {
                closed = true
                timer?.stop()
                timer = null
                window.dispose()
                surface.dispose()
                onClosed()
            }

            // The frame has the keyboard or not, whichever of its components has AWT's focus: a
            // dialog of the program in front of it takes it away like another program's window.
            override fun windowGainedFocus(event: WindowEvent) = window.setWindowActive(true)
            override fun windowLostFocus(event: WindowEvent) = window.setWindowActive(false)
        }
        frame.addWindowListener(listener)
        frame.addWindowFocusListener(listener)
        frame.pack()
        frame.setLocationRelativeTo(null)
        frame.isVisible = true
        layer.requestFocusInWindow()
        surface.requestFrame()
    }

    // Set while [close] closes the window: the views are not asked about that.
    private var closingUnasked = false

    /** Closes the window without asking its views ([dev.kpui.Div.onCloseRequest]), as [Window.close] does. */
    fun close() {
        closingUnasked = true
        frame.dispatchEvent(WindowEvent(frame, WindowEvent.WINDOW_CLOSING))
    }

    override fun closeWindow() = close()

    // -----------------------------------------------------------------------------------------
    // WindowHost
    // -----------------------------------------------------------------------------------------

    override fun requestFrame() {
        if (closed) return
        when {
            // Without a highest rate nothing is held, whichever thread asks.
            window.maxFrameRate <= 0f -> surface.requestFrame()
            SwingUtilities.isEventDispatchThread() -> held.request()
            else -> SwingUtilities.invokeLater { held.request() }
        }
    }

    // The frames that come sooner than the window's highest rate allows ([Window.maxFrameRate]).
    @OptIn(ExperimentalKpuiApi::class)
    private val held = HeldFrames(
        wait = { (window.frameWaitNanos() + 999_999L) / 1_000_000L },
        draw = { if (!closed) surface.requestFrame() },
        later = { millis, then ->
            Timer(millis.toInt()) { then() }.apply {
                isRepeats = false
                start()
            }
        },
    )

    override val hasDepthBuffer: Boolean get() = surface.hasDepthBuffer

    override fun requestFrameAfter(delayMillis: Long) {
        if (closed) return
        val deadline = System.currentTimeMillis() + delayMillis
        // The window asks once for a time, and takes a frame that comes within two milliseconds
        // of it for the one it asked for. So a frame that came for something else just before
        // the timer asks for the next time while the timer still waits: that time is kept for
        // when the timer has fired. Dropped, nobody asked for it again, and a drawing that moves
        // by itself stood still until something else brought a frame.
        if (timer != null && timerDeadline <= deadline) {
            if (deadline > timerDeadline) laterDeadline = deadline
            return
        }
        if (timer != null) laterDeadline = timerDeadline
        timer?.stop()
        timerDeadline = deadline
        timer = Timer(delayMillis.coerceAtLeast(1L).toInt()) {
            timer = null
            timerDeadline = Long.MAX_VALUE
            val later = laterDeadline
            laterDeadline = Long.MAX_VALUE
            if (later != Long.MAX_VALUE) requestFrameAfter(later - System.currentTimeMillis())
            requestFrame()
        }.apply {
            isRepeats = false
            start()
        }
    }

    override fun setCursor(cursor: Cursor) {
        val awt = when (cursor) {
            Cursor.Default -> java.awt.Cursor.DEFAULT_CURSOR
            Cursor.Pointer -> java.awt.Cursor.HAND_CURSOR
            Cursor.Text -> java.awt.Cursor.TEXT_CURSOR
            Cursor.Grab, Cursor.Grabbing -> java.awt.Cursor.MOVE_CURSOR
            Cursor.ResizeHorizontal -> java.awt.Cursor.E_RESIZE_CURSOR
            Cursor.ResizeVertical -> java.awt.Cursor.N_RESIZE_CURSOR
            Cursor.NotAllowed -> java.awt.Cursor.DEFAULT_CURSOR
        }
        layer.cursor = java.awt.Cursor.getPredefinedCursor(awt)
    }

    override fun setTextInputActive(active: Boolean) {}

    override fun resetInputMethod() = inputMethod.reset()

    override var clipboardText: String?
        get() = try {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                clipboard.getData(DataFlavor.stringFlavor) as? String
            } else null
        } catch (_: Exception) {
            null
        }
        set(value) {
            try {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(value ?: ""), null)
            } catch (_: Exception) {
                // The clipboard can be held by another process; losing a copy is not fatal.
            }
        }

    // Files copied in a file manager come with their paths as text beside them, so the files say
    // what was copied. A picture that comes with text of its own (cells of a table) is that text.
    override val clipboardHasPicture: Boolean
        get() = try {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            copiedPicture(clipboard) != null ||
                clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor) && !clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)
        } catch (_: Exception) {
            false
        }

    override fun clipboardPicture(): PickedFile? = try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        copiedPicture(clipboard)?.let { file ->
            PickedFile(file.name, file.length(), pictureType(file)) { onReadThread { file.readBytes() } }
        } ?: (clipboard.getData(DataFlavor.imageFlavor) as? java.awt.Image)?.let { image ->
            PickedFile("picture.png", null, "image/png") { onReadThread { pngOf(image) } }
        }
    } catch (_: Exception) {
        null
    }

    /** The picture file that is copied, when it is one file and a picture. */
    private fun copiedPicture(clipboard: java.awt.datatransfer.Clipboard): java.io.File? {
        if (!clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) return null
        val file = (clipboard.getData(DataFlavor.javaFileListFlavor) as? List<*>)?.singleOrNull() as? java.io.File
        return file?.takeIf { it.isFile && pictureType(it) != null }
    }

    private fun pictureType(file: java.io.File): String? = try {
        Files.probeContentType(file.toPath())?.takeIf { it.startsWith("image/") }
    } catch (_: Exception) {
        null
    }

    private fun pngOf(image: java.awt.Image): ByteArray {
        val drawn = image as? java.awt.image.BufferedImage
            ?: java.awt.image.BufferedImage(image.getWidth(null), image.getHeight(null), java.awt.image.BufferedImage.TYPE_INT_ARGB).also {
                val graphics = it.createGraphics()
                graphics.drawImage(image, 0, 0, null)
                graphics.dispose()
            }
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(drawn, "png", out)
        return out.toByteArray()
    }

    override fun ask(request: PlatformRequest<*>, answer: (Any?) -> Unit) {
        when (request) {
            is PickFilesRequest -> pickFiles(request, answer)
            else -> answer(request.fallback)
        }
    }

    /**
     * Opens Swing's file dialog and answers with the files chosen, none when the user
     * cancelled. The dialog runs on the AWT event thread, where `ask` is called; a modal dialog
     * pumps events while it waits, so the windows keep drawing behind it. It is as large as
     * the window draws ([sizedForScreen]).
     */
    @OptIn(InternalKpuiApi::class, ExperimentalKpuiApi::class)
    private fun pickFiles(request: PickFilesRequest, answer: (Any?) -> Unit) = sizedForScreen(frame) { units ->
        val chooser = JFileChooser().apply {
            fileSelectionMode = JFileChooser.FILES_ONLY
            isMultiSelectionEnabled = request.multiple
            // The dialogs of GTK, AWT's own on Linux, ignore file-name filters; Swing's shows them.
            val filters = request.types.mapNotNull { type ->
                val endings = knownExtensionsOf(type)
                if (endings.isEmpty()) null
                else object : FileFilter() {
                    override fun accept(file: File) = file.isDirectory || file.extension.lowercase() in endings
                    override fun getDescription() = filterNameOf(type)
                }
            }
            if (filters.isNotEmpty()) {
                fileFilter = filters[0]
                for (filter in filters) addChoosableFileFilter(filter)
                isAcceptAllFileFilterUsed = false
            }
        }
        chooser.fitScreen(units)
        val chosen = if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) chosenFiles(chooser) else emptyList()
        answer(PickFilesAnswer(chosen.map(::pickedFile)))
    }

    // -----------------------------------------------------------------------------------------
    // Input
    // -----------------------------------------------------------------------------------------

    private fun installInput() {
        installFileDrops()
        layer.focusTraversalKeysEnabled = false
        surface.inputMethodRequests = inputMethod
        layer.addInputMethodListener(inputMethod)
        layer.enableInputMethods(true)
        layer.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                val sideways = sidewaysNotches(e.button, isX11)
                if (sideways != 0) {
                    window.scrollInFrames(x(e), y(e), (sideways * WHEEL_STEP).toFloat(), 0f, modifiers(e))
                    return
                }
                layer.requestFocusInWindow()
                val button = button(e) ?: return
                window.mouseDown(x(e), y(e), button, modifiers(e), e.clickCount)
            }

            override fun mouseReleased(e: MouseEvent) {
                val button = button(e)
                if (button == null) {
                    // The side buttons: back goes back on the release, as in browsers.
                    if (e.button == backButton(isX11)) window.back()
                    return
                }
                window.mouseUp(x(e), y(e), button, modifiers(e), e.clickCount)
            }

            override fun mouseExited(e: MouseEvent) = window.mouseExit()
        })
        layer.addMouseMotionListener(object : MouseMotionAdapter() {
            override fun mouseMoved(e: MouseEvent) = window.mouseMove(x(e), y(e), modifiers(e))
            override fun mouseDragged(e: MouseEvent) = window.mouseMove(x(e), y(e), modifiers(e))
        })
        layer.addMouseWheelListener { e ->
            val amount = (e.preciseWheelRotation * WHEEL_STEP).toFloat()
            val dx = if (e.isShiftDown) amount else 0f
            val dy = if (e.isShiftDown) 0f else amount
            // Whole notches are all that X11 tells of a touchpad too, also on Wayland (XWayland).
            if (e.preciseWheelRotation == e.wheelRotation.toDouble()) window.scrollInFrames(x(e), y(e), dx, dy, modifiers(e))
            else window.scroll(x(e), y(e), dx, dy, modifiers(e))
        }
        layer.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val key = keyName(e) ?: return
                window.keyDown(key, modifiers(e), text = typedBy(e))
            }

            override fun keyReleased(e: KeyEvent) {
                val key = keyName(e) ?: return
                window.keyUp(key, modifiers(e))
            }

            override fun keyTyped(e: KeyEvent) {
                window.textInput(typedBy(e) ?: return)
            }
        })
    }

    /**
     * Files dragged out of another program: the pointer says that they would be taken only
     * over an element that asked for them, which can show it too, and what is let go there goes
     * to the window.
     */
    private fun installFileDrops() {
        val drops = object : DropTargetAdapter() {
            override fun dragEnter(e: DropTargetDragEvent) = answer(e)
            override fun dragOver(e: DropTargetDragEvent) = answer(e)

            private fun answer(e: DropTargetDragEvent) {
                val at = SwingUtilities.convertPoint(e.dropTargetContext.component, e.location, layer)
                val taken = e.isDataFlavorSupported(DataFlavor.javaFileListFlavor) &&
                    window.dragFiles(at.x / unitsPerPixel(), at.y / unitsPerPixel())
                if (taken) e.acceptDrag(DnDConstants.ACTION_COPY) else e.rejectDrag()
            }

            override fun dragExit(e: DropTargetEvent) = window.dragFilesExit()

            override fun drop(e: DropTargetDropEvent) {
                if (!e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return e.rejectDrop()
                e.acceptDrop(DnDConstants.ACTION_COPY)
                // The other program may be gone, or hand over something else than it promised.
                val paths = runCatching { droppedPaths(e.transferable.getTransferData(DataFlavor.javaFileListFlavor)) }.getOrDefault(emptyList())
                val at = SwingUtilities.convertPoint(e.dropTargetContext.component, e.location, layer)
                e.dropComplete(window.dropFiles(at.x / unitsPerPixel(), at.y / unitsPerPixel(), paths, files = droppedFiles(paths)))
            }
        }
        layer.dropTarget = DropTarget(layer, DnDConstants.ACTION_COPY, drops, true)
    }

    private fun x(e: MouseEvent): Float = e.x / unitsPerPixel()
    private fun y(e: MouseEvent): Float = e.y / unitsPerPixel()

    /** The button of a press or a release; `null` for the side buttons, which are no clicks. */
    private fun button(e: MouseEvent): MouseButton? = when {
        e.button > MouseEvent.BUTTON3 -> null
        SwingUtilities.isRightMouseButton(e) -> MouseButton.Right
        SwingUtilities.isMiddleMouseButton(e) -> MouseButton.Middle
        else -> MouseButton.Left
    }

    private fun modifiers(e: InputEvent): Modifiers =
        Modifiers(control = e.isControlDown, shift = e.isShiftDown, alt = e.isAltDown, meta = e.isMetaDown)

    private companion object {
        /** Logical pixels scrolled per wheel notch. */
        const val WHEEL_STEP = 48.0

        /** Whether AWT draws through X11 or XWayland, where the wheel is made of buttons. */
        val isX11: Boolean by lazy { Toolkit.getDefaultToolkit().javaClass.name.startsWith("sun.awt.X11.") }
    }
}

/**
 * How many notches to the right a press of AWT's [button] scrolls: on X11 a wheel that tilts, or
 * two fingers moving sideways on a touchpad, press the buttons 6 (left) and 7 (right). AWT makes
 * wheel events only of 4 and 5, which go up and down, and passes these two on as 4 and 5. Windows
 * and macOS send wheel events with Shift for them.
 */
internal fun sidewaysNotches(button: Int, x11: Boolean): Int = when {
    !x11 -> 0
    button == 4 -> -1
    button == 5 -> 1
    else -> 0
}

/**
 * AWT's number for a mouse's back button, the first side button. X11 numbers it 8, after the four
 * buttons of the wheel, of which AWT leaves out two.
 */
internal fun backButton(x11: Boolean): Int = if (x11) 6 else 4

/** kpui's name for the key of [e]; `null` for a modifier and for a key without a name or a character. */
internal fun keyName(e: KeyEvent): String? = when (val code = e.keyCode) {
    KeyEvent.VK_ENTER -> "enter"
    KeyEvent.VK_ESCAPE -> "escape"
    KeyEvent.VK_BACK_SPACE -> "backspace"
    KeyEvent.VK_DELETE -> "delete"
    KeyEvent.VK_TAB -> "tab"
    KeyEvent.VK_SPACE -> "space"
    // X11 gives the arrows of the number pad codes of their own, with NumLock off.
    KeyEvent.VK_LEFT, KeyEvent.VK_KP_LEFT -> "left"
    KeyEvent.VK_RIGHT, KeyEvent.VK_KP_RIGHT -> "right"
    KeyEvent.VK_UP, KeyEvent.VK_KP_UP -> "up"
    KeyEvent.VK_DOWN, KeyEvent.VK_KP_DOWN -> "down"
    KeyEvent.VK_HOME -> "home"
    KeyEvent.VK_END -> "end"
    KeyEvent.VK_PAGE_UP -> "pageup"
    KeyEvent.VK_PAGE_DOWN -> "pagedown"
    KeyEvent.VK_INSERT -> "insert"
    in KeyEvent.VK_F1..KeyEvent.VK_F12 -> "f${code - KeyEvent.VK_F1 + 1}"
    in KeyEvent.VK_A..KeyEvent.VK_Z -> ('a' + (code - KeyEvent.VK_A)).toString()
    in KeyEvent.VK_0..KeyEvent.VK_9 -> ('0' + (code - KeyEvent.VK_0)).toString()
    // X11 turns Ctrl+/ into a control character, so the key is named by its code.
    KeyEvent.VK_SLASH, KeyEvent.VK_DIVIDE -> "/"
    // Named by their codes too, so that Shift does not turn a key into another one:
    // Ctrl+Shift+Minus is "-" with Shift, not "_", on every layout.
    KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT -> "-"
    KeyEvent.VK_EQUALS -> "="
    KeyEvent.VK_PLUS, KeyEvent.VK_ADD -> "+"
    KeyEvent.VK_PERIOD -> "."
    KeyEvent.VK_COMMA -> ","
    KeyEvent.VK_SHIFT, KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_META, KeyEvent.VK_ALT_GRAPH -> null
    else -> {
        val char = e.keyChar
        if (char != KeyEvent.CHAR_UNDEFINED && !char.isISOControl()) char.lowercaseChar().toString() else signOf(code)
    }
}

/** The sign on the key [code], for a key that Control makes a control character of: Ctrl+[ is Escape's. */
private fun signOf(code: Int): String? = when (code) {
    KeyEvent.VK_OPEN_BRACKET -> "["
    KeyEvent.VK_CLOSE_BRACKET -> "]"
    KeyEvent.VK_BACK_SLASH -> "\\"
    else -> null
}

/** The character [e] types, or null for a key that types none or is part of a shortcut. */
internal fun typedBy(e: KeyEvent): String? {
    val char = e.keyChar
    if (char == KeyEvent.CHAR_UNDEFINED || char.isISOControl() || char == '\u007f') return null
    // AltGr produces characters on many layouts and reports as Ctrl+Alt.
    val altGraph = e.isAltGraphDown || (e.isControlDown && e.isAltDown)
    return if ((e.isControlDown || e.isMetaDown) && !altGraph) null else char.toString()
}

/** What a surface's component tells before its window has given it the window's semantics: nothing. */
private object EmptyAccessibleContext : AccessibleContext() {
    override fun getAccessibleRole(): javax.accessibility.AccessibleRole = javax.accessibility.AccessibleRole.CANVAS
    override fun getAccessibleStateSet() = javax.accessibility.AccessibleStateSet()
    override fun getAccessibleIndexInParent(): Int = -1
    override fun getAccessibleChildrenCount(): Int = 0
    override fun getAccessibleChild(i: Int): javax.accessibility.Accessible? = null
    override fun getLocale(): java.util.Locale = java.util.Locale.getDefault()
}

/**
 * The component that has the focus and answers for the surface's [component]: Skiko's layer
 * passes focus and the accessibility questions on to the canvas inside it.
 */
private fun focusTarget(component: java.awt.Component): java.awt.Component = (component as? SkiaLayer)?.canvas ?: component

/**
 * Asks the desktop environment whether it prefers a dark theme, and whether its animations are
 * turned off. There is no portable API for either, so each OS gets its own probes; they run off
 * the UI thread, and a failure means "light" and "all motion".
 */
private fun detectSystemAppearance() {
    val os = System.getProperty("os.name").lowercase()
    val theme = when {
        os.contains("mac") -> listOf("defaults", "read", "-g", "AppleInterfaceStyle")
        os.contains("win") -> listOf(
            "reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
            "/v", "AppsUseLightTheme",
        )
        else -> listOf("gsettings", "get", "org.gnome.desktop.interface", "color-scheme")
    }
    // GNOME's "Reduce Animation" and macOS's "Reduce motion"; Windows keeps its switch in a
    // bit mask that `reg` does not take apart, and is left alone.
    val motion = when {
        os.contains("mac") -> listOf("defaults", "read", "com.apple.universalaccess", "reduceMotion")
        os.contains("win") -> null
        else -> listOf("gsettings", "get", "org.gnome.desktop.interface", "enable-animations")
    }
    Thread {
        val themeOutput = probe(theme)
        val dark = when {
            themeOutput == null -> false
            os.contains("win") -> themeOutput.contains("0x0")
            else -> themeOutput.contains("dark")
        }
        if (dark) SwingUtilities.invokeLater { SystemAppearance.isDark = true }
        val motionOutput = if (motion != null) probe(motion)?.trim() else null
        val reduced = if (os.contains("mac")) motionOutput == "1" else motionOutput == "false"
        if (reduced) SwingUtilities.invokeLater { SystemAppearance.motion = MotionPreference.Reduced }
    }.apply {
        isDaemon = true
        name = "kpui-appearance"
        start()
    }
}

/** What [command] prints, in lower case; `null` if it cannot be run. */
private fun probe(command: List<String>): String? = try {
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText().lowercase()
    if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroy()
    output
} catch (_: Exception) {
    null
}

/**
 * The files a [JFileChooser] that was approved holds: a chooser of one file keeps it in
 * `selectedFile` and leaves `selectedFiles` empty, one of several the other way round.
 */
internal fun chosenFiles(chooser: JFileChooser): List<File> =
    if (chooser.isMultiSelectionEnabled) chooser.selectedFiles.toList() else listOfNotNull(chooser.selectedFile)

/** The paths of a drag's file list ([DataFlavor.javaFileListFlavor]); what is no file in it is left out. */
internal fun droppedPaths(data: Any?): List<String> =
    (data as? List<*>).orEmpty().mapNotNull { (it as? File)?.absolutePath }

/** The files among the dropped [paths], to be read; what is a folder or gone is left out. */
internal fun droppedFiles(paths: List<String>): List<PickedFile> = paths.map(::File).filter { it.isFile }.map(::pickedFile)

private fun pickedFile(file: File) =
    PickedFile(file.name, file.length(), try { Files.probeContentType(file.toPath()) } catch (_: Exception) { null }) {
        onReadThread { file.readBytes() }
    }
