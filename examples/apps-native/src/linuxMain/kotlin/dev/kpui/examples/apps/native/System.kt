// What every app's program does at its start, and what it asks of the desktop.
package dev.kpui.examples.apps.native

import dev.kpui.examples.apps.Feedback
import dev.kpui.examples.apps.TimeStyle
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.examples.platform.systemClock
import dev.kpui.native.NativeStorage
import dev.kpui.native.sdl.SDL_GetWindows
import dev.kpui.native.sdl.SDL_RaiseWindow
import dev.kpui.native.sdl.SDL_free
import kotlinx.cinterop.get
import platform.posix.setenv
import platform.posix.system

/** Once, before anything is drawn: the settings' place, which is the JVM apps' too, and the feedback form's ways out. */
internal fun prepare() {
    NativeStorage.install("kpui-examples")
    TimeStyle.twelveHours = { systemClock.twelveHours }
    Feedback.platform = "Linux"
    Feedback.open = { openAddress(it) }
    Feedback.openMail = ::openAddress
}

/** The value of `--[name]=` among [args]. */
internal fun argument(args: Array<String>, name: String): String? =
    args.firstOrNull { it.startsWith("--$name=") }?.substringAfter('=')?.takeIf { it.isNotEmpty() }

/** Opens [address] in the program the user has for it, by the desktop's `xdg-open`, and says whether there is one. */
internal fun openAddress(address: String): Boolean {
    // In a variable, never part of the command; the shell starts the program in the background and ends.
    setenv("KPUI_OPEN", address, 1)
    return system("command -v xdg-open >/dev/null && { xdg-open \"\$KPUI_OPEN\" >/dev/null 2>&1 & }") == 0
}

/** The whole path of the file or folder [named], which may be named from the folder the program was started in. */
internal fun wholePath(named: String): String {
    val path = if (named.startsWith('/')) named else (PosixFolder(".").real("") ?: ".") + "/" + named.removePrefix("./")
    return if (path.length > 1) path.trimEnd('/').ifEmpty { "/" } else path
}

/** [address] with its `%20` and the like as the signs they stand for, in UTF-8. */
internal fun decoded(address: String): String {
    val from = address.encodeToByteArray()
    val to = ByteArray(from.size)
    var size = 0
    var at = 0
    while (at < from.size) {
        val sign = if (from[at] == '%'.code.toByte() && at + 2 < from.size) from.decodeToString(at + 1, at + 3).toIntOrNull(16) else null
        to[size++] = sign?.toByte() ?: from[at]
        at += if (sign != null) 3 else 1
    }
    return to.decodeToString(0, size)
}

/** Brings the program's window to the front, as far as the desktop lets a program do that by itself. */
internal fun raiseWindow() {
    val windows = SDL_GetWindows(null) ?: return
    windows[0]?.let { SDL_RaiseWindow(it) }
    SDL_free(windows)
}
