import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The GPU scene renderer of roadmap M5. Everything that does not need a graphics API lives in
// commonMain: turning a scene into batches of instances, the glyph atlas, and a CPU run of the
// shaders' math that tests hold against the Skia renderer. Desktop only: the JVM and, since M6,
// Kotlin/Native.
kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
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
        commonMain.dependencies {
            api(project(":kpui-core"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
            implementation(skikoRuntime)
            // The gallery is the scene the pipelines are checked on as a whole. What batching
            // costs is measured in the benchmarks module, on the editor of its scenarios.
            implementation(project(":examples:gallery"))
        }
    }
}
