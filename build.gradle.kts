plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.android.application) apply false
    // The root aggregates the libraries' API reference into one site: build/dokka/html.
    alias(libs.plugins.dokka)
}

// wgpu-native, fetched once for kpui-wgpu and kpui-native.
apply(from = "gradle/wgpu-native.gradle.kts")

allprojects {
    group = "dev.kpui"
    version = "0.1.0-SNAPSHOT"

    // Kotlin/Wasm downloads Node.js, Yarn and Binaryen from repositories of its own; with no
    // base URL it takes them from those in settings.gradle.kts instead.
    plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.nodejs.WasmNodeJsPlugin> {
        the<org.jetbrains.kotlin.gradle.targets.wasm.nodejs.WasmNodeJsEnvSpec>().downloadBaseUrl.set(null as String?)
    }
    plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnPlugin> {
        the<org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnRootEnvSpec>().downloadBaseUrl.set(null as String?)
    }
    plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin> {
        the<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec>().downloadBaseUrl.set(null as String?)
    }
}

// The API reference of the libraries, published under /api/ on the project's site by the Pages
// workflow. kpui-native is missing: Dokka would need its cinterop bindings, which are made from
// the headers of the build machine's FreeType, HarfBuzz, ICU and SDL3.
val documentedModules = listOf(":kpui-core", ":kpui-components", ":kpui-gpu", ":kpui-wgpu")

dependencies {
    for (module in documentedModules) dokka(project(module))
}

val siteRoot = "https://est2374.github.io/kpui/"

dokka {
    moduleName.set("kpui")
    dokkaPublications.html {
        includes.from("docs/api/README.md")
    }
    pluginsConfiguration.html {
        customStyleSheets.from("docs/api/kpui.css")
        homepageLink.set(siteRoot)
        footerMessage.set("kpui · Apache License 2.0 · <a href=\"${siteRoot}docs/\">Guides</a>")
    }
}

for (module in documentedModules) {
    project(module) {
        plugins.withId("org.jetbrains.dokka") {
            extensions.configure<org.jetbrains.dokka.gradle.DokkaExtension> {
                dokkaSourceSets.configureEach {
                    // Each module's page starts with what it is for.
                    includes.from(rootProject.file("docs/api/${project.name}.md"))
                    sourceLink {
                        localDirectory.set(projectDir.resolve("src"))
                        remoteUrl("https://github.com/EST2374/kpui/blob/main/${project.name}/src")
                        remoteLineSuffix.set("#L")
                    }
                }
            }
        }
    }
}

// One entry point for everything CI checks: tests, headless screenshots and the Android build.
tasks.register("verify") {
    group = "verification"
    description = "Runs all tests, renders the gallery screenshots, builds the Android example and the native libraries."
    dependsOn(
        ":kpui-core:desktopTest",
        ":kpui-components:desktopTest",
        ":kpui-gpu:desktopTest",
        // Draws on the GPU where there is one (or a software Vulkan); skips its checks otherwise.
        ":kpui-wgpu:test",
        // Compiles the benchmarks and runs each scenario briefly; the real run is :benchmarks:run.
        ":benchmarks:desktopTest",
        // The same scenarios on Kotlin/Native; the real run is :benchmarks:runNative.
        ":benchmarks:linuxX64Test",
        ":examples:apps:desktopTest",
        ":examples:desktop:screenshots",
        ":examples:android:assembleDebug",
    )
    // Kotlin/Native (roadmap M6): the common tests run on Linux; Windows and macOS libraries are
    // cross-compiled, which is as far as a Linux host gets with them.
    dependsOn(":kpui-core:linuxX64Test", ":kpui-gpu:linuxX64Test")
    // Text with HarfBuzz, FreeType, fontconfig and ICU, the gallery against the screenshots, and
    // the SDL3 host with SDL's offscreen driver.
    dependsOn(":kpui-native:linuxX64Test")
    // The gallery as a native program with an SDL3 window.
    dependsOn(":examples:native:linkDebugExecutableLinuxX64")
    // The browser (roadmap M10): the common tests in a headless Chrome, and the gallery compiled.
    dependsOn(":kpui-core:wasmJsBrowserTest", ":kpui-gpu:wasmJsBrowserTest")
    dependsOn(":kpui-components:compileKotlinWasmJs", ":examples:gallery:compileKotlinWasmJs")
    for (module in listOf(":kpui-core", ":kpui-components", ":kpui-gpu", ":examples:gallery")) {
        for (target in listOf("LinuxX64", "MingwX64", "MacosArm64", "MacosX64")) {
            dependsOn("$module:compileKotlin$target")
        }
    }
}
