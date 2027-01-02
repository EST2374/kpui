import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

// What the example apps need of a system and Kotlin's library does not have (roadmap M11, part 5):
// small interfaces in commonMain and one adapter for each system. It grows with the apps that move
// off Java's classes: the notes brought files, work in the background and the wall clock, the
// calculator decimal numbers that stay exact (Decimal), the clock the time zones (Zone), the
// contacts' store a checksum (Hashes.kt), the log viewer a file that is held open and read at any
// place (OpenFile) and what is left of memory, the links text in the encodings the web names
// (Text.kt: Java's on the JVM, the C library's iconv on Linux, the browser's in a page), the calendar's
// reminders other programs to run and a file that programs take turns with (Programs.kt: on the desktop's
// JVM and on Linux, which alone have them). On the JVM
// and on Android the decimals and the zones are Java's own classes under another name, so nothing
// changes there. On Linux and in a browser the decimals are written in Kotlin and held to Java's
// answers by the tests; the zones are kotlinx-datetime's on Linux and the browser's own in a
// browser.
kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "dev.kpui.examples.platform"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    // Requests on Linux go through the system's libcurl, loaded when the first one is made.
    for (target in listOf(linuxX64(), linuxArm64())) {
        target.compilations.getByName("main").cinterops.create("http") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/http.def"))
        }
    }

    // For examples/isle-web, which has a disk of its own in the page's memory (JavaFolder over its File).
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            // A headless Chrome runs the common tests, the decimals among them, which are in Kotlin there
            // (CHROME_BIN names one where none is on the path); containers have no sandbox for it.
            testTask { useKarma { useChromeHeadlessNoSandbox() } }
        }
    }

    // What the desktop's JVM and Android have in common, Java's library, is jvmMain.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common { group("jvm") { withCompilations { it.target.name == "desktop" || it.target.name == "android" } } }
    }

    sourceSets {
        all { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi") }

        commonMain.dependencies {
            api(libs.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        // The zones on Linux, from kotlinx-datetime, which reads the system's zone files. Only there: the JVM
        // and Android have Java's own zones, and a browser its own, which cost the page nothing and are
        // up to date, where the library would have the page carry a copy of the database (0.7 MB) in
        // @js-joda/timezone.
        linuxMain.dependencies {
            implementation(libs.datetime)
            // SHA-1 where there is no Java to ask (Hashes.kt).
            implementation(libs.okio)
        }
        wasmJsMain.dependencies {
            implementation(libs.okio)
        }
    }
}

// The tests on 64-bit ARM, under qemu (roadmap M11).
apply(from = rootProject.file("gradle/linux-arm64-test.gradle.kts"))
