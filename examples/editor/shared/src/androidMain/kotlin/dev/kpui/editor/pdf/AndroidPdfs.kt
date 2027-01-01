package dev.kpui.editor.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import dev.kpui.Image
import dev.kpui.Rect
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [Pdfs] with Android's own `PdfRenderer`. It reads from a file, which is made in [folder] and has no name any more once it is open. */
class AndroidPdfs(private val folder: File) : Pdfs {
    override suspend fun open(bytes: ByteArray): PdfDocument = withContext(Dispatchers.IO) {
        val file = File.createTempFile("editor", ".pdf", folder)
        val descriptor = try {
            file.writeBytes(bytes)
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            file.delete()
        }
        var renderer: PdfRenderer? = null
        try {
            renderer = PdfRenderer(descriptor)
            Document(renderer, pagesOf(renderer))
        } catch (failure: Exception) {
            // The renderer owns the descriptor from its start on.
            if (renderer != null) renderer.close() else runCatching { descriptor.close() }
            throw IllegalStateException(
                when (failure) {
                    is SecurityException -> "The file is locked with a password."
                    is IOException -> "The file is no PDF, or it is damaged."
                    else -> "The file cannot be shown: ${failure.message}"
                },
                failure,
            )
        }
    }

    private fun pagesOf(renderer: PdfRenderer): List<PdfPage> = List(renderer.pageCount) { index ->
        val page = renderer.openPage(index)
        try {
            PdfPage(page.width.toFloat().coerceAtLeast(1f), page.height.toFloat().coerceAtLeast(1f))
        } finally {
            page.close()
        }
    }

    // The renderer has one page open at a time and is not made for several threads.
    private class Document(private val renderer: PdfRenderer, override val pages: List<PdfPage>) : PdfDocument {
        private var isClosed = false

        override suspend fun draw(page: Int, part: Rect, width: Int, height: Int): Image? = withContext(Dispatchers.IO) {
            synchronized(renderer) {
                if (isClosed) return@withContext null
                val opened = renderer.openPage(page)
                try {
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    // A page leaves its paper out.
                    bitmap.eraseColor(Color.WHITE)
                    val onto = Matrix().apply {
                        setTranslate(-part.x, -part.y)
                        postScale(width / part.width, height / part.height)
                    }
                    opened.render(bitmap, null, onto, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    Image(width, height, bitmap)
                } finally {
                    opened.close()
                }
            }
        }

        override fun close() {
            // Not on the UI thread: a page may be half drawn, and closing waits for it.
            thread(name = "editor-pdf-close") {
                synchronized(renderer) {
                    if (!isClosed) {
                        isClosed = true
                        renderer.close()
                    }
                }
            }
        }
    }
}
