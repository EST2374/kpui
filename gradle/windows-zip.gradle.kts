import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

// The zip of a native program for Windows (roadmap M6 part 6), for the gallery and the editor:
// a project sets extra["windowsProgram"] to its program's base name and applies this script; it
// adds collectWindowsDlls and windowsZip there, on a Windows machine with MSYS2 and
// -Pkpui.allNativeTargets, as kpui-native's Windows target needs.
val programBase = extra["windowsProgram"] as String
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File
val mingwPrefix: File = File(providers.gradleProperty("kpui.msys2").getOrElse("C:/msys64"), "mingw64")
val windowsTarget = System.getProperty("os.name").lowercase().contains("windows") &&
    providers.gradleProperty("kpui.allNativeTargets").map { it != "false" }.getOrElse(false) &&
    mingwPrefix.resolve("bin/pkg-config.exe").isFile

/**
 * Copies the DLLs a Windows program needs from MSYS2's `bin` next to it: those it imports, and
 * theirs, as far as they are found there. What is not there is the system's (`KERNEL32.dll`,
 * `msvcrt.dll`, ...) or wgpu-native's, which the zip takes from where the build fetched it.
 * The imports are read from the programs' PE headers rather than with `ntldd` or `objdump`,
 * which MSYS2's packages that kpui-native needs do not bring.
 */
abstract class CollectWindowsDlls : DefaultTask() {
    @get:InputFile abstract val program: RegularFileProperty
    /** What the program is called in the zip's list of licences. */
    @get:Input abstract val programName: Property<String>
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
            "The DLLs beside ${programName.get()}.exe, and the packages they are from, unchanged:\n\n" +
                "${programName.get()}.exe: kpui, licence in LICENSE (https://github.com/EST2374/kpui)\n" +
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

// The program to run on another Windows machine, without MSYS2 (roadmap M6 part 6): the program,
// wgpu-native's DLL, AccessKit's (loaded at run time for screen readers, so no import names it)
// and MSYS2's DLLs it needs. Fonts are DirectWrite's, which Windows brings.
if (windowsTarget) {
    val collectWindowsDlls = tasks.register<CollectWindowsDlls>("collectWindowsDlls") {
        description = "Copies the MSYS2 DLLs $programBase.exe needs into build/dist/dlls."
        dependsOn("linkReleaseExecutableMingwX64")
        programName.set(programBase)
        program.set(layout.buildDirectory.file("bin/mingwX64/releaseExecutable/$programBase.exe"))
        searchDirectory.set(mingwPrefix.resolve("bin"))
        packageDatabase.set(mingwPrefix.resolve("../var/lib/pacman/local"))
        destination.set(layout.buildDirectory.dir("dist/dlls"))
        // MSYS2's bin is too large to hash as an input, and pacman can change it under the build:
        // copying a few DLLs again is cheaper than packing stale ones.
        outputs.upToDateWhen { false }
    }

    tasks.register<Zip>("windowsZip") {
        group = "distribution"
        description = "Packs $programBase.exe with its DLLs into build/dist/$programBase-windows-x86_64.zip."
        dependsOn(":fetchWgpuNative", ":fetchAccessKit", "linkReleaseExecutableMingwX64")
        from(layout.buildDirectory.file("bin/mingwX64/releaseExecutable/$programBase.exe"))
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
        into(programBase)
        archiveFileName.set("$programBase-windows-x86_64.zip")
        destinationDirectory.set(layout.buildDirectory.dir("dist"))
    }
}
