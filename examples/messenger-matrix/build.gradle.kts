import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The chat's `ChatBackend` for a Matrix homeserver (MESSENGER-ROADMAP C2 and C3). Desktop and Android,
// as the apps it belongs to; the page in the browser (C14) will need a target more.
kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "dev.kpui.examples.messenger"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        // Trixnity is built for 17, and its inline functions end up in this code.
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":examples:apps"))
            // The client keeps rooms and timelines up to date from the server's sync, which is most
            // of what a messenger does, and brings encryption (C4) and a store (C5). It asks for a
            // crypto library even where nothing is encrypted; vodozemac is Matrix's own.
            implementation(libs.trixnity.client)
            implementation(libs.trixnity.vodozemac)
            // Keeps the client's store in SQLite, with a driver of ours for each platform.
            implementation(libs.trixnity.room)
            // One engine for both: it is the only one of Ktor's that Android and the desktop share
            // and that speaks HTTP/2.
            implementation(libs.ktor.okhttp)
            // Files in common code, for the pictures that are kept. OkHttp stands on it, so nothing new comes.
            implementation(libs.okio)
            // Voice messages are Opus everywhere. The JVM has no encoder or decoder for it, and Android
            // an encoder only since 10; this is one for both, so what is sent is the same.
            implementation(libs.concentus)
        }
        // Neither Room nor Android's own SQLite encrypts. SQLCipher is the usual one on Android and
        // brings a driver for Room, but none for the JVM; there it is a build of sqlite-jdbc with
        // SQLite3 Multiple Ciphers in it.
        androidMain.dependencies {
            implementation(libs.sqlcipher.android)
        }
        getByName("desktopMain").dependencies {
            implementation(libs.sqlite.jdbc)
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
            // Servers in memory, which also say what was asked of whom.
            implementation(libs.ktor.mock)
            implementation(skikoRuntime)
        }
    }
}

// What the tests against real servers read (ServerSignInTest, ServerChatsTest); ServerSignInTest says how to start them.
val servers = listOf("KPUI_BACKEND_URL", "KPUI_BACKEND_USER", "KPUI_BACKEND_PASSWORD", "KPUI_MATRIX_URL")

// The everyday tests need no server, and `verify` runs only them.
val desktopTest = tasks.named<Test>("desktopTest") {
    filter { excludeTestsMatching("*.Server*Test") }
}

tasks.register<Test>("serverTest") {
    group = "verification"
    description = "Signs in to a real kpui-backend and a real Matrix server and writes messages there; they are named by ${servers.joinToString(", ")}."
    testClassesDirs = desktopTest.get().testClassesDirs
    classpath = desktopTest.get().classpath
    filter { includeTestsMatching("*.Server*Test") }
    // A server's answer is not an input Gradle could see.
    outputs.upToDateWhen { false }
}
