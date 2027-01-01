plugins {
    alias(libs.plugins.android.application)
}

// Isle, the showcase launcher, as an app of its own: it can come and go on a phone whose
// everyday launcher is the one in :examples:android, without that being installed again.
android {
    namespace = "dev.kpui.examples.isle"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "dev.kpui.examples.isle"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        versionName = project.version.toString()
        versionCode = 1
    }

    buildTypes {
        // Never published, so the machine's debug key does. The release build is the one to
        // look at on a phone: a debuggable app runs several times slower.
        release { signingConfig = signingConfigs.getByName("debug") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":examples:apps"))
    implementation(project(":examples:status-bar-teller"))
}
