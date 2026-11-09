import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

// Skiko ships its native Skia binary per OS/arch. The library itself only depends on the
// platform-neutral API; tests (and applications) add the runtime for the machine they run on.
val skikoRuntime: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = when (System.getProperty("os.arch")) {
        "x86_64", "amd64" -> "x64"
        "aarch64", "arm64" -> "arm64"
        else -> error("Unsupported architecture: ${System.getProperty("os.arch")}")
    }
    val target = when {
        os.contains("mac") -> "macos"
        os.contains("win") -> "windows"
        else -> "linux"
    }
    "org.jetbrains.skiko:skiko-awt-runtime-$target-$arch:${libs.versions.skiko.get()}"
}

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

    sourceSets {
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
