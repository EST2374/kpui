import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// Two apps in the style of well-known ones (a messenger and a music player) and a phone's home
// screen (a launcher, which on Android replaces the system's), shared by the
// desktop and the Android example. Desktop and Android only: they exist to try kpui on a real
// app's layout, not to cover every target.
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

    sourceSets {
        commonMain.dependencies {
            api(project(":kpui-components"))
            api(project(":examples:backend-client"))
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
