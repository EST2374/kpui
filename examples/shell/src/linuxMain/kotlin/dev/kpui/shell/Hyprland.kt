package dev.kpui.shell

import kotlinx.cinterop.*
import platform.posix.close
import platform.posix.getenv
import platform.posix.write

/** Hyprland's two sockets: one answers requests, as hyprctl makes them, the other tells what happens. */
internal class Hyprland private constructor(private val directory: String) {
    /** Asks what `hyprctl [request]` would; null if Hyprland does not answer. */
    fun request(request: String): String? {
        val fd = connectTo("$directory/.socket.sock")
        if (fd < 0) return null
        try {
            val bytes = request.encodeToByteArray()
            if (bytes.usePinned { write(fd, it.addressOf(0), bytes.size.convert()) }.toInt() != bytes.size) return null
            val buffer = ByteArray(16384)
            var answer = ByteArray(0)
            while (true) answer += receive(fd, buffer) ?: break
            return answer.decodeToString()
        } finally {
            close(fd)
        }
    }

    /** Tells of each event by its name (`workspace`, `openwindow`, ...); returns when Hyprland ends. */
    fun events(onEvent: (String) -> Unit) {
        val fd = connectTo("$directory/.socket2.sock")
        if (fd < 0) return
        try {
            val buffer = ByteArray(16384)
            // The names alone are read, which are ASCII: a title cut in two between reads does no harm.
            var rest = ""
            while (true) {
                rest += (receive(fd, buffer) ?: return).decodeToString()
                val lines = rest.split('\n')
                rest = lines.last()
                for (line in lines.dropLast(1)) onEvent(line.substringBefore(">>"))
            }
        } finally {
            close(fd)
        }
    }

    fun focusWorkspace(id: Int) = dispatch("hl.dsp.focus({ workspace = $id })", "workspace $id")

    fun focusWindow(address: String) = dispatch("hl.dsp.focus({ window = 'address:$address' })", "focuswindow address:$address")

    fun closeWindow(address: String) = dispatch("hl.dsp.window.close({ window = 'address:$address' })", "closewindow address:$address")

    /** Switches all the screens on or off. */
    fun light(on: Boolean) = (if (on) "on" else "off").let { dispatch("hl.dsp.dpms({ action = '$it' })", "dpms $it") }

    /** Ends the session. */
    fun exit() = dispatch("hl.dsp.exit()", "exit")

    fun run(command: String) {
        val quoted = command.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
        dispatch("hl.dsp.exec_cmd(\"$quoted\")", "exec $command")
    }

    // Since its configuration is Lua, Hyprland takes its dispatchers as Lua too; before, as words.
    private fun dispatch(lua: String, words: String) {
        if (request("dispatch $lua")?.trim() != "ok") request("dispatch $words")
    }

    companion object {
        /** The Hyprland this program runs in, or null in another desktop. */
        fun current(): Hyprland? {
            val runtime = getenv("XDG_RUNTIME_DIR")?.toKString() ?: return null
            val instance = getenv("HYPRLAND_INSTANCE_SIGNATURE")?.toKString() ?: return null
            return Hyprland("$runtime/hypr/$instance")
        }
    }
}
