import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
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

mavenPublishing {
    pom {
        name.set("kpui-gpu")
        description.set("kpui GPU renderer: batching a kpui scene for the GPU, the glyph atlas, and a CPU reference of its shaders.")
    }
}

// The common tests on 64-bit ARM, under qemu (roadmap M11).
apply(from = rootProject.file("gradle/linux-arm64-test.gradle.kts"))
