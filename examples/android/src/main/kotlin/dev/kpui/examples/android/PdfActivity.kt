package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Kpui
import dev.kpui.Rect
import dev.kpui.android.ActivityResultRequest
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.pdf.PdfBytes
import dev.kpui.examples.apps.pdf.PdfDocument
import dev.kpui.examples.apps.pdf.PdfLink
import dev.kpui.examples.apps.pdf.PdfLinkReader
import dev.kpui.examples.apps.pdf.PdfMatch
import dev.kpui.examples.apps.pdf.PdfModel
import dev.kpui.examples.apps.pdf.PdfOpening
import dev.kpui.examples.apps.pdf.PdfPage
import dev.kpui.examples.apps.pdf.PdfPicker
import dev.kpui.examples.apps.pdf.PdfSource
import dev.kpui.examples.apps.pdf.PdfView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The PDF reader of APPS-ROADMAP.md (W7). Other apps open a PDF with it (`ACTION_VIEW`, kpui
 * Files among them); started from its own icon it offers the system's picker. The pages are
 * drawn by Android's `PdfRenderer`, so the app brings no PDF library of its own.
 */
class PdfActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy {
        val asker = AndroidAsker(this) { view }
        PdfModel(intent?.data?.let { AndroidPdfSource(applicationContext, it) }, Kpui.settings("pdf"), AndroidPdfPicker(applicationContext, asker), ::openAddress)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { PdfView(model) }
        model.start()
    }

    // A link out of the document, which the user agreed to open: the browser, the mail app.
    private fun openAddress(address: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
        } catch (e: ActivityNotFoundException) {
            // No app opens such an address.
        }
    }

    // Another document while this one shows (an app that reuses the activity).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let { model.open(AndroidPdfSource(applicationContext, it)) }
    }

    override fun onDestroy() {
        if (isFinishing) model.release()
        super.onDestroy()
    }
}

/** The system's document picker, asked for PDFs. */
private class AndroidPdfPicker(private val context: Context, private val asker: PlatformAsker) : PdfPicker {
    override suspend fun pick(): PdfSource? {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf")
        val result = asker.ask(ActivityResultRequest(pick))
        val uri = result.data?.data?.takeIf { result.ok } ?: return null
        return AndroidPdfSource(context, uri)
    }
}

/** A PDF behind a `content:` or `file:` URI, opened with `PdfRenderer`. */
private class AndroidPdfSource(private val context: Context, private val uri: Uri) : PdfSource {
    override suspend fun open(password: String?): PdfOpening = withContext(Dispatchers.IO) {
        val descriptor = try {
            seekable()
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            null
        } ?: return@withContext PdfOpening.Failed("It could not be read.")
        // A second descriptor of the file for reading its links (PdfLinkReader), since
        // PdfRenderer leaves most of them out; the renderer owns and closes the first.
        val linkFile = try {
            descriptor.dup()
        } catch (e: IOException) {
            null
        }
        try {
            val renderer = if (password != null && Build.VERSION.SDK_INT >= 35) {
                PdfRenderer(descriptor, LoadParams.Builder().setPassword(password).build())
            } else {
                PdfRenderer(descriptor)
            }
            val (name, size) = nameAndSize()
            PdfOpening.Opened(AndroidPdfDocument("$name:$size", name, renderer, linkFile))
        } catch (e: SecurityException) {
            // What PdfRenderer says to a locked document, and to a wrong password.
            closeQuietly(descriptor)
            linkFile?.let(::closeQuietly)
            if (Build.VERSION.SDK_INT >= 35) PdfOpening.Locked
            else PdfOpening.Failed("It is locked with a password, which Android takes only from version 15 on.")
        } catch (e: IOException) {
            closeQuietly(descriptor)
            linkFile?.let(::closeQuietly)
            PdfOpening.Failed("It is not a PDF, or it is damaged.")
        } catch (e: RuntimeException) {
            closeQuietly(descriptor)
            linkFile?.let(::closeQuietly)
            PdfOpening.Failed("It is not a PDF, or it is damaged.")
        }
    }

