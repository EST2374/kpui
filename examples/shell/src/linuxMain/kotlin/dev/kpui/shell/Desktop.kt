package dev.kpui.shell

import dev.kpui.Image
import dev.kpui.shell.nightlight.screens_power
import kotlinx.cinterop.*
import platform.posix.close
import platform.posix.sleep
import platform.posix.write
import kotlin.time.TimeSource

/**
 * What the shell asks of the compositor it runs in: its workspaces and windows, starting a
 * program, the screens' power, the end of the session and the monitors. Wayland itself has no
 * words for most of it, so each compositor is asked in its own way ([Hyprland], [Sway], [Niri]);
 * what this class does itself works in any of them, as far as the compositor speaks the
 * protocols wlroots made common, and is what a desktop without its own class gets (KDE Plasma,
 * labwc, river, Wayfire, COSMIC): no workspaces and no windows then, the rest as everywhere.
 */
internal open class Desktop(
    /** What the facts page calls the compositor. */
    open val name: String,
) {
    /** Whether workspaces 1 to 5 can be gone to before they exist; see [ShellModel.fixedWorkspaces]. */
    open val fixedWorkspaces: Boolean get() = false

    /** Whether [follow] tells of anything: otherwise nobody needs a thread for it. */
    open val follows: Boolean get() = false

    /** Whether [windows] can be asked for. */
    open val tellsWindows: Boolean get() = follows

    open fun version(): String? = null

    /**
     * Calls [windows] after anything that may change [desk] or [windows], [layout] after the keyboard's
     * layout changed, and both once it is connected; returns when the connection ends.
     */
    open fun follow(windows: () -> Unit, layout: () -> Unit) {}

    /**
     * [follow]s for good: a compositor may close the connection of a program that was slow to read, or
     * not have its socket yet. It connects again after as many seconds as [wait] is given.
     */
    fun keepFollowing(windows: () -> Unit, layout: () -> Unit, wait: (seconds: Int) -> Unit = { sleep(it.toUInt()) }) {
        var seconds = 0
        while (true) {
            val began = TimeSource.Monotonic.markNow()
            follow(windows, layout)
            seconds = pause(seconds, ran = began.elapsedNow().inWholeMilliseconds, installed = true)
            wait(seconds)
        }
    }

    open fun desk(): Desk? = null

    open fun windows(): List<OpenWindow>? = null

    /** The keyboard's layout, empty while there is only one; null if the compositor does not answer. */
    open fun layout(): String? = null

    open fun nextLayout() {}

    open fun focusWorkspace(id: Int) {}

    open fun focusWindow(id: String) {}

    open fun closeWindow(id: String) {}

    /** Gives a picture of the window [id], at most [width] by [height] pixels, to [then] on some thread; not at all where the compositor makes none. */
    open fun pictureWindow(id: String, width: Int, height: Int, then: (Image) -> Unit) {}

    /** Switches all the screens on or off: wlr-output-power-management, which KDE lacks; it has a tool of its own. */
    open fun light(on: Boolean) {
        if (screens_power(if (on) 1 else 0) == 0) output("kscreen-doctor --dpms ${if (on) "on" else "off"}")
    }

    /** Ends the session: logind ends what belongs to it, the compositor included. */
    open fun exit() {
        output("loginctl terminate-session ${quote(environment("XDG_SESSION_ID") ?: "self")}")
    }

    /** Starts [command] apart from the shell, so that it outlives the bar: in a session of its own, which a crash of the bar does not end. */
    open fun run(command: String) {
        output("setsid -f sh -c ${quote(command)} >/dev/null 2>&1 </dev/null")
    }

    open fun monitors(): List<Monitor>? = wlrRandrMonitors(parseJson(output("wlr-randr --json") ?: return null))

    /** Where the monitors are written, which only [Hyprland] has; elsewhere [setMonitors] changes them while the compositor runs. */
    open val monitorFile: String? get() = null

    /** Reads its configuration again, after [monitorFile] changed. */
    open fun reload() {}

    /** Switches [monitor] off until the next [reload]. */
    open fun switchOff(monitor: String) {}

    /** Makes the monitors as [rules] describe, of which only those are given that change something. */
    open fun setMonitors(rules: List<MonitorRule>, monitors: List<Monitor>): Boolean =
        rules.all { rule -> output("wlr-randr " + wlrRandrArguments(rule, monitors.find { it.name == rule.output }).joinToString(" ", transform = ::quote)) != null }

    companion object {
        /**
         * The desktop this program runs in, by what each compositor puts into the environment of
         * the programs it starts. `KPUI_SHELL_DESKTOP` (hyprland, sway, niri or wayland) chooses
         * instead, for a test or where the shell is started from somewhere else. With [phone] one
         * that is none of these is asked for its windows by [Toplevels].
         */
        fun current(phone: Boolean = false): Desktop {
            val chosen = environment("KPUI_SHELL_DESKTOP")?.lowercase()
            val runtime = environment("XDG_RUNTIME_DIR")
            val hyprland = environment("HYPRLAND_INSTANCE_SIGNATURE")
            val sway = environment("SWAYSOCK")
            val niri = environment("NIRI_SOCKET")
            return when {
                (chosen == null || chosen == "hyprland") && runtime != null && hyprland != null -> Hyprland("$runtime/hypr/$hyprland")
                (chosen == null || chosen == "sway") && sway != null -> Sway(sway)
                (chosen == null || chosen == "niri") && niri != null -> Niri(niri)
                else -> (environment("XDG_CURRENT_DESKTOP")?.substringBefore(':') ?: "Wayland").let { if (phone) Toplevels(it) else Desktop(it) }
            }
        }

        /** xkeyboard-config's names of layouts, for Sway and niri, which tell only the descriptions; read once, when first needed. */
        val layoutCodes: Map<String, String> by lazy { layoutCodes(readText("/usr/share/X11/xkb/rules/evdev.xml").orEmpty()) }
    }
}

