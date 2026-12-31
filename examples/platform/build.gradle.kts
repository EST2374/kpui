import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

// What the example apps need of a system and Kotlin's library does not have (roadmap M11, part 5):
// small interfaces in commonMain and one adapter for each system. It grows with the apps that move
// off Java's classes: the notes brought files, work in the background and the wall clock.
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
    wasmJs { browser() }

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
    }
}

// The tests on 64-bit ARM, under qemu (roadmap M11).
apply(from = rootProject.file("gradle/linux-arm64-test.gradle.kts"))
