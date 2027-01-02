pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // What Kotlin/Wasm's tests and bundles run on (roadmap M10). The Kotlin plugin would add
        // these repositories to the projects, which FAIL_ON_PROJECT_REPOS refuses; the root
        // build script turns its own off.
        ivy("https://nodejs.org/dist/") {
            name = "Node.js"
            patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }
            metadataSources { artifact() }
            content { includeModule("org.nodejs", "node") }
        }
        ivy("https://github.com/yarnpkg/yarn/releases/download") {
            name = "Yarn"
            patternLayout { artifact("v[revision]/[artifact](-v[revision]).[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.yarnpkg", "yarn") }
        }
        ivy("https://github.com/WebAssembly/binaryen/releases/download") {
            name = "Binaryen"
            patternLayout { artifact("version_[revision]/binaryen-version_[revision]-[classifier].[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.github.webassembly", "binaryen") }
        }
    }
}

rootProject.name = "kpui"

include(":kpui-core")
include(":kpui-components")
// Skins: an app's look and arrangement as data, and the engine that draws it (docs/SKINS.md).
include(":kpui-skin")
include(":kpui-gpu")
include(":kpui-native")
include(":kpui-web")
include(":kpui-wgpu")
include(":benchmarks")
// The same scenarios written with Compose Desktop, for comparison (roadmap P1). Not part of verify.
include(":benchmarks:compose")
include(":examples:gallery")
// What the example apps need of a system, with an adapter for each (roadmap M11, part 5).
include(":examples:platform")
// The client of kpui-backend (its roadmap B4): contract, sync engine, account screens.
include(":examples:backend-client")
include(":examples:apps")
// The apps that need no JVM, each as a native program for Linux (roadmap M11, part 5).
include(":examples:apps-native")
// The chat's server side, apart so that only what talks to a server carries the Matrix library.
include(":examples:messenger-matrix")
include(":examples:desktop")
include(":examples:native")
// A Linux desktop shell as a prototype: a bar and a wallpaper on Wayland's layer shell.
include(":examples:shell")
include(":examples:web")
include(":examples:isle-web")
include(":examples:messenger-web")
include(":examples:android")
// The Android code of the apps, for the development APK above and for the released apps
// (UPDATES-ROADMAP.md, R1): one APK with an id of its own per app, a product flavor each.
include(":examples:android-shared")
include(":examples:status-bar-teller")
include(":examples:released-apps")
include(":examples:isle-android")
include(":examples:keyboard")
include(":examples:keyboard-android")
// Types into a plain text field through the installed keyboard, to check it (W10).
include(":examples:keyboard-check")
// The editor of roadmap track E: the shared model and views, the desktop program and the native one (E4).
include(":examples:editor:shared")
include(":examples:editor:desktop")
include(":examples:editor:native")
include(":examples:editor:web")
