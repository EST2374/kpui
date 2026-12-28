package dev.kpui.examples.android

import java.io.File
import java.util.UUID

/**
 * The files photos were before they were saved over, in the app's own [folder]. Each is found by
 * the photo's name and by how many bytes the photo has since: a photo another app changed, or
 * another photo of that name, is not the one whose original is kept. Unlike the media store's
 * ids, both are still the same after the store has numbered its rows anew.
 */
internal class PhotoOriginals(private val folder: File) {
    /** The original of the photo [name], which has [bytes] now, or `null` where none is kept. */
    fun of(name: String, bytes: Long): File? = listOf(kept(name, bytes), open(name)).firstOrNull { it.isFile }

    /**
     * Keeps what [write] writes as the original of [name], as long as the photo is being written
     * ([done] ends that): were the app killed in between, [of] finds it whatever the photo's size.
     */
    fun keep(name: String, write: (File) -> Unit): File {
        folder.mkdirs()
        val part = File(folder, "${hash(name)}.part")
        try {
            write(part)
            check(part.renameTo(open(name))) { "The original cannot be kept" }
        } finally {
            part.delete()
        }
        return open(name)
    }

    /** The kept [original] of [name], while the photo is written again. */
    fun reopen(name: String, original: File): File {
        val open = open(name)
        check(original == open || original.renameTo(open)) { "The original cannot be kept" }
        return open
    }

    /** The photo [name] is written and has [bytes] now: its [original] belongs to that one. */
    fun done(name: String, original: File, bytes: Long) {
        original.setLastModified(System.currentTimeMillis())
        original.renameTo(kept(name, bytes))
    }

    /** Deletes what no photo of [photos] (name and size) belongs to any more, once it is a month old. */
    fun tidy(photos: Set<Pair<String, Long>>, now: Long) {
        val wanted = photos.mapTo(HashSet()) { (name, bytes) -> kept(name, bytes).name }
        for (file in folder.listFiles().orEmpty()) {
            if (file.name !in wanted && now - file.lastModified() > MONTH) file.delete()
        }
    }

    private fun kept(name: String, bytes: Long) = File(folder, "${hash(name)}_$bytes")

    private fun open(name: String) = File(folder, "${hash(name)}.open")

    // A name may be as long as a file's can be, with no room for the size beside it.
    private fun hash(name: String): String = UUID.nameUUIDFromBytes(name.toByteArray()).toString()

    private companion object {
        const val MONTH = 30L * 24 * 3_600_000
    }
}
