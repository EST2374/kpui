package dev.kpui.examples.desktop

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.desktop.FileImage
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.gallery.LabelLook
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.MediaSnapshot
import dev.kpui.examples.apps.gallery.MediaSource
import dev.kpui.examples.apps.gallery.Pixels
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle as SkiaTextStyle
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    override val canEdit: Boolean get() = true

    override suspend fun pixels(item: MediaItem, maxSide: Int): Pixels? = withContext(Dispatchers.IO) {
        val file = files[item.id] ?: return@withContext null
        val decoded = try {
            SkiaImage.makeFromEncoded(file.readBytes())
        } catch (e: Exception) {
            return@withContext null
        }
        val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
        val w = maxOf(1, (decoded.width * scale + 0.5f).toInt())
        val h = maxOf(1, (decoded.height * scale + 0.5f).toInt())
        // Unpremultiplied BGRA is an ARGB int in little-endian order.
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL))
        Canvas(bitmap).drawImageRect(
            decoded,
            Rect.makeWH(decoded.width.toFloat(), decoded.height.toFloat()),
            Rect.makeWH(w.toFloat(), h.toFloat()),
            FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
            null,
            true,
        )
        val bytes = bitmap.readPixels() ?: return@withContext null
        bitmap.close()
        decoded.close()
        val argb = IntArray(w * h)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(argb)
        Pixels(w, h, argb)
    }

    override fun image(pixels: Pixels): Image = Image(pixels.width, pixels.height, skia(pixels))

    private fun skia(pixels: Pixels): SkiaImage {
        val bytes = ByteBuffer.allocate(pixels.argb.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asIntBuffer().put(pixels.argb)
        return SkiaImage.makeRaster(
            ImageInfo(pixels.width, pixels.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL),
            bytes.array(),
            pixels.width * 4,
        )
    }

    override val canWrite: Boolean get() = true

    override fun write(look: LabelLook, lineHeight: Int): Pixels? = writtenBySkia(look, lineHeight)

    /** Writes the copy beside the original as `name-edited.jpg` (`-edited-2`, ... when taken). */
    override suspend fun saveCopy(item: MediaItem, pixels: Pixels): Long? = withContext(Dispatchers.IO) {
        val original = files[item.id] ?: return@withContext null
        val data = skia(pixels).encodeToData(EncodedImageFormat.JPEG, 92) ?: return@withContext null
        var target = File(original.parentFile, "${original.nameWithoutExtension}-edited.jpg")
        var n = 2
        while (target.exists()) target = File(original.parentFile, "${original.nameWithoutExtension}-edited-${n++}.jpg")
        target.writeBytes(data.bytes)
        // The original's date: the copy sits next to it in the grid.
        target.setLastModified(original.lastModified())
        // The ids are positions in the sorted paths; read again to learn the copy's.
        media(null)
        files.entries.firstOrNull { it.value == target }?.key
    }

    private companion object {
        val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    }
}

/** [look]'s words in the system's font, and its emoji in the font that has them. */
internal fun writtenBySkia(look: LabelLook, lineHeight: Int): Pixels {
    val fonts = FontCollection().setDefaultFontManager(FontMgr.default)
    val style = SkiaTextStyle().setColor(look.ink).setFontSize(lineHeight * 0.74f).setFontStyle(FontStyle.BOLD)
    val beside = lineHeight * 0.3f
    val paragraphs = look.text.split('\n').map { line ->
        ParagraphBuilder(ParagraphStyle(), fonts).pushStyle(style).addText(line).build().layout(Float.POSITIVE_INFINITY)
    }
    val width = (paragraphs.maxOf { it.maxIntrinsicWidth } + 2 * beside).toInt().coerceIn(1, 8192)
    val height = lineHeight * paragraphs.size
    val bitmap = Bitmap()
    bitmap.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
    val canvas = Canvas(bitmap)
    canvas.clear(0)
    if (look.filled) canvas.drawRRect(RRect.makeXYWH(0f, 0f, width.toFloat(), height.toFloat(), beside), Paint().apply { color = look.color })
    for ((i, paragraph) in paragraphs.withIndex()) {
        paragraph.paint(canvas, (width - paragraph.maxIntrinsicWidth) / 2f, i * lineHeight + (lineHeight - paragraph.height) / 2f)
    }
    val argb = IntArray(width * height)
    val straight = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    ByteBuffer.wrap(bitmap.readPixels(straight)!!).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(argb)
    bitmap.close()
    return Pixels(width, height, argb)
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
