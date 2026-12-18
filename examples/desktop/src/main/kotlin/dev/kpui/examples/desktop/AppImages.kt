package dev.kpui.examples.desktop

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calculator.calculatorThemes
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.files.filesThemes
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.apps.weather.weatherThemes
import kotlinx.coroutines.Dispatchers
import java.io.File

/**
 * Renders the example apps at a phone's size (390 × 800, at twice the resolution) with their
 * made-up data, into the pictures of the project site's apps section. Run it with
 * `./gradlew :examples:desktop:appImages` after an app's look changed, and commit the pictures.
 */
fun main(args: Array<String>) {
    val directory = File(args.firstOrNull() ?: "site/images/apps")
    directory.mkdirs()
    val now = SampleDates.DEC_6_2026_NOON
    val modes = listOf(ThemeMode.Light, ThemeMode.Dark)

    fun shoot(name: String, prepare: (HeadlessWindow) -> Unit = {}, create: () -> View) {
        val window = HeadlessWindow(390, 800, scale = 2f, clock = VirtualClock()) { create() }
        window.advance(0)
        prepare(window)
        window.advance(500)
        val file = File(directory, "$name.png")
        window.screenshot(file)
        window.dispose()
        println("wrote ${file.absolutePath}")
    }

    shoot("launcher") {
        LauncherView(LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Friday, 18 December" }))
    }
    // The day's scene sets the weather's colours, so one picture serves both themes.
    shoot("weather") {
        val model = WeatherModel(SampleWeather { now }, clock = { now })
        model.resume()
        model.add(SampleWeather.PLACES[0])
        WeatherView(model, weatherThemes(ThemeMode.Light), animate = false)
    }
    for (mode in modes) {
        val suffix = mode.name.lowercase()
        shoot("calculator-$suffix", prepare = { window ->
            for (key in listOf("1", "2", "×", "3", "7")) window.clickText(key)
        }) {
            CalculatorView(CalculatorModel(), calculatorThemes(mode), NumberSymbols.English)
        }
        shoot("notes-$suffix") {
            NotesModel(io = Dispatchers.Unconfined).also { it.start() }.let { NotesView(it, notesThemes(mode)) }
        }
        val root = kotlin.io.path.createTempDirectory("kpui-files").toFile()
        SampleFiles.create(root, now)
        shoot("files-$suffix") {
            FilesModel(DiskFiles(root, io = Dispatchers.Unconfined)).also { it.start() }.let { FilesView(it, filesThemes(mode)) }
        }
        root.deleteRecursively()
    }
}
