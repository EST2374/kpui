package dev.kpui.shell

import dev.kpui.*
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.posix.*
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.WeakReference

/**
 * Finds the pictures the views name: files, icons of the system's themes, covers from the web and
 * pixels that came over D-Bus. kpui-native reads PNG; everything else goes through ImageMagick or
 * librsvg into PNG files under ~/.cache/kpui-shell, at the size it is shown.
 */
@OptIn(ExperimentalNativeApi::class)
internal class Pictures {
    private val cache = (environment("XDG_CACHE_HOME") ?: "${environment("HOME")}/.cache") + "/kpui-shell"
    private val pixels = LinkedHashMap<String, Image>()
    private val found = HashMap<String, String?>()
    private val dataDirectories = listOf(environment("XDG_DATA_HOME") ?: "${environment("HOME")}/.local/share") +
        (environment("XDG_DATA_DIRS") ?: "/usr/local/share:/usr/share").split(':')

    init { makeDirectories(cache) }

    /** Keeps [image] under a name of its own that [request] understands. On the UI thread, as all but the loading. */
    fun keep(name: String, image: Image): String {
        val key = "$PIXELS$name"
        pixels.remove(key)
        pixels[key] = image
        while (pixels.size > 80) pixels.remove(pixels.keys.first())
        return key
    }

    fun request(source: String): ImageRequest? {
        if (source.startsWith(PIXELS)) return pixels[source]?.let { Kept(source, it) }
        if (source.startsWith("https://")) return Web(source)
        val path = when {
            source.startsWith("file://") -> decoded(source.removePrefix("file://"))
            source.startsWith("/") -> source
            else -> found.getOrPut(source) { findIcon(source) }
        }
        return path?.takeIf { exists(it) }?.let(::File)
    }

    private fun findIcon(name: String): String? {
        if ('/' in name || name.isEmpty()) return null
        val plain = name.removeSuffix(".png").removeSuffix(".svg")
        for (data in dataDirectories) for (theme in listOf("hicolor", "breeze-dark", "Adwaita")) {
            val base = "$data/icons/$theme"
            if (!exists(base)) continue
            for (kind in listOf("apps", "status", "devices", "places")) {
                for (size in SIZES) for (end in listOf("svg", "png")) {
                    "$base/$size/$kind/$plain.$end".let { if (exists(it)) return it }
                }
                for (size in listOf("64", "48", "32", "22")) "$base/$kind/$size/$plain.svg".let { if (exists(it)) return it }
            }
        }
        return dataDirectories.flatMap { listOf("$it/pixmaps/$plain.png", "$it/pixmaps/$plain.svg", "$it/icons/$plain.png") }.firstOrNull(::exists)
    }

    private class Kept(override val key: Any, private val image: Image) : ImageRequest() {
        override suspend fun load(width: Int, height: Int): Image = image
    }

    private inner class File(private val path: String) : ImageRequest() {
        override val key: Any get() = path
        override suspend fun load(width: Int, height: Int): Image? = withContext(Threads.picture()) { read(path, width, height) }
    }

    /** The wallpaper at [path]: small for the panel, or as large as the screen. */
    fun wallpaper(path: String): ImageRequest? = path.takeIf(::exists)?.let(::Ground)

    private inner class Ground(private val path: String) : ImageRequest() {
        override val key: Any get() = "wallpaper:$path"
        override suspend fun load(width: Int, height: Int): Image? {
            val name = "$path $width $height"
            grounds[name]?.get()?.let { return it }
            val image = withContext(Threads.picture()) {
                (if (width <= SMALL_WIDTH && height <= SMALL_HEIGHT) small(path) else large(path, width, height))?.let(::decode)
            }
            if (image != null) {
                grounds.entries.removeAll { it.value.get() == null }
                grounds[name] = WeakReference(image)
            }
            return image
        }
    }

    /** The wallpapers some surface shows, so that the next one of that size, a phone's lock screen, has it at once. */
    private val grounds = HashMap<String, WeakReference<Image>>()

