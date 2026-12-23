package dev.kpui.examples.desktop

import dev.kpui.Kpui
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.FollowedLook
import dev.kpui.examples.apps.lookOfShell
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * On a desktop with kpui's shell (examples/shell) the apps have the shape and the colour picked in
 * its settings, at once when they change there ([FollowedLook]). The shell keeps them in a file,
 * which is read at the start and watched; no file, no watching.
 */
internal object ShellLook {
    /** What is heard from the shell; null where it was never used. */
    var look: FollowedLook? = null
        private set

    fun start(file: File = File(stateHome(), "kpui-shell/settings")) {
        val folder = file.parentFile
        if (!folder.isDirectory) return
        val followed = FollowedLook(Kpui.settings(AppLook.STORE))
        look = followed
        read(file)?.let(followed::heard)
        val main = CoroutineScope(Kpui.uiDispatcher)
        thread(isDaemon = true, name = "kpui-shell-look") {
            try {
                watch(folder.toPath(), file.name) { read(file)?.let { main.launch { followed.heard(it) } } }
            } catch (e: IOException) {
                // No more watches to be had: the look is that of the start.
                System.err.println("kpui: the shell's settings cannot be watched: ${e.message}")
            }
        }
    }

    // The shell moves a whole new file into place, so there is never half of one to read.
    private fun read(file: File): Map<String, String>? = try {
        lookOfShell(file.readText())
    } catch (e: IOException) {
        null
    }

    private fun watch(folder: Path, name: String, onChange: () -> Unit) = folder.fileSystem.newWatchService().use { service ->
        folder.register(service, ENTRY_CREATE, ENTRY_MODIFY)
        while (true) {
            val key = service.take()
            if (key.pollEvents().any { it.context()?.toString() == name }) onChange()
            // The folder is gone.
            if (!key.reset()) return
        }
    }

    private fun stateHome() = System.getenv("XDG_STATE_HOME")?.takeIf { it.isNotEmpty() } ?: (System.getProperty("user.home") + "/.local/state")
}
