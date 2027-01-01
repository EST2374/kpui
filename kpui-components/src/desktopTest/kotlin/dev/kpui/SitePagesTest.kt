package dev.kpui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Keeps the project's site (`site/`) and its documents in step with the code: that the pages show
 * the samples [GuideSamplesTest] runs, that every component and style selector has its place on
 * them, and that links lead somewhere. A new component without a line on its page fails here,
 * in the change that adds it, and not months later when somebody reads the page.
 */
class SitePagesTest {
    private val root = File("..").canonicalFile
    private val site = File(root, "site")
    private val guides = pages("docs")
    private val components = pages("components")

    private fun pages(folder: String): List<File> =
        File(site, folder).listFiles { file -> file.extension == "html" }!!.sortedBy { it.name }.also { check(it.isNotEmpty()) }

    private fun sources(): List<File> = File("src/commonMain").walk().filter { it.extension == "kt" }.toList().also { check(it.isNotEmpty()) }

    private fun File.fromRoot(): String = relativeTo(root).invariantSeparatorsPath

    private fun String.unescaped(): String =
        replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'").replace("&amp;", "&")

    private fun String.withoutSpaces(): String = filterNot { it.isWhitespace() }

    private fun nothing(found: List<String>, what: String) = assertTrue(found.isEmpty(), "$what:\n" + found.joinToString("\n"))

    @Test
    fun everySampleIsOneThatRuns() {
        val tested = File("src/desktopTest/kotlin/dev/kpui/GuideSamplesTest.kt").readText().withoutSpaces()
        val unknown = (guides + components).flatMap { page ->
            SAMPLE.findAll(page.readText()).map { it.groupValues[1].replace(TAG, "").unescaped().replace(IMPORT, "") }
                .filter { it.withoutSpaces() !in tested }
                .map { "${page.fromRoot()}: ${it.trim().lineSequence().first()}" }
        }
        // A sample that needs a host of its own (an activity, a page) is <pre class="code" data-untested>.
        nothing(unknown, "Samples that are not in GuideSamplesTest as the page shows them")
    }

    @Test
    fun everyComponentHasItsPlace() {
        val shown = (components + File(site, "docs/theming.html")).joinToString("\n") { it.readText() }
        val builders = sources().flatMap { file -> BUILDER.findAll(file.readText()).map { it.groupValues[1] } }.toSortedSet()
        assertTrue("button" in builders && "datePicker" in builders, "the components are found: $builders")
        nothing(builders.filterNot { Regex("\\b$it\\b").containsMatchIn(shown) }, "Components that neither a page in site/components nor the guide to theming names")
    }

    @Test
    fun everyStyleSelectorIsNamed() {
        val shown = components.joinToString("\n") { it.readText() }
        val selectors = sources().flatMap { file -> SELECTOR.findAll(file.readText()).map { it.groupValues[1] } }.toSortedSet()
        assertTrue("button" in selectors && "switch.thumb.on" in selectors, "the selectors are found: $selectors")
        nothing(selectors.filterNot { it in shown }, "Style selectors no page in site/components names")
    }

    @Test
    fun everyPageHasTheSameNavigation() {
        fun navigation(page: File) = NAVIGATION.find(page.readText())!!.value.replace(" aria-current=\"page\"", "")
        val first = navigation(guides.first())
        for (page in guides + components) {
            assertEquals(first, navigation(page), "the pages beside ${page.fromRoot()}")
            val name = "../${page.parentFile.name}/${page.name}"
            assertTrue("href=\"$name\"" in first, "$name is in no page's navigation")
        }
    }

    @Test
    fun theSitesLinksLeadSomewhere() {
        val broken = site.walk().filter { it.extension == "html" }.flatMap { page ->
            LINK.findAll(page.readText()).map { it.groupValues[1].unescaped() }.filterNot { leadsSomewhere(page, it) }.map { "${page.fromRoot()}: $it" }
        }
        nothing(broken.toList(), "Links of the site that lead nowhere")
    }

