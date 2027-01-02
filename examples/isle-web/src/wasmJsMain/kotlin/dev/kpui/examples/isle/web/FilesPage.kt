package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.OpenPlace
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FileKind
import dev.kpui.examples.apps.files.FileSource
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesPlatform
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.pdf.PdfModel
import dev.kpui.examples.apps.pdf.PdfSource
import dev.kpui.examples.apps.pdf.PdfView
import kotlinx.coroutines.await
import java.io.File
import kotlin.js.Promise

/**
 * The files app in a page: on the made-up storage of a phone at first, and on a folder of the
 * user's own once one is opened from its start ([OwnFolders]). A PDF of such a folder opens in the
 * PDF reader, which lies over the files until one goes back: a phone starts the reader's app for
 * it. [pdfs] reads the documents; without it they show in a tab of the browser, as other files do.
 */
internal class FilesPage(private val folders: DiskFolders = diskFolders(), private val pdfs: WebPdfs? = null) : View() {
    private val own = OwnFolders("files", folders) { show(it) }

    private var shown: FilesView by state(madeUp())

    // The files, and over them the reader with a document of theirs.
    private val nav = Nav<Any>(Shown.Files)

    private enum class Shown { Files }

    /** The app's model on the files that show now. */
    val model: FilesModel get() = shown.model

    /** Reads the files, and opens the last folder if the browser lets the page have it without a question. */
    fun start() {
        model.start()
        own.openLast()
    }

    override fun render(): Element = div {
        sizeFull(); col()
        navHost(nav, back = ::back) { screen ->
            child(if (screen is PdfView) screen else shown)
        }
    }

    /** Shows the document of [source] in the reader, over the files. */
    private fun read(source: PdfSource) {
        val model = PdfModel(source, Kpui.settings("pdf"), openAddress = ::openAddress)
        nav.push(PdfView(model, onClose = ::back))
        model.start()
    }

    /** Back from the reader to the files; false where the files show already. */
    private fun back(): Boolean {
        val reader = nav.top as? PdfView ?: return false
        nav.pop()
        reader.model.release()
        return true
    }

    private fun madeUp(): FilesView {
        val root = File("/storage")
        if (root.mkdir()) SampleFiles.create(root, now())
        return on(DiskFiles(root, MADE_UP, madeUp = true), object : FilesPlatform {
            override val places: List<OpenPlace>
                get() = listOfNotNull(own.before, own.picking("Open a folder"))
        })
    }

    private fun show(folder: OwnFolder) {
        val source = FolderSource(folder.handle, folder.readOnly, folders)
        change(on(source, FolderPlatform(source)))
    }

    private fun on(source: FileSource, platform: FilesPlatform) = FilesView(FilesModel(source, Kpui.settings("files"), BrowserDates, platform))

    private fun change(to: FilesView) {
        val before = shown
        shown = to
        to.model.start()
        before.model.release()
    }

    /** What a browser does with the files of a folder: it shows some in a tab, and shares or downloads them. */
    private inner class FolderPlatform(private val source: FolderSource) : FilesPlatform {
        override val places: List<OpenPlace>
            get() = listOf(own.picking("Open another folder"), OpenPlace(MADE_UP, "Made up, to look around") { change(madeUp()) })

        override fun open(item: FileItem): Boolean {
            if (pdfs != null && item.name.endsWith(".pdf", ignoreCase = true)) {
                read(pdfs.source(item.name) { bytesOf(source.file(item.path)).await() })
                return true
            }
            val type = shownAs(item) ?: return false
            launch {
                // One that is gone goes from the list, too.
                runCatching { showInTab(source.file(item.path), type) }.onFailure { model.refresh() }
            }
            return true
        }

        override val canShare: Boolean get() = true

        override fun share(items: List<FileItem>) {
            launch {
                runCatching {
                    val files = newFiles()
                    for (item in items) addFile(files, source.file(item.path))
                    shareOrDownload(files).await<JsAny?>()
                }.onFailure { model.refresh() }
            }
        }
    }

    private companion object {
        const val MADE_UP = "Internal storage"
    }
}

/**
 * The type a tab shows [item] as, or null where browsers show none of its kind. The tab belongs to
 * this site and may read what the apps keep here, so nothing that can hold a program goes there as
 * what it is: a web page or an SVG is shown as its text.
 */
internal fun shownAs(item: FileItem): String? {
    val ending = item.name.substringAfterLast('.', "").lowercase()
    return when {
        ending == "pdf" -> "application/pdf"
        ending in TEXTS -> "text/plain;charset=utf-8"
        ending in PICTURES -> "image/" + if (ending == "jpg") "jpeg" else ending
        item.kind == FileKind.Video -> if (ending == "webm") "video/webm" else if (ending in MP4) "video/mp4" else null
        item.kind == FileKind.Audio -> SOUNDS[ending]
        else -> null
    }
}

private val TEXTS = setOf(
    "txt", "md", "csv", "log", "json", "xml", "html", "htm", "svg", "yml", "yaml", "toml", "ini", "conf", "properties",
    "kt", "kts", "java", "py", "js", "ts", "css", "c", "h", "cpp", "hpp", "cs", "rs", "go", "sh", "sql", "gradle",
)
private val PICTURES = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "avif")
private val MP4 = setOf("mp4", "m4v", "mov")
private val SOUNDS = mapOf("mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "flac" to "audio/flac", "ogg" to "audio/ogg", "opus" to "audio/ogg", "wav" to "audio/wav")

/** What is in the browser's [file], a `Uint8Array`. */
private fun bytesOf(file: JsAny): Promise<JsAny> = js("file.arrayBuffer().then(bytes => new Uint8Array(bytes))")

internal fun showInTab(file: JsAny, type: String) { js("window.open(URL.createObjectURL(new Blob([file], { type })), '_blank')") }

internal fun newFiles(): JsAny = js("[]")

internal fun addFile(files: JsAny, file: JsAny) { js("files.push(file)") }

/** As a page's `shareFiles` does it, without reading the files into the page's memory first. */
internal fun shareOrDownload(files: JsAny): Promise<JsAny?> = js(
    """(async () => {
        if (navigator.canShare && navigator.canShare({ files })) {
            try {
                await navigator.share({ files });
                return null;
            } catch (e) {
                if (e.name === 'AbortError') return null;
            }
        }
        for (const file of files) {
            const link = document.createElement('a');
            link.href = URL.createObjectURL(file);
            link.download = file.name;
            link.click();
            setTimeout(() => URL.revokeObjectURL(link.href), 60000);
        }
        return null;
    })()""",
)
