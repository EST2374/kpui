import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The editor of roadmap track E: its model (dev.kpui.editor.model, without kpui) and its views
// (dev.kpui.editor.ui), shared by the desktop program, the Android app and the benchmarks.
kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "dev.kpui.editor"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    // Natively from E4 on; already here because the native benchmarks scroll the editor
    // (editorScroll), and so that the model's tests run on Kotlin/Native as well.
    linuxX64()
    linuxArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":kpui-components"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            // runTest for the model's suspending calls; already in the catalog for kpui-web.
            implementation(libs.coroutines.test)
        }
        getByName("desktopTest").dependencies {
            implementation(skikoRuntime)
        }
    }
}
