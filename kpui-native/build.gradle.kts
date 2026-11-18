plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The Kotlin/Native desktop (roadmap M6): what the platform gives a native app, through C.
// Windows and input are SDL3; text is HarfBuzz, FreeType, fontconfig and ICU; libpng reads
// images and writes screenshots. The system's own copies are linked (see the .def files), their
// headers found with pkg-config. Linux only for now: the bindings are made from the headers of
// the machine that builds, and Windows and macOS come with their hosts.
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
