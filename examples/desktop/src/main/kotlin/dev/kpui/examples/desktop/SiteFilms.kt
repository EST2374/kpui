package dev.kpui.examples.desktop

import dev.kpui.Point
import dev.kpui.ThemeMode
import dev.kpui.Themes
import dev.kpui.examples.gallery.GalleryView
import java.io.File

/**
 * Makes the short films of the project site with the samples of the gallery and the example apps.
 * Three of them are drawn elsewhere, and get their videos here once their frames are there.
 * `./gradlew :examples:desktop:siteFilms` writes the frames of every film to a folder of its name in
 * the first folder, and two videos and a picture of each to the second one with ffmpeg;
 * `-Pfilm=gallery` makes only that one. With `-Pat=3,8.5` only the frames at those seconds are
 * written, to look at, and no video is made.
 */
fun main(args: Array<String>) {
    val (frames, site) = args.take(2).map(::File)
    val name = System.getProperty("kpui.film")
    val at = System.getProperty("kpui.at")?.split(',')?.map { it.toFloat() }
    val chosen = siteFilms.filter { name == null || it.name == name }
    check(chosen.isNotEmpty()) { "no film is called $name, there are ${siteFilms.joinToString { it.name }}" }
    for (film in chosen) {
        val directory = File(frames, film.name)
        val wanted = at?.map { (it * film.rate).toInt().coerceAtMost(film.seconds * film.rate - 1) }
        if (film.view != null) FilmStage(film, directory) { wanted == null || it in wanted }.shoot()
        else if (name == null && !directory.exists()) {
            println("${film.name}: no frames in $directory, left as it is")
            continue
        }
        if (wanted == null) encode(film, directory, site)
    }
}

/** So many seconds before its end a film begins to turn into its first picture, where it starts again. */
private const val TURN = 0.4f

/** Makes the two videos and the first picture of [film] of the frames in [from]. */
private fun encode(film: SiteFilm, from: File, site: File) {
    site.mkdirs()
    fun ffmpeg(vararg options: String) {
        val done = ProcessBuilder(listOf("ffmpeg", "-loglevel", "error", "-y", "-threads", "4") + options)
            .also { it.environment()["SVT_LOG"] = "1" }.inheritIO().start().waitFor()
        check(done == 0) { "ffmpeg failed on ${from.path}" }
    }
    val count = film.seconds * film.rate
    check(File(from, "%04d.png".format(count - 1)).exists()) { "${film.name} needs $count frames in $from" }
    val (h264, av1) = film.crf
    fun video(to: String, format: String, vararg codec: String) = ffmpeg(
        "-framerate", "${film.rate}", "-i", File(from, "%04d.png").path,
        "-loop", "1", "-framerate", "${film.rate}", "-t", "1", "-i", File(from, "0000.png").path,
        "-filter_complex", "[0][1]xfade=duration=$TURN:offset=${film.seconds - TURN},scale=out_color_matrix=bt709,format=$format",
        "-frames:v", "$count", *codec, "-g", "${film.rate * 5}", "-threads", "4",
        "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709",
        "-movflags", "+faststart", "-an", File(site, to).path,
    )
    video("${film.name}.mp4", "yuv420p", "-c:v", "libx264", "-preset", "veryslow", "-refs", "4", "-tune", "animation", "-crf", "$h264")
    // Ten bits a colour take no more room here, and a sky has no steps.
    video("${film.name}.av1.mp4", "yuv420p10le", "-c:v", "libsvtav1", "-preset", "3", "-crf", "$av1", "-svtav1-params", "tune=0:lp=4")
    val poster = File(from, "%04d.png".format((film.poster * film.rate).toInt()))
    ffmpeg("-i", poster.path, "-c:v", "libwebp", "-quality", "82", "-compression_level", "6", File(site, "${film.name}.webp").path)
    for (file in listOf("${film.name}.av1.mp4", "${film.name}.mp4", "${film.name}.webp")) println("$file: ${File(site, file).length() / 1000} kB")
}

/** The films, in the order the site shows them. */
internal val siteFilms: List<SiteFilm> = listOf(
    SiteFilm(
        "gallery", 1280, 880, rate = 60, seconds = 15, poster = 12.6f, crf = 25 to 42, scale = 1.25f,
        themes = Themes(mode = ThemeMode.Light), view = { GalleryView() },
    ) { gallery() },
    phoneFilm(),
    editorFilm(),
    messengerFilm(),
    weatherFilm(),
    // Of pages in a browser, by examples/isle-web/scripts/film.js.
    SiteFilm("web", 1280, 800, rate = 30, seconds = 15, poster = 5.5f, crf = 24 to 40),
    // Of the Linux shell, which is no program of the JVM, by examples/shell/scripts/films.sh.
    SiteFilm("shell", 1600, 900, rate = 30, seconds = 17, poster = 8.2f, crf = 23 to 36),
    SiteFilm("phone-shell", 400, 860, rate = 60, seconds = 13, poster = 4.2f, crf = 25 to 42),
)

/** The component gallery: colours, a name, a slider, the dark theme, the long list and the figure that walks. */
private fun FilmStage.gallery() {
    fun swatch(name: String): Point {
        val word = textAt("Accent")
        return Point(word.x + 46f + 36f * listOf("Blue", "Violet", "Green", "Orange", "Pink").indexOf(name), word.y)
    }
    wait(0.4f)
    tap(swatch("Violet"))
    wait(0.3f)
    tap(swatch("Green"))
    wait(0.2f)
    tapText("Your name")
    // Aside, or the hand lies on what is typed.
    move(Point(hand.x + 30f, hand.y + 44f), 0.2f)
    type("Ada Lovelace", perSecond = 16f)
    wait(0.25f)
    val volume = textAt("Volume")
    drag(Point(volume.x + 104f, volume.y), Point(volume.x + 166f, volume.y), 0.6f, rest = 0.1f)
    until(5.2f)
    tapText("Dark")
    until(6.1f)
    // Beside the list, or it would take over the scrolling as soon as it is under the hand.
    move(Point(window.width * 0.34f, 440f))
    scroll(370f, 0.8f)
    move(Point(window.width * 0.56f, 230f))
    fling(50_000f, 2.7f)
    until(10.9f)
    tapId("walk-by-itself")
    val turn = textAt("35°")
    drag(Point(turn.x - 205f, turn.y), Point(turn.x - 60f, turn.y), 2.2f, rest = 0.1f)
}
