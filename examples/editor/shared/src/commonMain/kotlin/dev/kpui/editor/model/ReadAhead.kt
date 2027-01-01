package dev.kpui.editor.model

import dev.kpui.editor.pdf.Pdfs
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What an editor needs of a file to show it: its [name], its [text], and the [style] its `.editorconfig` files ask for. */
class FileAhead(val name: String, val text: FileText, val style: FileStyle)

/**
 * The files of [fs], of which those at [paths] are read from the moment this is made. A program
 * that knows at its start which files it will show makes one before its window: the window
 * takes longer to come up than the files take to read, so its first picture shows the text,
 * where it would show an empty editor and the text only in the one after.
 *
 * What was read is given out once, to the first who asks with [take] or [readRope], and only
 * within [KEPT_MILLIS]: a file can change, and a text that nobody asked for is not kept. Every
 * other read, and everything else, is [fs]'s own. Pictures and PDFs are left alone, since they
 * are not opened as text, and no more than [MOST] files are begun.
 */
class ReadAhead(
    private val fs: ProjectFs,
    paths: List<String>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob()),
) : ProjectFs by fs {
    private val lock = Mutex()

    // What is being read, until it is asked for or too old. `null` is a file that could not be
    // read: who opens it reads it again and is told why.
    private val begun = HashMap<String, Deferred<FileAhead?>>()

    init {
        for (path in paths.distinct().filter(::isText).take(MOST)) {
            begun[path] = scope.async(fs.readsOn) {
                try {
                    // One after the other: a failure in either is this file's alone, and the
                    // style's few small files are read long before a large text is.
                    val style = EditorConfig.styleOf(fs, path)
                    FileAhead(fs.displayName(path), fs.readRope(path), style)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    null
                }
            }
        }
        if (begun.isNotEmpty()) scope.launch {
            delay(KEPT_MILLIS)
            lock.withLock { begun.clear() }
        }
    }

    override val ahead: ReadAhead get() = this

    /** Whether the file at [path] was read ahead, is there as a text, and has not been given out: [take] has it. */
    fun isRead(path: String): Boolean = peek(path, remove = false) != null

    /**
     * The file at [path] as it was read ahead, without waiting; `null` where it was not, is not
     * read to its end yet, could not be read, or has been given out. On the UI thread, which
     * cannot wait: one that is still being read is left to [readRope].
     */
    fun take(path: String): FileAhead? = peek(path, remove = true)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun peek(path: String, remove: Boolean): FileAhead? {
        // Held only for a look into the map: who does not get it reads the file as usual.
        if (!lock.tryLock()) return null
        try {
            val reading = begun[path] ?: return null
            if (!reading.isCompleted || reading.isCancelled) return null
            if (remove) begun.remove(path)
            return reading.getCompleted()
        } finally {
            lock.unlock()
        }
    }

    override suspend fun readRope(path: String): FileText {
        val reading = lock.withLock { begun.remove(path) } ?: return fs.readRope(path)
        return reading.await()?.text ?: fs.readRope(path)
    }

    /** Waits until everything begun is read, for a program that can wait and for tests. */
    suspend fun join() {
        lock.withLock { begun.values.toList() }.joinAll()
    }

    private fun isText(path: String): Boolean {
        val name = PathText.name(path)
        return !PictureFile.isPicture(name) && !Pdfs.canRead(name)
    }

    companion object {
        /** How long a text that was read ahead is kept for the one who asks for it. */
        const val KEPT_MILLIS: Long = 10_000

        /** How many files are begun at most: a project can have left a hundred tabs open. */
        const val MOST: Int = 32
    }
}
