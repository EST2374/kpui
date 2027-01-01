import com.android.build.api.artifact.SingleArtifact
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

plugins {
    alias(libs.plugins.android.application)
}

// The project's development key, for the debug builds only; see below for the releases.
apply(from = rootProject.file("gradle/android-dev-app.gradle.kts"))
val kpuiDevKeystore: File? by extra
val kpuiDevStorePassword: String by extra
val kpuiDevKeyAlias: String by extra
val kpuiDevKeyPassword: String by extra

/** The apps that are released (docs/UPDATES-ROADMAP.md, R1), each a flavor with its own src/<app>. */
val releasedApps = listOf("launcher", "calculator", "clock", "photos", "calendar", "maps", "notes")

/**
 * Those of them that may reach the internet, each for what its store text names. Every other one
 * promises there that it cannot, and its build fails if it could.
 */
val onlineApps = setOf("calendar", "maps", "notes")

/** The version of [app] from src/<app>/version.properties, its versionCode checked against the rule. */
fun versionOf(app: String): Pair<String, Int> {
    val file = file("src/$app/version.properties")
    val written = Properties().apply { file.inputStream().use { load(it) } }
    val name = written.getProperty("versionName") ?: error("$file has no versionName")
    val code = written.getProperty("versionCode")?.toIntOrNull() ?: error("$file has no versionCode")
    val (major, minor, patch) = Regex("""(\d+)\.(\d+)\.(\d+)""").matchEntire(name)?.destructured
        ?: error("$file: versionName \"$name\" is not major.minor.patch")
    require(minor.toInt() < 1000 && patch.toInt() < 100) { "$file: $name does not fit a versionCode" }
    val expected = major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt() * 10
    require(code == expected) { "$file: versionCode of $name is $expected, not $code" }
    return name to code
}

// The apps for people who use them, one APK and one id each (`dev.kpui.<app>`), beside the
// development APK of :examples:android with everything in it. An app's manifest in src/<app> asks
// for what that app needs and nothing else; the code is the same library.
android {
    namespace = "dev.kpui.examples.released"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        manifestPlaceholders["kpuiVersion"] = project.version.toString()
    }

    flavorDimensions += "app"
    productFlavors {
        for (app in releasedApps) {
            val (name, code) = versionOf(app)
            create(app) {
                dimension = "app"
                applicationId = "dev.kpui.$app"
                versionName = name
                versionCode = code
            }
        }
    }

    signingConfigs {
        if (kpuiDevKeystore != null) {
            create("dev") {
                storeFile = kpuiDevKeystore
                storePassword = kpuiDevStorePassword
                keyAlias = kpuiDevKeyAlias
                keyPassword = kpuiDevKeyPassword
            }
        }
    }

    buildTypes {
        // To try an app beside its release: another id, so that a build with the development key
        // never takes the place of a release, which could then no longer be updated.
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            signingConfig = signingConfigs.findByName("dev") ?: signingConfigs.getByName("debug")
        }
        // Unsigned: the release key never comes near a build, which runs code of every plugin and
        // dependency. The release workflow signs the finished APK with apksigner (R2), and F-Droid
        // compares its own unsigned build with that one (R10).
        release {
            signingConfig = null
            vcsInfo.include = false
            // The library holds the code of every app. What this one cannot reach goes, so that
            // a calculator has no SMS code to wonder about. Names stay: nothing is secret, and a
            // crash report stays readable.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // As the development APK (R2): the same APK from the same commit, without Google's block.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":examples:android-shared"))
}

/** Puts the changelog of an app's version into its APK, where the app shows it once after an update (R5). */
abstract class BundleChangelog : DefaultTask() {
    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val changelog: RegularFileProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun bundle() {
        val file = assets.file("whats-new.txt").get().asFile
        // The next version has none until it is written; release.py wants one before a release.
        if (changelog.isPresent) changelog.get().asFile.copyTo(file, overwrite = true) else file.delete()
    }
}

/**
 * Compares the manifest that goes into an app's APK with the two it is written after:
 *
 * - it asks for the permissions src/<app> asks for and no other, on the same versions of Android,
 *   so that a library cannot bring one in without anyone noticing;
 * - an app that is not one of the [online] ones has no INTERNET, whoever asks for it;
 * - what other apps can reach in it is what src/<app> exports, and nothing a library brings;
 * - each activity, service and receiver says the same as in the development APK's manifest, where
 *   it is tried every day, so that an intent filter added there is not forgotten here. The task
 *   affinity may differ, since the two APKs must not share a task.
 */
