package dev.kpui.examples.messenger

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * The JVM has nothing that reads a video, so the picture comes from `ffmpeg` where that is
 * installed, and from nowhere else. It is told which kind of file it gets and to read nothing
 * but that file: a file that calls itself a video can be a list of other files and addresses.
 */
internal actual suspend fun videoStill(bytes: ByteArray): VideoStill? {
    val program = VideoTool.program ?: return null
    val format = if (isMp4(bytes)) "mov" else if (isMatroska(bytes)) "matroska" else return null
    val folder = try {
        Files.createTempDirectory("kpui-video")
    } catch (_: IOException) {
        return null
    }
    val video = folder.resolve("video")
    val still = folder.resolve("still.bmp")
    val said = folder.resolve("said")
    try {
        Files.write(video, bytes)
        // A video shorter than that has no picture there.
        for (at in listOf(STILL_AT_MILLIS, 0L)) {
            if (!look(program, format, video, still, said, at)) return null
            val whole = if (Files.exists(still) && Files.size(still) > BMP_HEAD) Files.readAllBytes(still) else continue
            val picture = readPicture(whole, MatrixFiles.SMALL_SIDE, MatrixFiles.SMALL_SIDE) ?: continue
            // ffmpeg writes it as large as the video plays, and turned as it was held.
            return VideoStill(picture, abs(whole.int(18)), abs(whole.int(22)), lengthIn(Files.readString(said)))
        }
        return null
    } catch (_: IOException) {
        return null
    } finally {
        for (file in listOf(video, still, said, folder)) runCatching { Files.deleteIfExists(file) }
    }
}

// Whether ffmpeg ended by itself and in time.
private fun look(program: String, format: String, video: Path, still: Path, said: Path, at: Long): Boolean {
    Files.deleteIfExists(still)
    val asked = buildList {
        addAll(listOf(program, "-hide_banner", "-nostdin", "-y", "-protocol_whitelist", "file", "-f", format))
        // Such a file can name other files as its pictures.
        if (format == "mov") addAll(listOf("-enable_drefs", "0"))
        addAll(listOf("-ss", "${at / 1_000}.${(at % 1_000).toString().padStart(3, '0')}", "-i", video.toString()))
        addAll(listOf("-map", "0:v:0", "-frames:v", "1", "-an", "-sn", "-dn", "-c:v", "bmp", "-f", "image2", "-update", "1", still.toString()))
    }
    val process = ProcessBuilder(asked).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(said.toFile()).start()
    if (!process.waitFor(VideoTool.SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return false
    }
    return true
}

private const val BMP_HEAD = 54

private fun ByteArray.int(at: Int): Int =
    (this[at].toInt() and 0xFF) or (this[at + 1].toInt() and 0xFF shl 8) or (this[at + 2].toInt() and 0xFF shl 16) or (this[at + 3].toInt() and 0xFF shl 24)

// "Duration: 00:01:12.48," in what ffmpeg says of a file; "N/A" where the file doesn't know.
private fun lengthIn(said: String): Long {
    val found = Regex("""Duration: (\d+):(\d\d):(\d\d)\.(\d\d)""").find(said) ?: return 0
    val (hours, minutes, seconds, hundredths) = found.destructured
    return ((hours.toLong() * 60 + minutes.toLong()) * 60 + seconds.toLong()) * 1_000 + hundredths.toLong() * 10
}

/** Where `ffmpeg` is on this machine. */
internal object VideoTool {
    /** The program, or `null` where there is none; a test takes it away. */
    var program: String? = find()

    /** A picture that takes longer is not waited for. */
    const val SECONDS = 20L

    private fun find(): String? {
        val name = if (System.getProperty("os.name").startsWith("Windows")) "ffmpeg.exe" else "ffmpeg"
        return System.getenv("PATH").orEmpty().split(File.pathSeparator).filter { it.isNotEmpty() }.map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }?.path
    }
}
