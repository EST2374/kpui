package dev.kpui.editor.model

import dev.kpui.editor.winproc.kpui_spawn
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.CreatePipe
import platform.windows.FILE_ATTRIBUTE_DIRECTORY
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FORMAT_MESSAGE_FROM_SYSTEM
import platform.windows.FORMAT_MESSAGE_IGNORE_INSERTS
import platform.windows.FormatMessageW
import platform.windows.FreeEnvironmentStringsW
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetEnvironmentStringsW
import platform.windows.GetEnvironmentVariableW
import platform.windows.GetFileAttributesW
import platform.windows.GetLastError
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.OPEN_EXISTING
import platform.windows.ReadFile
import platform.windows.WriteFile

/*
 * Programs on Windows for the native editor: finding them as cmd.exe does, writing their
 * arguments as the C runtime reads them back, and starting them with only their own handles.
 */

/** A Windows variable of the editor's, or null where it is not set. */
@OptIn(ExperimentalForeignApi::class)
fun windowsVariable(name: String): String? = memScoped {
    val size = GetEnvironmentVariableW(name, null, 0u)
    if (size == 0u) return null
    val buffer = allocArray<UShortVar>(size.toInt())
    if (GetEnvironmentVariableW(name, buffer, size) == 0u) null else buffer.toKStringFromUtf16()
}

/** What Windows says error [code] is, as "The system cannot find the file specified." */
@OptIn(ExperimentalForeignApi::class)
internal fun systemMessage(code: UInt = GetLastError()): String = memScoped {
    val buffer = allocArray<UShortVar>(512)
    val length = FormatMessageW((FORMAT_MESSAGE_FROM_SYSTEM or FORMAT_MESSAGE_IGNORE_INSERTS).convert(), null, code, 0u, buffer, 512u, null)
    if (length == 0u) "error $code" else buffer.toKStringFromUtf16().trim()
}

