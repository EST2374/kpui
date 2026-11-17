import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
        namespace = "dev.kpui.core"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    // Kotlin/Native desktop (roadmap M6). What all four share lives in desktopNativeMain.
    linuxX64()
    mingwX64()
    macosArm64()
    macosX64()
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
    }
}
