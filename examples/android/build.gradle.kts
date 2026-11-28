plugins {
    alias(libs.plugins.android.application)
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
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":examples:gallery"))
    implementation(project(":examples:apps"))
}
