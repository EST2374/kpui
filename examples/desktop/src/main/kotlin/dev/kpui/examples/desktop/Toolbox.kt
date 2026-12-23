package dev.kpui.examples.desktop

import dev.kpui.Kpui
import dev.kpui.SharedFile
import dev.kpui.desktop.ApplicationScope
import dev.kpui.desktop.DesktopWindow
import dev.kpui.desktop.desktopScale
import dev.kpui.examples.apps.toolbox.ToolboxApp
import dev.kpui.examples.apps.toolbox.ToolboxHost
import dev.kpui.examples.apps.toolbox.ToolboxModel
import dev.kpui.examples.apps.toolbox.ToolboxView
import java.awt.Component
import java.awt.Dimension
import java.awt.Frame
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.io.File
import java.io.IOException
import java.lang.management.ManagementFactory
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.Icon
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.plaf.FontUIResource
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Opens the toolbox (`--app=toolbox`, `./gradlew :examples:desktop:runToolbox`): every example
 * app and tool on one page. Each starts as a window of this program, so it is there at once;
 * the program ends when the last window is closed, the toolbox's or an app's.
 *
 * There is one toolbox for a user's session. Started again, the program hands over to the one
 * that runs ([ToolboxInstance]) and ends; that one brings its page to the front, or opens it
 * again if it was closed while apps were still open.
 */
internal fun ApplicationScope.openToolbox(args: Array<String>, instance: ToolboxInstance? = null): DesktopWindow {
    val windows = ToolboxWindows(this, args)
    instance?.onStartedAgain = { SwingUtilities.invokeLater { windows.show() } }
    return windows.show()
}

/**
 * The toolbox's side of the desktop: one window per app, brought to the front when its tile is
 * clicked again, and the toolbox's own. The editor is the exception. It works on a folder and
 * starts language servers, which end with their program; so the toolbox asks which folder and
 * starts this program once more for it (`--app=editor`), once for every folder.
 */
private class ToolboxWindows(private val scope: ApplicationScope, private val args: Array<String>) : ToolboxHost {
    // What is open is the model's to know: it outlives the toolbox's window, which can be
    // closed and opened again while apps run.
    private val model = ToolboxModel(this)

    private val open = HashMap<String, DesktopWindow>()
    private var toolbox: DesktopWindow? = null

    /** The toolbox's window: brought to the front, or opened if there is none. */
    fun show(): DesktopWindow {
        toolbox?.let {
            raise(it)
            return it
        }
        model.reset()
        // Wide enough for four tiles in a row, high enough for all of them.
        val window = scope.window(title = "kpui Toolbox", width = 1000, height = 700) { ToolboxView(model) }
        toolbox = window
        return window.whenClosed { toolbox = null }
    }

    override fun open(app: ToolboxApp) {
        if (app.id == EDITOR) return openEditor()
        val shown = open[app.id]
        if (shown != null) return raise(shown)
        // Each app starts as its `run` task does. Of the toolbox's own arguments only `--sample`
        // goes on, for made-up weather and a made-up map where there is no network.
        val window = scope.openApp(app.id, args.filter { it == "--sample" }.toTypedArray())
        open[app.id] = window
        model.opened(app.id)
        window.whenClosed {
            open.remove(app.id)
            model.closed(app.id)
        }
    }

    private fun openEditor() {
        val settings = Kpui.settings("toolbox")
        val owner = toolbox?.frame
        val folder = pickFolder(owner, "Open a folder in the editor", settings[EDITOR_FOLDER]?.let(::File)?.takeIf { it.isDirectory }) ?: return
        settings[EDITOR_FOLDER] = folder.path
        val process = ProcessBuilder(editorCommand(folder)).inheritIO().start()
        model.opened(EDITOR)
        process.onExit().thenRun { SwingUtilities.invokeLater { model.closed(EDITOR) } }
    }

    /** This Java with this program's class path and options (the WebGPU renderer needs some of them), as the editor on [folder]. */
    private fun editorCommand(folder: File): List<String> {
        val java = ProcessHandle.current().info().command().orElse("java")
        // What a debugger or a profiler attached to this program with is not for another one.
        val options = ManagementFactory.getRuntimeMXBean().inputArguments.filterNot { it.startsWith("-agentlib:") || it.startsWith("-javaagent:") || it.startsWith("-Xrunjdwp") }
        return listOf(java) + options + listOf("-cp", System.getProperty("java.class.path"), MAIN, "--app=$EDITOR", "--folder=${folder.path}")
    }

