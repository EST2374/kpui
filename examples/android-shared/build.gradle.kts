plugins {
    alias(libs.plugins.android.library)
}

// The Android side of the example apps (activities, services, receivers, their resources), shared
// by the development APK (:examples:android) and the released apps (:examples:released-apps);
// UPDATES-ROADMAP.md, R1. A plain Android library that uses kpui like any other, to show the
// framework works in ordinary Android projects.
//
// The files stay where they always were, in examples/android/src/main: many branches change them,
// and moving fifty files under them would make each of those a conflict. Its manifest declares
// nothing: each APK names the activities and permissions it wants itself.
android {
    // The code's package is dev.kpui.examples.android, which is the development APK's namespace;
    // this one is only where R comes from.
    namespace = "dev.kpui.examples.android.shared"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    // The tests in src/test run on the JVM against Robolectric's Android (docs/ANDROID-TESTING.md):
    // what the apps ask of intents, alarms, providers and SIMs, in seconds and without an
    // emulator. Robolectric reads the manifest and the resources as an APK would hold them.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // Where Maven Central refuses (a shared address in the cloud), another mirror of it:
                // -Pkpui.robolectricRepo=https://... ; Robolectric fetches Android's classes itself.
                providers.gradleProperty("kpui.robolectricRepo").orNull?.let { test.systemProperty("robolectric.dependency.repo.url", it) }
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin!!.addStaticSourceDirectory("../android/src/main/kotlin")
        variant.sources.res!!.addStaticSourceDirectory("../android/src/main/res")
    }
}

dependencies {
    api(project(":examples:gallery"))
    api(project(":examples:apps"))
    api(project(":examples:editor:shared"))
    implementation(project(":examples:status-bar-teller"))
    implementation(libs.zxing.core)
    // The shell's rights for kpui Settings (SETTINGS-ROADMAP.md, SE5), where the user has Shizuku.
    implementation(libs.shizuku.api)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.robolectric)
    testImplementation(libs.coroutines.test)
}
