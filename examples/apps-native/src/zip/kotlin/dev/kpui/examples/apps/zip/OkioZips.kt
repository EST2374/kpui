package dev.kpui.examples.apps.zip

import dev.kpui.examples.apps.files.ZipPart
import dev.kpui.examples.apps.files.ZipSource
import dev.kpui.examples.apps.files.ZipTarget
import dev.kpui.examples.apps.files.ZipTrouble
import dev.kpui.examples.apps.files.Zips
import dev.kpui.examples.platform.Disk
import dev.kpui.examples.platform.OpenFile
import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.systemZone

/** The zip files of the files app where there is no Java, on the [disk] it shows: written by [ZipWriter], read by [zipListed] and [unpack]. */
class OkioZips(private val disk: Disk, private val zone: Zone = systemZone) : Zips {
    override fun create(path: String): ZipTarget {
        val out = ZipWriter(disk.create(path), zone)
        return object : ZipTarget {
            override fun folder(name: String, modified: Long?) = out.folder(name, modified)
            override fun file(name: String, modified: Long?, content: OpenFile, step: () -> Unit) = out.file(name, modified, content, step)
            override fun finish() = out.finish()
            override fun close() = out.close()
        }
    }

    // All that the list at the zip's end tells of trouble is told here, before anything is unpacked.
    override fun open(path: String): ZipSource {
        val name = path.substringAfterLast('/')
        val file = disk.open(path)
        try {
            val end = zipEnd(file) ?: throw if (startsAsZip(file)) ZipTrouble.cutShort(name) else ZipTrouble.notAZip(name)
            // What only says zip is none, and one of nothing has nothing to show for it.
            if (end.entries == 0L) throw ZipTrouble.notAZip(name)
            return Source(name, file, end)
        } catch (e: ZipDamagedException) {
            file.close()
            throw ZipTrouble.damaged(name, e)
        } catch (e: Exception) {
            file.close()
            throw e
        }
    }

    private inner class Source(private val name: String, private val file: OpenFile, end: ZipEnd) : ZipSource {
        override val count: Long = end.entries

        // Read only when it is asked for, since a list may be too long to be read at all ([count]).
        private val entries by lazy {
            zipListed(file, end).also { all ->
                if (all.any { it.locked }) throw ZipTrouble.locked(name)
                if (all.any { !it.known }) throw ZipTrouble.unknownPacking(name)
            }
        }
        private var next = 0

        override val size: Double get() = telling { entries.sumOf { it.size.toDouble() } }

        override fun next(): ZipPart? = telling { entries.getOrNull(next) }?.let {
            next++
            ZipPart(it.name, it.modified(zone))
        }

        override fun content(piece: (bytes: ByteArray, count: Int) -> Unit) = telling { unpack(file, entries[next - 1], piece) }

        override fun close() = file.close()

        private fun <T> telling(work: () -> T): T = try {
            work()
        } catch (e: ZipDamagedException) {
            throw ZipTrouble.damaged(name, e)
        }
    }
}
