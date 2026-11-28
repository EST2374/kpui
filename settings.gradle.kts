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
    }
}

rootProject.name = "kpui"

include(":kpui-core")
include(":kpui-components")
include(":kpui-gpu")
include(":kpui-native")
include(":kpui-wgpu")
include(":benchmarks")
// The same scenarios written with Compose Desktop, for comparison (roadmap P1). Not part of verify.
include(":benchmarks:compose")
include(":examples:gallery")
include(":examples:apps")
include(":examples:desktop")
include(":examples:native")
include(":examples:android")
