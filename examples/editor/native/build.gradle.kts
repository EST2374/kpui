import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The editor of roadmap track E as a native program (stage E4): no JVM, one binary drawn with
// WebGPU, beside wgpu-native's and AccessKit's libraries, like examples/native's gallery.
// Run it with ./gradlew :examples:editor:native:runReleaseExecutableLinuxX64 -PrunArgs=path/to/folder,
// with --startup to end once the file it was given is painted.
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File

kotlin {
    linuxX64 {
        binaries.executable {
            entryPoint = "dev.kpui.editor.native.main"
            baseName = "kpui-editor"
            // wgpu-native next to the program; debug builds also look where the build fetched it.
            val lib = wgpuNativeDirectory.resolve("lib")
            linkerOpts("-L$lib", "-rpath", "\$ORIGIN")
            if (buildType == NativeBuildType.DEBUG) linkerOpts("-rpath", "$lib", "-rpath", "${accessKitDirectory.resolve("lib")}")
        }
    }
    linuxArm64 {
        binaries.executable {
            entryPoint = "dev.kpui.editor.native.main"
            baseName = "kpui-editor"
            val lib = wgpuNativeLinuxArm64Directory.resolve("lib")
            linkerOpts("-L$lib", "-L${linuxArm64Sysroot.resolve("usr/lib/aarch64-linux-gnu")}", "-rpath", "\$ORIGIN")
            if (buildType == NativeBuildType.DEBUG) linkerOpts("-rpath", "$lib")
        }
    }

    sourceSets {
        all { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi") }

        commonMain.dependencies {
            implementation(project(":kpui-native"))
            implementation(project(":examples:editor:shared"))
        }
    }
}

tasks.matching { it.name.startsWith("link") }.configureEach { dependsOn(":fetchWgpuNative", ":fetchAccessKit") }
tasks.matching { it.name.startsWith("link") && it.name.endsWith("LinuxArm64") }.configureEach {
    dependsOn(":fetchLinuxArm64Sysroot", ":fetchWgpuNativeLinuxArm64")
}

// The release program run from the build finds wgpu-native and AccessKit where the build fetched them.
tasks.matching { it.name == "runReleaseExecutableLinuxX64" }.configureEach {
    (this as AbstractExecTask<*>).environment(
        "LD_LIBRARY_PATH",
        listOf(wgpuNativeDirectory, accessKitDirectory).joinToString(":") { it.resolve("lib").absolutePath },
    )
}

// A native run task is a plain Exec task without --args: the program's arguments come in as
// -PrunArgs="path --startup". A relative path is taken from where Gradle was started.
val runArgs = providers.gradleProperty("runArgs").orNull?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
tasks.matching { it.name.startsWith("run") && it.name.endsWith("ExecutableLinuxX64") }.configureEach {
    (this as AbstractExecTask<*>).apply {
        args(runArgs)
        workingDir = rootProject.layout.projectDirectory.asFile
        providers.environmentVariable("PWD").orNull?.let { workingDir = File(it) }
    }
}
