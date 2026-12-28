import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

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
    linuxX64 {
        // The tests run a second time in an optimized build (linuxX64ReleaseTest), as the program is
        // shipped: the compiler has broken code there that the everyday build ran well.
        binaries.test(listOf(NativeBuildType.RELEASE))
        testRuns.create("release") { setExecutionSourceFrom(binaries.getTest(NativeBuildType.RELEASE)) }
    }
    linuxArm64()

    // The editor as a web page (examples/editor/web).
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            // As in kpui-core: a headless Chrome without its sandbox.
            testTask { useKarma { useChromeHeadlessNoSandbox() } }
        }
    }

    // What the desktop and Android share on the JVM: sockets for remote projects (EM4).
    applyDefaultHierarchyTemplate {
        common {
            group("jvmShared") {
                withJvm()
                withCompilations { it.platformType == KotlinPlatformType.androidJvm }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":kpui-components"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            // runTest for the model's suspending calls; already in the catalog for kpui-web.
            implementation(libs.coroutines.test)
        }
        // Real shells at a terminal: the desktop program tests its own way to them with the same file.
        getByName("linuxTest").kotlin.srcDir("src/shellTest/kotlin")
        getByName("desktopTest").dependencies {
            implementation(skikoRuntime)
        }
    }
}

// On CI every test class of the JVM says when it starts: a run that hangs is ended from outside
// there, and the log then tells in which class it was.
if (System.getenv("CI") != null) {
    tasks.withType<Test>().configureEach {
        testLogging {
            events(org.gradle.api.tasks.testing.logging.TestLogEvent.STARTED)
            minGranularity = 2
            maxGranularity = 2
        }
    }
}
