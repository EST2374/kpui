import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// An app in the style of a well-known one (a messenger) and a phone's home
// screen (a launcher, which on Android replaces the system's), shared by the
// desktop and the Android example, and more of a phone's apps and tools. They began for the JVM's
// desktop and Android only, and most of them use Java's classes. Those that no longer do (roadmap
// M11, part 5) are built for Linux without a JVM too; examples/apps-native has their programs.

// The apps that take what they need of a system from examples/platform (`skin` is the calculator's
// skins, which other apps are to get). They and what lies beside
// the apps' folders are commonMain, which the compiler keeps free of `java.*`. The other apps lie
// in the same folder and are compiled as jvmMain, for the JVM's desktop and Android. An app that
// moves is added here; its few files that need the JVM go to src/jvmMain.
val movedApps = setOf("calculator", "camera", "clock", "contacts", "db", "health", "messages", "notes", "pdf", "phone", "settings", "skin", "statusbar", "steps", "weather")
val appsFolder = "dev/kpui/examples/apps"

// Of an app that has not moved, what those that have need of it: the maps' tiles, which lie under
// the weather's rain, the files' icons and sizes for the messages and the settings, and the
// launcher's large clock for the status bar's panel, and the calendar's words for a day, with which
// the health app and the step counter write theirs.
val movedFiles = listOf("LegMode", "MapCamera", "MapStyle", "MapTiles", "TileNames", "TilePainter", "VectorTile", "VectorTiles").map { "maps/$it.kt" } +
    listOf("calendar/CalendarText.kt", "files/FileIcons.kt", "files/Sizes.kt", "launcher/ClockText.kt")

// Of an app that has moved, what has not: the contacts' own store, which reads and writes files as
// the calendar's does and sends them to the backend.
val stayedFolders = listOf("contacts/stored")

kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "dev.kpui.examples.apps"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    linuxX64()
    linuxArm64()

    // What the desktop's JVM and Android have in common, Java's library, is jvmMain.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common { group("jvm") { withCompilations { it.target.name == "desktop" || it.target.name == "android" } } }
    }

    sourceSets {
        commonMain {
            kotlin.include("$appsFolder/*.kt")
            kotlin.include(movedApps.map { "$appsFolder/$it/**" })
            kotlin.include(movedFiles.map { "$appsFolder/$it" })
            kotlin.exclude(stayedFolders.map { "$appsFolder/$it/**" })
            dependencies {
                api(project(":kpui-components"))
                api(project(":kpui-skin"))
                api(project(":examples:platform"))
            }
        }
        getByName("jvmMain") {
            val shared = file("src/commonMain/kotlin")
            val moved = movedApps
            val files = movedFiles
            val stayed = stayedFolders.map { "$it/" }
            val depth = appsFolder.count { it == '/' } + 1
            kotlin.srcDir(shared)
            kotlin.exclude { element ->
                val below = element.relativePath.segments.drop(depth)
                val path = below.joinToString("/")
                element.file.startsWith(shared) && !element.isDirectory && stayed.none { path.startsWith(it) } &&
                    (below.size == 1 || below.firstOrNull() in moved || path in files)
            }
            dependencies { api(project(":examples:backend-client")) }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        getByName("desktopTest") {
            // What was written down of `adb` and of a repository, and the checks against it that examples/isle-web runs in a browser too.
            kotlin.srcDir("src/recordedTest/kotlin")
            dependencies {
                implementation(kotlin("test"))
                implementation(skikoRuntime)
            }
        }
    }
}

// The integration tests (*SyncIntegrationTest) run against a kpui-backend only when one is named.
tasks.named<Test>("desktopTest") {
    for (name in listOf("KPUI_BACKEND_URL", "KPUI_BACKEND_USER", "KPUI_BACKEND_PASSWORD", "KPUI_BACKEND_CERTIFICATE")) {
        System.getenv(name)?.let { environment(name, it) }
    }
    inputs.property("backendUrl", System.getenv("KPUI_BACKEND_URL") ?: "")
    // InstallerDeviceTest installs onto the device this names, and runs only then.
    System.getenv("KPUI_INSTALLER_SERIAL")?.let { environment("KPUI_INSTALLER_SERIAL", it) }
    // AdbProtocolTest speaks to the adbd behind this address, and installs this APK there, only when they are named.
    for (name in listOf("KPUI_ADB_SOCKET", "KPUI_ADB_APK")) System.getenv(name)?.let { environment(name, it); inputs.property(name, it) }
    inputs.property("installerSerial", System.getenv("KPUI_INSTALLER_SERIAL") ?: "")
    // ClockRequestsTest reads the manifests that hold the clock: a change to one runs it again.
    inputs.files("../android/src/main/AndroidManifest.xml", "../released-apps/src/clock/AndroidManifest.xml")
}

// The common tests on 64-bit ARM, under qemu (roadmap M11).
apply(from = rootProject.file("gradle/linux-arm64-test.gradle.kts"))
