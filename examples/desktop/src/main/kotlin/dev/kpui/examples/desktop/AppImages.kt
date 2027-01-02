package dev.kpui.examples.desktop

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.SearchQuery
import dev.kpui.editor.ui.BottomTool
import dev.kpui.editor.ui.IdeView
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calculator.calculatorThemes
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileSource
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.files.Space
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
 * made-up data, and the code editor in a window, into the pictures of the project site. Run it with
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
            val disk = DiskFiles(root, io = Dispatchers.Unconfined)
            // A phone's storage, not the disk of the machine that draws the picture.
            val source = object : FileSource by disk {
                override suspend fun space() = Space(total = 256_000_000_000, free = 148_000_000_000)
            }
            FilesModel(source).also { it.start() }.let { FilesView(it, filesThemes(mode)) }
        }
        root.deleteRecursively()
    }
    editor(File(directory, "editor-dark.png"))
}

/** The code editor on a small project that uses kpui, with what it found of "count" below. */
private fun editor(file: File) {
    val root = kotlin.io.path.createTempDirectory("kpui-editor").toFile().resolve("counter")
    for ((path, text) in Project) root.resolve(path).apply { parentFile.mkdirs() }.writeText(text)
    val clock = VirtualClock()
    val ide = IdeView(NioProjectFs, root.path)
    val window = HeadlessWindow(1100, 700, scale = 2f, clock = clock) { Themed(Theme.dark(), ide) }
    // Folders are listed and files read on another thread, which the virtual clock knows nothing of.
    fun settle() = repeat(40) { clock.advance(10); window.renderFrame(); Thread.sleep(5) }
    settle()
    for (folder in listOf("src", "src/main", "src/main/kotlin")) {
        ide.toggle("${root.path}/$folder")
        settle()
    }
    ide.open("${root.path}/src/main/kotlin/Main.kt")
    ide.open("${root.path}/src/main/kotlin/Counter.kt")
    settle()
    ide.findInFiles(SearchQuery("count"))
    ide.bottomTool = BottomTool.Find
    settle()
    window.screenshot(file)
    window.dispose()
    root.parentFile.deleteRecursively()
    println("wrote ${file.absolutePath}")
}

/** [inner] in [theme], whatever the system's appearance is. */
internal class Themed(private val theme: Theme, private val inner: View) : View() {
    override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
}

private val Project = mapOf(
    "README.md" to "# Counter\n\nA first program with kpui.\n",
    "build.gradle.kts" to """
        plugins { kotlin("jvm") version "2.4.20" }

        dependencies {
            implementation("io.github.est2374:kpui-components:0.1.0")
        }
    """.trimIndent() + "\n",
    "settings.gradle.kts" to "rootProject.name = \"counter\"\n",
    "src/main/kotlin/Main.kt" to """
        import dev.kpui.desktop.*

        fun main() = application {
            window(title = "Counter") { Counter() }
        }
    """.trimIndent() + "\n",
    "src/main/kotlin/Counter.kt" to """
        import dev.kpui.*

        /** Counts what is clicked; assigning a state redraws the views that read it. */
        class Counter : View() {
            private var count by state(0)

            override fun render() = surface {
                col(); center(); gap(12.px)

                text("Count: ${'$'}count") { size(20.px) }

                div {
                    row(); gap(8.px)
                    button("−1") {
                        disabled(count == 0)
                        onClick { count-- }
                    }
                    button("+1", ButtonVariant.Primary) {
                        onClick { count++ }
                    }
                }
            }
        }
    """.trimIndent() + "\n",
)
