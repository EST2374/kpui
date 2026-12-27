plugins {
    alias(libs.plugins.android.library)
}

// How a kpui app tells kpui's own status bar what colour it has behind it (LAUNCHER-ROADMAP.md,
// H17). A module of its own because every APK has it, also those that share nothing else: Isle,
// and the keyboard with its settings.
android {
    namespace = "dev.kpui.examples.statusbar"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":kpui-core"))
}
