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

// A page cannot use the fonts of the machine it runs on, so it brings its own. Until the site
// decides which (part 4), the page takes those this machine has for the families the JVM's
// screenshots use, as kpui-web's tests do: the default family and, for the scripts the gallery
// shows beyond it, what fontconfig picks. fonts/fonts.json lists them for the page.
val collectFonts = tasks.register("collectFonts") {
    description = "Copies the fonts the web gallery shows into its resources."
    val out = layout.buildDirectory.dir("generated/fonts")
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
        var fonts = emptyList<Pair<String, Int>>()
        for (family in listOf("Inter", "Noto Sans", "Segoe UI", "Helvetica Neue", "Roboto")) {
            fonts = fontconfig("fc-list", "-f", "%{file}|%{index}\n", "$family:scalable=true")
                .filter { !it.first.endsWith(".pcf.gz") }.sortedBy { it.first }
            if (fonts.isNotEmpty()) break
        }
        val all = fonts.toMutableList()
        // Hebrew, Arabic, Han, Hiragana, Hangul, and colour emoji, as the tests ask.
        val fallbacks = listOf("5e9", "645", "65e5", "3067", "d55c").map { ":charset=$it" } + ":charset=1f600:color=true:lang=und-zsye"
        for (pattern in fallbacks) {
            for (font in fontconfig("fc-match", "-f", "%{file}|%{index}\n", pattern)) if (font !in all) all.add(font)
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
