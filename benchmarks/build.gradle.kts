import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinJvmCompilation
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File

// The native collector and allocator to link with, for comparing them (roadmap M9):
// -Pgc=pmcs, cms (the default), stwms or noop, and -Pallocator=std (malloc) or custom (the
// default). Changing either links the program again.
val nativeGc = providers.gradleProperty("gc").orNull
val nativeAllocator = providers.gradleProperty("allocator").orNull

kotlin {
    // On Java 22 or later, built with JDK 25, as the scenarios can also be drawn with WebGPU
    // (KPUI_RENDERER=gpu) and kpui-wgpu needs Java's foreign function interface for that.
    jvmToolchain(25)

    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_22) }
    }

    // The same scenarios on Kotlin/Native (roadmap M9), drawn with kpui-native.
    linuxX64 {
        binaries {
            executable(listOf(NativeBuildType.RELEASE)) {
                entryPoint = "dev.kpui.benchmarks.main"
                baseName = "kpui-benchmarks"
            }
            all {
                // wgpu-native where the build fetched it; this program is not packed.
                linkerOpts("-L${wgpuNativeDirectory.resolve("lib")}", "-rpath", "${wgpuNativeDirectory.resolve("lib")}")
                if (nativeGc != null) binaryOption("gc", nativeGc)
                if (nativeAllocator != null) freeCompilerArgs += "-Xallocator=$nativeAllocator"
            }
        }
    }
    // The same on 64-bit ARM (roadmap M11), to be run on an ARM board: on x86-64 under qemu
    // its numbers would mean nothing, so only the program is built here.
    linuxArm64 {
        binaries {
            executable(listOf(NativeBuildType.RELEASE)) {
                entryPoint = "dev.kpui.benchmarks.main"
                baseName = "kpui-benchmarks"
            }
            all {
                val lib = wgpuNativeLinuxArm64Directory.resolve("lib")
                linkerOpts("-L$lib", "-L${linuxArm64Sysroot.resolve("usr/lib/aarch64-linux-gnu")}", "-rpath", "\$ORIGIN", "-rpath", "$lib")
                if (nativeGc != null) binaryOption("gc", nativeGc)
                if (nativeAllocator != null) freeCompilerArgs += "-Xallocator=$nativeAllocator"
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":kpui-core"))
            // The editor of track E, for editorScroll (roadmap E0); it brings kpui-components.
            implementation(project(":examples:editor:shared"))
        }
        getByName("desktopMain").dependencies {
            implementation(project(":kpui-wgpu"))
            runtimeOnly(skikoRuntime)
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
        }
        matching { it.name.startsWith("linux") }.configureEach {
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
        }
        linuxMain.dependencies { implementation(project(":kpui-native")) }
        linuxTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.matching { it.name.startsWith("link") }.configureEach { dependsOn(":fetchWgpuNative") }
tasks.matching { it.name.startsWith("link") && it.name.endsWith("LinuxArm64") }.configureEach {
    dependsOn(":fetchLinuxArm64Sysroot", ":fetchWgpuNativeLinuxArm64")
}

tasks.named<Test>("desktopTest") {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

// Measures frame cost in the scenarios of docs/ROADMAP.md (M0). Not part of `verify`: it takes
// about a minute and its numbers only mean something on a quiet machine.
tasks.register<JavaExec>("run") {
    group = "verification"
    description = "Runs the frame benchmarks headlessly and writes JSON results to build/results."
    val main = kotlin.targets.getByName("desktop").compilations.getByName("main") as KotlinJvmCompilation
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("dev.kpui.benchmarks.MainKt")
    args(layout.buildDirectory.dir("results").get().asFile.absolutePath)
    // Pass scenario names to run a subset: ./gradlew :benchmarks:run -Pscenarios=bigList,idle
    providers.gradleProperty("scenarios").orNull?.let { args(it.split(',')) }
    // A fixed heap keeps collector behaviour, and with it the numbers, the same between runs.
    jvmArgs("-Xms2g", "-Xmx2g", "--enable-native-access=ALL-UNNAMED")
    systemProperty("java.awt.headless", "true")
    // KPUI_RENDERER=gpu, or -Prenderer=gpu, replays the scenes with WebGPU instead of Skia.
    providers.gradleProperty("renderer").orNull?.let { systemProperty("kpui.renderer", it) }
    // Benchmarks are measurements, not build outputs: run them every time they are asked for.
    outputs.upToDateWhen { false }
}

// The same on Kotlin/Native, the release program (roadmap M9). Results go to build/results/native,
// beside the JVM's; KPUI_RENDERER=cpu replays with the CPU reference instead of WebGPU.
tasks.register<Exec>("runNative") {
    group = "verification"
    description = "Runs the frame benchmarks as a Kotlin/Native program and writes JSON results to build/results/native."
    val link = kotlin.linuxX64().binaries.getExecutable(NativeBuildType.RELEASE)
    dependsOn(link.linkTaskName)
    executable(link.outputFile)
    args(layout.buildDirectory.dir("results/native").get().asFile.absolutePath)
    providers.gradleProperty("scenarios").orNull?.let { args(it.split(',')) }
    args("--gc", nativeGc ?: "cms", "--allocator", nativeAllocator ?: "custom")
    outputs.upToDateWhen { false }
}