    private companion object {
        const val EDITOR = "editor"
        const val EDITOR_FOLDER = "editor.folder"
        const val MAIN = "dev.kpui.examples.desktop.MainKt"
    }
}

/**
 * Brings [window] to the front and gives it the keyboard, as far as the desktop lets a program.
 *
 * AWT has no call for that which a Wayland compositor follows. Its windows are X windows there
 * (XWayland): `toFront` restacks them among each other, which the compositor ignores, and
 * `requestFocus` moves X's input focus to a window the compositor does not hold active, so the
 * keys go to a window that does not look it and the one that does gets none. The X way of
 * asking, `_NET_ACTIVE_WINDOW`, needs Xlib and is no more than a wish: Hyprland marks the window
 * urgent unless `misc:focus_on_activate` is set. So Hyprland is asked itself where it runs;
 * elsewhere `toFront` stays, which a window manager on X11 follows.
 */
internal fun raise(window: DesktopWindow) {
    val frame = window.frame
    // A window turned into an icon comes back as the window it was.
    if (frame.extendedState and Frame.ICONIFIED != 0) frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
    val title = frame.title
    // Off the UI thread: a compositor that does not answer must not hold up the page.
    Thread({
        if (!Hyprland.focus(ProcessHandle.current().pid(), title)) SwingUtilities.invokeLater { frame.toFront() }
    }, "kpui-toolbox-raise").apply { isDaemon = true }.start()
}

/** What the toolbox asks of Hyprland over its socket, as `hyprctl` does: which windows there are, and to focus one. */
private object Hyprland {
    /** Focuses this program's ([pid]) window called [title]; false where Hyprland does not run, has no such window or refuses. */
    fun focus(pid: Long, title: String): Boolean {
        val address = address(request("j/clients") ?: return false, pid, title) ?: return false
        // Since its configuration is Lua (0.5x), Hyprland takes its dispatchers as Lua; before, as words.
        return request("dispatch hl.dsp.focus({ window = \"address:$address\" })")?.trim() == "ok" ||
            request("dispatch focuswindow address:$address")?.trim() == "ok"
    }

    /**
     * The address of the window of [pid] titled [title] in the answer to `j/clients`: a list of
     * objects that each begin with their address, `0x` and hexadecimal digits. No parser for
     * that: a window's text runs from its address to the next window's, and its pid and title
     * are found in it by their keys, which the objects nested in a window (its workspace, with
     * an address of its own kind) do not have.
     */
    fun address(clients: String, pid: Long, title: String): String? {
        val starts = Regex("\"address\":\\s*\"(0x[0-9a-fA-F]+)\"").findAll(clients).toList()
        for ((index, start) in starts.withIndex()) {
            val client = clients.substring(start.range.first, starts.getOrNull(index + 1)?.range?.first ?: clients.length)
            if (Regex("\"pid\":\\s*(-?\\d+)").find(client)?.groupValues?.get(1)?.toLongOrNull() != pid) continue
            val found = Regex("\"title\":\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(client)?.groupValues?.get(1) ?: continue
            if (found.replace("\\\"", "\"").replace("\\\\", "\\") == title) return start.groupValues[1]
        }
        return null
    }

    private fun request(text: String): String? {
        val instance = System.getenv("HYPRLAND_INSTANCE_SIGNATURE") ?: return null
        val runtime = System.getenv("XDG_RUNTIME_DIR") ?: return null
        return try {
            SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
                channel.connect(UnixDomainSocketAddress.of(Path.of(runtime, "hypr", instance, ".socket.sock")))
                channel.write(ByteBuffer.wrap(text.toByteArray()))
                val answer = java.io.ByteArrayOutputStream()
                val buffer = ByteBuffer.allocate(1 shl 16)
                while (channel.read(buffer) >= 0) {
                    answer.write(buffer.array(), 0, buffer.position())
                    buffer.clear()
                }
                answer.toString(Charsets.UTF_8)
            }
        } catch (_: Exception) {
            // No Hyprland behind the name, or one that went away: the caller does without.
            null
        }
    }
}