    @Test
    fun theDocumentsLinksLeadSomewhere() {
        val documents = File(root, "docs").listFiles { file -> file.extension == "md" }!!.toList() +
            listOf("README.md", "AGENTS.md", "CONTRIBUTING.md", "CHANGELOG.md", "examples/apps/AGENTS.md").map { File(root, it) }.filter { it.exists() }
        val broken = documents.flatMap { document ->
            MARKDOWN_LINK.findAll(document.readText().replace(FENCE, "").replace(INLINE_CODE, "")).map { it.groupValues[1] }
                .filterNot { leadsSomewhere(document, it) }.map { "${document.fromRoot()}: $it" }
        }
        nothing(broken, "Links of the documents that lead nowhere")
    }

    private fun leadsSomewhere(from: File, link: String): Boolean {
        val inRepository = link.removePrefix(REPOSITORY)
        val external = inRepository == link && Regex("^([a-z]+:|//)").containsMatchIn(link)
        if (external) return true
        val base = if (inRepository != link) root else from.parentFile
        val path = inRepository.substringBefore('#').substringBefore('?')
        val target = if (path.isEmpty()) from else File(base, path).normalize()
        // What the Pages workflow puts beside the site: the API reference, the gallery, the apps and the screenshots.
        val whole = target.invariantSeparatorsPath
        val deployed = whole.removePrefix(site.invariantSeparatorsPath + "/")
        if (deployed != whole && DEPLOYED.any { deployed == it || deployed.startsWith("$it/") }) return true
        if (deployed.startsWith("images/") && File(root, "docs/$deployed").exists()) return true
        if (!target.exists()) return false
        val anchor = inRepository.substringAfter('#', "")
        val file = if (target.isDirectory) File(target, "index.html") else target
        return anchor.isEmpty() || !file.exists() || anchor in anchors(file)
    }

    private fun anchors(file: File): Set<String> {
        val text = file.readText()
        val given = Regex("(?:id|name)=\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }.toSet()
        if (file.extension != "md") return given
        // GitHub's names for headings: small letters, spaces as dashes, a number where one repeats.
        val seen = HashMap<String, Int>()
        return given + Regex("(?m)^#+ (.*)$").findAll(text.replace(FENCE, "")).map { heading ->
            val words = heading.groupValues[1].replace(Regex("\\[([^]]*)]\\([^)]*\\)"), "$1").replace(Regex("[`*]"), "").trim().lowercase()
            val name = words.filter { it.isLetterOrDigit() || it in "_- " }.replace(' ', '-')
            val times = seen.merge(name, 1, Int::plus)!!
            if (times == 1) name else "$name-${times - 1}"
        }
    }

    private companion object {
        const val REPOSITORY = "https://github.com/EST2374/kpui/blob/main/"
        val DEPLOYED = listOf("api", "gallery", "try", "editor", "apps", "fdroid")
        val SAMPLE = Regex("<pre class=\"code\"><code[^>]*>(.*?)</code></pre>", RegexOption.DOT_MATCHES_ALL)
        val NAVIGATION = Regex("<nav class=\"docs-nav\".*?</nav>", RegexOption.DOT_MATCHES_ALL)
        val TAG = Regex("<[^>]+>")
        val IMPORT = Regex("(?m)^import .*$")
        val BUILDER = Regex("(?m)^fun ParentElement\\.(\\w+)\\(")
        val SELECTOR = Regex("styles\\.apply\\([^\"\\n]*\"([a-z.]+)\"")
        val LINK = Regex("(?:href|src|srcset)=\"([^\"]+)\"")
        val FENCE = Regex("```.*?```", RegexOption.DOT_MATCHES_ALL)
        val INLINE_CODE = Regex("`[^`\\n]*`")
        val MARKDOWN_LINK = Regex("]\\(([^)\\s]+)\\)")
    }
}