/** Writes all of [bytes] to [fd]. */
private fun send(fd: Int, bytes: ByteArray): Boolean {
    var at = 0
    while (at < bytes.size) {
        val wrote = bytes.usePinned { write(fd, it.addressOf(at), (bytes.size - at).convert()) }.toInt()
        if (wrote <= 0) return false
        at += wrote
    }
    return true
}

/** Hyprland's two sockets: one answers requests, as hyprctl makes them, the other tells what happens. */
internal class Hyprland(private val directory: String) : Desktop("Hyprland") {
    override val fixedWorkspaces get() = true
    override val follows get() = true

    /** Asks what `hyprctl [request]` would; null if Hyprland does not answer. */
    fun request(request: String): String? {
        val fd = connectTo("$directory/.socket.sock")
        if (fd < 0) return null
        try {
            if (!send(fd, request.encodeToByteArray())) return null
            val buffer = ByteArray(16384)
            var answer = ByteArray(0)
            while (true) answer += receive(fd, buffer) ?: break
            return answer.decodeToString()
        } finally {
            close(fd)
        }
    }

    private fun json(request: String): Any? = parseJson(request(request) ?: return null)

    override fun version() = json("j/version").at("version") as? String

    /** Tells of each event by its name (`workspace`, `openwindow`, ...). */
    override fun follow(windows: () -> Unit, layout: () -> Unit) {
        val fd = connectTo("$directory/.socket2.sock")
        if (fd < 0) return
        try {
            windows()
            layout()
            val buffer = ByteArray(16384)
            // The names alone are read, which are ASCII: a title cut in two between reads does no harm.
            var rest = ""
            while (true) {
                rest += (receive(fd, buffer) ?: return).decodeToString()
                val lines = rest.split('\n')
                rest = lines.last()
                for (line in lines.dropLast(1)) {
                    val name = line.substringBefore(">>")
                    if (name in WINDOW_EVENTS) windows() else if (name == "activelayout" || name == "configreloaded") layout()
                }
            }
        } finally {
            close(fd)
        }
    }

    override fun desk(): Desk? {
        val workspaces = json("j/workspaces") ?: return null
        val monitors = json("j/monitors") ?: return null
        return hyprlandDesk(workspaces, monitors, json("j/activewindow") ?: return null)
    }

    override fun windows() = hyprlandWindows(json("j/clients"), json("j/activewindow").at("address") as? String)

    override fun layout() = hyprlandLayout(json("j/devices"))

    override fun nextLayout() { request("switchxkblayout all next") }

