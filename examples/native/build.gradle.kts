import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The gallery as a native program (roadmap M6): no JVM, one binary, wgpu-native's library and
// AccessKit's, which the program loads to talk to screen readers (and runs without).
// Linux for now. Run it with ./gradlew :examples:native:runReleaseExecutableLinuxX64, with
// -PrunArgs=--bench for what a frame costs or -PrunArgs=--startup for its start; pack it with
// ./gradlew :examples:native:linuxTarball.
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File
// 64-bit ARM (roadmap M11), cross-compiled against the arm64 sysroot the root project fetches.
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File

kotlin {
    linuxX64 {
        binaries.executable {
            entryPoint = "dev.kpui.examples.native.main"
            baseName = "kpui-gallery"
            // wgpu-native next to the program. Debug builds also look where the build fetched it;
            // release builds, which are packaged, name no directory of the machine they were built on.
            val lib = wgpuNativeDirectory.resolve("lib")
            linkerOpts("-L$lib", "-rpath", "\$ORIGIN")
            if (buildType == NativeBuildType.DEBUG) linkerOpts("-rpath", "$lib", "-rpath", "${accessKitDirectory.resolve("lib")}")
        }
    }
    linuxArm64 {
        binaries.executable {
            entryPoint = "dev.kpui.examples.native.main"
            baseName = "kpui-gallery"
            val lib = wgpuNativeLinuxArm64Directory.resolve("lib")
            linkerOpts("-L$lib", "-L${linuxArm64Sysroot.resolve("usr/lib/aarch64-linux-gnu")}", "-rpath", "\$ORIGIN")
            if (buildType == NativeBuildType.DEBUG) linkerOpts("-rpath", "$lib")
        }
    }

    sourceSets {
        all { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi") }

        commonMain.dependencies {
            implementation(project(":kpui-native"))
            implementation(project(":examples:gallery"))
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

// A native run task is a plain Exec task, which has no --args option (only JavaExec does), so
// the program's arguments come in as a property: -PrunArgs="--bench".
val runArgs = providers.gradleProperty("runArgs").orNull?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
tasks.matching { it.name.startsWith("run") && it.name.endsWith("ExecutableLinuxX64") }.configureEach {
    (this as AbstractExecTask<*>).args(runArgs)
}

// The program without its symbols, which name the files it was built from by their paths on the
// machine that built it; a quarter smaller too. Stack traces lose their function names.
val stripProgram = tasks.register<Exec>("stripProgram") {
    description = "Strips the release program of the native gallery for packing."
    dependsOn("linkReleaseExecutableLinuxX64")
    val program = layout.buildDirectory.file("bin/linuxX64/releaseExecutable/kpui-gallery.kexe").get().asFile
    val stripped = layout.buildDirectory.file("dist/stripped/kpui-gallery").get().asFile
    inputs.file(program)
    outputs.file(stripped)
    commandLine("sh", "-c", "mkdir -p '${stripped.parent}' && strip -o '$stripped' '$program'")
}

// AccessKit's library as released carries its debugging information, ten times its size.
val stripAccessKit = tasks.register<Exec>("stripAccessKit") {
    description = "Strips AccessKit's library for packing."
    dependsOn(":fetchAccessKit")
    val library = accessKitDirectory.resolve("lib/libaccesskit.so")
    val stripped = layout.buildDirectory.file("dist/stripped/libaccesskit.so").get().asFile
    inputs.file(library)
    outputs.file(stripped)
    commandLine("sh", "-c", "mkdir -p '${stripped.parent}' && strip -o '$stripped' '$library'")
}

// The gallery to run elsewhere: the program and the libraries of wgpu-native and AccessKit next
// to it, where the program looks first. The system brings SDL3, FreeType, HarfBuzz, fontconfig, ICU and libpng,
// in the versions it was linked against: in practice, the distribution it was built on.
tasks.register<Tar>("linuxTarball") {
    group = "distribution"
    description = "Packs the native gallery, wgpu-native and AccessKit into build/dist/kpui-gallery-linux-x86_64.tar.gz."
    dependsOn(":fetchWgpuNative")
    from(stripProgram) {
        // Archives get the same permissions everywhere; a program needs to be executable.
        filePermissions { unix("rwxr-xr-x") }
    }
    from(wgpuNativeDirectory.resolve("lib")) { include("libwgpu_native.so") }
    from(stripAccessKit)
    into("kpui-gallery")
    compression = Compression.GZIP
    archiveFileName.set("kpui-gallery-linux-x86_64.tar.gz")
    destinationDirectory.set(layout.buildDirectory.dir("dist"))
}
