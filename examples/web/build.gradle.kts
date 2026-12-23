plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The gallery as a web page (roadmap M10, part 3): kpui-web's BrowserWindow on a canvas, drawn
// with the browser's WebGPU, or with WebGL 2 where it has none. Serve it with ./gradlew :examples:web:wasmJsBrowserDevelopmentRun,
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

// A page cannot use the fonts of the machine it runs on, so it brings its own, collected by
// gradle/web-fonts.gradle.kts: what this machine has, or with -Pkpui.webFonts=site the small set
// the project site publishes, cut down to the characters the gallery's sources show.
extra["kpuiShownSources"] = rootProject.layout.projectDirectory.dir("examples/gallery/src/commonMain")
    .asFileTree.matching { include("**/*.kt") }
apply(from = rootProject.file("gradle/web-fonts.gradle.kts"))

kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(tasks.named("collectFonts")) }
