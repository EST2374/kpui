plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The gallery as a native program (roadmap M6): no JVM, one binary. Linux for now.
// Run it with ./gradlew :examples:native:runReleaseExecutableLinuxX64.
kotlin {
    linuxX64 {
        binaries.executable {
            entryPoint = "dev.kpui.examples.native.main"
            baseName = "kpui-gallery"
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":kpui-native"))
            implementation(project(":examples:gallery"))
        }
    }
}
