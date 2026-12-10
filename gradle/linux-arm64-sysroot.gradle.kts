import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject

// The sysroot that kpui-native's linuxArm64 target is built against and its tests run in
// (roadmap M11). Kotlin/Native compiles for 64-bit ARM on an x86-64 machine but brings only a C
// library; FreeType, HarfBuzz, fontconfig, ICU, libpng and SDL3 come from Debian's arm64
// packages, listed with their checksums in gradle/linux-arm64-sysroot.txt. Applied by the root
// project, so they are fetched once, into kpui/linux-arm64-sysroot/<snapshot> in Gradle's user
// home: outside the build directory, so every checkout shares it and CI can keep it in a cache
// (Gradle would delete it from build/ as a stale output on a fresh machine).
//
// The packages come from snapshot.debian.org, whose addresses never change, so the same list
// gives the same sysroot on every machine and in CI, without root, containers or the host's
// package manager. The tests run in it under qemu-aarch64 (the property qemu.aarch64 names
// another binary): it holds every shared library the six need, with Debian's C library.
val sysrootSnapshot = "20261208T000000Z"
val sysrootPackages = rootProject.file("gradle/linux-arm64-sysroot.txt")
val sysrootDirectory = gradle.gradleUserHomeDir.resolve("kpui/linux-arm64-sysroot/$sysrootSnapshot")

/** Downloads Debian packages, checks them against their listed checksums and unpacks them into one tree. */
abstract class FetchDebianSysroot : DefaultTask() {
    @get:Input abstract val archive: Property<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val packages: RegularFileProperty
    @get:OutputDirectory abstract val destination: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun fetch() {
        val out = destination.get().asFile
        val entries = packages.get().asFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        // A sysroot restored from a cache (as CI keeps it) is not fetched again.
        val stamp = out.resolve(".packages")
        if (stamp.isFile && stamp.readLines() == entries) return
        out.deleteRecursively()
        out.mkdirs()
        val work = temporaryDir.apply { deleteRecursively(); mkdirs() }
        for (line in entries) {
            val (sha256, path) = line.split(Regex("\\s+"), limit = 2)
            check(!path.contains("..")) { "Bad package path $path" }
            val url = "${archive.get()}/$path"
            val bytes = URI(url).toURL().openStream().use { it.readBytes() }
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            check(digest == sha256) { "$url has the checksum $digest, not $sha256" }
            // A .deb is an ar archive; its files are in the member data.tar.<compression>,
            // which tar unpacks whatever the compression (xz or zstd).
            val data = arMember(bytes) { it.startsWith("data.tar") }
            val tarball = work.resolve(data.first)
            tarball.writeBytes(data.second)
            exec.exec { commandLine("tar", "-xf", tarball.absolutePath, "-C", out.absolutePath, "--no-same-owner", "--exclude=./usr/share/doc*", "--exclude=./usr/share/man*") }
            tarball.delete()
        }
        // Debian's merged /usr: the dynamic loader a program names is /lib/ld-linux-aarch64.so.1.
        java.nio.file.Files.createSymbolicLink(out.resolve("lib").toPath(), java.nio.file.Paths.get("usr/lib"))
        stamp.writeText(entries.joinToString("\n", postfix = "\n"))
    }

    /** The first member of an ar archive whose name matches, with its contents. */
    private fun arMember(bytes: ByteArray, matches: (String) -> Boolean): Pair<String, ByteArray> {
        check(String(bytes, 0, 8, Charsets.US_ASCII) == "!<arch>\n") { "Not a Debian package" }
        var offset = 8
        while (offset + 60 <= bytes.size) {
            val header = String(bytes, offset, 60, Charsets.US_ASCII)
            val name = header.substring(0, 16).trim().removeSuffix("/")
            val size = header.substring(48, 58).trim().toInt()
            val start = offset + 60
            if (matches(name)) return name to bytes.copyOfRange(start, start + size)
            offset = start + size + (size and 1)
        }
        error("No member found in the package")
    }
}

tasks.register<FetchDebianSysroot>("fetchLinuxArm64Sysroot") {
    description = "Downloads the Debian arm64 libraries that kpui-native's linuxArm64 target links and runs with."
    archive.set("https://snapshot.debian.org/archive/debian/$sysrootSnapshot")
    packages.set(sysrootPackages)
    destination.set(sysrootDirectory)
}

// What the modules need to find it.
extra["linuxArm64Sysroot"] = sysrootDirectory
