package dev.kpui.examples.apps.files

import dev.kpui.ImageRequest
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.platform.IOException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** What a file is, by its name: what the list draws for it and which category it is in. */
enum class FileKind(val label: String) {
    Folder("Folders"),
    Image("Images"),
    Video("Videos"),
    Audio("Audio"),
    Document("Documents"),
    Archive("Archives"),
    Apk("APK files"),
    Other("Other files");

    companion object {
        private val byExtension: Map<String, FileKind> = buildMap {
            for (e in listOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg", "dng", "avif")) put(e, Image)
            for (e in listOf("mp4", "mkv", "webm", "mov", "3gp", "avi", "m4v")) put(e, Video)
            for (e in listOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "amr", "mid")) put(e, Audio)
            for (e in listOf("pdf", "txt", "md", "doc", "docx", "odt", "rtf", "xls", "xlsx", "ods", "csv", "ppt", "pptx", "odp", "epub", "html", "json", "xml", "kt", "java", "py")) put(e, Document)
            for (e in listOf("zip", "rar", "7z", "tar", "gz", "tgz", "xz", "bz2")) put(e, Archive)
            put("apk", Apk)
            put("apks", Apk)
            put("xapk", Apk)
        }

        /** The kind of a file called [name]. */
        fun of(name: String): FileKind = byExtension[name.substringAfterLast('.', "").lowercase()] ?: Other
    }
}

/**
 * A file or folder as the app shows it: [path] is its place from the storage's root, with `/`
 * between folders (`Download/report.pdf`); the root itself is `""`. [size] is in bytes, for a
 * folder the number of entries in it; [modified] in milliseconds, 0 where the system does not say.
 */
data class FileItem(
    val path: String,
    val folder: Boolean,
    val size: Long,
    val modified: Long,
) {
    /** The last part of [path]. */
    val name: String get() = path.substringAfterLast('/')

    /** The folder it is in, `""` at the root. */
    val parent: String get() = path.substringBeforeLast('/', "")

    /** What it is. */
    val kind: FileKind get() = if (folder) FileKind.Folder else FileKind.of(name)

    /** Whether its name starts with a dot, which file managers hide. */
    val hidden: Boolean get() = name.startsWith(".")
}

/** A file in the trash: where it was ([from]) and when it went there ([trashed]). */
data class TrashedFile(val id: String, val from: String, val folder: Boolean, val size: Long, val trashed: Long) {
    /** The name it had. */
    val name: String get() = from.substringAfterLast('/')
}

/** What a folder holds, all the way down: its [files] and their [bytes]. */
data class FolderSize(val files: Int, val bytes: Long)

/** Room on the storage, in bytes. */
data class Space(val total: Long, val free: Long) {
    /** What is used. */
    val used: Long get() = (total - free).coerceAtLeast(0)
}

/**
 * The phone's storage, as the files app sees it (APPS-ROADMAP.md, W4). Paths are relative to its
 * root. Everything suspends and runs off the UI thread; what fails throws an [IOException] with a
 * message for the user.
 */
interface FileSource {
    /** What the storage is called: "Internal storage". */
    val name: String

    /**
     * Whether the files are made up for a demo ([SampleFiles]): names and sizes with nothing in
     * them. The app then opens none of them in another program, which could only fail on an
     * empty file, or start it.
     */
    val madeUp: Boolean get() = false

    /** Whether the files can only be looked at: the app then offers nothing that would change them. */
    val readOnly: Boolean get() = false

    /** The folder that downloads go to, or `null` where the storage has none. */
    val downloads: String? get() = "Download"

    /** The entries of the folder [path]; hidden ones too, the app filters them. */
    suspend fun list(path: String): List<FileItem>

    /**
     * Every file of the storage, for the categories, the recent files and the search; the
     * system's index where there is one, else a walk through the folders. Hidden folders and the
     * trash are left out.
     */
    suspend fun all(): List<FileItem>

    /** How much room there is, or `null` where the system does not say. */
    suspend fun space(): Space?

