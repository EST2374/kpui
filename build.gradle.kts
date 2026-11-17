plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.android.application) apply false
}

allprojects {
    group = "dev.kpui"
    version = "0.1.0-SNAPSHOT"
}

// One entry point for everything CI checks: tests, headless screenshots and the Android build.
tasks.register("verify") {
    group = "verification"
    description = "Runs all tests, renders the gallery screenshots and builds the Android example."
    dependsOn(
        ":kpui-core:desktopTest",
        ":kpui-components:desktopTest",
        ":kpui-gpu:desktopTest",
        // Compiles the benchmarks and runs each scenario briefly; the real run is :benchmarks:run.
        ":benchmarks:desktopTest",
        ":examples:desktop:screenshots",
        ":examples:android:assembleDebug",
    )
}
