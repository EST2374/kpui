package dev.kpui.examples.desktop

import dev.kpui.ImageRequest
import dev.kpui.desktop.FileImage
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.MediaSnapshot
import dev.kpui.examples.apps.gallery.MediaSource
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The pictures in [folder] and the folders in it, for the gallery on the desktop (APPS-ROADMAP.md,
 * G1): what Skia reads, dated by when the file last changed. A desktop has no media store; this
 * makes the app usable with real pictures while developing it.
 */
class FolderMedia(private val folder: File) : MediaSource {
    // The desktop asks for nothing: PermissionRequest grants it there.
    override val need = Need(listOf("desktop.permission.PICTURES"))

    private val files = HashMap<Long, File>()

    override suspend fun media(previous: MediaSnapshot?): MediaSnapshot = withContext(Dispatchers.IO) {
        val found = folder.walkTopDown().maxDepth(4)
            .filter { it.isFile && it.extension.lowercase() in EXTENSIONS }
            .sortedBy { it.path }
            .toList()
        files.clear()
        val items = found.mapIndexed { index, file ->
            val id = index + 1L
            files[id] = file
            MediaItem(id, file.lastModified(), bucket = file.parentFile?.name ?: "", mime = "image/${file.extension.lowercase()}")
        }
        MediaSnapshot(items.sortedByDescending { it.taken })
    }

    override fun thumbnail(item: MediaItem): ImageRequest = FileImage(files.getValue(item.id))

    private companion object {
        val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    }
}

/** [Dates] in the system's time zone and language, for the apps on the desktop. */
object SystemDates : Dates {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    override fun now(): Long = System.currentTimeMillis()

    override fun day(millis: Long): Long = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay()

    private fun thisYear(day: Long) = java.time.LocalDate.ofEpochDay(day).year == java.time.LocalDate.now(zone).year

    override fun dayName(day: Long): String =
        java.time.LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern(if (thisYear(day)) "EEEE, d MMMM" else "EEEE, d MMMM yyyy", Locale.getDefault()))

    override fun weekday(day: Long): String = java.time.LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault()))

    override fun shortDate(day: Long): String =
        java.time.LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern(if (thisYear(day)) "d MMM" else "d MMM yyyy", Locale.getDefault()))

    override fun time(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
}
