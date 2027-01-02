plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The messenger as a web page of its own (MESSENGER-ROADMAP C14): the chat of examples/apps with
// the Matrix side of examples/messenger-matrix behind it, on kpui-web's BrowserWindow. Apart from
// the page of all the apps (examples/isle-web), whose chat is made up, so that only this page
// carries the Matrix library, and so that it can be served with a policy that allows no other script.
// Serve it with ./gradlew :examples:messenger-web:wasmJsBrowserDevelopmentRun, or build it into
// build/dist/wasmJs/productionExecutable with ./gradlew :examples:messenger-web:wasmJsBrowserDistribution.

// What of examples/apps a page is made of, and what of that needs the JVM.
apply(from = rootProject.file("gradle/web-apps-sources.gradle.kts"))
@Suppress("UNCHECKED_CAST")
val webAppSources = extra["webAppSources"] as List<String>
@Suppress("UNCHECKED_CAST")
val webJvmSources = extra["webJvmSources"] as List<String>

// Of the Matrix side, what stands on the JVM: the database and the files of the store, Opus, the
// microphone's thread. Web*.kt here do that with what a browser has.
val matrixJvmSources = listOf("DatabaseChatStore.kt", "Engine.kt", "KeptMedia.kt", "OpusSound.kt", "RandomWord.kt", "VoiceRecording.kt")

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig { outputFileName = "kpui-chat.js" }
            // As in kpui-core: a headless Chrome without its sandbox.
            testTask { useKarma { useChromeHeadlessNoSandbox() } }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain {
            // As examples/isle-web does it: the apps and the Matrix side are libraries for the JVM,
            // and are compiled here once more from where they are, with that module's stand-ins for
            // the classes of Java's library they use.
            kotlin.srcDir(rootProject.file("examples/apps/src/commonMain/kotlin"))
            // What of the apps that have moved off Java's classes still needs them, and their folder (examples/platform).
            kotlin.srcDir(rootProject.file("examples/apps/src/jvmMain/kotlin"))
            kotlin.srcDir(rootProject.file("examples/platform/src/jvmMain/kotlin"))
            kotlin.include("dev/kpui/examples/platform/JavaFolder.kt", "dev/kpui/examples/platform/NoChannels.kt")
            kotlin.srcDir(rootProject.file("examples/isle-web/src/commonMain/kotlin"))
            kotlin.srcDir(rootProject.file("examples/messenger-matrix/src/commonMain/kotlin"))
            kotlin.srcDir(rootProject.file("examples/backend-client/src/commonMain/kotlin"))
            kotlin.include("java/**", "kotlinx/**", "dev/kpui/examples/apps/sync/FolderStore.kt")
            kotlin.include(webAppSources.map { "dev/kpui/examples/apps/$it" })
            // The chats as a file are written here as everywhere, so the page of all the apps' stand-in stays out.
            kotlin.exclude((webJvmSources - "chat/ChatExport.kt").map { "dev/kpui/examples/apps/$it" })
            kotlin.exclude("dev/kpui/examples/apps/chat/NoChatExport.kt")
            kotlin.include("dev/kpui/examples/messenger/**")
            kotlin.exclude(matrixJvmSources.map { "dev/kpui/examples/messenger/$it" })
            // Of the client of kpui-backend only how it reads and writes JSON: the rest talks through the
            // JVM's sockets. NoSync.kt and WebBackend.kt stand in for what the chat names of it.
            kotlin.include("dev/kpui/backend/Json.kt", "dev/kpui/backend/NoSync.kt", "dev/kpui/backend/JavaLang.kt", "dev/kpui/backend/Web*.kt")
            dependencies {
                implementation(project(":kpui-components"))
                implementation(project(":kpui-skin"))
                implementation(project(":examples:platform"))
                implementation(libs.coroutines.core)
                implementation(libs.trixnity.client)
                implementation(libs.trixnity.vodozemac)
                // Where a browser keeps the client's store and the pictures and files: its IndexedDB.
                implementation(libs.trixnity.indexeddb)
                implementation(libs.trixnity.media.indexeddb)
                // The browser's own fetch.
                implementation(libs.ktor.js)
            }
        }
        wasmJsMain.dependencies {
            implementation(project(":kpui-web"))
            implementation(libs.coroutines.core)
        }
        wasmJsTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}

// The page's fonts (gradle/web-fonts.gradle.kts): what this machine has, or with
// -Pkpui.webFonts=site a small set cut down to the characters the chat shows.
extra["kpuiShownSources"] = rootProject.layout.projectDirectory.dir("examples").asFileTree.matching {
    include("apps/src/commonMain/kotlin/dev/kpui/examples/apps/*.kt", "apps/src/commonMain/kotlin/dev/kpui/examples/apps/chat/**")
    include("messenger-matrix/src/commonMain/**/*.kt", "messenger-web/src/**/*.kt")
}
apply(from = rootProject.file("gradle/web-fonts.gradle.kts"))

kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(tasks.named("collectFonts")) }

// `-Pkpui.webBrowser=firefox` runs the tests in the Firefox that FIREFOX_BIN names (karma.config.d/firefox.js).
val webBrowser = providers.gradleProperty("kpui.webBrowser").orElse("chrome")
val firefoxBin = providers.environmentVariable("FIREFOX_BIN")
tasks.withType<org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest>().configureEach {
    environment("KPUI_WEB_BROWSER", webBrowser.get())
    firefoxBin.orNull?.let { environment("FIREFOX_BIN", it) }
    inputs.property("kpui.webBrowser", webBrowser)
}
