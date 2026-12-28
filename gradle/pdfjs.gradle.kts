import java.net.URI
import java.security.MessageDigest

// PDF.js (Mozilla, Apache 2.0), which reads and draws the documents of the PDF reader in a page
// (examples/isle-web): a browser gives a page no way to draw a PDF, so the page brings the
// renderer Firefox has. Registers the task `pdfJsFiles`, whose output a page adds to its resources:
//   apply(from = rootProject.file("gradle/pdfjs.gradle.kts"))
//   kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(tasks.named("pdfJsFiles")) }
//
// The files lie in `pdfjs/` beside the page's script and are asked for when a document is opened,
// so a page that opens none loads none of them. They are not bundled with the page's script: the
// library starts a worker from its own file and fetches fonts and decoders by their names.
//
// Its release is fetched from npm's registry as the archive it is published as, and checked
// against the checksum below. It is no npm dependency of the build, since as one it would bring a
// canvas for Node.js with a program for every platform.
val pdfJsVersion = "6.5.438"
val pdfJsSha256 = "7461aefcd27c4ef0dd76f9ca5760f09466eb6b3f934432670c12132e7b3d6faa"

/** Downloads a file and checks it. */
abstract class FetchChecked : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputFile abstract val destination: RegularFileProperty

    @TaskAction
    fun fetch() {
        val bytes = URI(url.get()).toURL().openStream().use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(digest == sha256.get()) { "${url.get()} has the checksum $digest, not ${sha256.get()}" }
        destination.get().asFile.writeBytes(bytes)
    }
}

val fetchPdfJs = tasks.register<FetchChecked>("fetchPdfJs") {
    description = "Downloads PDF.js $pdfJsVersion."
    url.set("https://registry.npmjs.org/pdfjs-dist/-/pdfjs-dist-$pdfJsVersion.tgz")
    sha256.set(pdfJsSha256)
    destination.set(layout.buildDirectory.file("pdfjs/pdfjs-dist-$pdfJsVersion.tgz"))
}

tasks.register<Sync>("pdfJsFiles") {
    description = "Unpacks what a page needs of PDF.js into its resources."
    from(fetchPdfJs.map { tarTree(resources.gzip(it.destination)) }) {
        // The build for browsers of the last years: the page runs wherever WebAssembly with
        // garbage collection does, which is older than what the newest build takes for granted.
        include("package/legacy/build/pdf.min.mjs", "package/legacy/build/pdf.worker.min.mjs")
        // Its licence and those of what it brings.
        include("package/LICENSE")
        // Decoders for JPEG 2000 and JBIG2 pictures and for colour profiles.
        include("package/wasm/*.wasm", "package/wasm/LICENSE_*")
        exclude("package/wasm/quickjs*", "package/wasm/LICENSE*QUICKJS")
        // What documents may leave out: the fourteen standard fonts, Adobe's character maps for
        // Chinese, Japanese and Korean text, and colour profiles.
        include("package/standard_fonts/**", "package/cmaps/**", "package/iccs/**")
        eachFile { path = "pdfjs/" + path.removePrefix("package/").removePrefix("legacy/build/") }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/pdfjs"))
}