    /** For a screen that stands upright only what is seen there: most of a picture is to its left and right. */
    private fun large(path: String, width: Int, height: Int, runner: String = "") = fitted(path, width, height, largest = 1, runner, cut = height > width)

    /** The file with the wallpaper at [path] as the panel shows it, which its colour is found in as well. */
    private fun small(path: String, runner: String = "") = fitted(path, SMALL_WIDTH, SMALL_HEIGHT, largest = 1, runner)

    /**
     * Makes the files with the wallpaper at [path] that are not there yet: the small one, and one for
     * each of [sizes]. It takes a second for a large photo, and nobody waits for it.
     */
    fun prepare(path: String, sizes: Collection<Pair<Int, Int>>) {
        // On one processor, and only while nothing else wants it.
        val runner = "MAGICK_THREAD_LIMIT=1 nice -n 19 "
        small(path, runner)
        for ((width, height) in sizes) large(path, width, height, runner)
    }

    private inner class Web(private val url: String) : ImageRequest() {
        override val key: Any get() = url
        override suspend fun load(width: Int, height: Int): Image? = withContext(Threads.picture()) {
            val file = "$cache/web-${hash(url)}"
            if (!exists(file)) output(downloadCommand(url, "$file.part")) ?: return@withContext null
            if (!exists(file)) rename("$file.part", file)
            read(file, width, height)
        }
    }

    private fun read(path: String, width: Int, height: Int): Image? = fitted(path, width, height)?.let(::decode)

    /**
     * The file to read the picture at [path] from so that it covers [width] by [height] pixels:
     * itself where it is a PNG of up to [largest] times that, or else one that is made of it now or
     * was before, by a command that begins with [runner]; with [cut] without what is left over.
     */
    private fun fitted(path: String, width: Int, height: Int, largest: Int = 2, runner: String = "", cut: Boolean = false): String? {
        val head = head(path) ?: return null
        // The format is told by the first bytes, never by the name, and named to ImageMagick, which
        // would otherwise follow whatever the file claims to be.
        val format = when {
            head.startsWith(0x89, 'P'.code, 'N'.code, 'G'.code) -> "png"
            head.startsWith(0xFF, 0xD8) -> "jpeg"
            head.startsWith('R'.code, 'I'.code, 'F'.code, 'F'.code) -> "webp"
            head.startsWith('G'.code, 'I'.code, 'F'.code) -> "gif"
            '<'.code.toByte() in head -> "svg"
            else -> return null
        }
        if (format == "png" && head.size >= 24) {
            fun number(at: Int) = (0..3).fold(0) { all, i -> all shl 8 or (head[at + i].toInt() and 0xFF) }
            // Small enough to be read as it is.
            if (number(16) <= width * largest && number(20) <= height * largest) return path
        }
        val made = "$cache/${hash("$path ${modified(path)} $width $height${if (cut) " cut" else ""}")}.png"
        if (!exists(made)) {
            // The same one may be made ahead just now.
            val part = "$made.${pthread_self().toString(16)}.part"
            val done = if (format == "svg") output("rsvg-convert -w $width -h $height --keep-aspect-ratio -o ${quote(part)} -- ${quote(path)}")
            else output(
                // A JPEG can be read at a part of its size, which is all that a small picture needs. Packing the
                // result as tightly as it goes took most of the time, for a file that is a fifth smaller.
                "${runner}magick -define jpeg:size=${width * 2}x${height * 2} $format:${quote("$path[0]")} -resize '${width}x$height^' " +
                    (if (cut) "-gravity center -extent ${width}x$height " else "") +
                    "-strip -quality 10 png32:${quote(part)}",
            )
            if (done == null || rename(part, made) != 0) return null
        }
        return made
    }