    override fun focusWorkspace(id: Int) {
        if (id > 0) return dispatch("hl.dsp.focus({ workspace = $id })", "workspace $id")
        // One without a number of its own goes by its name.
        val name = (json("j/workspaces") as? List<*>)?.find { hyprlandId(it) == id }.at("name") as? String ?: return
        dispatch("hl.dsp.focus({ workspace = \"name:${name.replace("\\", "\\\\").replace("\"", "\\\"")}\" })", "workspace name:$name")
    }

    override fun focusWindow(id: String) = dispatch("hl.dsp.focus({ window = 'address:$id' })", "focuswindow address:$id")

    override fun closeWindow(id: String) = dispatch("hl.dsp.window.close({ window = 'address:$id' })", "closewindow address:$id")

    override fun light(on: Boolean) = (if (on) "on" else "off").let { dispatch("hl.dsp.dpms({ action = '$it' })", "dpms $it") }

    override fun exit() = dispatch("hl.dsp.exit()", "exit")

    // Hyprland starts it, not this program: the app outlives the bar.
    override fun run(command: String) {
        val quoted = command.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
        dispatch("hl.dsp.exec_cmd(\"$quoted\")", "exec $command")
    }

    override fun monitors() = hyprlandMonitors(json("j/monitors all"))

    override val monitorFile: String = environment("KPUI_SHELL_MONITORS") ?: "${environment("HOME").orEmpty()}/.config/hypr/config/monitors.lua"

    override fun reload() { request("reload") }

    override fun switchOff(monitor: String) { request("eval hl.monitor({ output = \"$monitor\", disabled = true })") }

    // Since its configuration is Lua, Hyprland takes its dispatchers as Lua too; before, as words.
    private fun dispatch(lua: String, words: String) {
        if (request("dispatch $lua")?.trim() != "ok") request("dispatch $words")
    }

    private companion object {
        /** The events after which workspaces, the active window or its title may differ. */
        val WINDOW_EVENTS = setOf(
            "workspace", "createworkspace", "destroyworkspace", "focusedmon", "activewindow",
            "openwindow", "closewindow", "movewindow", "windowtitle", "moveworkspace", "monitoradded", "monitorremoved",
        )
    }
}

/**
 * Sway's IPC, which is i3's: a message is "i3-ipc", its length and its type as 32-bit numbers in
 * the machine's order, and JSON. One connection per question; one more that is subscribed to
 * what happens.
 */
internal class Sway(private val socket: String) : Desktop("Sway") {
    override val fixedWorkspaces get() = true
    override val follows get() = true

    private fun frame(type: Int, payload: String): ByteArray {
        val body = payload.encodeToByteArray()
        val head = ByteArray(14)
        MAGIC.encodeToByteArray().copyInto(head)
        for (i in 0 until 4) {
            head[6 + i] = (body.size shr (8 * i)).toByte()
            head[10 + i] = (type shr (8 * i)).toByte()
        }
        return head + body
    }

    /** The next message on [fd]: its type and its JSON; null once the connection ended. */
    private fun next(fd: Int): Pair<Int, String>? {
        val head = exactly(fd, 14) ?: return null
        fun number(at: Int) = (0 until 4).fold(0) { all, i -> all or ((head[at + i].toInt() and 0xff) shl (8 * i)) }
        val body = exactly(fd, number(6)) ?: return null
        return number(10) to body.decodeToString()
    }

    private fun exactly(fd: Int, count: Int): ByteArray? {
        val bytes = ByteArray(count)
        var at = 0
        while (at < count) {
            val read = bytes.usePinned { platform.posix.read(fd, it.addressOf(at), (count - at).convert()) }.toInt()
            if (read <= 0) return null
            at += read
        }
        return bytes
    }

    private fun ask(type: Int, payload: String = ""): Any? {
        val fd = connectTo(socket)
        if (fd < 0) return null
        try {
            if (!send(fd, frame(type, payload))) return null
            return parseJson(next(fd)?.second ?: return null)
        } finally {
            close(fd)
        }
    }

    /** Runs Sway's [command]s and tells whether each worked. */
    private fun command(command: String): Boolean = (ask(RUN_COMMAND, command) as? List<*>)?.all { it.at("success") == true } ?: false

    override fun version() = ask(GET_VERSION).at("human_readable") as? String

    override fun follow(windows: () -> Unit, layout: () -> Unit) {
        val fd = connectTo(socket)
        if (fd < 0) return
        try {
            if (!send(fd, frame(SUBSCRIBE, "[\"workspace\",\"window\",\"output\",\"input\"]"))) return
            windows()
            layout()
            while (true) {
                val (type, _) = next(fd) ?: return
                when (type) {
                    EVENT_INPUT -> layout()
                    EVENT_WORKSPACE, EVENT_OUTPUT, EVENT_WINDOW -> windows()
                }
            }
        } finally {
            close(fd)
        }
    }

    override fun desk(): Desk? = swayDesk(ask(GET_WORKSPACES) ?: return null, ask(GET_TREE) ?: return null)

    override fun windows() = swayWindows(ask(GET_TREE))

    override fun layout() = swayLayout(ask(GET_INPUTS), layoutCodes)

    override fun nextLayout() { command("input type:keyboard xkb_switch_layout next") }

    override fun focusWorkspace(id: Int) { command("workspace number $id") }

    override fun focusWindow(id: String) { id.toLongOrNull()?.let { command("[con_id=$it] focus") } }

    override fun closeWindow(id: String) { id.toLongOrNull()?.let { command("[con_id=$it] kill") } }

    // "power" since Sway 1.7, "dpms" before.
    override fun light(on: Boolean) {
        val state = if (on) "on" else "off"
        if (!command("output * power $state")) command("output * dpms $state")
    }

    override fun exit() { command("exit") }

