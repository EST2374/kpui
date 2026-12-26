import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

// AccessKit's C library, through which kpui-native's windows talk to screen readers (roadmap M8):
// AT-SPI on Linux, so Orca; UI Automation on Windows, so NVDA and Narrator. Applied by the root
// project, so the archive is fetched once for the build, into build/accesskit/<version>: its
// header in include/ and its Linux and Windows libraries in lib/.
//
// It is not on Maven Central: its release archive (one for every platform) is fetched from
// GitHub and checked against the checksum GitHub lists for it. Programs load the library when
// they start (dlopen, LoadLibrary), so a program without it runs, only without a screen reader.
val accessKitVersion = "0.23.2"
val accessKitSha256 = "c7fa84f8f34fca909f662375737a54f98b17cf9eae51fffd94ab3d9f662e3681"

/** Downloads the AccessKit C release, checks it and unpacks its header and its Linux and Windows libraries. */
abstract class FetchAccessKit : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction
    fun fetch() {
        val bytes = URI(url.get()).toURL().openStream().use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(digest == sha256.get()) { "AccessKit from ${url.get()} has the checksum $digest, not ${sha256.get()}" }
        val out = destination.get().asFile
        out.deleteRecursively()
        // Only these: the archive also has every other platform's libraries, the sources and examples.
        // Windows takes the MinGW build, which needs no more than the system and msvcrt (the MSVC
        // one needs Visual C++'s runtime, which not every machine has).
        val wanted = mapOf(
            "include/accesskit.h" to "include/accesskit.h",
            "lib/linux/x86_64/shared/libaccesskit.so" to "lib/libaccesskit.so",
            "lib/windows/x86_64/mingw/shared/accesskit.dll" to "lib/accesskit.dll",
            // Its licences, which go along wherever a package ships the library.
            "LICENSE-MIT" to "licenses/LICENSE-MIT",
            "LICENSE-APACHE" to "licenses/LICENSE-APACHE",
            "LICENSE.chromium" to "licenses/LICENSE.chromium",
        )
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val target = wanted[entry.name.substringAfter('/')] ?: continue
                val file = out.resolve(target)
                file.parentFile.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
            }
        }
        for (target in wanted.values) check(out.resolve(target).isFile) { "The AccessKit archive has no $target" }
    }
}

tasks.register<FetchAccessKit>("fetchAccessKit") {
    description = "Downloads AccessKit's C library $accessKitVersion."
    url.set("https://github.com/AccessKit/accesskit-c/releases/download/$accessKitVersion/accesskit-c-$accessKitVersion.zip")
    sha256.set(accessKitSha256)
    destination.set(layout.buildDirectory.dir("accesskit/$accessKitVersion"))
}

// What the modules need to find it.
extra["accessKitDirectory"] = layout.buildDirectory.dir("accesskit/$accessKitVersion").get().asFile
