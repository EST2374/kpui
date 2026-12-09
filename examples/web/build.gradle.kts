plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The gallery as a web page (roadmap M10, part 3): kpui-web's BrowserWindow on a canvas, drawn
// with the browser's WebGPU. Serve it with ./gradlew :examples:web:wasmJsBrowserDevelopmentRun,
// or build it into build/dist/wasmJs/productionExecutable with
// ./gradlew :examples:web:wasmJsBrowserDistribution.
kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig { outputFileName = "kpui-gallery.js" }
        }
        binaries.executable()
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(project(":kpui-web"))
            implementation(project(":examples:gallery"))
            implementation(libs.coroutines.core)
        }
    }
}

// A page cannot use the fonts of the machine it runs on, so it brings its own; fonts/fonts.json
// lists them for the page. Two sets:
// - "machine" (the default), for working on the page: what this machine has for the families
//   the JVM's screenshots use, as kpui-web's tests do: the default family and, for the scripts
//   the gallery shows beyond it, what fontconfig picks. With CJK and colour emoji that is
//   38 MB, too much for a visitor of the site.
// - "site" (-Pkpui.webFonts=site), what the project site publishes: Noto Sans in the weights the
//   gallery uses (Latin, Greek, Cyrillic), and Noto Sans Hebrew and Arabic for its
//   right-to-left examples, about 3 MB. CJK (20 MB) and colour emoji (10 MB) are left out, so
//   the one line of the gallery that shows them draws boxes there. The Pages workflow installs
//   these from Ubuntu's fonts-noto-core, as CI does for the screenshots.
val webFonts = providers.gradleProperty("kpui.webFonts").orElse("machine")

val collectFonts = tasks.register("collectFonts") {
    description = "Copies the fonts the web gallery shows into its resources."
    val out = layout.buildDirectory.dir("generated/fonts")
    val set = webFonts
    inputs.property("set", set)
    outputs.dir(out)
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
                val faces = listOf(
                    "Noto Sans:weight=80:slant=0" to true,
                    "Noto Sans:weight=80:slant=100" to true,
                    "Noto Sans:weight=100:slant=0" to false,
                    "Noto Sans:weight=180:slant=0" to false,
                    "Noto Sans:weight=200:slant=0" to true,
                    "Noto Sans Hebrew:weight=80" to true,
                    "Noto Sans Arabic:weight=80" to true,
                )
                for ((pattern, required) in faces) {
                    // fc-list matches exactly; a variable font would answer for every weight,
                    // and kpui-web draws only static ones.
                    val font = fontconfig("fc-list", "-f", "%{file}|%{index}\n", "$pattern:scalable=true:variable=false")
                        .filter { !it.first.endsWith(".pcf.gz") }.minByOrNull { it.first }
                    if (font != null) all += font
                    else if (required) throw GradleException("The site's fonts need $pattern (Debian and Ubuntu: fonts-noto-core)")
                }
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

kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(collectFonts) }
