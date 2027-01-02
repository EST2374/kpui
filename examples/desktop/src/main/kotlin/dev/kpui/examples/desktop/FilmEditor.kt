package dev.kpui.examples.desktop

import dev.kpui.Keys
import dev.kpui.Modifiers
import dev.kpui.Point
import dev.kpui.Theme
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.ui.IdeView
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * The code editor on a small made-up project with a Git history of its own, in a folder that is gone
 * afterwards: a file opened by its name, a line typed with completion, a name changed wherever it
 * is used, a search through the files and a commit.
 */
internal fun editorFilm(): SiteFilm {
    lateinit var folder: File
    lateinit var ide: IdeView
    return SiteFilm(
        "editor", 1280, 800, scale = 4f / 3f, rate = 30, seconds = 20, poster = 6.5f, crf = 23 to 36, background = true,
        view = {
            folder = createTempDirectory("kpui-film").toFile()
            val root = folder.resolve("teatime")
            for ((path, text) in TeaProject) root.resolve(path).apply { parentFile.mkdirs() }.writeText(text)
            history(root)
            Themed(Theme.dark(), IdeView(NioProjectFs, root.path).also { ide = it })
        },
        end = { folder.deleteRecursively() },
    ) {
        val control = Modifiers(control = true)
        val controlShift = Modifiers(control = true, shift = true)
        /** Where [piece] of the line [line] stands on the screen: every letter of the code is as wide as the next. */
        fun inCode(line: String, piece: String): Point {
            val found = window.find { it.isVisible && it.text?.contains(line) == true }.first()
            val letter = found.bounds.width / found.text!!.length
            return Point(found.bounds.x + letter * (found.text!!.indexOf(piece) + 0.5f), found.center.y)
        }
        wait(0.5f)
        key("n", controlShift)
        wait(0.35f)
        type("teat", perSecond = 8f)
        wait(0.6f)
        key(Keys.Enter)
        wait(0.7f)
        tap(inCode("size(48.px)", "}").let { Point(it.x + 30f, it.y) })
        move(Point(hand.x + 190f, hand.y - 70f), 0.3f)
        key(Keys.Enter)
        type("progressBar(le", perSecond = 13f)
        wait(0.6f)
        key(Keys.Enter)
        type(" / (tea.min", perSecond = 13f)
        wait(0.6f)
        key(Keys.Enter)
        type(" * 60f))", perSecond = 13f)
        wait(0.7f)
        tap(inCode("val m = left", "m ="))
        move(Point(hand.x + 330f, hand.y - 50f), 0.3f)
        key("f6", Modifiers(shift = true))
        wait(0.4f)
        type("minutes", perSecond = 11f)
        wait(0.4f)
        key(Keys.Enter)
        wait(1.4f)
        key("f", controlShift)
        wait(0.3f)
        type("Tea(", perSecond = 8f)
        wait(1.9f)
        key("k", control)
        wait(0.7f)
        type("Show how far the tea is", perSecond = 18f)
        wait(0.3f)
        tapId("commit")
    }
}

/** Two commits by somebody made up, and none of what this computer's Git is told for its own user. */
private fun history(root: File) {
    fun git(vararg arguments: String) {
        val process = ProcessBuilder(listOf("git") + arguments).directory(root).redirectErrorStream(true)
        process.environment() += mapOf(
            "GIT_CONFIG_GLOBAL" to "/dev/null", "GIT_CONFIG_SYSTEM" to "/dev/null",
            "GIT_AUTHOR_DATE" to "2026-12-02T09:41:00Z", "GIT_COMMITTER_DATE" to "2026-12-02T09:41:00Z",
        )
        val running = process.start()
        val said = running.inputStream.bufferedReader().readText()
        check(running.waitFor() == 0) { "git ${arguments.joinToString(" ")}: $said" }
    }
    git("init", "-q", "-b", "main")
    // In the project itself, since the commit in the film is made by the editor, which asks the user's Git.
    for ((key, value) in listOf("user.name" to "Ada", "user.email" to "ada@example.com", "commit.gpgsign" to "false", "core.hooksPath" to "/dev/null")) git("config", key, value)
    git("add", "README.md", "build.gradle.kts", "settings.gradle.kts")
    git("commit", "-q", "-m", "Start a project")
    git("add", ".")
    git("commit", "-q", "-m", "Count down while a tea steeps")
}

private val TeaProject = mapOf(
    "README.md" to "# Tea time\n\nA timer for a cup of tea, made with kpui.\n",
    "build.gradle.kts" to "plugins { kotlin(\"jvm\") version \"2.4.20\" }\n\ndependencies {\n    implementation(\"io.github.est2374:kpui-components:0.1.0\")\n}\n",
    "settings.gradle.kts" to "rootProject.name = \"teatime\"\n",
    "src/Main.kt" to "package tea\n\nimport dev.kpui.desktop.*\n\nfun main() = application {\n    window(title = \"Tea time\") { TeaTimer(Teas.first()) }\n}\n",
    "src/Tea.kt" to """
        package tea

        /** A tea, how hot the water is and how long it steeps. */
        data class Tea(val name: String, val degrees: Int, val minutes: Int)

        val Teas = listOf(
            Tea("Sencha", 70, 2),
            Tea("Darjeeling", 90, 3),
            Tea("Earl Grey", 95, 4),
            Tea("Rooibos", 100, 8),
        )
    """.trimIndent() + "\n",
    "src/TeaTimer.kt" to """
        package tea

        import dev.kpui.*
        import kotlinx.coroutines.delay

        /** Counts down while a [tea] steeps. */
        class TeaTimer(private val tea: Tea) : View() {
            private var left by state(tea.minutes * 60)

            fun start() = launch {
                while (left > 0) { delay(1_000); left-- }
            }

            override fun render() = surface {
                col(); center(); gap(16.px)

                val m = left / 60
                val s = (left % 60).toString().padStart(2, '0')
                text("${'$'}{tea.name}, ${'$'}{tea.degrees} °C")
                text("${'$'}m:${'$'}s") { size(48.px) }

                button("Start") { onClick { start() } }
            }
        }
    """.trimIndent() + "\n",
)
