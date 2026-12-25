package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FileKind
import dev.kpui.examples.apps.files.FileSource
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesPlace
import dev.kpui.examples.apps.files.FilesPlatform
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import kotlinx.coroutines.await
import java.io.File
import kotlin.js.Promise

/**
 * The files app in a page: on the made-up storage of a phone at first, and on a folder of the
 * user's own once one is opened from its start. A folder that the page may change is known at the
 * next visit too, when the browser may ask again whether the page may use it.
 */
internal class FilesPage(private val folders: DiskFolders = diskFolders()) : View() {
    private class Own(val handle: JsAny, val readOnly: Boolean)

    // The user's folder that was opened last, at this visit or the one before.
    private var last: Own? by state(null)
    private var looked = false

    private var shown: FilesView by state(madeUp())

    /** The app's model on the files that show now. */
    val model: FilesModel get() = shown.model

    /** Reads the files, and opens the last folder if the browser lets the page have it without a question. */
    fun start() {
        model.start()
        if (looked || !folders.canPick()) return
        looked = true
        launch {
            val kept = Own(runCatching { folders.kept().answer("") }.getOrNull() ?: return@launch, readOnly = false)
            // One that was chosen meanwhile stays.
            if (last != null) return@launch
            last = kept
            if (mayUse(kept, ask = false)) show(kept)
        }
    }

    override fun render(): Element = div { sizeFull(); child(shown) }

    private fun madeUp(): FilesView {
        val root = File("/storage")
        if (root.mkdir()) SampleFiles.create(root, now())
        return on(DiskFiles(root, MADE_UP, madeUp = true), object : FilesPlatform {
            override val places: List<FilesPlace>
                get() = listOfNotNull(last?.let { folder -> FilesPlace(nameOf(folder.handle), "Opened before") { openAgain(folder) } }, picking("Open a folder"))
        })
    }

    private fun show(folder: Own) {
        val source = FolderSource(folder.handle, folder.readOnly, folders)
        last = folder
        change(on(source, FolderPlatform(source)))
    }

    private fun on(source: FileSource, platform: FilesPlatform) = FilesView(FilesModel(source, Kpui.settings("files"), BrowserDates, platform))

    private fun change(to: FilesView) {
        val before = shown
        shown = to
        to.model.start()
        before.model.release()
    }

    private fun picking(name: String) = FilesPlace(name, if (folders.canPick()) "On this device" else "On this device, to look at only") {
        if (folders.canPick()) {
            folders.pick().answer("")?.let { folder ->
                // Without it the folder opens all the same, and has to be chosen again next time.
                runCatching { folders.keep(folder).answer("") }
                show(Own(folder, readOnly = false))
            }
        } else {
            folders.pickToRead().answer("")?.let { show(Own(it, readOnly = true)) }
        }
    }

    private suspend fun openAgain(folder: Own) {
        if (!mayUse(folder, ask = true)) throw SaidException("The browser was not allowed to use \"${nameOf(folder.handle)}\"")
        show(folder)
    }

    private suspend fun mayUse(folder: Own, ask: Boolean): Boolean =
        runCatching { asText(folders.permission(folder.handle, ask).answer("")!!) }.getOrNull() == "granted"

    /** What a browser does with the files of a folder: it shows some in a tab, and shares or downloads them. */
    private inner class FolderPlatform(private val source: FolderSource) : FilesPlatform {
        override val places: List<FilesPlace>
            get() = listOf(picking("Open another folder"), FilesPlace(MADE_UP, "Made up, to look around") { change(madeUp()) })

        override fun open(item: FileItem): Boolean {
            val type = shownAs(item) ?: return false
            launch {
                // One that is gone goes from the list, too.
                runCatching { showInTab(source.file(item.path), type) }.onFailure { model.refresh() }
            }
            return true
        }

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

private fun showInTab(file: JsAny, type: String) { js("window.open(URL.createObjectURL(new Blob([file], { type })), '_blank')") }

private fun newFiles(): JsAny = js("[]")

private fun addFile(files: JsAny, file: JsAny) { js("files.push(file)") }

/** As a page's `shareFiles` does it, without reading the files into the page's memory first. */
private fun shareOrDownload(files: JsAny): Promise<JsAny?> = js(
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
