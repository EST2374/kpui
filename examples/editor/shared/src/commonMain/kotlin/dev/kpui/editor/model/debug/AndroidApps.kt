package dev.kpui.editor.model.debug

import dev.kpui.editor.model.Shells

/** An app that runs on a phone or an emulator, [device] by adb's name, and lets itself be debugged. */
data class AndroidApp(val device: String, val process: Int, val name: String)

/** Finds the apps of attached phones that a debugger can attach to, and the way to one, by Android's `adb`. */
class AndroidApps(private val shells: Shells, private val folder: String) {
    /**
     * The apps that run now; empty where there is no adb or no
     * device. What was installed comes first: an emulator lets all of Android be debugged.
     */
    suspend fun running(): List<AndroidApp> = parse(outputOf("$ADB; $LIST").orEmpty())

    /** Has a port of this machine lead to [app], and gives it; `null` where the app has gone. Debuggers at it are done with [close]. */
    suspend fun open(app: AndroidApp): Int? =
        outputOf("$ADB; \"\$adb\" -s ${quoted(app.device)} forward tcp:0 jdwp:${app.process}")?.lineSequence()?.firstNotNullOfOrNull { it.trim().toIntOrNull() }

    /** Takes the way at [port] to [app] away again. */
    suspend fun close(app: AndroidApp, port: Int) {
        outputOf("$ADB; \"\$adb\" -s ${quoted(app.device)} forward --remove tcp:$port")
    }

    private suspend fun outputOf(command: String): String? {
        val bytes = ArrayList<ByteArray>()
        // Wide: what is longer than the terminal would be broken by some programs.
        val code = shells.start(folder, 500, 50, command).run { bytes += it }
        if (code != 0) return null
        val all = ByteArray(bytes.sumOf { it.size })
        var at = 0
        for (each in bytes) {
            each.copyInto(all, at)
            at += each.size
        }
        return all.decodeToString()
    }

    companion object {
        private const val MARK = "debuggable"

        // On the path, or where Android Studio puts it.
        private const val ADB =
            "adb=\$(command -v adb || ls \"\$ANDROID_HOME/platform-tools/adb\" \"\$HOME/Android/Sdk/platform-tools/adb\" \"\$HOME/Library/Android/sdk/platform-tools/adb\" 2>/dev/null | head -n 1); [ -n \"\$adb\" ] || exit 1"

        // `adb jdwp` names the processes that can be debugged and then waits for more of them. The shell
        // between them has the device answer first: a slow one needs longer than the second.
        private const val LIST =
            "\"\$adb\" devices 2>/dev/null | sed -n 's/[[:space:]]*device\$//p' | while read -r device; do " +
                "can=\" \$( (\"\$adb\" -s \"\$device\" jdwp </dev/null 2>/dev/null & jdwp=\$!; \"\$adb\" -s \"\$device\" shell true </dev/null >/dev/null 2>&1; sleep 1; kill \$jdwp 2>/dev/null) | tr '\\r\\n' '  ') \"; " +
                "own=\" \$(\"\$adb\" -s \"\$device\" shell pm list packages -3 </dev/null 2>/dev/null | tr '\\r\\n' '  ') \"; " +
                "\"\$adb\" -s \"\$device\" shell ps -A -o PID,NAME </dev/null 2>/dev/null | tr -d '\\r' | while read -r process name; do " +
                "case \"\$can\" in *\" \$process \"*) case \"\$own\" in *\" package:\${name%%:*} \"*) of=own;; *) of=system;; esac; echo \"$MARK \$device \$process \$name \$of\";; esac; done; done"

        private fun parse(output: String): List<AndroidApp> {
            val (own, system) = output.lineSequence().map { it.trim().split(' ') }.filter { it.size == 5 && it[0] == MARK }.partition { it[4] == "own" }
            return (own + system).mapNotNull { AndroidApp(it[1], it[2].toIntOrNull() ?: return@mapNotNull null, it[3]) }
        }

        private fun quoted(text: String): String = "'" + text.replace("'", "'\\''") + "'"
    }
}
