package dev.kpui

/**
 * A file the user picked or another app shared to the app: its [name], its [size] and its
 * [type] where the platform knows them, and a way to read it:
 *
 * ```
 * launch {
 *     val files = window.pickFiles(types = listOf("application/pdf"), multiple = true)
 *     for (file in files) send(file.name, file.type, file.read())
 * }
 * ```
 *
 * [read] does its work off the UI thread itself, as [ImageRequest.load] does, and reads the
 * file whole: a picture or a document costs its size in memory. A platform that cannot tell a
 * file's size or type answers `null` for it.
 */
class PickedFile(val name: String, val size: Long?, val type: String? = null, private val readBytes: suspend () -> ByteArray) {
    /** The file's bytes. */
    suspend fun read(): ByteArray = readBytes()

    override fun toString(): String = "PickedFile($name, $size, $type)"
}

/** What a [PickFilesRequest] was answered with: the files picked, in the order shown. */
class PickFilesAnswer(val files: List<PickedFile>) {
    override fun toString(): String = "PickFilesAnswer($files)"

    internal companion object {
        val None = PickFilesAnswer(emptyList())
    }
}

/**
 * Asks the user for files: Android's document picker (`ACTION_OPEN_DOCUMENT`), the desktop's
 * file dialog, the native host's SDL one, the browser's (which opens only shortly after a press or
 * a key of the user's). [types] are MIME types the files must match
 * (`image/…` for a group such as the pictures', `application/pdf` for one kind; every kind
 * where it is empty), [multiple] whether more than one may be picked. The answer is empty when
 * the user cancelled, or where the platform has no picker. Asked with [Window.pickFiles],
 * which suspends until the picker is done.
 */
class PickFilesRequest(val types: List<String> = emptyList(), val multiple: Boolean = false) : PlatformRequest<PickFilesAnswer>() {
    override val fallback: PickFilesAnswer get() = PickFilesAnswer.None

    override fun toString(): String = "PickFilesRequest($types, multiple=$multiple)"
}

/**
 * A file the app hands to other apps: its [name], its [type] (a MIME type, `null` where it has
 * none) and a way to read it. Made from bytes, or from a [PickedFile], whose bytes are read
 * only when the share asks for them:
 *
 * ```
 * window.shareFiles(listOf(SharedFile("report.pdf", "application/pdf", pdfBytes)), "The report")
 * ```
 */
class SharedFile(val name: String, val type: String? = null, private val readBytes: suspend () -> ByteArray) {
    constructor(name: String, type: String? = null, bytes: ByteArray) : this(name, type, { bytes })

    constructor(source: PickedFile, type: String? = null) : this(source.name, type ?: source.type, source::read)

    /** The file's bytes, read when the platform's share needs them. */
    suspend fun read(): ByteArray = readBytes()

    override fun toString(): String = "SharedFile($name, $type)"
}

/**
 * Offers [files] to other apps, with [subject] where they take one. A browser that shares no
 * files of that kind downloads them. Where the platform has no
 * way to share (the desktop, the native hosts), nothing happens, as [fallback] answers. Asked
 * with [Window.shareFiles], which suspends until the share sheet was shown. [files] is not
 * empty.
 */
class ShareFilesRequest(val files: List<SharedFile>, val subject: String? = null) : PlatformRequest<Unit>() {
    init {
        require(files.isNotEmpty()) { "Nothing to share: a share needs at least one file" }
    }

    override val fallback: Unit get() = Unit

    override fun toString(): String = "ShareFilesRequest($files, subject=$subject)"
}

/**
 * Asks the user for files ([PickFilesRequest]) and suspends until the picker is done; the
 * answer is the files picked, empty when none were:
 *
 * ```
 * launch {
 *     val file = window.pickFiles(types = listOf("application/pdf")).firstOrNull() ?: return@launch
 *     open(file.name, file.read())
 * }
 * ```
 */
suspend fun Window.pickFiles(types: List<String> = emptyList(), multiple: Boolean = false): List<PickedFile> =
    ask(PickFilesRequest(types, multiple)).files

/**
 * Offers [files] to other apps ([ShareFilesRequest]); returns once the share sheet is shown
 * (Android answers when it opens, not when the user chose; a browser once it is closed), and at once where the platform has
 * no share sheet (the desktop, the native hosts), where nothing is shown.
 */
suspend fun Window.shareFiles(files: List<SharedFile>, subject: String? = null) {
    ask(ShareFilesRequest(files, subject))
}

/**
 * The file-name endings a file dialog filters [type] by (`png` and `jpg` for the image kinds),
 * or none where the type is unknown to the table, so the dialog shows every file instead of
 * wrongly hiding some. For the hosts that build a file dialog of their own (the JVM desktop's,
 * the native one); a host that asks the system's picker for types hands them over as they are.
 */
@InternalKpuiApi
fun knownExtensionsOf(type: String): List<String> = when (type) {
    "image/*" -> listOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "heic", "heif")
    "video/*" -> listOf("mp4", "webm", "mkv", "avi", "mov", "m4v")
    "audio/*" -> listOf("mp3", "wav", "ogg", "oga", "flac", "m4a", "aac", "opus")
    "text/*" -> listOf("txt", "md", "csv", "json", "xml", "html", "htm", "kt", "java", "py")
    "application/pdf" -> listOf("pdf")
    "application/zip" -> listOf("zip")
    "application/json" -> listOf("json")
    "application/xml", "text/xml" -> listOf("xml")
    "text/html" -> listOf("html", "htm")
    "text/markdown" -> listOf("md")
    "text/plain" -> listOf("txt")
    "text/csv" -> listOf("csv")
    else -> emptyList()
}

/**
 * What a file dialog calls the filter for [type] ("Images", "PDF"), taken from the type's own
 * words. For the hosts that build a file dialog of their own, beside [knownExtensionsOf].
 */
@InternalKpuiApi
fun filterNameOf(type: String): String = when (type) {
    "image/*" -> "Images"
    "video/*" -> "Videos"
    "audio/*" -> "Audio"
    "text/*" -> "Text"
    else -> type.substringAfterLast('/').uppercase()
}

/**
 * Runs [read], the reading of a file, off the UI thread where the platform has other threads
 * for it; the browser reads on its own, in the one thread there is.
 */
internal expect suspend fun <T> onReadThread(read: () -> T): T

/**
 * [name] without any folders before it, or "file" where nothing usable is left:
 * the name a host stages a shared file under, which may come from another app.
 */
internal fun safeName(name: String): String {
    val last = name.substringAfterLast('/').substringAfterLast('\\').trim()
    return if (last.isEmpty() || last == "." || last == "..") "file" else last
}

/** [name], or "name (2).ext" and on where [taken] has it already; adds what it answers to [taken]. */
internal fun uniqueName(name: String, taken: MutableSet<String>): String {
    if (taken.add(name)) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    var n = 2
    while (true) {
        val candidate = "${name.substring(0, dot)} ($n)${name.substring(dot)}"
        if (taken.add(candidate)) return candidate
        n++
    }
}
