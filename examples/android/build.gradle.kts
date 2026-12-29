plugins {
    alias(libs.plugins.android.application)
}

// The versionCode from kpui's version and the project's development key, shared with the
// keyboard's app.
apply(from = rootProject.file("gradle/android-dev-app.gradle.kts"))
val kpuiVersionCode: Int by extra
val kpuiDevKeystore: File? by extra
val kpuiDevStorePassword: String by extra
val kpuiDevKeyAlias: String by extra
val kpuiDevKeyPassword: String by extra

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
        versionCode = kpuiVersionCode
        // The project's feedback service, for the apps' feedback buttons (docs/USER-FEEDBACK.md):
        // -Pkpui.feedbackServer=https://... ; empty while there is none, and reports go by mail.
        manifestPlaceholders["kpuiFeedbackServer"] = providers.gradleProperty("kpui.feedbackServer").orElse("").get()
        // The Matrix library's native code (SQLCipher, vodozemac) comes for four kinds of
        // processor, 14 MB that an APK stores as they are. This development build goes onto
        // phones of today and onto emulators: without the two 32-bit kinds it is 6 MB smaller.
        // The released apps have no native code.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    // The animation viewer's samples, the same files the desktop program brings; the scripts that
    // made them stay out of the APK.
    sourceSets["main"].assets.srcDir("../desktop/viewer-samples")
    androidResources.ignoreAssetsPatterns += "!*.py"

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
            // What no app in it reaches goes, as in the released apps: the Matrix library and what
            // it brings are most of the code here, and little of that is used. Names stay, so a
            // crash report reads as before. The debug build keeps everything.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

// The Kotlin and the resources next to this file are compiled by :examples:android-shared, which
// the released apps use as well; here is only the manifest with every app in it, and what is not
// ready to be released: the chats on a real server, before they are encrypted.
android.sourceSets.getByName("main") {
    kotlin.directories.clear()
    kotlin.directories.add("src/development/kotlin")
    java.directories.clear()
    res.directories.clear()
}

dependencies {
    implementation(project(":examples:android-shared"))
    // Receives Shizuku's connection (SettingsActivity's ShizukuShell). Here and not in the shared
    // library, since its manifest asks for Shizuku's permission, which no released app needs.
    implementation(libs.shizuku.provider)
    implementation(project(":examples:messenger-matrix"))
}
