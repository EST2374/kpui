// What every app's program does at its start, and what it asks of the desktop.
package dev.kpui.examples.apps.native

import dev.kpui.examples.apps.Feedback
import dev.kpui.examples.apps.TimeStyle
import dev.kpui.examples.platform.systemClock
import dev.kpui.native.NativeStorage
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
