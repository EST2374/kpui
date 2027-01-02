package dev.kpui.skin

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What a skin is made of: its [manifest] and the bytes of the [files] with its pictures, by the names that the
 * manifest calls them (`wood.png`). A skin without pictures is its manifest alone; one with pictures is given
 * to others as a ZIP file ([read]) with `manifest.json` in it and the pictures in a folder `assets`.
 *
 * Nothing in here is checked yet beyond what [read] does: that is for [SkinValidator.check].
 */
class SkinPackage(val manifest: String, val files: Map<String, ByteArray> = emptyMap()) {
    /** What is in the file and was not read, for its designer. */
    internal var notes: List<SkinIssue> = emptyList()
        private set

    /** Whether it has the same manifest and the same files. */
    fun isSame(other: SkinPackage?): Boolean =
        other != null && manifest == other.manifest && files.keys == other.files.keys && files.all { (name, bytes) -> bytes.contentEquals(other.files.getValue(name)) }

    /**
     * Its pictures, decoded on a thread in the background. One that is none, or a larger one than a skin may have, is
     * left out and told to [issues]. How large they are is known from the first bytes of each, before the first is decoded.
     */
    internal suspend fun pictures(issues: MutableList<SkinIssue>): Map<String, SkinPicture> {
        if (files.isEmpty()) return emptyMap()
        fun wrong(name: String, message: String) { issues.add(SkinIssue(SkinPart.Value, "$FOLDER$name", message)) }
        if (files.size > MAX_PICTURES) {
            wrong("", "${files.size} pictures; $MAX_PICTURES are allowed")
            return emptyMap()
        }
        var pixels = 0L
        val fit = files.filter { (name, bytes) ->
            val size = sizeOfPicture(bytes)
            when {
                !isPicture(name) -> wrong(name, NAMED)
                size == null -> wrong(name, "no PNG, JPEG or WebP picture that stands still")
                size.first > MAX_SIDE || size.second > MAX_SIDE -> wrong(name, "${size.first} × ${size.second} pixels; at most $MAX_SIDE × $MAX_SIDE are allowed")
                else -> {
                    pixels += size.first.toLong() * size.second
                    return@filter true
                }
            }
            false
        }
        if (pixels > MAX_PIXELS) {
            wrong("", "${pixels / 1_000_000} million pixels in all pictures together; ${MAX_PIXELS / 1_000_000} million are allowed")
            return emptyMap()
        }
        val decoded = withContext(Dispatchers.Default) { fit.mapValues { (_, bytes) -> decoded(bytes) } }
        for ((name, picture) in decoded) if (picture == null) wrong(name, "cannot be read")
        @Suppress("UNCHECKED_CAST")
        return decoded.filterValues { it != null } as Map<String, SkinPicture>
    }

    private fun decoded(bytes: ByteArray): SkinPicture? = try {
        val (width, height) = sizeOfPicture(bytes)!!
        // A file whose first bytes say one size and whose picture has another is not what was looked at.
        decodeImage(bytes).takeIf { it.width == width && it.height == height }?.let(SkinPicture::of)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Whatever a decoder throws for bytes from a stranger.
        null
    }

    companion object {
        /** The largest file a skin may be. */
        const val MAX_BYTES = 4 * 1024 * 1024

        /** As much as all of its files may be, unpacked. Pictures are packed already, so it is hardly more. */
        const val MAX_UNPACKED = 8 * 1024 * 1024

        /** As many pictures as it may have, and how large they may be: each one, and all of them together. */
        const val MAX_PICTURES = 24
        const val MAX_SIDE = 2048
        const val MAX_PIXELS = 8_000_000L

        private const val MANIFEST = "manifest.json"
        private const val FOLDER = "assets/"
        private const val NAMED = "not read: letters, digits, dots, hyphens and underscores are expected, and .png, .jpg or .webp at the end"
        private val PICTURE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,50}\\.(png|jpe?g|webp)", RegexOption.IGNORE_CASE)

        /** Whether [name] is one that a picture may have. */
        fun isPicture(name: String): Boolean = PICTURE.matches(name)

        /** Whether [bytes] are a ZIP file, and not a manifest alone. */
        fun isZip(bytes: ByteArray): Boolean = SkinZip.isZip(bytes)

        /**
         * Opens a ZIP file. Throws a [SkinFileException] for one that is damaged, that has no manifest, or that is
         * made to do harm: its files are counted and measured before any is unpacked, and nothing is written
         * anywhere. An archive of a folder, with that folder around the manifest, is as good; what else is in it
         * is left alone.
         */
        suspend fun read(zip: ByteArray): SkinPackage = withContext(Dispatchers.Default) {
            if (zip.size > MAX_BYTES) throw SkinFileException("it is larger than ${MAX_BYTES / (1024 * 1024)} MB")
            // What a Mac and Windows put beside everybody's files.
            val there = SkinZip.entries(zip).filter { !it.name.startsWith("__MACOSX/") && !it.name.substringAfterLast('/').startsWith('.') }
            val manifest = there.filter { it.name.substringAfterLast('/') == MANIFEST && it.name.count { char -> char == '/' } <= 1 }.minByOrNull { it.name.length }
                ?: throw SkinFileException("there is no $MANIFEST in it")
            val root = manifest.name.removeSuffix(MANIFEST)
            val (pictures, others) = (there - manifest).partition { it.name.startsWith(root + FOLDER) && isPicture(it.name.substring(root.length + FOLDER.length)) }
            if (manifest.size > SkinManifest.MAX_LENGTH * 4) throw SkinFileException("its $MANIFEST is longer than ${SkinManifest.MAX_LENGTH} characters")
            if (pictures.size > MAX_PICTURES) throw SkinFileException("there are ${pictures.size} pictures in it, $MAX_PICTURES are allowed")
            if (manifest.size + pictures.sumOf { it.size.toLong() } > MAX_UNPACKED) throw SkinFileException("it is larger than ${MAX_UNPACKED / (1024 * 1024)} MB once it is unpacked")
            SkinPackage(text(SkinZip.read(zip, manifest)), pictures.associate { it.name.substring(root.length + FOLDER.length) to SkinZip.read(zip, it) }).apply {
                notes = others.map { one ->
                    val path = one.name.removePrefix(root)
                    SkinIssue(SkinPart.Value, path.take(60), if (path.startsWith(FOLDER)) NAMED else "not read: pictures are in the folder ${FOLDER.dropLast(1)}", isError = false)
                }
            }
        }

        /** The ZIP file that [read] makes this [manifest] and the pictures in [files] of. */
        internal fun write(manifest: String, files: Map<String, ByteArray>): ByteArray =
            SkinZip.write(mapOf(MANIFEST to manifest.encodeToByteArray()) + files.mapKeys { FOLDER + it.key })

        /** The manifest that [bytes] are. Some editors on Windows put a mark before the text. */
        internal fun text(bytes: ByteArray): String = bytes.decodeToString().removePrefix("\uFEFF")
    }
}
