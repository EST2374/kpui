plugins {
    alias(libs.plugins.android.application)
}

// The typing check of kpui's keyboard (APPS-ROADMAP.md, W10): a small app with a plain Android
// text field, a text field of kpui's, and an instrumentation of itself that types into one of
// them through whichever keyboard is chosen, with two fingers at a typist's speed, and compares
// the field with what was typed. The keyboard under test is the installed one, in its own
// process, as on a phone. Run by examples/keyboard-android/scripts/typing_check.py.
android {
    namespace = "dev.kpui.keyboard.check"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "dev.kpui.keyboard.check"
        // UiAutomation without accessibility, so that the keyboard works as it does in use.
        minSdk = 31
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        versionName = project.version.toString()
        versionCode = 1
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    // Only for the field of kpui's that the keyboard types into.
    implementation(project(":kpui-components"))
}
