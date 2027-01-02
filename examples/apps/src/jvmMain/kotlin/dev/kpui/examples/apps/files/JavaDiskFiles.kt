// The files app's storage on the JVM, on Android and in the page of a browser, which compiles this
// over classes of its own by Java's names: [DiskFiles] with Java's files and zip files under it.
package dev.kpui.examples.apps.files

import dev.kpui.ImageRequest
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.platform.JavaFolder
import dev.kpui.examples.platform.OpenFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Whether a desktop that is asked to open [file] would start it instead of showing it
 * ([startsWhenOpened] by its name), with what the disk says of it.
 */
fun startsWhenOpened(file: File): Boolean = startsWhenOpened(file.name, marked = !WINDOWS && file.isFile && file.canExecute())

// There the mark says nothing: every file that can be read "can be executed".
private val WINDOWS = System.getProperty("os.name").orEmpty().startsWith("Windows")

/** [DiskFiles] on the folder [root]. */
fun DiskFiles(
    root: File,
    name: String = "Internal storage",
    /** Where the disk is read and written; a test's `settle()` waits for it. */
    io: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Makes the picture of a file of a [FileKind]: the host's, which decodes it as its platform
     * does (`ContentImage` on Android, `FileImage` on the desktop). Called for pictures and
     * videos only.
     */
    pictures: ((File, FileKind) -> ImageRequest?)? = null,
    madeUp: Boolean = false,
    /** How many bytes can still be written on the disk that the folder given is on. */
    room: (File) -> Long = { it.usableSpace },
    /** The most files and folders a zip may hold to be unpacked. */
    mostEntries: Int = 100_000,
): DiskFiles = DiskFiles(
    JavaFolder(root),
    JavaZips(root),
    name,
    madeUp,
    io,
    // Apps' private data is no user's file.
    apart = "Android",
    pictures = pictures?.let { make -> { item -> make(File(root, item.path), item.kind) } },
    room = { room(File(root, it)) },
    mostEntries = mostEntries,
)

/** Java's zip files, in the folder [root] of a [DiskFiles]. */
class JavaZips(private val root: File) : Zips {
    override fun create(path: String): ZipTarget = object : ZipTarget {
        private val out = ZipOutputStream(File(root, path).outputStream().buffered())
        private val piece = ByteArray(PIECE)
        private var open = true

        override fun folder(name: String, modified: Long?) {
            out.putNextEntry(entry("$name/", modified))
            out.closeEntry()
        }

        override fun file(name: String, modified: Long?, content: OpenFile, step: () -> Unit) {
            out.putNextEntry(entry(name, modified))
            var at = 0L
            while (true) {
                step()
                val count = content.read(at, piece)
                if (count == 0) break
                out.write(piece, 0, count)
                at += count
            }
            out.closeEntry()
        }

        private fun entry(name: String, modified: Long?) = ZipEntry(name).apply { if (modified != null) time = modified }

        override fun finish() {
            open = false
            out.close()
        }

        override fun close() {
            // One that is given up has nothing more to say.
            if (open) runCatching { out.close() }
        }
    }

    override fun open(path: String): ZipSource = object : ZipSource {
        private val archive = File(root, path)
        private val zip = ZipInputStream(archive.inputStream().buffered())
        private val piece = ByteArray(PIECE)
        private var entries = 0

        // Java goes through a zip from its start, and the list of all is at the end.
        override val count: Long? get() = null
        override val size: Double? get() = null

        override fun next(): ZipPart? {
            val entry = read { zip.nextEntry }
            if (entry == null) {
                wasWhole()
                return null
            }
            entries++
            return ZipPart(entry.name, entry.time.takeIf { it > 0 })
        }

        override fun content(piece: (bytes: ByteArray, count: Int) -> Unit) {
            while (true) {
                val count = read { zip.read(this.piece, 0, PIECE) }
                if (count < 0) break
                piece(this.piece, count)
            }
        }

        private fun wasWhole() {
            // A file that is no zip reads as one without entries.
            if (entries == 0) throw ZipTrouble.notAZip(archive.name)
            // Where a piece is missing between two files, the reading ends there as if that were all.
            val held = entriesSaid(archive) ?: throw ZipTrouble.cutShort(archive.name)
            if (held != MANY_ENTRIES && entries < held) throw ZipTrouble.damaged(archive.name)
        }

        private fun <T> read(work: () -> T): T = try {
            work()
        } catch (e: Exception) {
            throw zipTrouble(archive.name, e) { entriesSaid(archive) != null } ?: e
        }

        override fun close() = zip.close()
    }

    // How many files and folders [archive] says it holds, in the record that closes a zip, behind
    // which only a comment may stand; `null` without that record, as in a zip that was cut short.
    private fun entriesSaid(archive: File): Int? = RandomAccessFile(archive, "r").use { file ->
        val tail = ByteArray(minOf(file.length(), END_RECORD + 0xFFFFL).toInt())
        file.seek(file.length() - tail.size)
        file.readFully(tail)
        fun at(i: Int) = tail[i].toInt() and 0xFF
        val start = (tail.size - END_RECORD downTo 0).firstOrNull { at(it) == 'P'.code && at(it + 1) == 'K'.code && at(it + 2) == 5 && at(it + 3) == 6 }
        start?.let { at(it + 10) or (at(it + 11) shl 8) }
    }

    private companion object {
        const val PIECE = 1 shl 16

        // How long the record at a zip's end is without its comment, and what it says instead of a
        // number of files that it has no room for.
        const val END_RECORD = 22
        const val MANY_ENTRIES = 0xFFFF
    }
}

/**
 * What is wrong with the zip file [name] ([ZipTrouble]), after reading it ended in [failure];
 * `null` where that is not the zip's fault but, say, the storage's. [whole] tells whether the zip
 * has its end. Java and Android have texts of their own for these, which name streams and headers.
 */
internal fun zipTrouble(name: String, failure: Exception, whole: () -> Boolean): SaidException? {
    val said = failure.message.orEmpty()
    return when {
        failure is SaidException -> null
        // Android refuses such a name itself, before the app sees it.
        said.startsWith("Invalid zip entry path") -> ZipTrouble.leadsOutside(name, failure)
        failure is ZipException && "encrypted" in said -> ZipTrouble.locked(name, failure)
        failure is ZipException && ("compression method" in said || "EXT descriptor" in said) -> ZipTrouble.unknownPacking(name, failure)
        failure is ZipException || failure is EOFException -> if (whole()) ZipTrouble.damaged(name, failure) else ZipTrouble.cutShort(name, failure)
        failure is IOException -> null
        else -> ZipTrouble.notAZip(name, failure)
    }
}

/**
 * A made-up phone storage for the desktop, the tests and the screenshots, dated around [now]:
 * the folders a phone has, with pictures, downloads and documents in them. The files are empty
 * but have their sizes (sparse), so that nothing large is written.
 */
object SampleFiles {
    /** Writes the samples ([MadeUpFiles]) into [root], which should be empty. */
    fun create(root: File, now: Long) = DiskFiles(root).writeSamples(now)
}
