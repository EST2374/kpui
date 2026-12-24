// The fonts of a page (roadmap M10), shared by the pages of the examples: examples/web (the
// gallery and the site's demos) and examples/isle-web (Isle and the apps). Registers the task
// `collectFonts`, whose output a page adds to its resources:
//   extra["kpuiShownSources"] = files(...)          // before applying this script
//   apply(from = rootProject.file("gradle/web-fonts.gradle.kts"))
//   kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(tasks.named("collectFonts")) }
//
// A page cannot use the fonts of the machine it runs on, so it brings its own; fonts/fonts.json
// lists them for the page. Two sets:
// - "machine" (the default), for working on the page: what this machine has for the families
//   the JVM's screenshots use, as kpui-web's tests do: the default family and, for the scripts
//   the gallery shows beyond it, what fontconfig picks. With CJK and colour emoji that is
//   38 MB, too much for a visitor of the site.
// - "site" (-Pkpui.webFonts=site), what the project site publishes: Noto Sans in the weights the
//   gallery uses (Latin, Greek, Cyrillic), and Noto Sans Hebrew and Arabic for its
//   right-to-left examples, about 3 MB. Every other character the gallery's text shows (CJK,
//   colour emoji, a minus sign that Ubuntu's older Noto Sans lacks) comes from the font
//   fontconfig picks for it, cut down with fontTools' pyftsubset to just those characters:
//   whole, CJK and emoji would add 30 MB. Text a visitor types beyond them draws boxes. The
//   Pages workflow installs the fonts from Ubuntu's fonts-noto-core, fonts-noto-cjk and
//   fonts-noto-color-emoji, and pyftsubset from its fonttools.
val webFonts = providers.gradleProperty("kpui.webFonts").orElse("machine")

// The sources whose strings the page shows, for the characters the "site" set must cover: the
// build file that applies this script names them in `extra["kpuiShownSources"]` before it does.
val shownSources = extra["kpuiShownSources"] as FileCollection

// Whether the page shows text of fixed width (`fontFamily("monospace")`), which takes a font of its own.
val monospace = extra.has("kpuiMonospace") && extra["kpuiMonospace"] == true

