plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The browser (roadmap M10): what only a page has, as kpui-native is for Linux. Part 2 is text:
// fonts that the page brings, HarfBuzz compiled to WebAssembly for shaping, the Unicode
// bidirectional and line breaking algorithms, and glyphs and paths drawn in Kotlin: hinted as
// FreeType hints them and covered by exact area, so that a page draws the pixels the JVM and
// the native desktop draw, in every browser. The host and the WebGPU renderer follow in part 3.
kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            // As in kpui-core: a headless Chrome without its sandbox. karma.config.d serves the
            // test fonts and the JVM's screenshots, and keeps the pictures the tests draw.
            testTask { useKarma { useChromeHeadlessNoSandbox() } }
        }
    }

    sourceSets {
        wasmJsMain.dependencies {
            api(project(":kpui-core"))
            api(project(":kpui-gpu"))
            // HarfBuzz itself, compiled to WebAssembly by its authors: the shaper of Skia and of
            // kpui-native, so text is shaped the same on every platform (roadmap M10, part 2).
            implementation(npm("harfbuzzjs", "1.6.4"))
            // The Unicode bidirectional algorithm (UAX #9) and line breaking (UAX #14), which
            // ICU does on the native desktop and the browser does not expose.
            implementation(npm("bidi-js", "1.1.0"))
            implementation(npm("linebreak", "2.1.0"))
        }
        wasmJsTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            // The gallery is what the pictures are held against the JVM's screenshots on.
            implementation(project(":examples:gallery"))
        }
    }
}

// The gallery test compares with the JVM's screenshots; where both run, these come first.
tasks.named("wasmJsBrowserTest") { mustRunAfter(":examples:desktop:screenshots") }

// karma.config.d/kpui.js finds the screenshots and keeps the pictures through this.
// `-Pkpui.webBrowser=firefox` runs the tests in the Firefox that FIREFOX_BIN names instead of a
// headless Chrome (roadmap M10: Firefox has WebGPU on Linux in Nightly).
val webBrowser = providers.gradleProperty("kpui.webBrowser").orElse("chrome")
val firefoxBin = providers.environmentVariable("FIREFOX_BIN")
tasks.withType<org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest>().configureEach {
    environment("KPUI_ROOT", rootDir.absolutePath)
    environment("KPUI_WEB_BROWSER", webBrowser.get())
    firefoxBin.orNull?.let { environment("FIREFOX_BIN", it) }
    inputs.property("kpui.webBrowser", webBrowser)
}

// What a gallery frame costs in the browser, against `examples/native --bench` (roadmap M10,
// part 4): runs only GalleryBenchTest, in a Chrome window, since a headless Chrome draws WebGPU
// on SwiftShader. `-Pkpui.webBench=headless` keeps it headless (for a machine without a screen).
// The numbers are printed and kept in build/results/gallery-bench.json.
val benchRequested = gradle.startParameter.taskNames.any { it == ":kpui-web:bench" || it == "bench" }
tasks.register("bench") {
    group = "verification"
    description = "Measures a gallery frame in Chrome, with the CPU reference and with WebGPU."
    dependsOn("wasmJsBrowserTest")
}
if (benchRequested) {
    tasks.named<org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest>("wasmJsBrowserTest") {
        environment("KPUI_WEB_BENCH", providers.gradleProperty("kpui.webBench").getOrElse("window"))
        filter.includeTestsMatching("dev.kpui.web.GalleryBenchTest")
        outputs.upToDateWhen { false }
    }
}