    /** The [mainColor] of the picture at [path], null where it cannot be read. */
    fun color(path: String): Color? {
        val image = small(path)?.let(::decode) ?: return null
        val bytes = image.platformImage as? ByteArray ?: return null
        return mainColor(IntArray(bytes.size / 4) { at ->
            (bytes[at * 4].toInt() and 0xFF shl 16) or (bytes[at * 4 + 1].toInt() and 0xFF shl 8) or (bytes[at * 4 + 2].toInt() and 0xFF)
        })
    }

    private fun decode(path: String): Image? = try { readBytes(path)?.let(::decodeImage) } catch (_: Exception) { null }

    private fun head(path: String): ByteArray? {
        val file = fopen(path, "rbe") ?: return null
        val bytes = ByteArray(256)
        val count = bytes.usePinned { fread(it.addressOf(0), 1.convert(), bytes.size.convert(), file) }.toInt()
        fclose(file)
        return bytes.copyOf(count.coerceAtLeast(0))
    }

    private fun ByteArray.startsWith(vararg bytes: Int) = size >= bytes.size && bytes.indices.all { this[it] == bytes[it].toByte() }

    private fun modified(path: String): Long = memScoped {
        val about = alloc<stat>()
        if (stat(path, about.ptr) == 0) about.st_mtim.tv_sec else 0L
    }

    /** FNV-1a; names cache files, nothing more. */
    private fun hash(text: String): String =
        text.encodeToByteArray().fold(0xcbf29ce484222325uL) { hash, byte -> (hash xor (byte.toULong() and 0xFFu)) * 0x100000001b3uL }.toString(16)

    companion object {
        private const val PIXELS = "pixels:"

        /** A wallpaper in the panel, on a screen with up to two and a half pixels to one. */
        private const val SMALL_WIDTH = 480
        private const val SMALL_HEIGHT = 270
        private val SIZES = listOf("scalable", "256x256", "128x128", "96x96", "64x64", "48x48", "512x512", "32x32", "24x24", "22x22", "16x16")

        /** A picture from [bytes] as D-Bus sends them, [order] naming where red, green, blue and alpha are in a pixel (-1: opaque). */
        fun fromPixels(width: Int, height: Int, stride: Int, step: Int, bytes: ByteArray, order: IntArray): Image? {
            // As a Long: a row length near the largest number wrapped around to a small one, and the rows were read past the bytes' end.
            if (width !in 1..1024 || height !in 1..1024 || stride < width * step || bytes.size < stride.toLong() * (height - 1) + width * step) return null
            val out = ByteArray(width * height * 4)
            for (y in 0 until height) for (x in 0 until width) {
                val from = y * stride + x * step
                val to = (y * width + x) * 4
                val alpha = if (order[3] < 0) 255 else bytes[from + order[3]].toInt() and 0xFF
                for (c in 0..2) out[to + c] = ((bytes[from + order[c]].toInt() and 0xFF) * alpha / 255).toByte()
                out[to + 3] = alpha.toByte()
            }
            return Image(width, height, out)
        }
    }
}

/**
 * The command that fetches the picture at [url] into the file [to]. A player names the address, and a web
 * page or a podcast's feed may have given it to the player, so it is taken as it is: curl would read
 * `[1-900000]` in it as that many addresses to ask one after another.
 */
internal fun downloadCommand(url: String, to: String): String =
    "curl -fsSL --globoff --proto =https --max-time 15 --max-filesize 8000000 -o ${quote(to)} --url ${quote(url)}"

/** A path as a URL writes it, "%20" for a space. */
internal fun decoded(url: String): String {
    if ('%' !in url) return url
    val out = ArrayList<Byte>()
    val bytes = url.encodeToByteArray()
    var i = 0
    while (i < bytes.size) {
        val code = if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) bytes.decodeToString(i + 1, i + 3).toIntOrNull(16) else null
        if (code != null) { out.add(code.toByte()); i += 3 } else out.add(bytes[i++])
    }
    return out.toByteArray().decodeToString()
}

internal fun encoded(text: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        val char = (byte.toInt() and 0xFF).toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-_.~") append(char)
        else append('%').append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
    }
}