internal object WindowsPrograms {
    /**
     * The full path of [program] on the `PATH`, with one of `PATHEXT`'s endings where it has none,
     * or in `%USERPROFILE%\.dotnet\tools` or `%USERPROFILE%\.local\bin` (or [program] itself when
     * it is a path); `null` when it is not installed.
     */
    fun find(program: String): String? {
        val endings = (windowsVariable("PATHEXT") ?: ".COM;.EXE;.BAT;.CMD").split(';').filter { it.isNotEmpty() }
        fun candidates(path: String): List<String> =
            if (endings.any { path.endsWith(it, ignoreCase = true) }) listOf(path) else endings.map { path + it.lowercase() }
        if ('/' in program || '\\' in program) return candidates(program).firstOrNull { isFile(it) }
        val home = windowsVariable("USERPROFILE")
        val usual = if (home.isNullOrEmpty()) emptyList() else listOf("$home\\.dotnet\\tools", "$home\\.local\\bin")
        for (folder in windowsVariable("PATH").orEmpty().split(';') + usual) {
            val trimmed = folder.trim().removeSurrounding("\"")
            if (trimmed.isEmpty()) continue
            for (candidate in candidates(PathText.child(trimmed, program))) if (isFile(candidate)) return candidate
        }
        return null
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun isFile(path: String): Boolean {
        val attributes = GetFileAttributesW(path)
        return attributes != INVALID_ATTRIBUTES && attributes and FILE_ATTRIBUTE_DIRECTORY.convert() == 0u
    }

    /**
     * [command] as one command line. A program reads it back with the C runtime's rules into the
     * same words. A batch file runs in `cmd.exe`, which reads `%` and `"` in its own way even
     * within quotes: such words are refused rather than passed on changed.
     */
    fun commandLine(command: List<String>): String {
        val program = command.first()
        val batch = program.endsWith(".bat", ignoreCase = true) || program.endsWith(".cmd", ignoreCase = true)
        if (!batch) return command.joinToString(" ") { quote(it) }
        for (word in command) {
            require(word.none { it == '%' || it == '"' || it == '\r' || it == '\n' }) { "Cannot pass $word to the batch file $program" }
        }
        // /s: cmd takes what is between the first and the last quote as it is.
        return "cmd.exe /d /s /c \"" + command.joinToString(" ") { "\"" + it.withDoubledEndingBackslashes() + "\"" } + "\""
    }

    private fun String.withDoubledEndingBackslashes(): String {
        val backslashes = length - trimEnd('\\').length
        return this + "\\".repeat(backslashes)
    }

    // As CommandLineToArgvW and the C runtime read words: backslashes count only before a quote.
    private fun quote(word: String): String {
        if (word.isNotEmpty() && word.none { it == ' ' || it == '\t' || it == '"' || it == '\n' || it == '\u000B' }) return word
        val out = StringBuilder("\"")
        var backslashes = 0
        for (c in word) {
            when (c) {
                '\\' -> backslashes++
                '"' -> {
                    out.append("\\".repeat(backslashes * 2 + 1)).append('"')
                    backslashes = 0
                }
                else -> {
                    out.append("\\".repeat(backslashes)).append(c)
                    backslashes = 0
                }
            }
        }
        return out.append("\\".repeat(backslashes * 2)).append('"').toString()
    }

    /**
     * The editor's variables with [more] in front, as the block CreateProcessW takes, or null for
     * the editor's own. Names are the same in other letters on Windows.
     */
    @OptIn(ExperimentalForeignApi::class)
    fun MemScope.environment(more: Map<String, String>): kotlinx.cinterop.CPointer<UShortVar>? {
        if (more.isEmpty()) return null
        val own = ArrayList<String>()
        val block = GetEnvironmentStringsW()
        if (block != null) {
            var at = 0
            while (true) {
                val entry = (block + at)!!.toKStringFromUtf16()
                if (entry.isEmpty()) break
                own += entry
                at += entry.length + 1
            }
            FreeEnvironmentStringsW(block)
        }
        val names = more.keys.map { it.lowercase() }.toSet()
        // A variable of Windows' own starts with "=" (the drives' folders): it has no name to compare.
        val all = more.map { (name, value) -> "$name=$value" } +
            own.filter { entry -> entry.startsWith('=') || entry.substringBefore('=').lowercase() !in names }
        return wide(all.joinToString("\u0000") + "\u0000")
    }

    /** [text] as a UTF-16 string in this scope's memory, with a 0 at its end, that may be changed. */
    @OptIn(ExperimentalForeignApi::class)
    fun MemScope.wide(text: String): kotlinx.cinterop.CPointer<UShortVar> {
        val out = allocArray<UShortVar>(text.length + 1)
        for (i in text.indices) out[i] = text[i].code.toUShort()
        out[text.length] = 0u
        return out
    }

    /**
     * Starts [command] in [directory] with [environment] added to the editor's, its standard
     * handles [input], [output] and [errors] (null for none). Throws with Windows' reason.
     */
    @OptIn(ExperimentalForeignApi::class)
    fun start(command: List<String>, directory: String?, environment: Map<String, String>, input: HANDLE?, output: HANDLE?, errors: HANDLE?): HANDLE =
        memScoped {
            kpui_spawn(wide(commandLine(command)), directory?.let { wide(it.replace('/', '\\')) }, environment(environment), input, output, errors, null)
                ?: throw IllegalStateException("Cannot start ${command.first()}: ${systemMessage()}")
        }

    /** A pipe that no program inherits until it is handed to one: (the end to read, the end to write). */
    @OptIn(ExperimentalForeignApi::class)
    fun pipe(): Pair<HANDLE, HANDLE> = memScoped {
        val read = alloc<HANDLEVar>()
        val write = alloc<HANDLEVar>()
        check(CreatePipe(read.ptr, write.ptr, null, 0u) != 0) { "No pipe: ${systemMessage()}" }
        read.value!! to write.value!!
    }

    /** The device that takes everything and gives nothing, for a program's handle that goes nowhere. */
    @OptIn(ExperimentalForeignApi::class)
    fun nothing(): HANDLE =
        CreateFileW("NUL", GENERIC_READ or GENERIC_WRITE.convert(), (FILE_SHARE_READ or FILE_SHARE_WRITE).convert(), null, OPEN_EXISTING.convert(), 0u, null)
            ?.takeIf { !it.isInvalid() } ?: throw IllegalStateException("Cannot open NUL: ${systemMessage()}")

    /** Reads [handle] until its end, handing each piece to [take]; the handle is closed after. */
    @OptIn(ExperimentalForeignApi::class)
    inline fun readAll(handle: HANDLE, take: (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(64 * 1024)
        try {
            while (true) {
                val count = memScoped {
                    val got = alloc<UIntVar>()
                    val ok = buffer.usePinned { ReadFile(handle, it.addressOf(0), buffer.size.convert(), got.ptr, null) }
                    // A pipe whose other end is closed ends with ERROR_BROKEN_PIPE, and any failure ends it too.
                    if (ok == 0) 0 else got.value.toInt()
                }
                if (count <= 0) return
                take(buffer, count)
            }
        } finally {
            CloseHandle(handle)
        }
    }

    /** Writes all of [bytes] to [handle]; false when the other end is gone. */
    @OptIn(ExperimentalForeignApi::class)
    fun writeAll(handle: HANDLE, bytes: ByteArray): Boolean = memScoped {
        var written = 0
        val count = alloc<UIntVar>()
        while (written < bytes.size) {
            val ok = bytes.usePinned { WriteFile(handle, it.addressOf(written), (bytes.size - written).convert(), count.ptr, null) }
            if (ok == 0) return false
            written += count.value.toInt()
        }
        true
    }

    val INVALID_ATTRIBUTES: UInt = 0xFFFFFFFFu
}

/** Whether a handle is INVALID_HANDLE_VALUE, which some calls answer instead of null. */
@OptIn(ExperimentalForeignApi::class)
internal fun COpaquePointer.isInvalid(): Boolean = rawValue.toLong() == -1L
