package dev.kpui.examples.isle.web

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FileKind
import dev.kpui.examples.apps.files.FileSource
import dev.kpui.examples.apps.files.FolderSize
import dev.kpui.examples.apps.files.Space
import dev.kpui.examples.apps.files.TrashedFile
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.await
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.js.Promise

/**
 * A folder of the user's own, which the browser gave the page as [root], for the files app. The
 * trash is the hidden folder at its root that [DiskFiles] has too, laid out in the same way.
 *
 * Browsers know neither how much room a disk has nor when a folder was changed, and a copy has the
 * time at which it was made.
 */
internal class FolderSource(
    private val root: JsAny,
    /** Whether the page has the files to read only. */
    override val readOnly: Boolean,
    private val folders: DiskFolders = diskFolders(),
) : FileSource {
    override val name: String get() = nameOf(root)

    override val downloads: String? get() = null

    override suspend fun space(): Space? = null

    override suspend fun list(path: String): List<FileItem> = elements(folders.list(root, path).answer(path)!!)
        .filter { !(path.isEmpty() && nameOf(it) == DiskFiles.TRASH) }
        .map { FileItem(inside(path, nameOf(it)), isFolder(it), sizeOf(it).toLong(), modifiedOf(it).toLong()) }

    override suspend fun all(): List<FileItem> = walk("", hidden = false)

    private suspend fun walk(path: String, hidden: Boolean): List<FileItem> {
        val context = currentCoroutineContext()
        return elements(folders.walk(root, path, hidden) { context.isActive }.answer(path)!!)
            .map { FileItem(pathOf(it), folder = false, sizeOf(it).toLong(), modifiedOf(it).toLong()) }
    }

    override suspend fun measure(path: String): FolderSize {
        val files = walk(path, hidden = true).filter { path.isNotEmpty() || !it.path.startsWith("${DiskFiles.TRASH}/") }
        return FolderSize(files.size, files.sumOf { it.size })
    }

    /** The file at [path] as the browser has it. */
    suspend fun file(path: String): JsAny = folders.file(root, path).answer(path)!!

    /** The first [size] bytes of each file at [paths]; null for one that cannot be read. */
    suspend fun heads(paths: List<String>, size: Int): List<ByteArray?> {
        val list = newList()
        for (path in paths) addTo(list, path)
        val heads = folders.heads(root, list, size).answer("")!!
        return List(paths.size) { i -> elementOrNull(heads, i)?.let(::bytesIn) }
    }

    /** Writes [blob] as a new file in [folder] called [name], or like it where that is taken; returns its path. */
    suspend fun add(folder: String, name: String, blob: JsAny): String = withContext(NonCancellable) {
        val to = free(folder, name)
        orRemoved(to) { folders.writeBlob(root, to, blob).answer(to) }
        to
    }

    override fun preview(item: FileItem): ImageRequest? {
        if (item.name.substringAfterLast('.', "").lowercase() !in DRAWN) return null
        return object : ImageRequest() {
            override val key: Any = listOf(root, item.path, item.modified)
            override suspend fun load(width: Int, height: Int): Image? = pictureOf(file(item.path), width, height)
        }
    }

    override suspend fun makeFolder(parent: String, name: String): String {
        val path = inside(parent, checked(name))
        if (exists(path)) throw taken(path)
        folders.makeFolder(root, path).answer(path)
        return path
    }

    override suspend fun rename(path: String, name: String): String {
        val to = inside(path.substringBeforeLast('/', ""), checked(name))
        if (to == path) return path
        if (to.equals(path, ignoreCase = true)) {
            // On a disk that ignores case the new name is the old one's own, so it is there by way of a third.
            if (list(path.substringBeforeLast('/', "")).any { it.path == to }) throw taken(to)
            val between = free(path.substringBeforeLast('/', ""), "${name.trim()}.renamed")
            move(path, between)
            move(between, to)
        } else {
            if (exists(to)) throw taken(to)
            move(path, to)
        }
        return to
    }

    override suspend fun transfer(path: String, into: String, move: Boolean): String {
        if (into == path || into.startsWith("$path/")) throw SaidException("A folder cannot go into itself")
        if (!exists(into)) throw SaidException("The folder to put it in is no longer there")
        if (move && path.substringBeforeLast('/', "") == into) return path
        val to = free(into, path.substringAfterLast('/'))
        if (move) move(path, to) else copy(path, to)
        return to
    }

    // Once begun, both go on to their end though the app is left.
    private suspend fun copy(from: String, to: String) = withContext(NonCancellable) {
        orRemoved(to) { folders.copy(root, from, to).answer(from) }
    }

    private suspend fun move(from: String, to: String) = withContext(NonCancellable) {
        folders.move(root, from, to).answer(from)
        Unit
    }

    // Half a copy looks like a whole one.
    private suspend fun orRemoved(path: String, work: suspend () -> Unit) {
        try {
            work()
        } catch (e: Throwable) {
            withContext(NonCancellable) { folders.remove(root, path).await<JsAny>() }
            throw e
        }
    }

    override suspend fun compress(paths: List<String>, into: String, name: String): String {
        val to = free(into, checked(name))
        val list = newList()
        for (path in paths) addTo(list, path)
        withContext(NonCancellable) { orRemoved(to) { folders.compress(root, list, to).answer(to) } }
        return to
    }

    override suspend fun extract(path: String): String {
        val name = path.substringAfterLast('/')
        val to = free(path.substringBeforeLast('/', ""), (if (name.endsWith(".zip", ignoreCase = true)) name.dropLast(4) else name).ifEmpty { "archive" })
        withContext(NonCancellable) {
            orRemoved(to) {
                folders.makeFolder(root, to).answer(to)
                folders.extract(root, path, to).answer(path)
            }
        }
        return to
    }

    override suspend fun trash(path: String, now: Long): TrashedFile = withContext(NonCancellable) {
        val name = path.substringAfterLast('/')
        val item = list(path.substringBeforeLast('/', "")).firstOrNull { it.path == path } ?: throw SaidException("Nothing to delete")
        val size = if (item.folder) measure(path).bytes else item.size
        val id = "$now-${name.hashCode().toUInt()}-${(0..9999).random()}"
        folders.makeFolder(root, DiskFiles.TRASH).answer(name)
        // First where it was, so that nothing lies in the trash that cannot go back.
        folders.write(root, infoOf(id), "$now\n${item.folder}\n$size\n$path\n").answer(name)
        try {
            move(path, inside(DiskFiles.TRASH, id))
        } catch (e: Throwable) {
            if (!exists(inside(DiskFiles.TRASH, id))) folders.remove(root, infoOf(id)).await<JsAny>()
            throw e
        }
        TrashedFile(id, path, item.folder, size, now)
    }

    override suspend fun trashed(): List<TrashedFile> {
        if (readOnly || !exists(DiskFiles.TRASH)) return emptyList()
        val names = elements(folders.list(root, DiskFiles.TRASH).answer(DiskFiles.TRASH)!!).map(::nameOf).toSet()
        return names.filter { it.endsWith(INFO) && it.removeSuffix(INFO) in names }.mapNotNull { info ->
            val lines = asText(folders.read(root, inside(DiskFiles.TRASH, info)).answer(info)!!).lines()
            if (lines.size < 4) return@mapNotNull null
            TrashedFile(info.removeSuffix(INFO), lines[3], lines[1].toBoolean(), lines[2].toLongOrNull() ?: 0, lines[0].toLongOrNull() ?: 0)
        }.sortedByDescending { it.trashed }
    }

    override suspend fun restore(file: TrashedFile): String = withContext(NonCancellable) {
        val parent = file.from.substringBeforeLast('/', "")
        if (parent.split('/').any { it == ".." }) throw SaidException("This place is outside the storage the app shows")
        folders.makeFolder(root, parent).answer(parent)
        val to = free(parent, file.name)
        move(inside(DiskFiles.TRASH, file.id), to)
        folders.remove(root, infoOf(file.id)).await<JsAny>()
        to
    }

    override suspend fun deleteForever(file: TrashedFile) = withContext(NonCancellable) {
        folders.remove(root, inside(DiskFiles.TRASH, file.id)).answer(file.name)
        folders.remove(root, infoOf(file.id)).answer(file.name)
        Unit
    }

    private fun infoOf(id: String) = inside(DiskFiles.TRASH, id + INFO)

    private suspend fun exists(path: String): Boolean = asFlag(folders.exists(root, path).answer(path)!!)

    // A name in [folder] like [name] that is not taken: "photo.jpg", "photo (2).jpg", ...
    private suspend fun free(folder: String, name: String): String {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var path = inside(folder, name)
        var n = 2
        while (exists(path)) path = inside(folder, "${name.take(dot)} (${n++})${name.drop(dot)}")
        return path
    }

    private fun taken(path: String) = SaidException("\"${path.substringAfterLast('/')}\" is there already")

    private fun checked(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) throw SaidException("A name cannot be empty")
        if ('/' in clean || '\\' in clean || clean == "." || clean == "..") throw SaidException("A name cannot contain \"/\"")
        return clean
    }

    private companion object {
        const val INFO = ".info"
    }
}

