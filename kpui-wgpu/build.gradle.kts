import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    alias(libs.plugins.kotlin.jvm)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The GPU renderer of roadmap M5 on WebGPU, through wgpu-native and Java's foreign function
// interface. That interface is final from Java 22 on, so this module is built with JDK 25 and
// runs on 22 or later; everything else in kpui stays on 17.
kotlin {
    jvmToolchain(25)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_22) }
}

java {
    targetCompatibility = JavaVersion.VERSION_22
}

dependencies {
    api(project(":kpui-gpu"))
    testImplementation(kotlin("test"))
    testImplementation(skikoRuntime)
    testImplementation(project(":examples:gallery"))
    testImplementation(project(":benchmarks"))
}

// wgpu-native is not on Maven Central: its release archives are fetched from GitHub, the one
// for the machine the build runs on, and checked against the checksums GitHub lists for them.
val wgpuVersion = "v29.0.1.1"
val wgpuArchives = mapOf(
    "linux-x86_64" to "95a4d90c071005a98d03eab348beaa6b07e16eb00d1dcdb9f8348f75eb97ec5a",
    "macos-aarch64" to "a5797a37b1adf720bcd5dcffb291edbbd5b7b14be0a3874c28e6393a655a7a3e",
    "windows-x86_64-msvc" to "7e67d7445c42aeb85e30f88930fd8d7d83ee769e3390aeb1ada75ebf3cf78132",
)
val wgpuPlatform: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch")
    val x64 = arch == "amd64" || arch == "x86_64"
    when {
        os.contains("linux") && x64 -> "linux-x86_64"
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
                val keep = !entry.isDirectory && (name.startsWith("include/") ||
                    (name.startsWith("lib/") && !name.endsWith(".a") && !name.endsWith(".lib")))
                if (!keep || name.contains("..")) continue
                val file = out.resolve(name)
                file.parentFile.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
            }
        }
    }
}

val fetchWgpuNative by tasks.registering(FetchWgpuNative::class) {
    description = "Downloads wgpu-native $wgpuVersion for this machine."
    val checksum = wgpuArchives[wgpuPlatform]
    onlyIf("wgpu-native has a release for this machine") { checksum != null }
    url.set("https://github.com/gfx-rs/wgpu-native/releases/download/$wgpuVersion/wgpu-$wgpuPlatform-release.zip")
    sha256.set(checksum ?: "")
    destination.set(layout.buildDirectory.dir("wgpu-native/$wgpuVersion"))
}

// The library goes into the module's jar, as Skiko's does, so that an application that depends
// on kpui-wgpu needs nothing else: WgpuContext unpacks it when it first opens a device.
tasks.processResources {
    from(fetchWgpuNative.map { it.destination.dir("lib") }) {
        include(wgpuLibraryName)
        into("dev/kpui/wgpu/native")
    }
}

tasks.test {
    dependsOn(fetchWgpuNative)
    val library = fetchWgpuNative.flatMap { it.destination.file("lib/$wgpuLibraryName") }
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dkpui.wgpu.library=${library.get().asFile.absolutePath}") })
    // Calls into native code are allowed for this module; the JVM warns about them otherwise.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
