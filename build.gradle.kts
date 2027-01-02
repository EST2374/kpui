plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    // The root aggregates the libraries' API reference into one site: build/dokka/html.
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish) apply false
}

// Windows and macOS targets of the Kotlin/Native libraries, off unless asked for: nothing runs
// there yet (roadmap M5b and M6 part 6 are deferred) and their cross-compiles slowed every build.
// Releases pass -Pkpui.allNativeTargets, so the published libraries keep all of them.
val allNativeTargets = providers.gradleProperty("kpui.allNativeTargets").map { it != "false" }.getOrElse(false)

// wgpu-native, fetched once for kpui-wgpu and kpui-native.
apply(from = "gradle/wgpu-native.gradle.kts")
// AccessKit's C library, for kpui-native's screen reader support.
apply(from = "gradle/accesskit.gradle.kts")
// Where MSYS2's libraries are, which kpui-native's mingwX64 target is built against on Windows (M6).
apply(from = "gradle/msys2.gradle.kts")
// Debian's arm64 libraries, which kpui-native's linuxArm64 target links and runs with (M11).
apply(from = "gradle/linux-arm64-sysroot.gradle.kts")

allprojects {
    group = providers.gradleProperty("kpui.group").get()
    version = providers.gradleProperty("kpui.version").get()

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

// The repository's own code builds on the experimental API of kpui-core freely; applications
// opt in where they use it (docs/STABILITY.md).
subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
        compilerOptions.optIn.add("dev.kpui.ExperimentalKpuiApi")
    }
}

// On CI a test that fails says why in the log: the nightly run on Windows and macOS gave only the line,
// and what was expected stood in a report that had to be downloaded.
if (System.getenv("CI") != null) subprojects {
    tasks.withType<Test>().configureEach {
        testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// What every published library says about itself (roadmap P2). The modules that are published
// apply the plugin and give their name and description; the rest is the same for all.
subprojects {
    // A repository in the build directory, to look at what a release would contain and to try
    // it from another project before it goes out: ./gradlew publishAllPublicationsToBuildRepository
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            // In one call and not in a block of its own: F-Droid's scanner takes the address in
            // such a block for a repository the build downloads from, and refuses the apps for it.
            repositories.maven {
                name = "build"
                url = uri(rootProject.layout.buildDirectory.dir("repo"))
            }
        }
    }
    // The public API of every published library is kept in api/*.api and checked by verify:
    // a change to it shows in review and goes into CHANGELOG.md (roadmap P2).
    plugins.withId("com.vanniktech.maven.publish") {
        @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
        when (val kotlin = extensions.getByName("kotlin")) {
            is org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension -> kotlin.abiValidation()
            is org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension -> kotlin.abiValidation()
        }
    }
    plugins.withId("com.vanniktech.maven.publish") {
        extensions.configure<com.vanniktech.maven.publish.MavenPublishBaseExtension> {
            publishToMavenCentral(automaticRelease = false)
            // Signed when a key is given (the release workflow's secrets); a local publish is not.
            if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
            pom {
                url.set("https://github.com/EST2374/kpui")
                inceptionYear.set("2026")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("EST2374")
                        name.set("EST2374")
                        url.set("https://github.com/EST2374")
                    }
                }
                scm {
                    url.set("https://github.com/EST2374/kpui")
                    connection.set("scm:git:https://github.com/EST2374/kpui.git")
                    developerConnection.set("scm:git:ssh://git@github.com/EST2374/kpui.git")
                }
            }
        }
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

// 64-bit ARM Linux (roadmap M11): the common tests and kpui-native's, gallery pictures included,
// cross-compiled and run under qemu-aarch64, and the native programs linked. CI runs it in a
// job of its own, beside verify, since emulation takes a while; it needs qemu-user installed.
tasks.register("verifyLinuxArm64") {
    group = "verification"
    description = "Runs the linuxArm64 tests under qemu-aarch64 and links the native programs for 64-bit ARM."
    dependsOn(":kpui-core:linuxArm64Test", ":kpui-gpu:linuxArm64Test", ":kpui-native:linuxArm64Test")
    dependsOn(":kpui-skin:compileKotlinLinuxArm64")
    dependsOn(":examples:native:linkDebugExecutableLinuxArm64", ":benchmarks:linkReleaseExecutableLinuxArm64")
    dependsOn(":examples:editor:native:linkDebugExecutableLinuxArm64")
    dependsOn(":examples:shell:linkDebugExecutableLinuxArm64")
    // The apps without a JVM: what they need of the system, tried there, and their programs.
    dependsOn(":examples:platform:linuxArm64Test", ":examples:apps:linuxArm64Test")
    for (app in listOf("Calculator", "Clock", "Notes", "Weather")) dependsOn(":examples:apps-native:link${app}DebugExecutableLinuxArm64")
    dependsOn(":kpui-components:compileKotlinLinuxArm64")
    // The native gallery pictures are held against the JVM's screenshots, as on x86-64.
    dependsOn(":examples:desktop:screenshots")
}