/** The endings of the pictures that every browser draws; an SVG is a drawing without a size, and some are programs. */
internal val DRAWN = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "avif")

private fun inside(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"

/** What the promise brought, or a [SaidException] about the file or folder at [path]. */
internal suspend fun Promise<JsAny>.answer(path: String): JsAny? {
    val answer = await<JsAny>()
    val error = errorOf(answer) ?: return valueOf(answer)
    val name = path.substringAfterLast('/').ifEmpty { "The folder" }.let { if (path.isEmpty()) it else "\"$it\"" }
    throw SaidException(
        when (error) {
            "Said" -> messageOf(answer)
            "NotFoundError" -> "$name is no longer there. It may have been moved or deleted"
            "NotAllowedError", "SecurityError" -> "The browser does not let the page use $name. Open the folder again from the start"
            "NoModificationAllowedError" -> "Another page or program is using $name"
            "QuotaExceededError" -> "There is no room left for $name"
            // Names that a system would start or read in another way, as those that end in ".lnk".
            "TypeError" -> "$name holds a file, or is one, that the browser lets no page write"
            else -> "$name: ${messageOf(answer)}"
        },
    )
}

/** The picture in the browser's [file], covering [width] × [height] pixels or at its own size; null where it is none. */
internal suspend fun pictureOf(file: JsAny, width: Int, height: Int): Image? {
    return imageOn(drawnOf(file, width, height).await<JsAny?>() ?: return null)
}

/** What is drawn on the canvas of [drawn], a context. */
internal fun imageOn(drawn: JsAny): Image {
    val bytes = bytesOf(drawn, widthOf(drawn), heightOf(drawn))
    for (i in bytes.indices step 4) {
        val alpha = bytes[i + 3].toInt() and 0xff
        if (alpha != 0xff) for (c in i until i + 3) bytes[c] = ((bytes[c].toInt() and 0xff) * alpha / 255).toByte()
    }
    return Image(widthOf(drawn), heightOf(drawn), bytes)
}

private fun drawnOf(file: JsAny, width: Int, height: Int): Promise<JsAny?> = js(
    """createImageBitmap(file).then(picture => {
        const scale = Math.min(1, Math.max(width / picture.width, height / picture.height));
        const paper = new OffscreenCanvas(Math.max(1, Math.round(picture.width * scale)), Math.max(1, Math.round(picture.height * scale)));
        const context = paper.getContext('2d', { willReadFrequently: true });
        context.imageSmoothingQuality = 'high';
        context.drawImage(picture, 0, 0, paper.width, paper.height);
        picture.close();
        return context;
    }, () => null)""",
)

internal fun widthOf(context: JsAny): Int = js("context.canvas.width")

internal fun heightOf(context: JsAny): Int = js("context.canvas.height")

private fun elements(list: JsAny): List<JsAny> = List(count(list)) { element(list, it) }

private fun count(list: JsAny): Int = js("list.length")

private fun element(list: JsAny, index: Int): JsAny = js("list[index]")

private fun elementOrNull(list: JsAny, index: Int): JsAny? = js("list[index]")

private fun newList(): JsAny = js("[]")

private fun addTo(list: JsAny, path: String) { js("list.push(path)") }

private fun errorOf(answer: JsAny): String? = js("answer.error || null")

private fun messageOf(answer: JsAny): String = js("answer.message")

private fun valueOf(answer: JsAny): JsAny? = js("answer.value")

internal fun asText(value: JsAny): String = js("value")

private fun asFlag(value: JsAny): Boolean = js("value")

internal fun nameOf(entry: JsAny): String = js("entry.name")

private fun pathOf(entry: JsAny): String = js("entry.path")

private fun isFolder(entry: JsAny): Boolean = js("entry.folder")

private fun sizeOf(entry: JsAny): Double = js("entry.size")

private fun modifiedOf(entry: JsAny): Double = js("entry.modified")
