import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The client of kpui-backend (its roadmap B4): the contract's calls, the sync engine every
// collection uses, and the account screens any app can show. Desktop and Android only, like the
// apps that use it; it talks HTTP through java.net, which both have, so it needs no library.
kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "dev.kpui.backend"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":kpui-components"))
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
            implementation(skikoRuntime)
        }
    }
}

// The integration test (BackendIntegrationTest) runs against a server only when one is named.
tasks.named<Test>("desktopTest") {
    for (name in listOf("KPUI_BACKEND_URL", "KPUI_BACKEND_USER", "KPUI_BACKEND_PASSWORD", "KPUI_BACKEND_CERTIFICATE")) {
        System.getenv(name)?.let { environment(name, it) }
    }
    inputs.property("backendUrl", System.getenv("KPUI_BACKEND_URL") ?: "")
}
