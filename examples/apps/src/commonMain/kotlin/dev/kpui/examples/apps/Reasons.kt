package dev.kpui.examples.apps

import dev.kpui.examples.platform.IOException

/**
 * Why [failure] happened, in a sentence or two for whoever uses the app: what is wrong and, where
 * there is something to do about it, what. The systems' own texts name paths and error numbers
 * ("open failed: ENOSPC (No space left on device)"); the usual ones are recognized here, in the
 * failure or in what caused it. Of any other the text is kept in brackets, which says little to
 * most people but goes along when they report it.
 *
 * It is a whole sentence of its own, to stand after what did not work:
 * `"${file.name} could not be read. ${reasonOf(e)}"`.
 */
fun reasonOf(failure: Throwable): String {
    var cause: Throwable? = failure
    var depth = 0
    while (cause != null && depth++ < 8) {
        if (cause is SaidException) return cause.words
        known(cause)?.let { return it }
        cause = cause.cause
    }
    val said = failure.message?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() } ?: failure::class.simpleName ?: "no reason given"
    return "Something unexpected went wrong ($said)."
}

/**
 * How long a passing message with [words] stays, at least [atLeast] milliseconds: what went wrong
 * and what to do about it takes longer to read than "3 files copied".
 */
internal fun readingMillis(words: String, atLeast: Long): Long = maxOf(atLeast, words.length * 70L)

/** A failure whose [message] the app wrote itself, for the user: [reasonOf] says just that. */
class SaidException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    internal val words: String = if (message.last() in ".!?") message else "$message."
}

// What Linux and Android call their errors: "ENOSPC" in "open failed: ENOSPC (No space left on device)".
private val ERROR_NAME = Regex("""\bE[A-Z]{2,}\b""")

private fun known(failure: Throwable): String? {
    val text = failure.message.orEmpty()
    val kind = failure::class.simpleName.orEmpty()
    val names = ERROR_NAME.findAll(text).mapTo(HashSet()) { it.value }
    fun says(vararg parts: String) = parts.any { it in names || ' ' in it && text.contains(it, ignoreCase = true) }
    return when {
        // The name comes on Android, its text on Linux, a sentence on Windows.
        says("ENOSPC", "EDQUOT", "No space left", "not enough space on the disk", "Disk quota exceeded", "database or disk is full") ->
            "There is not enough free space. Delete something you no longer need and try again."
        says("EROFS", "Read-only file system") -> "Nothing can be saved in this place. Choose another folder."
        says("EACCES", "EPERM", "Permission denied", "Permission Denial", "Operation not permitted", "Access is denied") ||
            kind == "SecurityException" || kind == "AccessDeniedException" ->
            "The app is not allowed in there. Choose the file or folder again, or another one."
        says("EIO", "Input/output error", "ENODEV", "No such device") ->
            "The storage does not answer. If it is a memory card or a USB stick, take it out and put it in again."
        says("ENOENT", "No such file") || kind == "FileNotFoundException" || kind == "NoSuchFileException" ->
            "It is no longer there. It may have been moved or deleted."
        kind == "UnknownHostException" || kind == "NoRouteToHostException" ||
            says("Unable to resolve host", "ENETUNREACH", "Network is unreachable", "EHOSTUNREACH") ->
            "There is no internet connection. Check the Wi-Fi or mobile data and try again."
        kind == "SocketTimeoutException" || kind == "ConnectException" || says("ETIMEDOUT", "ECONNREFUSED", "ECONNRESET", "timed out") ->
            "The other side does not answer. Check the internet connection, or try again later."
        // SQLite's words, of a file that is something else, and of one that was cut short.
        says("file is not a database") -> "It is not a database, or it is locked with a password."
        says("database disk image is malformed") -> "The file is damaged."
        kind == "OutOfMemoryError" -> "It is too large for this device."
        else -> null
    }
}
