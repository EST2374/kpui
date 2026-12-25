import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The chat's `ChatBackend` for a Matrix homeserver (MESSENGER-ROADMAP C2). Desktop and Android,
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
            implementation(libs.trixnity.api)
            // One engine for both: it is the only one of Ktor's that Android and the desktop share
            // and that speaks HTTP/2.
            implementation(libs.ktor.okhttp)
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
            // Servers in memory, which also say what was asked of whom.
            implementation(libs.ktor.mock)
            implementation(skikoRuntime)
        }
    }
}

// What the tests against real servers read (ServerSignInTest); see the class for how to start them.
val servers = listOf("KPUI_BACKEND_URL", "KPUI_BACKEND_USER", "KPUI_BACKEND_PASSWORD", "KPUI_MATRIX_URL", "KPUI_MATRIX_USER", "KPUI_MATRIX_PASSWORD")

// The everyday tests need no server, and `verify` runs only them.
val desktopTest = tasks.named<Test>("desktopTest") {
    filter { excludeTestsMatching("*.ServerSignInTest") }
}

tasks.register<Test>("serverTest") {
    group = "verification"
    description = "Signs in to a real kpui-backend and a real Matrix server, named by ${servers.joinToString(", ")}."
    testClassesDirs = desktopTest.get().testClassesDirs
    classpath = desktopTest.get().classpath
    filter { includeTestsMatching("*.ServerSignInTest") }
    // A server's answer is not an input Gradle could see.
    outputs.upToDateWhen { false }
}
