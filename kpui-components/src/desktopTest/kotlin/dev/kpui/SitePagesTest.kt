package dev.kpui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Keeps the project's site (`site/`) and its documents in step with the code: that the pages show
 * the samples [GuideSamplesTest] runs, that every component and style selector has its place on
 * them, that the names and the measurements on them exist, and that links lead somewhere. A new
 * component without a line on its page fails here, in the change that adds it, and not months later
 * when somebody reads the page.
 */
class SitePagesTest {
    private val root = File("..").canonicalFile
    private val site = File(root, "site")
    private val guides = pages("docs")
    private val components = pages("components")

    /** Pages with the guides' navigation that are a folder of their own. */
    private val alone = listOf("downloads", "numbers", "platforms").map { File(site, "$it/index.html") }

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

    /**
     * What a guide or a component's page calls by name has to be in the API dumps. It looks at what
     * is written as code in the text: what is called (`name(`, `name { }`), what comes after a dot
     * and what begins with a capital. It does not see a parameter's name that stands alone, nor a
     * name that exists, but in another class than the one the page means.
     */
    @Test
    fun theNamesOnThePagesExist() {
        val dumps = root.listFiles { file -> File(file, "api").isDirectory }!!.filter { it.name.startsWith("kpui-") }
            .flatMap { module -> File(module, "api").walk().filter { it.extension == "api" } }
        val known = HashSet<String>(FOREIGN)
        for (dump in dumps) dump.forEachLine { line -> WORD.findAll(line.substringBefore("//")).forEach { known += it.value } }
        assertTrue("textField" in known && "HeadlessWindow" in known, "the dumps are read: ${dumps.map { it.fromRoot() }}")
        // The views of the samples, and the parts of the style selectors, `slider.thumb`. A selector that
        // the code puts together, as `checkbox.indicator`, is found in the rules of a built-in theme.
        WORD.findAll(File("src/desktopTest/kotlin/dev/kpui/GuideSamplesTest.kt").readText()).forEach { known += it.value }
        for (file in sources()) for (selector in listOf(SELECTOR, RULE)) {
            selector.findAll(file.readText()).forEach { known += it.groupValues[1].split('.') }
        }
        val unknown = (guides + components).filter { "class=\"version\"" in it.readText() }.flatMap { page ->
            CODE.findAll(page.readText().replace(BLOCK, "")).map { it.groupValues[1].replace(TAG, "").unescaped().replace(QUOTED, "\"\"") }
                .filterNot { NO_KOTLIN.containsMatchIn(it) }
                .flatMap { code -> NAMES.flatMap { names -> names.findAll(code).map { it.groupValues[1] } }.filterNot { it in known }.map { "${page.fromRoot()}: $it in $code" } }
        }
        nothing(unknown.distinct(), "Names on the site that no API dump has")
    }

    /**
     * Every number in the tables and bars of the site's measurements is one of docs/PERFORMANCE.md.
     * That the number belongs to what stands beside it, a reader has to check.
     */
    @Test
    fun theMeasurementsAreTheDocuments() {
        fun numbers(text: String) = NUMBER.findAll(text.replace(GROUPED, "$1")).map { it.value }
        val measured = numbers(File(root, "docs/PERFORMANCE.md").readText()).toSet()
        val start = File(site, "index.html").readText()
        val section = start.substring(start.indexOf("<section id=\"numbers\""), start.indexOf("<section class=\"room\" id=\"gpui\""))
        val shown = mapOf(
            "site/index.html" to MEASURED.findAll(section).toList() + MEASURED.findAll(start.substringBefore("<section id=\"numbers\"").substringAfter("id=\"editor\"")),
            "site/numbers/index.html" to CELL.findAll(File(site, "numbers/index.html").readText()).toList(),
        )
        for ((page, found) in shown) assertTrue(found.size > 3, "the numbers of $page are found")
        val invented = shown.flatMap { (page, found) ->
            found.flatMap { match ->
                val text = match.groupValues[1].replace(TAG, "")
                numbers(text).filterNot { it in measured }.map { "$page: $it in $text" }
            }
        }
        nothing(invented, "Measurements on the site that docs/PERFORMANCE.md does not have")
    }

    @Test
    fun everyPageHasTheSameNavigation() {
        fun navigation(page: File) = NAVIGATION.find(page.readText())!!.value.replace(" aria-current=\"page\"", "")
        val first = navigation(guides.first())
        for (page in guides + components + alone) {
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
        val RULE = Regex("\\brule\\(\"([a-z.]+)\"")
        val LINK = Regex("(?:href|src|srcset)=\"([^\"]+)\"")
        val CODE = Regex("<code>(.*?)</code>", RegexOption.DOT_MATCHES_ALL)
        val BLOCK = Regex("<pre.*?</pre>", RegexOption.DOT_MATCHES_ALL)
        val QUOTED = Regex("\"[^\"]*\"")
        val WORD = Regex("[A-Za-z_]\\w*")
        /** Paths, commands, files, and the ends of selectors, `.primary`. */
        val NO_KOTLIN = Regex("[/\\\\]|\\.(md|kt|kts|json|css|glb|desktop|properties)\\b|^[:\\-.]")
        val NAMES = listOf(Regex("\\b([A-Za-z_]\\w*)\\s*(?=[({])"), Regex("[\\w)]\\.([A-Za-z_]\\w*)"), Regex("\\b([A-Z]\\w*[a-z]\\w*)"))
        /** What the pages name that is Kotlin's, Android's, Gradle's or this test's. */
        val FOREIGN = listOf("Application", "Dispatchers", "GuideSamplesTest", "IO", "Main", "dir", "github", "if", "includeBuild")
        /** The bars and the large numbers of the start page, and a cell of a table. */
        val MEASURED = Regex("<(?:span class=\"track\"[^>]*|dd class=\"big\")>(.*?)</(?:span></dd|dd)>")
        val CELL = Regex("<td>(.*?)</td>")
        val NUMBER = Regex("\\d+(?:\\.\\d+)?")
        val GROUPED = Regex("(\\d)[ ,\u00a0](?=\\d{3}(?!\\d))")
        val FENCE = Regex("```.*?```", RegexOption.DOT_MATCHES_ALL)
        val INLINE_CODE = Regex("`[^`\\n]*`")
        val MARKDOWN_LINK = Regex("]\\(([^)\\s]+)\\)")
    }
}