    // PdfRenderer reads here and there in the file. Most providers hand out a file; one that
    // hands out a pipe (a mail attachment being fetched) is copied into the cache first, and
    // the copy's name is given back at once: the open descriptor keeps its bytes.
    private fun seekable(): ParcelFileDescriptor? {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        val canSeek = try {
            Os.lseek(descriptor.fileDescriptor, 0, OsConstants.SEEK_CUR)
            true
        } catch (e: Exception) {
            false
        }
        if (canSeek) return descriptor
        val copy = File.createTempFile("opened", ".pdf", context.cacheDir)
        try {
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                copy.outputStream().use { input.copyTo(it) }
            }
            return ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            copy.delete()
        }
    }

    private fun nameAndSize(): Pair<String, Long> {
        var name: String? = null
        var size = -1L
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0)
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
            }
        } catch (e: Exception) {
            // A `file:` URI, or a provider that tells nothing: the path's end is the name.
        }
        return (name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document.pdf") to size
    }

    private fun closeQuietly(descriptor: ParcelFileDescriptor) {
        try {
            descriptor.close()
        } catch (e: IOException) {
            // PdfRenderer may have closed it already.
        }
    }
}

/**
 * An open `PdfRenderer` as the reader's document. The renderer holds one page open at a time
 * and is not made for several threads, so every use of it goes through [lock]: a page being
 * drawn, a search reading the next page, and the close.
 *
 * The links to pages are read from [linkFile] by [PdfLinkReader]: `PdfRenderer.getGotoLinks`
 * gives only GoTo actions to an `/XYZ` view, not the `/Dest` LibreOffice writes nor a
 * destination that fits the page. Where the reader cannot read the file (encrypted, damaged),
 * the renderer's own links are taken.
 */
