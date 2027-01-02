import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The editor of roadmap track E as a native program (stage E4): no JVM, one binary drawn with
// WebGPU, beside wgpu-native's and AccessKit's libraries, like examples/native's gallery.
// Run it with ./gradlew :examples:editor:native:runReleaseExecutableLinuxX64 -PrunArgs=path/to/folder,
// with --startup to end once the file it was given is painted. On Windows (roadmap M6 part 6,
// built there with -Pkpui.allNativeTargets and MSYS2's libraries, as examples/native)
// runReleaseExecutableMingwX64, and windowsZip packs it with its DLLs.
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File
// Windows: as for the gallery, only on Windows with MSYS2 and -Pkpui.allNativeTargets.
val mingwPrefix = rootProject.extra["msys2Prefix"] as File
val windowsImportLibraries = rootProject.extra["windowsImportLibraries"] as File
val windowsTarget = System.getProperty("os.name").lowercase().contains("windows") &&
    providers.gradleProperty("kpui.allNativeTargets").map { it != "false" }.getOrElse(false) &&
    mingwPrefix.resolve("bin/pkg-config.exe").isFile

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
    if (windowsTarget) mingwX64 {
        compilations.getByName("main").cinterops.create("memory") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/memory.def"))
            packageName("dev.kpui.editor.native.memory")
        }
        binaries.executable {
            entryPoint = "dev.kpui.editor.native.main"
            baseName = "kpui-editor"
            // A console program, as the gallery: --startup prints to it.
            linkerOpts("-L$windowsImportLibraries", wgpuNativeDirectory.resolve("lib/wgpu_native.dll.lib").path)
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
tasks.matching { it.name.startsWith("link") && it.name.endsWith("MingwX64") }.configureEach { dependsOn(":collectWindowsImportLibraries") }
tasks.matching { it.name.startsWith("link") && it.name.endsWith("LinuxArm64") }.configureEach {
    dependsOn(":fetchLinuxArm64Sysroot", ":fetchWgpuNativeLinuxArm64")
}

// On Windows the program finds MSYS2's libraries, wgpu-native's and AccessKit's through PATH.
tasks.matching { it.name.startsWith("run") && it.name.endsWith("ExecutableMingwX64") }.configureEach {
    val path = listOf(
        mingwPrefix.resolve("bin").path, wgpuNativeDirectory.resolve("lib").path, accessKitDirectory.resolve("lib").path,
        System.getenv("PATH").orEmpty(),
    )
    (this as AbstractExecTask<*>).environment("PATH", path.joinToString(File.pathSeparator))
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
tasks.matching { it.name.startsWith("run") && (it.name.endsWith("ExecutableLinuxX64") || it.name.endsWith("ExecutableMingwX64")) }.configureEach {
    (this as AbstractExecTask<*>).apply {
        args(runArgs)
        workingDir = rootProject.layout.projectDirectory.asFile
        providers.environmentVariable("PWD").orNull?.let { workingDir = File(it) }
    }
}

// The editor to run on another Windows machine, without MSYS2: :examples:editor:native:windowsZip.
extra["windowsProgram"] = "kpui-editor"
apply(from = rootProject.file("gradle/windows-zip.gradle.kts"))
