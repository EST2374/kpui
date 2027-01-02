import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.KonanTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Example apps as native programs for Linux, without a JVM, on 64-bit x86 and ARM (roadmap M11,
// part 5): one program for each app that has moved off Java's classes (movedApps in examples/apps).
// Run the notes with ./gradlew :examples:apps-native:runNotesReleaseExecutableLinuxX64, with
// -PrunArgs=--folder=/path/to/notes for a folder of Markdown files instead of made-up ones; the others
// likewise, runCalculatorReleaseExecutableLinuxX64 and so on.
val apps = listOf("calculator", "calendar", "clock", "files", "logs", "notes", "weather")

val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File

kotlin {
    for (target in listOf(linuxX64(), linuxArm64())) target.apply {
        val arm64 = konanTarget == KonanTarget.LINUX_ARM64
        for (app in apps) binaries.executable(app) {
            entryPoint = "dev.kpui.examples.apps.native.$app"
            baseName = "kpui-$app"
        }
        // wgpu-native next to the program; tests and debug builds also look where the build fetched it.
        binaries.all {
            val lib = (if (arm64) wgpuNativeLinuxArm64Directory else wgpuNativeDirectory).resolve("lib")
            linkerOpts("-L$lib", "-rpath", "\$ORIGIN")
            if (arm64) linkerOpts("-L${linuxArm64Sysroot.resolve("usr/lib/aarch64-linux-gnu")}")
            if (buildType == NativeBuildType.DEBUG) {
                linkerOpts("-rpath", "$lib")
                // AccessKit has no aarch64 build, so there the programs run without a screen reader.
                if (!arm64) linkerOpts("-rpath", "${accessKitDirectory.resolve("lib")}")
            }
        }
    }

    sourceSets {
        all { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi") }

        commonMain {
            // Zip files, in a folder of their own: examples/apps tests them on the JVM against Java's.
            kotlin.srcDir("src/zip/kotlin")
            dependencies {
                implementation(project(":kpui-native"))
                implementation(project(":examples:apps"))
                // The files app's folder on the disk (LinuxFiles): Okio's file system and its deflate.
                implementation(libs.okio)
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.matching { it.name.startsWith("link") }.configureEach { dependsOn(":fetchWgpuNative", ":fetchAccessKit") }
tasks.matching { it.name.startsWith("link") && it.name.endsWith("LinuxArm64") }.configureEach {
    dependsOn(":fetchLinuxArm64Sysroot", ":fetchWgpuNativeLinuxArm64")
}
apply(from = rootProject.file("gradle/linux-arm64-test.gradle.kts"))

// The release programs run from the build find wgpu-native and AccessKit where the build fetched them, and
// take their arguments as -PrunArgs="--folder=...": a native run task has no --args.
val runArgs = providers.gradleProperty("runArgs").orNull?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
tasks.matching { it.name.startsWith("run") && it.name.endsWith("ExecutableLinuxX64") }.configureEach {
    (this as AbstractExecTask<*>).args(runArgs)
    environment(
        "LD_LIBRARY_PATH",
        listOf(wgpuNativeDirectory, accessKitDirectory).joinToString(":") { it.resolve("lib").absolutePath },
    )
}
