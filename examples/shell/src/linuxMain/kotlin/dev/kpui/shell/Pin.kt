package dev.kpui.shell

import dev.kpui.shell.pam.kpui_crypt_hash
import dev.kpui.shell.phone.SHORTEST_PIN
import kotlinx.cinterop.*
import platform.posix.*

/** The phone's PIN: its hash in a file only the user can read, nothing where there is none. */
internal class PinFile(private val path: String = stateDirectory() + "/pin") {
    val exists: Boolean get() = !firstLine(path).isNullOrEmpty()

    /** Slow on purpose, so not on the UI thread. */
    fun matches(pin: String): Boolean {
        val known = firstLine(path)?.takeIf { it.isNotEmpty() } ?: return false
        return hash(pin, known) == known
    }

    fun write(pin: String): Boolean {
        val hash = hash(pin, null) ?: return false
        makeDirectories(path.substringBeforeLast('/'))
        return writeText(path, hash + "\n")
    }

    fun remove() { unlink(path) }

    private fun hash(pin: String, known: String?): String? = memScoped {
        val out = allocArray<ByteVar>(SIZE)
        if (kpui_crypt_hash(pin, known, out, SIZE) == 1) out.toKString() else null
    }

    private companion object {
        const val SIZE = 512
    }
}

/** Where the shell keeps what it remembers. */
internal fun stateDirectory(): String = (environment("XDG_STATE_HOME") ?: "${environment("HOME").orEmpty()}/.local/state") + "/kpui-shell"

/** `kpui-shell pin` asks for a new PIN in the terminal, `kpui-shell pin off` forgets the one there is. */
internal fun setPin(args: List<String>): Int {
    val file = PinFile()
    if (args.firstOrNull() == "off") {
        file.remove()
        println("No PIN any more")
        return 0
    }
    val pin = askHidden("New PIN: ") ?: return 1
    if (pin.length < SHORTEST_PIN || !pin.all { it in '0'..'9' }) {
        println("A PIN is $SHORTEST_PIN digits or more")
        return 1
    }
    if (askHidden("The same again: ") != pin) {
        println("Those were two different ones")
        return 1
    }
    if (!file.write(pin)) {
        println("It could not be kept: libcrypt is missing, or ${stateDirectory()} cannot be written to")
        return 1
    }
    println("The phone opens to this PIN from the next time it is locked")
    return 0
}

/** A line of the terminal that does not show while it is typed. */
private fun askHidden(question: String): String? = memScoped {
    print(question)
    fflush(stdout)
    val before = alloc<termios>()
    val hides = tcgetattr(STDIN_FILENO, before.ptr) == 0
    if (hides) {
        val quiet = alloc<termios>()
        tcgetattr(STDIN_FILENO, quiet.ptr)
        quiet.c_lflag = quiet.c_lflag and ECHO.toUInt().inv()
        tcsetattr(STDIN_FILENO, TCSAFLUSH, quiet.ptr)
    }
    val line = readlnOrNull()
    if (hides) { tcsetattr(STDIN_FILENO, TCSAFLUSH, before.ptr); println() }
    line
}
