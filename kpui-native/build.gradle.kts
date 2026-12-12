import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.KonanTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.maven.publish)
}

// The Kotlin/Native desktop (roadmap M6): what the platform gives a native app, through C.
// Windows and input are SDL3; text is HarfBuzz, FreeType, fontconfig and ICU; libpng reads
// images and writes screenshots. The system's own copies are linked (see the .def files), their
// headers found with pkg-config. Linux only for now: the bindings are made from the headers of
// the machine that builds, and Windows and macOS come with their hosts.
// wgpu-native is fetched once for the build by the root project (gradle/wgpu-native.gradle.kts).
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
// AccessKit's header and library, also fetched by the root project (gradle/accesskit.gradle.kts).
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File

val nativeLibraries = listOf("freetype2", "harfbuzz", "fontconfig", "icu-uc", "libpng")

// Without pkg-config or the libraries the build still configures; only this module's tasks fail.
// It is not even started on Windows and macOS, which have neither: the configuration cache
// fails the build on a process that cannot start, caught or not.
val linuxHost = System.getProperty("os.name").lowercase().contains("linux")
fun pkgConfig(libraries: List<String>, vararg arguments: String): List<String> = if (!linuxHost) emptyList() else try {
    providers.exec {
        commandLine(listOf("pkg-config", *arguments) + libraries)
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
} catch (e: Exception) {
    emptyList()
}

// linuxArm64 (roadmap M11) is cross-compiled: its bindings come from the headers of the arm64
// sysroot that the root project fetches (gradle/linux-arm64-sysroot.gradle.kts), and its
// programs link that sysroot's libraries and the aarch64 build of wgpu-native.
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File

/**
 * The include options for one target's bindings. On x86-64 the machine's own headers, found
 * with pkg-config; on ARM64 the sysroot's, whose layout is Debian's and known in advance, so
 * nothing has to look into it before it is fetched.
 */
fun headers(target: KotlinNativeTarget, libraries: List<String>, local: Boolean = false): List<String> =
    if (target.konanTarget == KonanTarget.LINUX_ARM64) {
        val include = linuxArm64Sysroot.resolve("usr/include")
        val dirs = libraries.mapNotNull { mapOf("freetype2" to "freetype2", "harfbuzz" to "harfbuzz", "libpng" to "libpng16")[it] }
        dirs.map { "-I${include.resolve(it)}" } + listOf("-idirafter", "$include/aarch64-linux-gnu", "-idirafter", "$include")
    } else {
        // Headers in /usr/include itself (fontconfig, ICU) come after the sysroot's C library;
        // SDL built from source (as CI does) installs to /usr/local.
        pkgConfig(libraries, "--cflags") + (if (local) listOf("-idirafter", "/usr/local/include") else emptyList()) +
            listOf("-idirafter", "/usr/include")
    }

kotlin {
    for (target in listOf(linuxX64(), linuxArm64())) target.apply {
        val arm64 = konanTarget == KonanTarget.LINUX_ARM64
        val wgpuLib = (if (arm64) wgpuNativeLinuxArm64Directory else wgpuNativeDirectory).resolve("lib")
        compilations.getByName("main").cinterops.create("text") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/text.def"))
            packageName("dev.kpui.native.c")
            compilerOpts(headers(target, nativeLibraries))
        }
        // The GPU renderer: wgpu-native, as kpui-wgpu uses it on the JVM (roadmap M6, part 4).
        compilations.getByName("main").cinterops.create("wgpu") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/wgpu.def"))
            packageName("dev.kpui.native.wgpu")
            compilerOpts("-I${wgpuNativeDirectory.resolve("include")}")
        }
        // Under qemu the gallery's pictures take minutes in a debug build (gradle/linux-arm64-test.gradle.kts).
        if (arm64) binaries.test(listOf(NativeBuildType.RELEASE))
        // The library is found where the root project put it, and where a program finds it at
        // run time: next to the program, else in that directory (for tests and development).
        binaries.all {
            linkerOpts("-L$wgpuLib", "-rpath", "\$ORIGIN", "-rpath", "$wgpuLib")
            if (arm64) linkerOpts("-L${linuxArm64Sysroot.resolve("usr/lib/aarch64-linux-gnu")}")
            // AccessKit is loaded at run time, not linked: its directory only goes into the run path.
            // It has no aarch64 build, so ARM64 programs run without a screen reader for now.
            if (!arm64) linkerOpts("-rpath", "${accessKitDirectory.resolve("lib")}")
        }
        // The host: windows and input through SDL3 (roadmap M6, part 3).
        compilations.getByName("main").cinterops.create("sdl") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/sdl.def"))
            packageName("dev.kpui.native.sdl")
            compilerOpts(headers(target, listOf("sdl3"), local = true))
        }
        // Screen readers: AccessKit's Unix adapter, which speaks AT-SPI (roadmap M8, part 2).
        compilations.getByName("main").cinterops.create("accesskit") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/accesskit.def"))
            packageName("dev.kpui.native.accesskit")
            compilerOpts(listOf("-I${accessKitDirectory.resolve("include")}") + headers(target, listOf("sdl3"), local = true))
        }
    }

    sourceSets {
        all { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi") }

        commonMain.dependencies {
            api(project(":kpui-core"))
            api(project(":kpui-gpu"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            // The gallery is what the native pictures are held against the JVM's screenshots on.
            implementation(project(":examples:gallery"))
        }
    }
}

// The gallery test compares with the JVM's screenshots; where both run, these come first.
tasks.matching { it.name == "linuxX64Test" || it.name == "linuxArm64Test" }.configureEach { mustRunAfter(":examples:desktop:screenshots") }
tasks.matching { it.name.startsWith("cinteropWgpu") }.configureEach { dependsOn(":fetchWgpuNative") }
tasks.matching { it.name.startsWith("cinteropAccesskit") }.configureEach { dependsOn(":fetchAccessKit") }
tasks.matching { it.name.startsWith("cinterop") && it.name.endsWith("LinuxArm64") }.configureEach { dependsOn(":fetchLinuxArm64Sysroot") }
tasks.matching { it.name.startsWith("link") && it.name.endsWith("LinuxArm64") }.configureEach {
    dependsOn(":fetchLinuxArm64Sysroot", ":fetchWgpuNativeLinuxArm64")
}
// The tests load AccessKit from where the build fetched it.
tasks.matching { it.name.startsWith("link") }.configureEach { dependsOn(":fetchAccessKit") }

mavenPublishing {
    pom {
        name.set("kpui-native")
        description.set("kpui on Kotlin/Native for Linux: text with HarfBuzz, FreeType, fontconfig and ICU, an SDL3 host and a WebGPU renderer.")
    }
}

// The tests on 64-bit ARM, under qemu (roadmap M11), from the release test binary.
extra["linuxArm64ReleaseTests"] = true
apply(from = rootProject.file("gradle/linux-arm64-test.gradle.kts"))
