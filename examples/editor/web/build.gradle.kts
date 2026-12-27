plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The editor of roadmap track E as a web page (kpui-web's BrowserWindow on a canvas), beside the
// desktop's and the native program. Serve it with
// ./gradlew :examples:editor:web:wasmJsBrowserDevelopmentRun, or build it into
// build/dist/wasmJs/productionExecutable with ./gradlew :examples:editor:web:wasmJsBrowserDistribution.
kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig { outputFileName = "kpui-editor.js" }
            // As in kpui-core: a headless Chrome without its sandbox.
            testTask { useKarma { useChromeHeadlessNoSandbox() } }
        }
        binaries.executable()
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(project(":kpui-web"))
            implementation(project(":examples:editor:shared"))
            implementation(libs.coroutines.core)
        }
        wasmJsTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}

// The page's fonts (gradle/web-fonts.gradle.kts), and one of fixed width for the code.
extra["kpuiShownSources"] = rootProject.layout.projectDirectory.dir("examples/editor").asFileTree
    .matching { include("shared/src/commonMain/**/*.kt", "web/src/wasmJsMain/**/*.kt") }
extra["kpuiMonospace"] = true
apply(from = rootProject.file("gradle/web-fonts.gradle.kts"))

kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(tasks.named("collectFonts")) }

// The page's service worker and how the page speaks to it, which it shares with the example apps (examples/isle-web).
kotlin.sourceSets.named("wasmJsMain") {
    kotlin.srcDir(rootProject.file("examples/web-offline/kotlin"))
    resources.srcDir(rootProject.file("examples/web-offline/resources"))
}

// `-Pkpui.webBrowser=firefox` runs the tests in the Firefox that FIREFOX_BIN names (karma.config.d/firefox.js).
val webBrowser = providers.gradleProperty("kpui.webBrowser").orElse("chrome")
val firefoxBin = providers.environmentVariable("FIREFOX_BIN")
tasks.withType<org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest>().configureEach {
    environment("KPUI_WEB_BROWSER", webBrowser.get())
    firefoxBin.orNull?.let { environment("FIREFOX_BIN", it) }
    inputs.property("kpui.webBrowser", webBrowser)
}