private class AndroidPdfDocument(
    override val id: String,
    override val name: String,
    private val renderer: PdfRenderer,
    private val linkFile: ParcelFileDescriptor?,
) : PdfDocument {
    private val lock = Any()
    @Volatile private var closed = false

    // Its own lock: reading links need not wait for a page being drawn.
    private val linkLock = Any()
    private val linkReader = linkFile?.let { PdfLinkReader(DescriptorBytes(it), ::inflate) }

    // Read once, while opening (off the UI thread): the reader lays every page out by its shape.
    override val pages: List<PdfPage> = List(renderer.pageCount) { index ->
        val page = renderer.openPage(index)
        try {
            PdfPage(page.width.toFloat(), page.height.toFloat())
        } finally {
            page.close()
        }
    }

    // PdfRenderer gives a page's text from Android 15 on.
    override val searchable: Boolean get() = Build.VERSION.SDK_INT >= 35

    override fun tile(page: Int, region: dev.kpui.Rect): ImageRequest = PagePicture(page, region)

    override suspend fun search(text: String): List<PdfMatch> = withContext(Dispatchers.IO) {
        val found = ArrayList<PdfMatch>()
        if (Build.VERSION.SDK_INT < 35) return@withContext found
        for (index in pages.indices) {
            // Page by page, so that a new search or a page to draw need not wait for the
            // whole document.
            ensureActive()
            synchronized(lock) {
                if (closed) return@withContext found
                val page = renderer.openPage(index)
                try {
                    for (match in page.searchText(text)) {
                        found.add(PdfMatch(index, match.bounds.map { Rect(it.left, it.top, it.width(), it.height()) }))
                    }
                } finally {
                    page.close()
                }
            }
        }
        found
    }

    // The links to pages come from the file (PdfLinkReader), unless it cannot be read or
    // counts other pages than the renderer. Addresses come from PdfRenderer from Android 15 on,
    // which also finds those written out in the text; below, from the file too.
    override suspend fun links(page: Int): List<PdfLink> = withContext(Dispatchers.IO) {
        val found = ArrayList<PdfLink>()
        val read = synchronized(linkLock) {
            if (closed) return@withContext found
            linkReader?.takeIf { it.pageCount == pages.size }?.links(page)
        }
        read?.filterIsInstance<PdfLink.ToPage>()?.filterTo(found) { it.page in pages.indices }
        if (Build.VERSION.SDK_INT < 35) {
            read?.filterIsInstance<PdfLink.ToAddress>()?.let(found::addAll)
            return@withContext found
        }
        synchronized(lock) {
            if (closed) return@withContext found
            val opened = renderer.openPage(page)
            try {
                for (link in opened.linkContents) {
                    found.add(PdfLink.ToAddress(link.bounds.map { Rect(it.left, it.top, it.width(), it.height()) }, link.uri.toString()))
                }
                if (read == null) {
                    for (link in opened.gotoLinks) {
                        val target = link.destination.pageNumber
                        if (target in pages.indices) found.add(PdfLink.ToPage(link.bounds.map { Rect(it.left, it.top, it.width(), it.height()) }, target))
                    }
                }
            } finally {
                opened.close()
            }
        }
        found
    }

    override fun close() {
        // Not on the UI thread: a page may be half drawn, and the close waits for it.
        thread(name = "kpui-pdf-close") {
            synchronized(lock) {
                if (!closed) {
                    closed = true
                    renderer.close()
                }
            }
            synchronized(linkLock) {
                try {
                    linkFile?.close()
                } catch (e: IOException) {
                    // Closed already.
                }
            }
        }
    }

    private inner class PagePicture(private val page: Int, private val region: dev.kpui.Rect) : ImageRequest() {
        override val key: Any = Triple(id, page, region)

        override suspend fun load(width: Int, height: Int): Image? = withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (closed) return@withContext null
                val opened = renderer.openPage(page)
                try {
                    // The part of the page asked for, in points: the whole page, or a tile of
                    // one zoomed into. Large enough to cover what was asked for (rounded up, or
                    // the loader would take the picture for all there is), but never more
                    // pixels than a bitmap should hold.
                    val partWidth = opened.width * region.width
                    val partHeight = opened.height * region.height
                    var scale = max(width / partWidth, height / partHeight)
                    val pixels = partWidth * scale * partHeight * scale
                    if (pixels > MAX_PIXELS) scale *= sqrt(MAX_PIXELS / pixels)
                    val w = max(1, ceil(partWidth * scale).toInt())
                    val h = max(1, ceil(partHeight * scale).toInt())
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    // A page leaves its paper out; without this it would be drawn on nothing.
                    bitmap.eraseColor(Color.WHITE)
                    val matrix = Matrix().apply {
                        setTranslate(-opened.width * region.x, -opened.height * region.y)
                        postScale(w / partWidth, h / partHeight)
                    }
                    opened.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    Image(w, h, bitmap)
                } finally {
                    opened.close()
                }
            }
        }
    }

    private companion object {
        /** The most pixels of a picture: a page at a tablet's screen fits; a tile is far less. */
        const val MAX_PIXELS = 8_000_000f
    }
}

/** A file behind a descriptor, read at a place without moving anyone's position in it. */
private class DescriptorBytes(descriptor: ParcelFileDescriptor) : PdfBytes {
    private val channel: FileChannel = FileInputStream(descriptor.fileDescriptor).channel
    override val size: Long = try {
        channel.size()
    } catch (e: IOException) {
        0L
    }

    override fun read(at: Long, length: Int): ByteArray {
        val buffer = ByteBuffer.allocate(length.coerceAtMost((size - at).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()))
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer, at + buffer.position())
            if (n <= 0) break
        }
        return buffer.array().copyOf(buffer.position())
    }
}

/** zlib's inflate, for the streams of a PDF; what a damaged stream held up to its damage. */
private fun inflate(data: ByteArray): ByteArray? {
    val inflater = Inflater()
    return try {
        inflater.setInput(data)
        val out = ByteArrayOutputStream(data.size * 4)
        val buffer = ByteArray(16 * 1024)
        while (!inflater.finished()) {
            val n = inflater.inflate(buffer)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buffer, 0, n)
            if (out.size() > 64 * 1024 * 1024) return null
        }
        out.toByteArray()
    } catch (e: DataFormatException) {
        null
    } finally {
        inflater.end()
    }
}
