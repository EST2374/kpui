package dev.kpui.shell

import kotlinx.cinterop.*
import platform.linux.sockaddr_un
import platform.linux.statvfs
import platform.posix.*

/** The first line of a small file such as those of /sys and /proc; null where there is none. */
internal fun firstLine(path: String): String? = readText(path)?.lineSequence()?.firstOrNull()?.trim()

internal fun readText(path: String): String? = readBytes(path)?.decodeToString()

internal fun readBytes(path: String): ByteArray? {
    val file = fopen(path, "rbe") ?: return null
    try {
        return drain(file)
    } finally {
        fclose(file)
    }
}

private fun drain(file: CPointer<FILE>): ByteArray {
    val chunks = ArrayList<ByteArray>()
    val buffer = ByteArray(65536)
    while (true) {
        val read = buffer.usePinned { fread(it.addressOf(0), 1.convert(), buffer.size.convert(), file) }.toInt()
        if (read <= 0) break
        chunks.add(buffer.copyOf(read))
    }
    val all = ByteArray(chunks.sumOf { it.size })
    var at = 0
    for (chunk in chunks) { chunk.copyInto(all, at); at += chunk.size }
    return all
}

/** What [command] prints; null if it cannot run or fails. Blocks: not for the UI thread. */
internal fun output(command: String): String? {
    val pipe = popen("{ $command\n} 2>/dev/null", "re") ?: return null
    val text = drain(pipe).decodeToString()
    return text.takeIf { pclose(pipe) == 0 }
}

internal fun listFiles(directory: String): List<String> {
    val dir = opendir(directory) ?: return emptyList()
    val names = ArrayList<String>()
    while (true) {
        val name = (readdir(dir) ?: break).pointed.d_name.toKString()
        if (name != "." && name != "..") names.add(name)
    }
    closedir(dir)
    return names
}

/** Where the symbolic link [path] leads; null for anything else. */
internal fun linkTarget(path: String): String? = memScoped {
    val target = allocArray<ByteVar>(512)
    val length = readlink(path, target, 511u).toInt()
    if (length <= 0) null else target.readBytes(length).decodeToString()
}

/** When the file [path] was last written, in nanoseconds, and its size: what tells that it is still the same one. Null where there is none. */
internal fun stampOf(path: String): Pair<Long, Long>? = memScoped {
    val found = alloc<stat>()
    if (stat(path, found.ptr) != 0) null else found.st_mtim.tv_sec * 1_000_000_000L + found.st_mtim.tv_nsec to found.st_size
}

/** A Unix socket connected to [path], or -1. */
internal fun connectTo(path: String): Int = memScoped {
    val fd = socket(AF_UNIX, SOCK_STREAM or O_CLOEXEC, 0)
    if (fd < 0) return -1
    val address = alloc<sockaddr_un>()
    memset(address.ptr, 0, sizeOf<sockaddr_un>().convert())
    address.sun_family = AF_UNIX.convert()
    val bytes = path.encodeToByteArray()
    // sun_path holds 108 bytes with the zero at its end.
    if (bytes.size >= 108) { close(fd); return -1 }
    for (i in bytes.indices) address.sun_path[i] = bytes[i]
    if (connect(fd, address.ptr.reinterpret(), sizeOf<sockaddr_un>().convert()) != 0) { close(fd); return -1 }
    fd
}

/** Reads what is there from [fd], waiting for the first of it; null at its end. */
internal fun receive(fd: Int, buffer: ByteArray): ByteArray? {
    var count: Int
    // A signal that comes meanwhile is not the end.
    do count = buffer.usePinned { read(fd, it.addressOf(0), buffer.size.convert()) }.toInt() while (count < 0 && errno == EINTR)
    return if (count <= 0) null else buffer.copyOf(count)
}

/** [text] as one word of a shell's command line, whatever is in it. */
internal fun quote(text: String): String = "'" + text.replace("'", "'\\''").replace("\u0000", "") + "'"

/** Gives [input] to [command] and tells whether it worked. Blocks. */
internal fun feed(command: String, input: ByteArray): Boolean {
    val pipe = popen("$command >/dev/null 2>&1", "we") ?: return false
    if (input.isNotEmpty()) input.usePinned { fwrite(it.addressOf(0), 1.convert(), input.size.convert(), pipe) }
    return pclose(pipe) == 0
}