val collectFonts = tasks.register("collectFonts") {
    description = "Copies the fonts the page shows into its resources."
    val out = layout.buildDirectory.dir("generated/fonts")
    val set = webFonts
    inputs.property("set", set)
    inputs.property("monospace", monospace)
    inputs.files(shownSources)
    outputs.dir(out)
    val sources = shownSources
    val work = temporaryDir
    val fixedWidth = monospace
    doLast {
        fun fontconfig(vararg args: String): List<Pair<String, Int>> = try {
            val process = ProcessBuilder(*args).redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().readText()
            process.waitFor()
            text.lines().map { it.trim() }.filter { it.contains('|') }.map {
                val (file, index) = it.split('|')
                file to (index.toIntOrNull() ?: 0)
            }
        } catch (e: java.io.IOException) {
            emptyList()
        }
        /** What [args] prints, or an empty string where the program is missing. */
        fun command(vararg args: String): String = try {
            val process = ProcessBuilder(*args).redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().readText()
            if (process.waitFor() != 0) throw GradleException("${args.first()} failed: $text")
            text
        } catch (e: java.io.IOException) {
            ""
        }

        /** The characters of a face, from fontconfig's charset (`20-7e a0 ...`, in hex). */
        fun coverage(file: String, index: Int): List<IntRange> =
            command("fc-query", "-i", "$index", "-f", "%{charset}", file).trim().split(' ').filter { it.isNotEmpty() }.map {
                val ends = it.split('-').map { hex -> hex.toInt(16) }
                ends.first()..ends.last()
            }

        /**
         * Faces for the characters in [sources] that none of [faces] has, each cut down to those
         * characters and written into [work]: the font fontconfig picks for a character, a colour one
         * for emoji. A character no font on the machine has is left to draw a box.
         */
        fun fallbackSubsets(faces: List<Pair<String, Int>>, sources: Set<File>, work: File): List<Pair<String, Int>> {
            val shown = sortedSetOf<Int>()
            val escape = Regex("""\\u([0-9a-fA-F]{4})""")
            for (source in sources) {
                val text = source.readText()
                text.codePoints().forEach { if (it >= 0x80) shown += it }
                // Not what only code meets: control characters, and U+FFFF, which is no character.
                escape.findAll(text).map { it.groupValues[1].toInt(16) }.filterTo(shown) { it >= 0x80 && Character.isDefined(it) }
            }
            val covered = faces.flatMap { (file, index) -> coverage(file, index) }
            val missing = shown.filter { c -> covered.none { c in it } }
            val coverages = mutableMapOf<Pair<String, Int>, List<IntRange>>()
            val chosen = linkedMapOf<Pair<String, Int>, MutableList<Int>>()
            for (c in missing) {
                val hex = c.toString(16)
                val pattern = if (c >= 0x1F000) ":charset=$hex:color=true:lang=und-zsye" else "Noto Sans:charset=$hex"
                val font = command("fc-match", "-f", "%{file}|%{index}", pattern).trim().split('|')
                    .takeIf { it.size == 2 }?.let { it[0] to (it[1].toIntOrNull() ?: 0) } ?: continue
                if (coverages.getOrPut(font) { coverage(font.first, font.second) }.none { c in it }) {
                    logger.warn("No font on this machine has U+${hex.uppercase()}; the web gallery draws a box for it")
                    continue
                }
                chosen.getOrPut(font) { mutableListOf() } += c
            }
            if (chosen.isNotEmpty() && command("pyftsubset", "--help").isEmpty()) {
                throw GradleException("The site's fonts need pyftsubset (Debian and Ubuntu: fonttools; or pip install fonttools)")
            }
            work.deleteRecursively()
            work.mkdirs()
            return chosen.map { (font, characters) ->
                val (file, index) = font
                // Emoji sequences join with ZWJ and take a variation selector; the face keeps both.
                val extra = if (characters.any { it >= 0x1F000 }) listOf(0x200D, 0xFE0F) else emptyList()
                val subset = work.resolve(File(file).nameWithoutExtension + "-$index-subset." + if (file.endsWith(".ttc")) "otf" else File(file).extension)
                command(
                    "pyftsubset", file, "--font-number=$index", "--output-file=$subset", "--layout-features=*",
                    "--unicodes=" + (characters + extra).joinToString(",") { "U+" + it.toString(16) },
                )
                subset.path to 0
            }
        }

        val all = mutableListOf<Pair<String, Int>>()
        when (val name = set.get()) {
            "machine" -> {
                var fonts = emptyList<Pair<String, Int>>()
                for (family in listOf("Inter", "Noto Sans", "Segoe UI", "Helvetica Neue", "Roboto")) {
                    fonts = fontconfig("fc-list", "-f", "%{file}|%{index}\n", "$family:scalable=true")
                        .filter { !it.first.endsWith(".pcf.gz") }.sortedBy { it.first }
                    if (fonts.isNotEmpty()) break
                }
                all += fonts
                if (fixedWidth) {
                    for (pattern in listOf("monospace:weight=80", "monospace:weight=200")) {
                        for (font in fontconfig("fc-match", "-f", "%{file}|%{index}\n", pattern)) if (font !in all) all.add(font)
                    }
                }
                // Hebrew, Arabic, Han, Hiragana, Hangul, and colour emoji, as the tests ask.
                val fallbacks = listOf("5e9", "645", "65e5", "3067", "d55c").map { ":charset=$it" } + ":charset=1f600:color=true:lang=und-zsye"
                for (pattern in fallbacks) {
                    for (font in fontconfig("fc-match", "-f", "%{file}|%{index}\n", pattern)) if (font !in all) all.add(font)
                }
            }
            "site" -> {
                // fontconfig's weights: 80 regular, 100 medium, 180 semi-bold, 200 bold. A weight
                // the machine lacks is made from the closest one, as on the desktop, so only
                // regular, italic and bold are required.
                val faces = listOfNotNull(
                    "Noto Sans:weight=80:slant=0" to true,
                    "Noto Sans:weight=80:slant=100" to true,
                    "Noto Sans:weight=100:slant=0" to false,
                    "Noto Sans:weight=180:slant=0" to false,
                    "Noto Sans:weight=200:slant=0" to true,
                    "Noto Sans Hebrew:weight=80" to true,
                    "Noto Sans Arabic:weight=80" to true,
                    ("Noto Sans Mono:weight=80" to true).takeIf { fixedWidth },
                    ("Noto Sans Mono:weight=200" to true).takeIf { fixedWidth },
                )
                for ((pattern, required) in faces) {
                    // fc-list matches exactly; a variable font would answer for every weight,
                    // and kpui-web draws only static ones.
                    val font = fontconfig("fc-list", "-f", "%{file}|%{index}\n", "$pattern:scalable=true:variable=false")
                        .filter { !it.first.endsWith(".pcf.gz") }.minByOrNull { it.first }
                    if (font != null) all += font
                    else if (required) throw GradleException("The site's fonts need $pattern (Debian and Ubuntu: fonts-noto-core, fonts-noto-mono)")
                }
                all += fallbackSubsets(all, sources.files, work)
            }
            else -> throw GradleException("kpui.webFonts is \"machine\" or \"site\", not \"$name\"")
        }
        val directory = out.get().asFile.resolve("fonts")
        directory.deleteRecursively()
        directory.mkdirs()
        val entries = all.mapIndexed { n, (file, index) ->
            val name = "$n-${File(file).name}"
            File(file).copyTo(directory.resolve(name))
            "{\"url\": \"fonts/$name\", \"index\": $index}"
        }
        directory.resolve("fonts.json").writeText(entries.joinToString(",\n  ", "[\n  ", "\n]\n"))
    }
}
