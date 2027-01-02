import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Skins: an app's look and arrangement as data (docs/SKINS.md). Not published yet: its API settles
// with the second app that uses it.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "dev.kpui.skin"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    linuxX64()
    linuxArm64()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            // A headless Chrome runs the common tests (CHROME_BIN names one where none is on the path);
            // containers have no sandbox for it.
            testTask { useKarma { useChromeHeadlessNoSandbox() } }
        }
    }

    // What the desktop's JVM and Android have in common, Java's library, is jvmMain.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common { group("jvm") { withCompilations { it.target.name == "desktop" || it.target.name == "android" } } }
    }

    sourceSets {
        // Unpacking a skin's pictures on Linux, with the zlib that Kotlin/Native brings bindings of.
        named { it.startsWith("linux") }.configureEach { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi") }

        commonMain.dependencies {
            api(project(":kpui-components"))
            // The manifests come from strangers: a reader that many use, and not one of our own.
            implementation(libs.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            // What unpacks a file suspends, and a browser does it on its own time.
            implementation(libs.coroutines.test)
        }
        getByName("desktopTest").dependencies {
            implementation(skikoRuntime)
        }
    }
}