/** Runs [command] and gives each piece of what it prints that ends with [end]; returns its exit code when it ends. */
internal fun follow(command: String, end: Byte, onPiece: (ByteArray) -> Unit): Int {
    val pipe = popen("$command 2>/dev/null", "re") ?: return -1
    val piece = ArrayList<Byte>()
    while (true) {
        val next = fgetc(pipe)
        if (next == EOF) break
        if (next.toByte() == end) { onPiece(piece.toByteArray()); piece.clear() } else piece.add(next.toByte())
    }
    // The exit code is the status' second byte.
    return pclose(pipe) shr 8 and 0xff
}

/**
 * Calls [onChange] whenever the kernel says one of the files [paths] changed, as it does for a
 * few in /sys (a backlight's `actual_brightness`); returns at once if none of them can be opened.
 */
internal fun followFiles(paths: List<String>, onChange: () -> Unit) {
    val files = paths.map { open(it, O_RDONLY or O_CLOEXEC) }.filter { it >= 0 }
    if (files.isEmpty()) return
    val buffer = ByteArray(64)
    memScoped {
        val polled = allocArray<pollfd>(files.size)
        while (true) {
            for ((index, file) in files.withIndex()) {
                // Reading it from its start is what makes the kernel tell of the next change.
                lseek(file, 0, SEEK_SET)
                buffer.usePinned { read(file, it.addressOf(0), buffer.size.convert()) }
                polled[index].fd = file
                polled[index].events = POLLPRI.convert()
                polled[index].revents = 0
            }
            if (poll(polled, files.size.convert(), -1) < 0 && errno != EINTR) break
            onChange()
        }
    }
    for (file in files) close(file)
}

/** Writes a file so that it is either the old or the new one, never half of it. Only the user can read it. */
internal fun writeText(path: String, text: String): Boolean {
    val whole = "$path.new"
    val fd = open(whole, O_WRONLY or O_CREAT or O_TRUNC or O_CLOEXEC, 0x180 /* 0600 */)
    if (fd < 0) return false
    val bytes = text.encodeToByteArray()
    val written = if (bytes.isEmpty()) 0 else bytes.usePinned { write(fd, it.addressOf(0), bytes.size.convert()) }.toInt()
    close(fd)
    return written == bytes.size && rename(whole, path) == 0
}

/** Adds [text] to the end of a file that only the user can read, and makes the file where there is none. */
internal fun appendText(path: String, text: String): Boolean {
    val fd = open(path, O_WRONLY or O_CREAT or O_APPEND or O_CLOEXEC, 0x180 /* 0600 */)
    if (fd < 0) return false
    val bytes = text.encodeToByteArray()
    val written = if (bytes.isEmpty()) 0 else bytes.usePinned { write(fd, it.addressOf(0), bytes.size.convert()) }.toInt()
    close(fd)
    return written == bytes.size
}

internal fun exists(path: String): Boolean = access(path, F_OK) == 0

/** Makes [path] with everything above it. */
internal fun makeDirectories(path: String) {
    for ((index, char) in path.withIndex()) if (char == '/' && index > 0) mkdir(path.substring(0, index), 0x1C0u /* 0700 */)
    mkdir(path, 0x1C0u)
}

/** The bytes in use and in all of the disk [path] is on, as `df` counts them. */
internal fun usedAndSize(path: String): Pair<Double, Double>? = memScoped {
    val disk = alloc<statvfs>()
    if (statvfs(path, disk.ptr) != 0) return null
    val block = disk.f_frsize.toDouble()
    (disk.f_blocks - disk.f_bfree).toDouble() * block to disk.f_blocks.toDouble() * block
}

internal fun environment(name: String): String? = getenv(name)?.toKString()?.takeIf { it.isNotEmpty() }

/** Where the shell writes down what failed without ending it, see [Faults]: a file to look into or to send along. */
internal val faultsFile: String get() = (environment("XDG_STATE_HOME") ?: "${environment("HOME").orEmpty()}/.local/state") + "/kpui-shell/faults.log"

/**
 * The program's [Faults]: each is printed, for whoever started the shell from a terminal, and
 * kept in [faultsFile].
 */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
internal val faults = Faults(giveUp = { terminateWithUnhandledException(it) }) { report ->
    println(report)
    fflush(stdout)
    keepFault(faultsFile, report)
}

/** Adds [report] to [file] with the time, in seconds since 1970. A file that grew past [most] characters over many runs loses its older half first. */
internal fun keepFault(file: String, report: String, most: Int = 200_000) {
    makeDirectories(file.substringBeforeLast('/'))
    readText(file)?.takeIf { it.length > most }?.let { writeText(file, it.takeLast(most / 2).substringAfter('\n')) }
    appendText(file, "${time(null)} $report\n")
}