    override fun monitors() = swayMonitors(ask(GET_OUTPUTS))

    override fun setMonitors(rules: List<MonitorRule>, monitors: List<Monitor>) =
        rules.all { rule -> command(swayOutputCommand(rule, monitors.find { it.name == rule.output })) }

    private companion object {
        const val MAGIC = "i3-ipc"
        const val RUN_COMMAND = 0
        const val GET_WORKSPACES = 1
        const val SUBSCRIBE = 2
        const val GET_OUTPUTS = 3
        const val GET_TREE = 4
        const val GET_VERSION = 7
        const val GET_INPUTS = 100
        const val EVENT_WORKSPACE = 0x80000000.toInt()
        const val EVENT_OUTPUT = 0x80000001.toInt()
        const val EVENT_WINDOW = 0x80000003.toInt()
        const val EVENT_INPUT = 0x80000015.toInt()
    }
}

/** niri's IPC: a request is a line of JSON, and so is its answer; after `"EventStream"` one line for each thing that happens. */
internal class Niri(private val socket: String) : Desktop("niri") {
    override val follows get() = true

    /** Sends [request] and gives each line of the answer to [line] until it returns false or the connection ends. */
    private fun talk(request: String, line: (String) -> Boolean) {
        val fd = connectTo(socket)
        if (fd < 0) return
        try {
            if (!send(fd, "$request\n".encodeToByteArray())) return
            val buffer = ByteArray(65536)
            var rest = ByteArray(0)
            while (true) {
                rest += receive(fd, buffer) ?: return
                // Cut at the bytes of '\n', not in a decoded string: a title's letters may be split between two reads.
                var start = 0
                for (i in rest.indices) {
                    if (rest[i] != '\n'.code.toByte()) continue
                    if (!line(rest.copyOfRange(start, i).decodeToString())) return
                    start = i + 1
                }
                rest = rest.copyOfRange(start, rest.size)
            }
        } finally {
            close(fd)
        }
    }

    private fun ask(request: String): Any? {
        var answer: Any? = null
        talk(request) { answer = parseJson(it); false }
        return answer
    }

    private fun action(name: String, fields: String = "{}"): Boolean = ask("{\"Action\":{\"$name\":$fields}}").at("Ok") != null

    override fun version() = (niriAnswer(ask("\"Version\""), "Version") as? String)?.substringBefore(' ')

    // The stream begins with an event for everything there is.
    override fun follow(windows: () -> Unit, layout: () -> Unit) {
        talk("\"EventStream\"") { line ->
            val name = niriEventName(line)
            if (name in WINDOW_EVENTS) windows() else if (name.startsWith("KeyboardLayout")) layout()
            true
        }
    }

    override fun desk(): Desk? = niriDesk(niriAnswer(ask("\"Workspaces\""), "Workspaces") ?: return null, niriAnswer(ask("\"Windows\""), "Windows"))

    override fun windows() = niriWindows(niriAnswer(ask("\"Windows\""), "Windows"))

    override fun layout() = niriLayout(niriAnswer(ask("\"KeyboardLayouts\""), "KeyboardLayouts"), layoutCodes)

    override fun nextLayout() { action("SwitchLayout", "{\"layout\":\"Next\"}") }

    override fun focusWorkspace(id: Int) { action("FocusWorkspace", "{\"reference\":{\"Id\":$id}}") }

    override fun focusWindow(id: String) { id.toLongOrNull()?.let { action("FocusWindow", "{\"id\":$it}") } }

    override fun closeWindow(id: String) { id.toLongOrNull()?.let { action("CloseWindow", "{\"id\":$it}") } }

    // niri switches them on again by itself at the next key or move of the pointer; PowerOnMonitors came later than PowerOffMonitors.
    override fun light(on: Boolean) {
        if (!action(if (on) "PowerOnMonitors" else "PowerOffMonitors") && !on) super.light(false)
    }

    override fun exit() { action("Quit", "{\"skip_confirmation\":true}") }

    override fun monitors() = niriMonitors(niriAnswer(ask("\"Outputs\""), "Outputs"))

    // niri's own program says how to change an output, which is the same program as the compositor.
    override fun setMonitors(rules: List<MonitorRule>, monitors: List<Monitor>) = rules.all { rule ->
        niriOutputCommands(rule, monitors.find { it.name == rule.output }).all { output("niri msg " + it.joinToString(" ", transform = ::quote)) != null }
    }

    private companion object {
        val WINDOW_EVENTS = setOf(
            "WorkspacesChanged", "WorkspaceUrgencyChanged", "WorkspaceActivated", "WorkspaceActiveWindowChanged",
            "WindowsChanged", "WindowOpenedOrChanged", "WindowClosed", "WindowFocusChanged", "WindowUrgencyChanged",
        )
    }
}
