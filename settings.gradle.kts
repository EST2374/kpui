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
include(":examples:gallery")
include(":examples:apps")
include(":examples:desktop")
include(":examples:native")
include(":examples:android")