    /**
     * What the folder [path] holds with everything in its folders, for its details. A big
     * folder takes a while; the walk stops when the caller is cancelled.
     */
    suspend fun measure(path: String): FolderSize {
        var files = 0
        var bytes = 0L
        val stack = ArrayDeque<String>()
        stack.add(path)
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            for (item in list(stack.removeLast())) {
                if (item.folder) stack.add(item.path) else {
                    files++
                    bytes += item.size
                }
            }
        }
        return FolderSize(files, bytes)
    }

    /**
     * A picture of [item] for its row and its card, as Samsung's My Files shows one: the photo
     * itself, a video's frame; `null` where the file has none (the kind's icon stands then).
     */
    fun preview(item: FileItem): ImageRequest? = null

    /** Makes the folder [name] in [parent] and returns its path. */
    suspend fun makeFolder(parent: String, name: String): String

    /** Renames [path] to [name] in the same folder and returns the new path. */
    suspend fun rename(path: String, name: String): String

    /**
     * Copies or moves (when [move]) [path] into the folder [into]; a name taken there gets a
     * number (`photo (2).jpg`). Returns the new path.
     */
    suspend fun transfer(path: String, into: String, move: Boolean): String

    /**
     * Packs [paths], folders with all they hold, into the zip file [name] in the folder [into];
     * a name taken there gets a number. Returns the zip's path.
     */
    suspend fun compress(paths: List<String>, into: String, name: String): String = throw SaidException("Cannot make zip files here")

    /**
     * Unpacks the zip file [path] into a new folder beside it, named as the zip without
     * `.zip`, and returns the folder's path. An entry that would land outside it is refused.
     */
    suspend fun extract(path: String): String = throw SaidException("Cannot open zip files here")

    /** Moves [path] to the trash, as it was at [now]. */
    suspend fun trash(path: String, now: Long): TrashedFile

    /** What is in the trash, the latest first. */
    suspend fun trashed(): List<TrashedFile>

    /** Puts [file] back where it was (with a number when that name is taken now); returns its path. */
    suspend fun restore(file: TrashedFile): String

    /** Deletes [file] from the trash for good. */
    suspend fun deleteForever(file: TrashedFile)
}

/**
 * Whether a desktop that is asked to open a file called [name] would start it instead of showing
 * it: a program, an installer, a script. A file manager that hands every tapped file to the system
 * (`Desktop.open`, `xdg-open`) must leave these out, or a tap runs what was only looked at; an
 * `.apk` is among them, since a desktop that knows no Android takes the archive for a Java
 * program. A file of no known kind counts when the disk marks it as a program ([marked]).
 */
fun startsWhenOpened(name: String, marked: Boolean): Boolean {
    val extension = name.substringAfterLast('.', "").lowercase()
    if (extension in STARTED) return true
    if (FileKind.of(name) == FileKind.Apk) return true
    // Not by the mark alone: on a FAT or NTFS disk every photo carries it.
    return FileKind.of(name) == FileKind.Other && marked
}

private val STARTED = setOf(
    "jar", "sh", "bash", "zsh", "fish", "run", "bin", "appimage", "desktop", "exe", "msi", "bat", "cmd", "com",
    "ps1", "vbs", "scr", "lnk", "command", "app", "deb", "rpm", "flatpakref",
)

/**
 * The trash's folder at a storage's root, for a [FileSource] on a folder of a disk: each file
 * keeps its content there under an id, with a line of text beside it that says where it came from.
 */
const val TRASH_FOLDER = ".kpui-trash"

/**
 * What a made-up phone storage holds, for the desktop, the tests and the screenshots: the folders
 * a phone has, with pictures, downloads and documents in them. A [FileSource] on a disk writes
 * them empty but with their sizes (sparse), so that nothing large is written.
 */
object MadeUpFiles {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    /** A file at [path] of [size] bytes that was last changed [age] milliseconds ago. */
    class Entry(val path: String, val size: Long, val age: Long)

    /** The files, with the folders they are in. */
    val files: List<Entry> = listOf(
        Entry("DCIM/Camera/20261206_101512.jpg", 3_412_000, 2 * HOUR),
        Entry("DCIM/Camera/20261205_183044.jpg", 2_980_000, DAY + 5 * HOUR),
        Entry("DCIM/Camera/20261201_090210.mp4", 48_200_000, 5 * DAY),
        Entry("DCIM/Screenshots/Screenshot_20261204_221501.png", 812_000, 2 * DAY),
        Entry("Download/Rechnung_2026-11.pdf", 184_000, 3 * HOUR),
        Entry("Download/train-tickets.pdf", 96_000, 4 * DAY),
        Entry("Download/kpui-gallery.apk", 21_400_000, 9 * DAY),
        Entry("Download/holiday-photos.zip", 154_000_000, 12 * DAY),
        Entry("Documents/Lebenslauf.docx", 42_000, 30 * DAY),
        Entry("Documents/Budget 2027.xlsx", 28_000, 6 * DAY),
        Entry("Documents/Notes/garden.md", 2_100, 8 * DAY),
        Entry("Music/Morning Walk.mp3", 6_200_000, 40 * DAY),
        Entry("Music/Recordings/Voice 001.m4a", 1_150_000, 3 * DAY),
        Entry("Pictures/Wallpapers/Lake.jpg", 1_900_000, 60 * DAY),
        Entry("Movies/.thumbnails/1.jpg", 12_000, 60 * DAY),
    )

    /** The folders with nothing in them. */
    val emptyFolders: List<String> = listOf("Alarms", "Android/data", "Podcasts", "Ringtones")

    /** How old a folder with nothing in it is, in milliseconds; the others take the time of what was last put in them, as on a phone. */
    const val EMPTY_FOLDER_AGE: Long = 90 * DAY
}
