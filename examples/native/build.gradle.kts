plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The gallery as a native program (roadmap M6): no JVM, one binary and wgpu-native's library.
// Linux for now. Run it with ./gradlew :examples:native:runReleaseExecutableLinuxX64, or with
// --args=--bench for what a frame costs.
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File

kotlin {
    linuxX64 {
        binaries.executable {
            entryPoint = "dev.kpui.examples.native.main"
            baseName = "kpui-gallery"
            // wgpu-native next to the program, else where the build fetched it (see kpui-native).
            val lib = wgpuNativeDirectory.resolve("lib")
            linkerOpts("-L$lib", "-rpath", "\$ORIGIN", "-rpath", "$lib")
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":kpui-native"))
            implementation(project(":examples:gallery"))
        }
    }
}

tasks.matching { it.name.startsWith("link") }.configureEach { dependsOn(":fetchWgpuNative") }
