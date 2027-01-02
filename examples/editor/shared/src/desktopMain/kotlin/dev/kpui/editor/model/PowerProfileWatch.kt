package dev.kpui.editor.model

import java.io.IOException

/**
 * Follows the system's power profile for the editor on the JVM: runs [PowerProfile.SCRIPT] in
 * the shell and calls [onChange] with whether the system saves power, once at the start and on
 * every change, on a thread of its own. Where the system has no such profile (no daemon, no
 * `gdbus`) it never calls. [close] ends it, and so does the end of the program: the script
 * stops what it started when its input ends.
 */
class PowerProfileWatch(
    private val script: String = PowerProfile.SCRIPT,
    private val onChange: (saving: Boolean) -> Unit,
) : AutoCloseable {
    @Volatile private var process: Process? = null
    @Volatile private var closed = false

    init {
        // The shell is started there too: starting a program takes the JVM a few milliseconds,
        // which a window that is about to show its first picture does not have.
        Thread(::follow, "power-profile").apply { isDaemon = true }.start()
    }

    private fun follow() {
        val started = try {
            ProcessBuilder("/bin/sh", "-c", script).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: IOException) {
            // No shell: a system that is not asked this way.
            return
        }
        process = started
        if (closed) runCatching { started.outputStream.close() }
        runCatching { started.inputStream.bufferedReader().forEachLine { line -> PowerProfile.saving(line)?.let(onChange) } }
        started.waitFor()
    }

    /** Stops following. */
    override fun close() {
        closed = true
        runCatching { process?.outputStream?.close() }
    }

    companion object {
        /** Whether this is a system that is asked this way; elsewhere there is nothing to start. */
        val available: Boolean get() = System.getProperty("os.name").orEmpty().startsWith("Linux")
    }
}
