package dev.kpui.examples.apps.viewer

import dev.kpui.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a file turned out to hold, ready to be drawn. */
sealed interface ViewerContent {
    class Model(val model: Model3D) : ViewerContent
    class Vector(val animation: Lottie) : ViewerContent
    class Frames(val animation: AnimatedImage) : ViewerContent
    class Still(val image: Image) : ViewerContent
}

/**
 * A file to show: [name] as the user knows it, [size] in bytes where that is known before it is
 * read, and [read], which does its work away from the UI thread. [beside] gives the bytes of
 * another file by the name this one calls it (a `.gltf` names its buffers and pictures), or
 * `null`; it is asked away from the UI thread too.
 */
class ViewerFile(
    val name: String,
    val size: Long? = null,
    val beside: (String) -> ByteArray? = { null },
    val read: suspend () -> ByteArray,
)

/** Why a file is not shown, in words for the person who opened it. */
class ViewerException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The names of the samples in `examples/desktop/viewer-samples`, which every host brings, in the order of the list. */
val VIEWER_SAMPLES: List<String> = listOf("planet.glb", "jelly.glb", "walker.glb", "camp.glb", "stage.glb", "sunset.json", "heart.json", "dots.gif", "bubbles.webp")

/** What the viewer opens, by the endings of the names. */
internal val MODELS = setOf("glb", "gltf")
internal val PICTURES = setOf("gif", "webp", "png", "apng", "jpg", "jpeg")
private val PACKED = setOf("lottie", "zip")
private val OPENS = MODELS + PICTURES + PACKED + "json"

internal fun endingOf(name: String): String = name.substringAfterLast('.', "").lowercase()

/**
 * Takes the [bytes] of the file called [name] apart; what they are is told from the bytes, not
 * from the name. Call it away from the UI thread.
 *
 * @throws ViewerException when the viewer cannot show them
 */
internal fun contentOf(name: String, bytes: ByteArray, beside: (String) -> ByteArray?): ViewerContent = try {
    when {
        bytes.isEmpty() -> throw ViewerException("$name is empty")
        startsWith(bytes, "glTF") -> ViewerContent.Model(Model3D.gltf(bytes))
        startsWith(bytes, "GIF8") || startsWith(bytes, "RIFF") -> moving(bytes)
        startsWith(bytes, "PK") -> packed(name, bytes)
        isPng(bytes) && isAnimated(bytes) -> moving(bytes)
        isPng(bytes) || isJpeg(bytes) -> ViewerContent.Still(decodeImage(bytes))
        firstSign(bytes) == '{' -> text(name, bytes, beside)
        else -> throw ViewerException(refusal(name))
    }
} catch (e: ViewerException) {
    throw e
} catch (e: IllegalArgumentException) {
    // What kpui's readers throw; they say what is wrong with the file.
    throw ViewerException("$name could not be read. It may be damaged, or hold something else (${e.message?.trimEnd('.')}).", e)
} catch (e: OutOfMemoryError) {
    throw ViewerException("$name is too large to be shown", e)
}

private fun moving(bytes: ByteArray): ViewerContent = ViewerContent.Frames(AnimatedImage.read(bytes))

private fun text(name: String, bytes: ByteArray, beside: (String) -> ByteArray?): ViewerContent {
    // Both are JSON. A glTF file must have an "asset", a Lottie file has "layers".
    val gltf = endingOf(name) == "gltf" || Regex("\"asset\"\\s*:").containsMatchIn(bytes.decodeToString())
    if (!gltf) return ViewerContent.Vector(Lottie.read(bytes))
    val missing = LinkedHashSet<String>()
    fun find(uri: String): ByteArray? = beside(uri) ?: beside(java.net.URLDecoder.decode(uri.replace("+", "%2B"), "UTF-8")).also { if (it == null) missing += uri }
    return try {
        ViewerContent.Model(Model3D.gltf(bytes, ::find))
    } catch (e: IllegalArgumentException) {
        if (missing.isEmpty()) throw e
        throw ViewerException("$name needs ${missing.joinToString()} from the same folder. Open them together, or export a .glb, which holds everything.", e)
    }
}

/** The animation in a `.lottie` file, or the model in a zipped folder as download sites hand it out. */
private fun packed(name: String, bytes: ByteArray): ViewerContent {
    val files = LinkedHashMap<String, ByteArray>()
    val buffer = ByteArray(1 shl 16)
    var total = 0L
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory || endingOf(entry.name) !in MODELS + PICTURES + setOf("json", "bin")) continue
            val content = ByteArrayOutputStream()
            while (true) {
                val n = zip.read(buffer)
                if (n < 0) break
                // A small file can unpack to more than there is memory.
                total += n
                if (total > UNPACKED_LIMIT) throw ViewerException("$name is too large to be unpacked")
                content.write(buffer, 0, n)
            }
            files[entry.name] = content.toByteArray()
        }
    }
    val inside = files.keys.firstOrNull { endingOf(it) == "glb" }
        ?: files.keys.firstOrNull { endingOf(it) == "gltf" }
        // `animations/` in the first version of the format, `a/` in the second; the manifest is no animation.
        ?: files.keys.firstOrNull { endingOf(it) == "json" && (it.startsWith("animations/") || it.startsWith("a/")) }
        ?: files.keys.firstOrNull { endingOf(it) == "json" && !it.endsWith("manifest.json") }
        ?: throw ViewerException("There is no model or animation in $name")
    val folder = inside.substringBeforeLast('/', "")
    // What is packed is unpacked once: an archive can hold itself, whatever its parts are called.
    val found = files.getValue(inside)
    if (startsWith(found, "PK")) throw ViewerException("$name holds another packed file. Unpack it and open what is in it.")
    return contentOf(inside.substringAfterLast('/'), found) { uri -> files[if (folder.isEmpty()) uri else "$folder/$uri"] }
}

