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
fun pkgConfig(libraries: List<String>, vararg arguments: String): List<String> = try {
    providers.exec {
        commandLine(listOf("pkg-config", *arguments) + libraries)
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
} catch (e: Exception) {
    emptyList()
}

kotlin {
    linuxX64 {
        compilations.getByName("main").cinterops.create("text") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/text.def"))
            packageName("dev.kpui.native.c")
            // Headers in /usr/include itself (fontconfig, ICU) come after the sysroot's C library.
            compilerOpts(pkgConfig(nativeLibraries, "--cflags") + listOf("-idirafter", "/usr/include"))
        }
        // The GPU renderer: wgpu-native, as kpui-wgpu uses it on the JVM (roadmap M6, part 4).
        compilations.getByName("main").cinterops.create("wgpu") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/wgpu.def"))
            packageName("dev.kpui.native.wgpu")
            compilerOpts("-I${wgpuNativeDirectory.resolve("include")}")
        }
        // The library is found where the root project put it, and where a program finds it at
        // run time: next to the program, else in that directory (for tests and development).
        binaries.all {
            linkerOpts("-L${wgpuNativeDirectory.resolve("lib")}", "-rpath", "\$ORIGIN", "-rpath", "${wgpuNativeDirectory.resolve("lib")}")
            // AccessKit is loaded at run time, not linked: its directory only goes into the run path.
            linkerOpts("-rpath", "${accessKitDirectory.resolve("lib")}")
        }
        // The host: windows and input through SDL3 (roadmap M6, part 3).
        compilations.getByName("main").cinterops.create("sdl") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/sdl.def"))
            packageName("dev.kpui.native.sdl")
            // SDL built from source (as CI does) installs to /usr/local.
            compilerOpts(
                pkgConfig(listOf("sdl3"), "--cflags") +
                    listOf("-idirafter", "/usr/local/include", "-idirafter", "/usr/include"),
            )
        }
        // Screen readers: AccessKit's Unix adapter, which speaks AT-SPI (roadmap M8, part 2).
        compilations.getByName("main").cinterops.create("accesskit") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/accesskit.def"))
            packageName("dev.kpui.native.accesskit")
            compilerOpts(
                listOf("-I${accessKitDirectory.resolve("include")}") +
                    pkgConfig(listOf("sdl3"), "--cflags") +
                    listOf("-idirafter", "/usr/local/include", "-idirafter", "/usr/include"),
            )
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
tasks.named("linuxX64Test") { mustRunAfter(":examples:desktop:screenshots") }
tasks.matching { it.name == "cinteropWgpuLinuxX64" }.configureEach { dependsOn(":fetchWgpuNative") }
tasks.matching { it.name == "cinteropAccesskitLinuxX64" }.configureEach { dependsOn(":fetchAccessKit") }
// The tests load AccessKit from where the build fetched it.
tasks.matching { it.name.startsWith("link") }.configureEach { dependsOn(":fetchAccessKit") }

mavenPublishing {
    pom {
        name.set("kpui-native")
        description.set("kpui on Kotlin/Native for Linux: text with HarfBuzz, FreeType, fontconfig and ICU, an SDL3 host and a WebGPU renderer.")
    }
}
