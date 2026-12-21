package dev.kpui.examples.desktop

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.examples.apps.pdf.SamplePdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The desktop's stand-in for a PDF renderer (APPS-ROADMAP.md, W7): a page of [SamplePdf] drawn
 * with Skia from the document's lines, each letter in its cell, so that what a search marks
 * lies on the words. The desktop has no PDF library and gets none for an example.
 */
internal fun samplePdfPicture(document: SamplePdf, page: Int, region: dev.kpui.Rect): ImageRequest = object : ImageRequest() {
    override val key: Any = Triple(document.id, page, region)

    override suspend fun load(width: Int, height: Int): Image? = withContext(Dispatchers.Default) { draw(document, page, region, width, height) }
}

private val typeface by lazy {
    FontMgr.default.matchFamilyStyle("monospace", FontStyle.NORMAL) ?: FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL)
}

private fun draw(document: SamplePdf, page: Int, region: dev.kpui.Rect, width: Int, height: Int): Image {
    val size = document.pages[page]
    // The part of the page asked for, in points, covering what was asked for within what one
    // picture should hold.
    val partWidth = size.width * region.width
    val partHeight = size.height * region.height
    var scale = max(width / partWidth, height / partHeight)
    val pixels = partWidth * scale * partHeight * scale
    if (pixels > MAX_PIXELS) scale *= sqrt(MAX_PIXELS / pixels)
    val w = max(1, ceil(partWidth * scale).toInt())
    val h = max(1, ceil(partHeight * scale).toInt())
    val surface = Surface.makeRasterN32Premul(w, h)
    val canvas = surface.canvas
    canvas.clear(0xFFFFFFFF.toInt())
    canvas.scale(w / partWidth, h / partHeight)
    canvas.translate(-size.width * region.x, -size.height * region.y)
    val ink = Paint().apply { color = 0xFF1B1B1B.toInt() }
    // Links in a link's blue and underlined, as documents mostly set them.
    val links = document.pageLinks(page).flatMap { it.boxes }
    val linkInk = Paint().apply { color = 0xFF1A56C4.toInt() }
    for (box in links) canvas.drawRect(Rect.makeXYWH(box.x, box.y + box.height * 0.9f, box.width, 0.8f), linkInk)
    for (line in document.lines(page)) {
        val font = Font(typeface, line.size)
        line.text.forEachIndexed { index, letter ->
            if (letter == ' ') return@forEachIndexed
            val text = letter.toString()
            // In the middle of its cell, whatever the font's own widths are.
            val x = line.x + index * line.advance + (line.advance - font.measureTextWidth(text)) / 2f
            val middle = line.x + (index + 0.5f) * line.advance
            val inLink = links.any { middle >= it.x && middle <= it.x + it.width && line.y + 1f >= it.y && line.y + 1f <= it.y + it.height }
            canvas.drawString(text, x, line.y + line.size, font, if (inLink) linkInk else ink)
        }
    }
    return Image(w, h, surface.makeImageSnapshot())
}

private const val MAX_PIXELS = 10_000_000f
