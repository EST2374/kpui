package dev.kpui.editor.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * How many files of a project are read at a time: a disk answers several at once, and so does a
 * computer that a phone asks.
 */
internal const val FILES_AT_ONCE = 8

/**
 * What [work] makes of each file, in the order of the files, where many are to be read and looked
 * through. Several are at a time, so [work] is called from several threads where the caller's
 * dispatcher has them: it changes nothing that they share. A file that cannot be read, or that
 * [work] fails for, gives `null`; cancelling is looked for between files.
 */
internal suspend fun <T : Any> List<FileIndex.File>.readAtOnce(work: suspend (FileIndex.File) -> T?): List<T?> {
    val files = this
    val out = ArrayList<T?>(files.size)
    repeat(files.size) { out.add(null) }
    val lock = Mutex()
    var next = 0
    coroutineScope {
        // Awaited, so that a read that was cancelled by itself cancels the whole.
        List(minOf(FILES_AT_ONCE, files.size)) {
            async {
                while (true) {
                    val at = lock.withLock { if (next < files.size) next++ else -1 }
                    if (at < 0) break
                    currentCoroutineContext().ensureActive()
                    val made = try {
                        work(files[at])
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        null
                    } ?: continue
                    lock.withLock { out[at] = made }
                }
            }
        }.awaitAll()
    }
    return out
}
