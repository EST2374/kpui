plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Isle, the showcase launcher, as a web page with the example apps that run in a browser
// (kpui-web's BrowserWindow on a canvas). A program of its own beside examples/web, so that the
// site's pages, which load the gallery's program for their demos, do not carry the apps.
// Serve it with ./gradlew :examples:isle-web:wasmJsBrowserDevelopmentRun, or build it into
// build/dist/wasmJs/productionExecutable with ./gradlew :examples:isle-web:wasmJsBrowserDistribution.

// What of examples/apps the page is made of: Isle and the apps it starts.
val appSources = listOf(
    "*.kt", "isle/**", "launcher/**", "calculator/**", "weather/**",
    "chat/**", "music/**", "phone/**", "contacts/**", "messages/**", "settings/**", "files/Sizes.kt",
)

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig { outputFileName = "kpui-isle.js" }
            // As in kpui-core: a headless Chrome without its sandbox.
            testTask { useKarma { useChromeHeadlessNoSandbox() } }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain {
            // The example apps are a library for the JVM (the desktop and Android), and some of
            // their sources need it: files, sockets, the system's calendar. The rest is compiled
            // here once more, for the browser, from where it is: the apps listed above, with
            // the few classes of Java's library they use in src/commonMain/kotlin/java, and in
            // their packages what the JVM brings into a file unasked (JavaLang.kt).
            kotlin.srcDir(rootProject.file("examples/apps/src/commonMain/kotlin"))
            kotlin.include("java/**", "kotlinx/**")
            kotlin.include(appSources.map { "dev/kpui/examples/apps/$it" })
            // Contacts kept in files, for the desktop and Android.
            kotlin.exclude("dev/kpui/examples/apps/contacts/stored/**")
            dependencies {
                implementation(project(":kpui-components"))
                implementation(libs.coroutines.core)
            }
        }
        wasmJsMain.dependencies {
            implementation(project(":kpui-web"))
            // The gallery is one of the apps the launcher starts.
            implementation(project(":examples:gallery"))
            implementation(libs.coroutines.core)
        }
        wasmJsTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// The page's fonts (gradle/web-fonts.gradle.kts): what this machine has, or with
// -Pkpui.webFonts=site a small set cut down to the characters the apps and the gallery show.
extra["kpuiShownSources"] = rootProject.layout.projectDirectory.dir("examples/gallery/src/commonMain")
    .asFileTree.matching { include("**/*.kt") } +
    rootProject.layout.projectDirectory.dir("examples/apps/src/commonMain/kotlin")
        .asFileTree.matching { include(appSources.map { "dev/kpui/examples/apps/$it" }) }
apply(from = rootProject.file("gradle/web-fonts.gradle.kts"))

kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(tasks.named("collectFonts")) }