// One entry point for everything CI checks: tests, headless screenshots and the Android build.
tasks.register("verify") {
    group = "verification"
    description = "Runs all tests, renders the gallery screenshots, builds the Android example and the native libraries."
    dependsOn(
        ":kpui-core:desktopTest",
        ":kpui-components:desktopTest",
        // Skins as data: the reader, the engine and the validator, on a made-up app.
        ":kpui-skin:desktopTest",
        ":kpui-skin:linuxX64Test",
        ":kpui-gpu:desktopTest",
        // Draws on the GPU where there is one (or a software Vulkan); skips its checks otherwise.
        ":kpui-wgpu:test",
        // Compiles the benchmarks and runs each scenario briefly; the real run is :benchmarks:run.
        ":benchmarks:desktopTest",
        // The same scenarios on Kotlin/Native; the real run is :benchmarks:runNative.
        ":benchmarks:linuxX64Test",
        ":examples:backend-client:desktopTest",
        ":examples:gallery:desktopTest",
        ":examples:apps:desktopTest",
        ":examples:apps:linuxX64Test",
        ":examples:platform:desktopTest",
        ":examples:platform:linuxX64Test",
        ":examples:apps-native:linuxX64Test",
        // The apps' Android side on Robolectric's Android (docs/ANDROID-TESTING.md).
        ":examples:android-shared:testDebugUnitTest",
        // The editor of track E: its model and views, and the model's tests on Kotlin/Native.
        ":examples:editor:shared:desktopTest",
        ":examples:editor:shared:linuxX64Test",
        // The same optimized, as the native editor is shipped.
        ":examples:editor:shared:linuxX64ReleaseTest",
        // The desktop program, whose tests run real shells at a terminal.
        ":examples:editor:desktop:test",
        ":examples:desktop:screenshots",
        ":examples:android:assembleDebug",
        // The released apps (UPDATES-ROADMAP.md, R1): that they build, shrunk as they are shipped,
        // and that each manifest asks for what it should (check<App>ReleasePermissions).
        ":examples:released-apps:assembleRelease",
        // The keyboard (W10): its model and keys, and its APK, whose manifests may ask for no
        // permission (checkDebugPermissions runs with the assemble; the release's is checked too).
        ":examples:keyboard:desktopTest",
        ":examples:keyboard-android:assembleDebug",
        ":examples:keyboard-android:checkReleasePermissions",
        // The typing check that runs on an emulator (scripts/typing_check.py): that it builds.
        ":examples:keyboard-check:assembleDebug",
    )
    // Kotlin/Native (roadmap M6): the common tests run on Linux. Windows and macOS libraries are
    // cross-compiled only with -Pkpui.allNativeTargets, as releases do (see the libraries' builds).
    dependsOn(":kpui-core:linuxX64Test", ":kpui-gpu:linuxX64Test")
    // Text with HarfBuzz, FreeType, fontconfig and ICU, the gallery against the screenshots, and
    // the SDL3 host with SDL's offscreen driver.
    dependsOn(":kpui-native:linuxX64Test")
    // The metadata of its shared source sets, which only a publish compiles otherwise: the first
    // release attempt found it broken there (C bindings not commonized) while every test passed.
    dependsOn(":kpui-native:compileNativeMainKotlinMetadata", ":kpui-native:compileLinuxMainKotlinMetadata")
    // The public API of the published libraries is what their api/ dumps say (roadmap P2).
    // Their klib dumps list the targets of an everyday build, so with -Pkpui.allNativeTargets the
    // check of the three libraries with Windows and macOS targets would fail on that header alone;
    // a release comes from a commit whose CI checked them.
    for (module in listOf(":kpui-core", ":kpui-components", ":kpui-gpu", ":kpui-native", ":kpui-wgpu")) {
        if (!allNativeTargets || module == ":kpui-native" || module == ":kpui-wgpu") dependsOn("$module:checkKotlinAbi")
    }
    // The desktop shell's model and views, which use kpui-native's layers; it links libsystemd.
    dependsOn(":examples:shell:linuxX64Test")
    // The gallery and the editor (roadmap E4) as native programs with an SDL3 window.
    dependsOn(":examples:native:linkDebugExecutableLinuxX64", ":examples:editor:native:linkDebugExecutableLinuxX64")
    // The browser (roadmap M10): the common tests in a headless Chrome, the gallery drawn with
    // kpui-web's text on the CPU, with WebGPU and with WebGL 2 against the screenshots, the
    // canvas host, and the gallery's page compiled.
    dependsOn(":kpui-core:wasmJsBrowserTest", ":kpui-gpu:wasmJsBrowserTest", ":kpui-web:wasmJsBrowserTest")
    dependsOn(":kpui-components:compileKotlinWasmJs", ":kpui-skin:compileKotlinWasmJs", ":examples:gallery:compileKotlinWasmJs", ":examples:web:compileKotlinWasmJs")
    // Isle and the example apps as a page: the part of examples/apps that is compiled for the
    // browser, with its stand-ins for Java's classes; and the decimals and zones of examples/platform,
    // which are in Kotlin there, against what the JVM gives.
    dependsOn(":examples:isle-web:wasmJsBrowserTest", ":examples:platform:wasmJsBrowserTest")
    // The messenger as a page (MESSENGER-ROADMAP C14): the chat and its Matrix side compiled for the
    // browser, and the page's own store, sign-in and pictures.
    dependsOn(":examples:messenger-web:wasmJsBrowserTest")
    // The editor as a page (track E): its model's and views' tests, and the page's own way to files.
    dependsOn(":examples:editor:shared:wasmJsBrowserTest", ":examples:editor:web:wasmJsBrowserTest")
    for (module in listOf(":kpui-core", ":kpui-components", ":kpui-gpu", ":examples:gallery")) {
        dependsOn("$module:compileKotlinLinuxX64", "$module:compileKotlinLinuxArm64")
        if (allNativeTargets) {
            for (target in listOf("MingwX64", "MacosArm64", "MacosX64")) dependsOn("$module:compileKotlin$target")
        }
    }
}
