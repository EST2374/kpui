package dev.kpui.examples.desktop

import dev.kpui.VirtualClock
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaSceneRenderer
import dev.kpui.examples.apps.isle.IslandScene
import dev.kpui.examples.apps.isle.IsleSeason
import dev.kpui.examples.apps.launcher.SampleCatalog
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** Seconds of the film and the minute of the day at each, with even steps between; `DAY` in `site/landing.js` says the same. */
private val day = listOf(0f to 1190, 2.5f to 1240, 7f to 1500, 9f to 1730, 11.5f to 1825, 14f to 2000, 17f to 2500, 20f to 2630)

private const val SECONDS = 20
private const val FRAMES_A_SECOND = 60
private const val FRAMES = SECONDS * FRAMES_A_SECOND

/** Milliseconds of the island's life from frame to frame. All the same, or what moves evenly would tremble. */
private const val STEP = 17L

/** The film in seconds of the island's life: after them all that moves is where it was, and the film goes round without a seam. */
private const val ROUND = FRAMES * STEP / 1000f

/** So many frames go by before the film begins: until then the camera arrives and the apps come. */
private const val BEFORE = 5 * FRAMES_A_SECOND

/** The film's pixels to one of the window's, and how much larger still it is drawn: the edges of triangles are smooth only after that. */
private const val SCALE = 2
private const val FINER = 2

/** A film, the size of its window and how the island stands in it. */
private class Film(val name: String, val width: Int, val height: Int, val lower: Float, val zoom: Float)

private val films = listOf(Film("wide", 1280, 720, lower = 1.53f, zoom = 0.65f), Film("tall", 480, 860, lower = 1.4f, zoom = 0.84f))

private fun minuteAt(second: Float): Float {
    val t = second.mod(SECONDS.toFloat())
    val next = day.indexOfFirst { it.first > t }
    val (from, a) = day[next - 1]
    val (to, b) = day[next]
    return (a + (b - a) * (t - from) / (to - from)).mod(1440f)
}

/**
 * Films a day on the Isle launcher's island for the top of the site's start page: a wide film and
 * a tall one for phones. `./gradlew :examples:desktop:siteIsland` writes the frames to the first
 * folder and makes the videos, and a first picture of each, in the second one with ffmpeg.
 *
 * With a third argument only the frames at those seconds are written, to look at. A fourth is for
 * the program itself, which draws the frames in as many processes as the machine has processors:
 * each lives through the whole film, but draws only its own part of it.
 */
fun main(args: Array<String>) {
    val (frames, site) = args.take(2).map(::File)
    val at = args.getOrNull(2)
    val part = args.getOrNull(3)?.toInt()
    when {
        part != null -> {
            val parts = at!!.toInt()
            for (film in films) shoot(film, File(frames, film.name)) { it < FRAMES && it * parts / FRAMES == part }
        }
        at != null -> {
            val wanted = at.split(',').map { (it.toFloat() * FRAMES_A_SECOND).toInt() }
            for (film in films) shoot(film, File(frames, film.name)) { it in wanted }
        }
        else -> {
            val parts = Runtime.getRuntime().availableProcessors()
            val java = File(System.getProperty("java.home"), "bin/java").path
            val running = List(parts) {
                ProcessBuilder(
                    java, "-Djava.awt.headless=true", "-cp", System.getProperty("java.class.path"),
                    "dev.kpui.examples.desktop.SiteIslandKt", frames.path, site.path, "$parts", "$it",
                ).inheritIO().start()
            }
            check(running.map { it.waitFor() }.all { it == 0 }) { "a part of the film failed" }
            site.mkdirs()
            for (film in films) encode(File(frames, film.name), File(site, film.name), light = film.width > film.height)
        }
    }
}

/** Makes `[to].mp4` of the frames in [from], and the picture shown until it plays; with [light] also a smaller film for slower machines. */
private fun encode(from: File, to: File, light: Boolean) {
    fun ffmpeg(vararg options: String) {
        val done = ProcessBuilder(listOf("ffmpeg", "-loglevel", "error", "-y") + options).inheritIO().start().waitFor()
        check(done == 0) { "ffmpeg failed on ${from.path}" }
    }
    fun film(size: String, to: String) = ffmpeg(
        "-framerate", "$FRAMES_A_SECOND", "-i", File(from, "%04d.png").path, "-frames:v", "$FRAMES",
        "-vf", "scale=${size}out_color_matrix=bt709,format=yuv420p",
        // A key frame every second, so that the page's slider finds any hour quickly.
        "-c:v", "libx264", "-preset", "slower", "-crf", "$QUALITY", "-g", "$FRAMES_A_SECOND",
        "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709",
        "-movflags", "+faststart", "-an", to,
    )
    film("", "${to.path}.mp4")
    if (light) film("1600:900:", "${to.path}-light.mp4")
    ffmpeg("-i", "${to.path}.mp4", "-frames:v", "1", "-q:v", "3", "${to.path}.jpg")
}

/** x264's crf: the less, the sharper and the larger. */
private const val QUALITY = 26

private fun shoot(film: Film, directory: File, wanted: (Int) -> Boolean) {
    directory.mkdirs()
    var frame = 0
    val window = HeadlessWindow(film.width, film.height, clock = VirtualClock()) {
        IslandScene(
            SampleCatalog().apps(), film.lower, film.zoom, IsleSeason.Summer, ROUND,
            minute = { minuteAt(frame / FRAMES_A_SECOND.toFloat()) },
            // To one side and back, once in the film.
            turn = { 70f * sin(2f * PI.toFloat() * frame / FRAMES) },
        )
    }
    // Drawn here and not by the window's `screenshot`, which moves the clock on until all is still.
    val scale = (SCALE * FINER).toFloat()
    val large = Surface.makeRasterN32Premul(film.width * SCALE * FINER, film.height * SCALE * FINER)
    val small = Surface.makeRasterN32Premul(film.width * SCALE, film.height * SCALE)
    val renderer = SkiaSceneRenderer(large.canvas)
    // One more than the film has: it looks like the first, as `-Pat=0,20` shows.
    for (i in -BEFORE..FRAMES) {
        frame = i
        window.advance(STEP)
        val scene = window.window.draw(film.width.toFloat(), film.height.toFloat(), scale, window.timeNanos)
        if (i < 0 || !wanted(i)) continue
        large.canvas.save()
        large.canvas.scale(scale, scale)
        renderer.render(scene)
        large.canvas.restore()
        large.makeImageSnapshot().use { image ->
            small.canvas.drawImageRect(
                image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
                Rect.makeWH(small.width.toFloat(), small.height.toFloat()), SamplingMode.LINEAR, null, true,
            )
        }
        small.makeImageSnapshot().use { File(directory, "%04d.png".format(i)).writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    }
    window.dispose()
    println("filmed ${directory.absolutePath}")
}
