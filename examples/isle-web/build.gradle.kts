plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The example apps that run in a browser as a web page (kpui-web's BrowserWindow on a canvas): each
// on its own, and in Isle, the showcase launcher, and the kpui launcher. A program of its own beside examples/web, so that the
// site's pages, which load the gallery's program for their demos, do not carry the apps.
// Serve it with ./gradlew :examples:isle-web:wasmJsBrowserDevelopmentRun, or build it into
// build/dist/wasmJs/productionExecutable with ./gradlew :examples:isle-web:wasmJsBrowserDistribution.

// What of examples/apps the page is made of: the launchers and the apps.
val appSources = listOf(
    "*.kt", "isle/**", "launcher/**", "calculator/**", "skin/**", "weather/**",
    "toolbox/**", "camera/**", "pdf/**", "clock/**", "notes/**", "logs/**", "calendar/**", "files/**", "gallery/**", "viewer/**",
    "db/**", "chat/**", "music/**", "phone/**", "contacts/**", "messages/**", "settings/**",
    "maps/**", "health/**", "steps/**", "installer/**",
)

// Of these apps, what keeps contacts, calendars and notes in step with a server, contacts with a phone's, chats in a file,
// and what starts programs.
val jvmSources = listOf(
    "calendar/CalendarSync.kt", "calendar/IcalMerge.kt", "calendar/StoreEvent.kt", "calendar/SubscribedCalendars.kt", "chat/ChatExport.kt",
    "contacts/stored/ContactsSync.kt", "contacts/stored/Phone*.kt",
    "launcher/ShellRunner.kt", "notes/NotesSync.kt",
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
            // What of the apps that have moved off Java's classes still needs them.
            kotlin.srcDir(rootProject.file("examples/apps/src/jvmMain/kotlin"))
            kotlin.include("java/**", "kotlinx/**", "dev/kpui/backend/**", "dev/kpui/examples/apps/sync/FolderStore.kt", "dev/kpui/examples/apps/sync/JavaLang.kt")
            kotlin.include(appSources.map { "dev/kpui/examples/apps/$it" })
            // What needs the JVM's files and sockets; No*.kt stand in for what the views name of it.
            kotlin.exclude(jvmSources.map { "dev/kpui/examples/apps/$it" })
            // The folder of the apps that have moved off Java's classes (examples/platform), over the page's own files.
            kotlin.srcDir(rootProject.file("examples/platform/src/jvmMain/kotlin"))
            kotlin.include("dev/kpui/examples/platform/JavaFolder.kt")
            dependencies {
                implementation(project(":kpui-components"))
                implementation(project(":examples:platform"))
                implementation(libs.coroutines.core)
            }
        }
        wasmJsMain.dependencies {
            implementation(project(":kpui-web"))
            // The gallery is one of the apps the launcher starts.
            implementation(project(":examples:gallery"))
            implementation(libs.coroutines.core)
        }
        wasmJsTest {
            // The checks of the installer against what was written down of `adb` and of a repository, which the JVM runs too.
            kotlin.srcDir(rootProject.file("examples/apps/src/recordedTest/kotlin"))
            // The tests of the apps that need no JVM, which the desktop and Linux run too: the calculator's sums, the alarms.
            kotlin.srcDir(rootProject.file("examples/apps/src/commonTest/kotlin"))
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.coroutines.test)
            }
        }
    }
}

// The page's fonts (gradle/web-fonts.gradle.kts): what this machine has, or with
// -Pkpui.webFonts=site a small set cut down to the characters the apps and the gallery show.
extra["kpuiShownSources"] = rootProject.layout.projectDirectory.dir("examples/gallery/src/commonMain")
    .asFileTree.matching { include("**/*.kt") } +
    rootProject.layout.projectDirectory.dir("examples/apps/src/commonMain/kotlin")
        .asFileTree.matching { include(appSources.map { "dev/kpui/examples/apps/$it" }) } +
    rootProject.layout.projectDirectory.dir("examples/apps/src/jvmMain/kotlin")
        .asFileTree.matching { include("dev/kpui/examples/apps/weather/**") }
apply(from = rootProject.file("gradle/web-fonts.gradle.kts"))

kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(tasks.named("collectFonts")) }

// What reads and draws the PDF reader's documents (gradle/pdfjs.gradle.kts), in `pdfjs/` beside the page's script.
apply(from = rootProject.file("gradle/pdfjs.gradle.kts"))
kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(tasks.named("pdfJsFiles")) }

// The page's service worker and how the page speaks to it, which it shares with the editor (examples/editor/web).
kotlin.sourceSets.named("wasmJsMain") {
    kotlin.srcDir(rootProject.file("examples/web-offline/kotlin"))
    resources.srcDir(rootProject.file("examples/web-offline/resources"))
}

// What the animation viewer shows without a file, as in the desktop's; the scripts that made them lie beside them.
tasks.named<ProcessResources>("wasmJsProcessResources") {
    from(rootProject.file("examples/desktop/viewer-samples")) {
        into("viewer-samples")
        exclude("*.py", "*.webp")
    }
}

// `-Pkpui.webBrowser=firefox` runs the tests in the Firefox that FIREFOX_BIN names (karma.config.d/firefox.js).
val webBrowser = providers.gradleProperty("kpui.webBrowser").orElse("chrome")
val firefoxBin = providers.environmentVariable("FIREFOX_BIN")
val offline = rootProject.layout.projectDirectory.file("examples/web-offline/resources/offline.js")
tasks.withType<org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest>().configureEach {
    environment("KPUI_WEB_BROWSER", webBrowser.get())
    // For OfflineTest, whose small site hands out the page's real service worker (karma.config.d/offline.js).
    environment("KPUI_OFFLINE_WORKER", offline.asFile.path)
    inputs.file(offline)
    firefoxBin.orNull?.let { environment("FIREFOX_BIN", it) }
    inputs.property("kpui.webBrowser", webBrowser)
}
