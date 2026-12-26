import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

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
    // Windows only with -Pkpui.allNativeTargets, as the libraries': the native editor there
    // (roadmap M6 part 6). Its programs and shells start through winproc.def.
    if (providers.gradleProperty("kpui.allNativeTargets").map { it != "false" }.getOrElse(false)) {
        mingwX64 {
            compilations.getByName("main").cinterops.create("winproc") {
                definitionFile.set(project.file("src/nativeInterop/cinterop/winproc.def"))
                packageName("dev.kpui.editor.winproc")
            }
        }
    }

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
