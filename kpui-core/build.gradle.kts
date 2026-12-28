import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "dev.kpui.core"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
        // The layouts of a home-screen widget, which Android takes as resources only (renderWidget).
        androidResources { enable = true }
    }

    // Kotlin/Native desktop (roadmap M6). What the native targets share lives in desktopNativeMain.
    linuxX64()
    // Linux on 64-bit ARM (roadmap M11): phones with a mainline Linux, boards, ARM laptops.
    linuxArm64()
    // Windows and macOS only with -Pkpui.allNativeTargets (releases pass it): nothing runs there
    // yet (M5b and M6 part 6 are deferred), and their cross-compiles slowed every build.
    if (providers.gradleProperty("kpui.allNativeTargets").map { it != "false" }.getOrElse(false)) {
        mingwX64()
        macosArm64()
        macosX64()
    }
    // The browser (roadmap M10). Part 1: the common code and its tests; kpui-web adds the rest.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            // A headless Chrome runs the common tests (CHROME_BIN names one where none is on the
            // path). Without its sandbox, which Ubuntu's runners do not allow; it runs only our tests.
            testTask { useKarma { useChromeHeadlessNoSandbox() } }
        }
    }

    applyDefaultHierarchyTemplate {
        common { group("desktopNative") { withNative() } }
    }

    sourceSets {
        // FrameStats is opt-in for other modules; the framework itself is its implementation.
        all { languageSettings.optIn("dev.kpui.InternalKpuiApi") }

        commonMain.dependencies {
            api(libs.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        getByName("desktopMain").dependencies {
            api(libs.skiko.awt)
            implementation(libs.coroutines.swing)
        }
        getByName("desktopTest").dependencies {
            implementation(skikoRuntime)
        }
        androidMain.dependencies {
            implementation(libs.coroutines.android)
        }
        // Named although kotlinx.coroutines brings it along: kpui uses its lock itself.
        getByName("desktopNativeMain").dependencies {
            implementation(libs.atomicfu)
        }
    }
}

mavenPublishing {
    pom {
        name.set("kpui-core")
        description.set("kpui: a GPUI-style UI framework for Kotlin Multiplatform with the ergonomics of Jetpack Compose. Views, elements, layout, input, and the desktop and Android hosts.")
    }
}

// The common tests on 64-bit ARM, under qemu (roadmap M11).
apply(from = rootProject.file("gradle/linux-arm64-test.gradle.kts"))