/**
 * Asks for a folder that exists, starting in [start]; `null` when the user gives up. Swing's
 * chooser takes any name typed into it, so a folder that is not there is told and the dialog
 * stays. It is as large as the kpui windows around it ([sizedForScreen]).
 */
private fun pickFolder(owner: Component?, title: String, start: File?): File? = sizedForScreen(owner) { units ->
    val chooser = object : JFileChooser(start) {
        override fun approveSelection() {
            val chosen = selectedFile
            if (chosen != null && chosen.isDirectory) super.approveSelection()
            else JOptionPane.showMessageDialog(this, "There is no folder ${chosen?.path ?: ""}".trim(), dialogTitle, JOptionPane.WARNING_MESSAGE)
        }
    }
    chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    chooser.dialogTitle = title
    // The look gives its chooser a least size in units of its own, which does not grow with the fonts.
    val size = chooser.preferredSize
    val least = chooser.minimumSize
    chooser.preferredSize = Dimension(maxOf(size.width, (least.width * units).roundToInt()), maxOf(size.height, (least.height * units).roundToInt()))
    if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile?.takeIf { it.isDirectory } else null
}

/** Asks where to keep [file] and writes it there; a file that is there already is only replaced when the user says so. */
internal suspend fun saveFile(owner: Component?, file: SharedFile) {
    val to = sizedForScreen(owner) { units ->
        val chooser = object : JFileChooser() {
            override fun approveSelection() {
                if (selectedFile?.exists() != true || JOptionPane.showConfirmDialog(this, "Replace ${selectedFile.name}?", dialogTitle, JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) super.approveSelection()
            }
        }
        chooser.dialogTitle = "Save ${file.name}"
        chooser.selectedFile = File(chooser.currentDirectory, file.name)
        val size = chooser.preferredSize
        val least = chooser.minimumSize
        chooser.preferredSize = Dimension(maxOf(size.width, (least.width * units).roundToInt()), maxOf(size.height, (least.height * units).roundToInt()))
        if (chooser.showSaveDialog(owner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    } ?: return
    val bytes = file.read()
    try {
        withContext(Dispatchers.IO) { to.writeBytes(bytes) }
    } catch (e: IOException) {
        JOptionPane.showMessageDialog(owner, "${to.name} could not be saved.", "Save ${file.name}", JOptionPane.WARNING_MESSAGE)
    }
}

/**
 * Runs [block], which shows a Swing dialog, with Swing's fonts, icons and bars as large as a
 * kpui window draws them on [owner]'s screen, and hands it that factor.
 *
 * Swing measures in AWT's units. Where the compositor leaves XWayland's windows unscaled
 * (Hyprland's `xwayland:force_zero_scaling`), AWT's unit is a device pixel, and a kpui window
 * multiplies by the screen's scale itself (`desktopScale`); a Swing dialog would be half as
 * large beside it on a screen scaled by 2. The look's defaults are changed only while the
 * dialog is open, for what is made in that time, and put back after it.
 */
private fun <T> sizedForScreen(owner: Component?, block: (units: Float) -> T): T {
    val config = owner?.graphicsConfiguration
    val awt = config?.defaultTransform?.scaleX?.toFloat()?.takeIf { it > 0f } ?: 1f
    val units = if (owner == null) 1f else desktopScale(owner) / awt
    if (units <= 1f) return block(1f)
    val changed = ArrayList<Any>()
    for (key in UIManager.getLookAndFeelDefaults().keys.toList()) {
        val name = key as? String ?: continue
        val larger: Any = when {
            name.endsWith(".font") -> UIManager.getFont(name)?.let { FontUIResource(it.deriveFont(it.size2D * units)) }
            name.endsWith("Icon") -> UIManager.getIcon(name)?.let { ScaledIcon(it, units) }
            name == "ScrollBar.width" -> (UIManager.getInt(name) * units).roundToInt()
            else -> null
        } ?: continue
        UIManager.put(name, larger)
        changed += name
    }
    try {
        return block(units)
    } finally {
        // Without a value of the program's own, a key has the look's again.
        for (name in changed) UIManager.put(name, null)
    }
}

/** [icon] drawn [by] times as large. */
private class ScaledIcon(private val icon: Icon, private val by: Float) : Icon {
    override fun getIconWidth(): Int = (icon.iconWidth * by).roundToInt()
    override fun getIconHeight(): Int = (icon.iconHeight * by).roundToInt()

    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        val scaled = graphics.create() as Graphics2D
        try {
            scaled.translate(x, y)
            scaled.scale(by.toDouble(), by.toDouble())
            scaled.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            icon.paintIcon(component, scaled, 0, 0)
        } finally {
            scaled.dispose()
        }
    }
}

/**
 * One toolbox for a user's session: the program that runs listens on a socket in the session's
 * runtime folder, and one started later says so there and ends.
 *
 * The socket's file outlives a program that was killed. Nobody answers on it then, which the
 * next start takes as its turn: it removes the file and listens itself.
 */
internal class ToolboxInstance private constructor(private val server: ServerSocketChannel, private val path: Path) {
    /** Called, off the UI thread, when the program was started again, with what that start asked for. */
    @Volatile var onStartedAgain: (asked: String) -> Unit = {}

    private fun listen() {
        Thread({
            while (true) {
                try {
                    server.accept().use { caller ->
                        val asked = String(ByteBuffer.allocate(LONGEST).let { caller.read(it); it.array().copyOf(it.position()) }).removeSuffix("\n")
                        if (asked != PING) onStartedAgain(asked)
                        caller.write(ByteBuffer.wrap(ANSWER.toByteArray()))
                    }
                } catch (_: java.nio.channels.ClosedChannelException) {
                    return@Thread
                } catch (_: Exception) {
                    // A caller that went away while it was answered; the next one is welcome.
                }
            }
        }, "kpui-toolbox-instance").apply { isDaemon = true }.start()
        Runtime.getRuntime().addShutdownHook(Thread {
            runCatching { server.close() }
            runCatching { Files.deleteIfExists(path) }
        })
    }

    companion object {
        private const val ANSWER = "ok\n"
        private const val PING = "ping"

        // A path or a web address and a word before it.
        private const val LONGEST = 16_384

        /** Where the program [name] of this session listens: in its runtime folder, or the user's own name in the temporary one. */
        fun socketPath(name: String = "kpui-toolbox", env: (String) -> String? = System::getenv): Path {
            val runtime = env("XDG_RUNTIME_DIR")?.takeIf { it.isNotEmpty() }
            return if (runtime != null) Path.of(runtime, "$name.sock")
            else Path.of(System.getProperty("java.io.tmpdir"), "$name-${System.getProperty("user.name")}.sock")
        }

        /** Whether a program listens at [path]; it takes no notice. */
        fun runs(path: Path): Boolean = handOver(path, PING)

        /**
         * This program as the session's toolbox, or as the one that listens at [path]; `null` if
         * another one runs and was told what this start [asked] for, which is to show itself or
         * something of its own. Where no socket can be made at all, the program runs without one.
         */
        fun claim(path: Path = socketPath(), asked: String = "show"): ToolboxInstance? {
            if (handOver(path, asked)) return null
            repeat(2) {
                try {
                    val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
                    server.bind(UnixDomainSocketAddress.of(path))
                    return ToolboxInstance(server, path).also { it.listen() }
                } catch (_: Exception) {
                    // Taken a moment ago by a program started beside this one, or left by a dead one.
                    if (handOver(path, asked)) return null
                    runCatching { Files.deleteIfExists(path) }
                }
            }
            return ToolboxInstance(ServerSocketChannel.open(StandardProtocolFamily.UNIX), path)
        }

        /** Tells the program that listens at [path] what was [asked] for; false if none answers within two seconds. */
        private fun handOver(path: Path, asked: String): Boolean = try {
            SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
                channel.connect(UnixDomainSocketAddress.of(path))
                channel.write(ByteBuffer.wrap("$asked\n".toByteArray()))
                channel.configureBlocking(false)
                val answer = ByteBuffer.allocate(16)
                val deadline = System.nanoTime() + 2_000_000_000L
                while (answer.position() < ANSWER.length && System.nanoTime() < deadline) {
                    if (channel.read(answer) < 0) break
                    Thread.sleep(10)
                }
                String(answer.array(), 0, answer.position()) == ANSWER
            }
        } catch (_: Exception) {
            false
        }
    }
}
