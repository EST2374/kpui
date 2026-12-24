import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

kotlin {
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "dev.kpui.components"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }

    // Kotlin/Native desktop (roadmap M6). What the native targets share lives in desktopNativeMain.
    linuxX64()
    // Linux on 64-bit ARM (roadmap M11): phones with a mainline Linux, boards, ARM laptops.
    linuxArm64()
    // Windows and macOS only with -Pkpui.allNativeTargets (releases pass it): nothing runs there
    // yet (M5b and M6 part 6 are deferred), and their cross-compiles slowed every build.
    if (providers.gradleProperty("kpui.allNativeTargets").map { it != "false" }.getOrElse(false)) {
        mingwX64()
        macosArm64()
        macosX64()
    }
    // The browser (roadmap M10). Part 1: the common code and its tests; kpui-web adds the rest.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }

    applyDefaultHierarchyTemplate {
        common { group("desktopNative") { withNative() } }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":kpui-core"))
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
            implementation(skikoRuntime)
        }
    }
}

// SitePagesTest reads the site and the documents: a change to them alone runs the tests again.
tasks.named<Test>("desktopTest") {
    inputs.files(rootProject.fileTree("site") { include("**/*.html") }, rootProject.fileTree("docs") { include("*.md") })
        .withPropertyName("pages").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(listOf("README.md", "AGENTS.md", "CONTRIBUTING.md", "CHANGELOG.md", "examples/apps/AGENTS.md").map(rootProject::file))
        .withPropertyName("documents").withPathSensitivity(PathSensitivity.RELATIVE)
}

mavenPublishing {
    pom {
        name.set("kpui-components")
        description.set("kpui components: theming in layers and a component set (buttons, inputs, menus, dialogs, a command palette).")
    }
}
