import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

// wgpu-native, for kpui-wgpu (the JVM, through Java's FFM) and kpui-native (Kotlin/Native,
// through cinterop). Applied by the root project, so the archive is fetched once for the build,
// into build/wgpu-native/<version>: its library in lib/ and its headers in include/.
//
// It is not on Maven Central: its release archives are fetched from GitHub, the one
// for the machine the build runs on, and checked against the checksums GitHub lists for them.
// kpui-native's linuxArm64 target, cross-compiled on x86-64 (roadmap M11), gets the aarch64
// archive as well, into build/wgpu-native/<version>-linux-aarch64.
val wgpuVersion = "v29.0.1.1"
val wgpuArchives = mapOf(
    "linux-x86_64" to "95a4d90c071005a98d03eab348beaa6b07e16eb00d1dcdb9f8348f75eb97ec5a",
    "linux-aarch64" to "015fcdf1dbae82e614a783cc38017e5399ae0927a889fe9b69c9b664bc61b47a",
    "macos-aarch64" to "a5797a37b1adf720bcd5dcffb291edbbd5b7b14be0a3874c28e6393a655a7a3e",
    "windows-x86_64-msvc" to "7e67d7445c42aeb85e30f88930fd8d7d83ee769e3390aeb1ada75ebf3cf78132",
)
val wgpuPlatform: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch")
    val x64 = arch == "amd64" || arch == "x86_64"
    when {
        os.contains("linux") && x64 -> "linux-x86_64"
        os.contains("linux") && (arch == "aarch64" || arch == "arm64") -> "linux-aarch64"
        os.contains("mac") && (arch == "aarch64" || arch == "arm64") -> "macos-aarch64"
        os.contains("win") && x64 -> "windows-x86_64-msvc"
        else -> "unsupported"
    }
}
val wgpuLibraryName = when {
    wgpuPlatform.startsWith("linux") -> "libwgpu_native.so"
    wgpuPlatform.startsWith("macos") -> "libwgpu_native.dylib"
    else -> "wgpu_native.dll"
}

/** Downloads one wgpu-native release archive, checks it and unpacks its library and headers. */
abstract class FetchWgpuNative : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction
    fun fetch() {
        val bytes = URI(url.get()).toURL().openStream().use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(digest == sha256.get()) { "wgpu-native from ${url.get()} has the checksum $digest, not ${sha256.get()}" }
        val out = destination.get().asFile
        out.deleteRecursively()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                // Only the shared library and the headers: nothing else from the archive is used.
                // On Windows also the DLL's import library, which kpui-native's mingwX64 programs link.
                val keep = !entry.isDirectory && (name.startsWith("include/") ||
                    (name.startsWith("lib/") && !name.endsWith(".a") && (!name.endsWith(".lib") || name.endsWith(".dll.lib"))))
                if (!keep || name.contains("..")) continue
                val file = out.resolve(name)
                file.parentFile.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
            }
        }
    }
}

tasks.register<FetchWgpuNative>("fetchWgpuNative") {
    description = "Downloads wgpu-native $wgpuVersion for this machine."
    val checksum = wgpuArchives[wgpuPlatform]
    onlyIf("wgpu-native has a release for this machine") { checksum != null }
    url.set("https://github.com/gfx-rs/wgpu-native/releases/download/$wgpuVersion/wgpu-$wgpuPlatform-release.zip")
    sha256.set(checksum ?: "")
    destination.set(layout.buildDirectory.dir("wgpu-native/$wgpuVersion"))
}

// The library for linuxArm64 programs, whatever machine builds them (roadmap M11).
tasks.register<FetchWgpuNative>("fetchWgpuNativeLinuxArm64") {
    description = "Downloads wgpu-native $wgpuVersion for 64-bit ARM Linux."
    url.set("https://github.com/gfx-rs/wgpu-native/releases/download/$wgpuVersion/wgpu-linux-aarch64-release.zip")
    sha256.set(wgpuArchives.getValue("linux-aarch64"))
    destination.set(layout.buildDirectory.dir("wgpu-native/$wgpuVersion-linux-aarch64"))
}

// What the modules need to find it.
extra["wgpuVersion"] = wgpuVersion
extra["wgpuNativeLinuxArm64Directory"] = layout.buildDirectory.dir("wgpu-native/$wgpuVersion-linux-aarch64").get().asFile
extra["wgpuLibraryName"] = wgpuLibraryName
extra["wgpuNativeDirectory"] = layout.buildDirectory.dir("wgpu-native/$wgpuVersion").get().asFile
