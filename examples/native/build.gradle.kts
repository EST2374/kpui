import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The gallery as a native program (roadmap M6): no JVM, one binary, wgpu-native's library and
// AccessKit's, which the program loads to talk to screen readers (and runs without).
// Run it with ./gradlew :examples:native:runReleaseExecutableLinuxX64, with
// -PrunArgs=--bench for what a frame costs or -PrunArgs=--startup for its start; pack it with
// ./gradlew :examples:native:linuxTarball. On Windows (roadmap M6 part 6, built there with
// -Pkpui.allNativeTargets and MSYS2's libraries, see kpui-native) runReleaseExecutableMingwX64.
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File
// 64-bit ARM (roadmap M11), cross-compiled against the arm64 sysroot the root project fetches.
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File
// Windows: as in kpui-native, only built on Windows, with the libraries' Windows targets and
// with MSYS2 (whose pkg-config kpui-native's bindings need) where -Pkpui.msys2 says.
val mingwPrefix = rootProject.extra["msys2Prefix"] as File
val windowsImportLibraries = rootProject.extra["windowsImportLibraries"] as File
val windowsTarget = System.getProperty("os.name").lowercase().contains("windows") &&
    providers.gradleProperty("kpui.allNativeTargets").map { it != "false" }.getOrElse(false) &&
    mingwPrefix.resolve("bin/pkg-config.exe").isFile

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
    if (windowsTarget) mingwX64 {
        compilations.getByName("main").cinterops.create("memory") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/memory.def"))
            packageName("dev.kpui.examples.native.memory")
        }
        binaries.executable {
            entryPoint = "dev.kpui.examples.native.main"
            baseName = "kpui-gallery"
            // MSYS2's import libraries, and wgpu-native's (MSVC's) taken by its path. Windows finds
            // the DLLs next to the program or on PATH; there is no run path.
            linkerOpts("-L$windowsImportLibraries", wgpuNativeDirectory.resolve("lib/wgpu_native.dll.lib").path)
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

tasks.matching { it.name.startsWith("link") && !it.name.endsWith("MingwX64") }.configureEach { dependsOn(":fetchWgpuNative", ":fetchAccessKit") }
tasks.matching { it.name.startsWith("link") && it.name.endsWith("MingwX64") }.configureEach { dependsOn(":fetchWgpuNative", ":fetchAccessKit", ":collectWindowsImportLibraries") }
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

// On Windows the same through PATH: MSYS2's libraries, wgpu-native's and AccessKit's.
tasks.matching { it.name.startsWith("run") && it.name.endsWith("ExecutableMingwX64") }.configureEach {
    val path = listOf(
        mingwPrefix.resolve("bin").path, wgpuNativeDirectory.resolve("lib").path, accessKitDirectory.resolve("lib").path,
        System.getenv("PATH").orEmpty(),
    )
    (this as AbstractExecTask<*>).environment("PATH", path.joinToString(File.pathSeparator))
}

// A native run task is a plain Exec task, which has no --args option (only JavaExec does), so
// the program's arguments come in as a property: -PrunArgs="--bench".
val runArgs = providers.gradleProperty("runArgs").orNull?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
tasks.matching { it.name.startsWith("run") && (it.name.endsWith("ExecutableLinuxX64") || it.name.endsWith("ExecutableMingwX64")) }.configureEach {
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

/**
 * Copies the DLLs a Windows program needs from MSYS2's `bin` next to it: those it imports, and
 * theirs, as far as they are found there. What is not there is the system's (`KERNEL32.dll`,
 * `msvcrt.dll`, ...) or wgpu-native's, which the zip takes from where the build fetched it.
 * The imports are read from the programs' PE headers rather than with `ntldd` or `objdump`,
 * which MSYS2's packages that kpui-native needs do not bring.
 */
abstract class CollectWindowsDlls : DefaultTask() {
    @get:InputFile abstract val program: RegularFileProperty
    @get:Internal abstract val searchDirectory: DirectoryProperty
    /** MSYS2's package database (var/lib/pacman/local): which package each DLL is from, and its licence. */
    @get:Internal abstract val packageDatabase: DirectoryProperty
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction
    fun collect() {
        val available = searchDirectory.get().asFile.listFiles().orEmpty()
            .filter { it.name.endsWith(".dll", ignoreCase = true) }
            .associateBy { it.name.lowercase() }
        val out = destination.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        val seen = HashSet<String>()
        val pending = ArrayDeque<String>(peImports(program.get().asFile))
        while (pending.isNotEmpty()) {
            val name = pending.removeFirst().lowercase()
            if (!seen.add(name)) continue
            val dll = available[name] ?: continue
            dll.copyTo(out.resolve(dll.name), overwrite = true)
            pending.addAll(peImports(dll))
        }
        check(out.list().orEmpty().any { it.startsWith("SDL3", ignoreCase = true) }) {
            "No SDL3 DLL found in ${searchDirectory.get().asFile} for ${program.get().asFile.name}"
        }
        collectLicenses(out)
    }

    /**
     * Puts the licence texts of the MSYS2 packages the DLLs come from into licenses/<package>/,
     * and a list of what is from where into licenses/README.txt. A package's files say which are
     * its licences (share/licenses/, or ICU's LICENSE in share/icu/). The build fails for a DLL of
     * no package or a package without a licence text.
     */
    private fun collectLicenses(out: File) {
        val root = searchDirectory.get().asFile.parentFile.parentFile
        val bin = searchDirectory.get().asFile.relativeTo(root).invariantSeparatorsPath
        val dlls = out.list().orEmpty().filter { it.endsWith(".dll", ignoreCase = true) }.map { it.lowercase() }.toSet()
        val licenses = out.resolve("licenses")
        val lines = ArrayList<String>()
        for (dir in packageDatabase.get().asFile.listFiles().orEmpty().sortedBy { it.name }) {
            val files = dir.resolve("files").takeIf { it.isFile }?.readLines() ?: continue
            val shipped = files.filter { it.startsWith("$bin/") && it.substringAfterLast('/').lowercase() in dlls }
            if (shipped.isEmpty()) continue
            val desc = dir.resolve("desc").readLines()
            fun field(name: String) = desc.dropWhile { it != "%$name%" }.drop(1).takeWhile { it.isNotEmpty() }.joinToString(" ")
            val name = field("NAME")
            val texts = files.filter {
                !it.endsWith("/") && (it.contains("/share/licenses/") ||
                    it.substringAfterLast('/').let { f -> f.startsWith("LICENSE") || f.startsWith("COPYING") } && it.contains("/share/"))
            }
            check(texts.isNotEmpty()) { "MSYS2's $name has no licence text among its files" }
            for (text in texts) {
                val source = root.resolve(text)
                if (source.isFile) source.copyTo(licenses.resolve("$name/${source.name}"), overwrite = true)
            }
            // MSYS2 keeps each package's sources, as the LGPL's libraries ask, under its base's page.
            lines += "${shipped.joinToString(", ") { it.substringAfterLast('/') }}: $name ${field("VERSION")}, " +
                "licence ${field("LICENSE").replace("spdx:", "")}, texts in $name/, " +
                "sources at https://packages.msys2.org/base/${field("BASE")}"
        }
        val missing = dlls.filter { dll -> lines.none { it.lowercase().contains(dll) } }
        check(missing.isEmpty()) { "No MSYS2 package found for $missing in ${packageDatabase.get().asFile}" }
        licenses.mkdirs()
        licenses.resolve("README.txt").writeText(
            "The DLLs beside kpui-gallery.exe, and the packages they are from, unchanged:\n\n" +
                "kpui-gallery.exe: kpui, licence in LICENSE (https://github.com/EST2374/kpui)\n" +
                "wgpu_native.dll: wgpu-native (https://github.com/gfx-rs/wgpu-native), licence Apache-2.0 OR MIT, texts in wgpu-native/\n" +
                "accesskit.dll: AccessKit (https://github.com/AccessKit/accesskit-c), licence MIT OR Apache-2.0, texts in accesskit/\n" +
                "MSYS2's packages (https://packages.msys2.org):\n" +
                lines.joinToString("") { "$it\n" },
        )
    }

    /** The names of the DLLs a PE file (a program or a DLL) imports, delay-loaded ones too. */
    private fun peImports(file: File): List<String> {
        val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val pe = buffer.getInt(0x3C)
        check(buffer.getInt(pe) == 0x00004550) { "$file is no PE file" }
        val sections = buffer.getShort(pe + 6).toInt() and 0xFFFF
        val optional = pe + 24
        val optionalSize = buffer.getShort(pe + 20).toInt() and 0xFFFF
        // PE32+ (0x20B) has its data directories 16 bytes further on than PE32 (0x10B).
        val directories = optional + if (buffer.getShort(optional).toInt() == 0x20B) 112 else 96
        val sectionTable = optional + optionalSize
        fun offset(rva: Int): Int {
            for (i in 0 until sections) {
                val s = sectionTable + i * 40
                val address = buffer.getInt(s + 12)
                val size = maxOf(buffer.getInt(s + 8), buffer.getInt(s + 16))
                if (rva >= address && rva < address + size) return rva - address + buffer.getInt(s + 20)
            }
            error("$file: address $rva is in no section")
        }
        fun string(rva: Int): String {
            var at = offset(rva)
            val text = StringBuilder()
            while (true) {
                val b = buffer.get(at++).toInt()
                if (b == 0) return text.toString()
                text.append(b.toChar())
            }
        }
        val names = ArrayList<String>()
        // Directory 1: the import table, 20 bytes per DLL, its name's address at 12, ended by zeros.
        val imports = buffer.getInt(directories + 8)
        if (imports != 0) {
            var d = offset(imports)
            while (buffer.getInt(d + 12) != 0) { names += string(buffer.getInt(d + 12)); d += 20 }
        }
        // Directory 13: delay-loaded imports, 32 bytes per DLL, its name's address at 4.
        val delayed = buffer.getInt(directories + 13 * 8)
        if (delayed != 0) {
            var d = offset(delayed)
            while (buffer.getInt(d + 4) != 0) { names += string(buffer.getInt(d + 4)); d += 32 }
        }
        return names
    }
}

// The gallery to run on another Windows machine, without MSYS2 (roadmap M6 part 6): the program,
// wgpu-native's DLL, AccessKit's (loaded at run time for screen readers, so no import names it)
// and MSYS2's DLLs it needs. Fonts are DirectWrite's, which Windows brings.
if (windowsTarget) {
    val collectWindowsDlls = tasks.register<CollectWindowsDlls>("collectWindowsDlls") {
        description = "Copies the MSYS2 DLLs the Windows native gallery needs into build/dist/dlls."
        dependsOn("linkReleaseExecutableMingwX64")
        program.set(layout.buildDirectory.file("bin/mingwX64/releaseExecutable/kpui-gallery.exe"))
        searchDirectory.set(mingwPrefix.resolve("bin"))
        packageDatabase.set(mingwPrefix.resolve("../var/lib/pacman/local"))
        destination.set(layout.buildDirectory.dir("dist/dlls"))
        // MSYS2's bin is too large to hash as an input, and pacman can change it under the build:
        // copying a few DLLs again is cheaper than packing stale ones.
        outputs.upToDateWhen { false }
    }

    tasks.register<Zip>("windowsZip") {
        group = "distribution"
        description = "Packs the Windows native gallery with its DLLs into build/dist/kpui-gallery-windows-x86_64.zip."
        dependsOn(":fetchWgpuNative", ":fetchAccessKit", "linkReleaseExecutableMingwX64")
        from(layout.buildDirectory.file("bin/mingwX64/releaseExecutable/kpui-gallery.exe"))
        from(collectWindowsDlls)
        from(wgpuNativeDirectory.resolve("lib")) { include("wgpu_native.dll") }
        from(accessKitDirectory.resolve("lib")) { include("accesskit.dll") }
        // The licences of what the zip ships; MSYS2's come with the DLLs (collectWindowsDlls).
        from(rootProject.file("LICENSE"))
        from(rootProject.file("kpui-wgpu/src/main/resources/META-INF/licenses/wgpu-native")) {
            include("LICENSE.*")
            into("licenses/wgpu-native")
        }
        from(accessKitDirectory.resolve("licenses")) { into("licenses/accesskit") }
        into("kpui-gallery")
        archiveFileName.set("kpui-gallery-windows-x86_64.zip")
        destinationDirectory.set(layout.buildDirectory.dir("dist"))
    }
}