private const val UNPACKED_LIMIT = 256L * 1024 * 1024

/** What to say about a file of a kind the viewer does not read: for the usual ones, what to do instead. */
private fun refusal(name: String): String = when (endingOf(name)) {
    "blend", "blend1" -> "$name is Blender's own file. In Blender choose File, Export, glTF 2.0 and open the .glb it writes."
    "fbx", "obj", "stl", "dae", "usd", "usdz", "ply", "3ds" ->
        "$name is a model of another format. Blender can import it and export a .glb (File, Export, glTF 2.0)."
    "aep", "aet" -> "$name is After Effects' own file. Export it as Lottie JSON with the Bodymovin extension."
    "mp4", "webm", "mov", "mkv" -> "$name is a video. The viewer shows glTF, Lottie, GIF, WebP and APNG."
    else -> "$name is none of the files the viewer shows: glTF (.glb, .gltf), Lottie (.json, .lottie), GIF, WebP, PNG (still or animated) and JPEG"
}

private fun startsWith(bytes: ByteArray, sign: String) = bytes.size >= sign.length && sign.indices.all { bytes[it].toInt().toChar() == sign[it] }
private fun isPng(bytes: ByteArray) = bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()

/** Whether a PNG says that it is animated, which it does before its first picture. */
private fun isAnimated(png: ByteArray): Boolean {
    var at = 8L
    while (at + 12 <= png.size) {
        val chunk = at.toInt()
        when (png.decodeToString(chunk + 4, chunk + 8)) {
            "acTL" -> return true
            "IDAT" -> return false
        }
        var size = 0L
        for (i in 0 until 4) size = (size shl 8) or (png[chunk + i].toLong() and 0xFF)
        at += size + 12
    }
    return false
}

private fun isJpeg(bytes: ByteArray) = bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

private fun firstSign(bytes: ByteArray): Char? {
    // Past a byte order mark and spaces.
    var at = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte()) 3 else 0
    while (at < bytes.size && bytes[at].toInt().toChar().isWhitespace()) at++
    return if (at < bytes.size) bytes[at].toInt().toChar() else null
}

/**
 * The files among [paths] to open, each with the ones beside it in its folder at hand. A folder
 * stands for what it holds that the viewer shows, two levels deep; the pictures in a folder with
 * a `.gltf` are left out, since they are that model's. Reads folders: call it away from the UI
 * thread where they may be large.
 */
fun viewerFiles(paths: List<File>): List<ViewerFile> {
    val found = LinkedHashSet<File>()
    fun look(folder: File, depth: Int) {
        val inside = folder.listFiles().orEmpty().filter { !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
        val textured = inside.any { endingOf(it.name) == "gltf" }
        for (file in inside) {
            if (found.size >= MOST_FILES) return
            if (file.isDirectory) {
                if (depth > 0) look(file, depth - 1)
            } else if (endingOf(file.name) in OPENS && !(textured && endingOf(file.name) in PICTURES)) {
                found += file
            }
        }
    }
    // What was named itself is opened whatever it is called: the viewer says what is wrong with it.
    for (path in paths) if (path.isDirectory) look(path, 2) else if (!companion(path.name, paths.map { it.name })) found += path
    return found.map { file ->
        ViewerFile(file.name, file.length(), { uri -> fileBeside(file, uri) }) { withContext(Dispatchers.IO) { file.readBytes() } }
    }
}

private const val MOST_FILES = 200

/** A file next to [file] or below its folder; what a model calls `../../secrets` is not looked for. */
private fun fileBeside(file: File, uri: String): ByteArray? {
    val folder = file.absoluteFile.parentFile?.canonicalFile ?: return null
    val wanted = File(folder, uri).canonicalFile
    return if (wanted.path.startsWith(folder.path + File.separator) && wanted.isFile) wanted.readBytes() else null
}

/** Whether [name] is there for a `.gltf` among [all]: its buffer or one of its pictures. */
internal fun companion(name: String, all: List<String>): Boolean =
    endingOf(name) != "gltf" && all.any { endingOf(it) == "gltf" } && (endingOf(name) == "bin" || endingOf(name) in PICTURES)

/**
 * The files the system's picker answered with, or a browser's page was given, each with the others
 * at hand. What the viewer does not show is left out where there is something that it does: a
 * folder of a model has its licence in it.
 */
internal suspend fun viewerFilesOf(picked: List<PickedFile>): List<ViewerFile> {
    val names = picked.map { it.name }
    val helpers = picked.filter { companion(it.name, names) }.associate { it.name to it.read() }
    val own = picked.filter { !companion(it.name, names) }
    return own.filter { endingOf(it.name) in OPENS }.ifEmpty { own }.map { file ->
        ViewerFile(file.name, file.size, { uri -> helpers[uri.substringAfterLast('/')] }) { file.read() }
    }
}