abstract class CheckReleasedManifest : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val merged: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val written: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val development: RegularFileProperty

    /** Whether the app's store text says what it needs the internet for. */
    @get:Input
    abstract val online: Property<Boolean>

    @get:OutputFile
    abstract val report: RegularFileProperty

    private fun read(file: RegularFileProperty): Element = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }.newDocumentBuilder().parse(file.get().asFile).documentElement

    private fun Element.all(tag: String): List<Element> = getElementsByTagName(tag).let { found -> List(found.length) { found.item(it) as Element } }

    private fun Element.android(name: String): String = getAttributeNS("http://schemas.android.com/apk/res/android", name)

    /** The permissions by name, each with the last Android versions it is asked for on ("" for all). */
    private fun permissions(manifest: Element): Map<String, Set<String>> =
        listOf("uses-permission", "uses-permission-sdk-23").flatMap { manifest.all(it) }
            .groupBy({ it.android("name") }, { it.android("maxSdkVersion") }).mapValues { it.value.toSortedSet() }.toSortedMap()

    /** What other apps can start, bind to or ask. A component with an intent filter must say whether it is exported. */
    private fun exported(manifest: Element): Set<String> =
        listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { manifest.all(it) }
            .filter { it.android("exported") == "true" }.map { it.android("name") }.toSortedSet()

    private fun components(manifest: Element, prefix: String): Map<String, Element> =
        listOf("activity", "service", "receiver", "provider").flatMap { manifest.all(it) }
            .associateBy { it.android("name").let { name -> if (name.startsWith(".")) prefix + name else name } }

    /** An element as text to compare: its attributes and children in a fixed order. */
    private fun text(element: Element, top: Boolean = true): String {
        val attributes = List(element.attributes.length) { element.attributes.item(it) }
            .filter { it.namespaceURI == "http://schemas.android.com/apk/res/android" }
            // The process too: what keeps the photos apart from the home screen in the development
            // APK has nothing to be apart from in an APK of its own.
            .filterNot { top && it.localName in setOf("name", "taskAffinity", "process") }
            .map { "${it.localName}=${it.nodeValue}" }.sorted()
        val children = List(element.childNodes.length) { element.childNodes.item(it) }.filterIsInstance<Element>().map { text(it, top = false) }.sorted()
        return "<${element.tagName} ${attributes.joinToString(" ")}>${children.joinToString("")}"
    }

    @TaskAction
    fun check() {
        val problems = ArrayList<String>()
        val merged = read(merged)
        val written = read(written)
        val asked = permissions(written)
        for ((permission, versions) in permissions(merged)) {
            if (permission !in asked) {
                problems += "the APK asks for $permission, which ${this.written.get().asFile} does not: a library's manifest brings it in"
            } else if (versions != asked[permission]) {
                fun said(versions: Set<String>?) = versions.orEmpty().joinToString { it.ifEmpty { "none" } }
                problems += "the APK asks for $permission with maxSdkVersion ${said(versions)}, ${this.written.get().asFile} with ${said(asked[permission])}"
            }
        }
        if (!online.get() && "android.permission.INTERNET" in permissions(merged)) {
            problems += "the APK asks for android.permission.INTERNET, and the app's store text promises that it has no internet access"
        }
        (exported(merged) - exported(written)).forEach {
            problems += "other apps can reach $it, which ${this.written.get().asFile} does not export: a library's manifest brings it in"
        }
        val development = components(read(development), "dev.kpui.examples.android")
        for ((name, element) in components(written, "")) {
            val original = development[name]
            if (original == null) problems += "$name is not in ${this.development.get().asFile}"
            else if (text(original) != text(element)) problems += "$name differs from ${this.development.get().asFile}:\n    ${text(original)}\n    ${text(element)}"
        }
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
        report.get().asFile.writeText("Permissions: ${permissions(merged).keys.joinToString().ifEmpty { "none" }}\n")
    }
}

androidComponents {
    onVariants { variant ->
        val app = variant.flavorName!!
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val check = tasks.register<CheckReleasedManifest>("check${name}Permissions") {
            group = "verification"
            description = "Fails if the $name APK asks for or exports more than src/$app says, or its activities differ from the development APK's."
            merged.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            written.set(layout.projectDirectory.file("src/$app/AndroidManifest.xml"))
            online.set(app in onlineApps)
            development.set(rootProject.layout.projectDirectory.file("examples/android/src/main/AndroidManifest.xml"))
            report.set(layout.buildDirectory.file("permissions/${variant.name}.txt"))
        }
        val changelog = tasks.register<BundleChangelog>("bundle${name}Changelog") {
            // The apps speak English only so far; the German text is for F-Droid and GitHub.
            val text = file("src/$app/fastlane/metadata/android/en-US/changelogs/${versionOf(app).second}.txt")
            if (text.isFile) changelog.set(text)
        }
        variant.sources.assets!!.addGeneratedSourceDirectory(changelog, BundleChangelog::assets)

        // Every APK that is built is checked, and so is `check`.
        tasks.matching { it.name == "assemble$name" || it.name == "check" }.configureEach { dependsOn(check) }
    }
}
