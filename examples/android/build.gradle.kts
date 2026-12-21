import java.util.Base64
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// The versionCode of a version such as "1.2.3" or "0.3.0-SNAPSHOT": major * 1,000,000 +
// minor * 1,000 + patch * 10 (UPDATES-ROADMAP.md, R1). Android installs an update only over a
// lower one, so it must grow with the version; the last digit is left for betas (R7).
fun versionCodeOf(version: String): Int {
    val (major, minor, patch) = Regex("""^(\d+)\.(\d+)\.(\d+)""").find(version)?.destructured
        ?: error("kpui.version \"$version\" is not major.minor.patch")
    require(minor.toInt() < 1000 && patch.toInt() < 100) { "kpui.version $version does not fit a versionCode" }
    return major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt() * 10
}

// The key that signs this APK (UPDATES-ROADMAP.md, R0). Android installs an update only over an
// install with the same key, and every machine has a debug key of its own, so a build from the
// cloud or CI could not replace the one on the maintainer's phone without an uninstall, which
// loses the home screen, the settings and the roles. One project key, given to every machine
// that builds, fixes that. It stays out of the repository: whoever holds it can replace the
// installed SMS and phone app. Without it, builds use the machine's own debug key, as before.
//   KPUI_DEV_KEYSTORE (or kpui.devKeystore in local.properties or as a Gradle property): its path
//   KPUI_DEV_KEYSTORE_BASE64: the keystore itself, for a cloud environment's secret
//   KPUI_DEV_KEYSTORE_PASSWORD, KPUI_DEV_KEY_ALIAS, KPUI_DEV_KEY_PASSWORD: a debug keystore's
//   values ("android", "androiddebugkey") unless given
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

fun devSetting(env: String, property: String): String? =
    providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty(property).orNull?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(property)?.takeIf { it.isNotBlank() }

val devKeystore: File? = devSetting("KPUI_DEV_KEYSTORE", "kpui.devKeystore")?.let { path ->
    rootProject.file(path.replaceFirst(Regex("^~(?=/|$)"), System.getProperty("user.home"))).also { require(it.isFile) { "KPUI_DEV_KEYSTORE: no file at $it" } }
} ?: devSetting("KPUI_DEV_KEYSTORE_BASE64", "kpui.devKeystoreBase64")?.let { encoded ->
    // Written below build/, which is not committed, so that the signing task can read a file.
    layout.buildDirectory.file("dev-signing/dev.keystore").get().asFile.apply {
        parentFile.mkdirs()
        writeBytes(Base64.getMimeDecoder().decode(encoded))
    }
}

// A plain Android application (no Kotlin Multiplatform plugin) that uses kpui like any other
// library, to show the framework works in ordinary Android projects.
android {
    namespace = "dev.kpui.examples.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "dev.kpui.examples.gallery"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        // kpui's version (gradle.properties), so that each build of a newer kpui installs over
        // an older one and the feedback reports name the version they came from.
        versionName = project.version.toString()
        versionCode = versionCodeOf(versionName!!)
    }

    signingConfigs {
        if (devKeystore != null) {
            create("dev") {
                storeFile = devKeystore
                storePassword = devSetting("KPUI_DEV_KEYSTORE_PASSWORD", "kpui.devKeystorePassword") ?: "android"
                keyAlias = devSetting("KPUI_DEV_KEY_ALIAS", "kpui.devKeyAlias") ?: "androiddebugkey"
                keyPassword = devSetting("KPUI_DEV_KEY_PASSWORD", "kpui.devKeyPassword") ?: storePassword
            }
        }
    }

    buildTypes {
        val signing = signingConfigs.findByName("dev") ?: signingConfigs.getByName("debug")
        debug {
            signingConfig = signing
        }
        // The release build is what the launcher should be measured and used with: a debuggable
        // app runs several times slower on Android. This APK is the development build, never
        // published (the released apps are R1's), so it is signed with the same key as the debug
        // build, and the two install over each other without losing data.
        release {
            signingConfig = signing
            vcsInfo.include = false
        }
    }

    // Two builds of the same commit must give the same APK, wherever and however they were
    // checked out (UPDATES-ROADMAP.md, R2): F-Droid ships the project's own signed APK only when
    // its build from the source matches it byte for byte. AGP writes the commit into the APK,
    // and "no git found" in a worktree or a source tarball, so that is left out; and it adds a
    // block about the dependencies, encrypted for Google Play, which F-Droid refuses.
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
    implementation(project(":examples:gallery"))
    implementation(project(":examples:apps"))
    implementation(project(":examples:editor:shared"))
    implementation(libs.zxing.core)
}
