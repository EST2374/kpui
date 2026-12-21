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
        namespace = "dev.kpui.examples.gallery"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    // Kotlin/Native desktop (roadmap M6).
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

    // The browser (roadmap M10).
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }

    sourceSets {
        commonMain.dependencies {
            api(project(":kpui-components"))
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
            implementation(skikoRuntime)
        }
    }
}
