import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinJvmCompilation

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

kotlin {
    // Only the desktop JVM for now; M6 adds a native target that reuses commonMain.
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":kpui-core"))
        }
        getByName("desktopMain").dependencies {
            runtimeOnly(skikoRuntime)
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
        }
    }
}

// Measures frame cost in the scenarios of docs/ROADMAP.md (M0). Not part of `verify`: it takes
// about a minute and its numbers only mean something on a quiet machine.
tasks.register<JavaExec>("run") {
    group = "verification"
    description = "Runs the frame benchmarks headlessly and writes JSON results to build/results."
    val main = kotlin.targets.getByName("desktop").compilations.getByName("main") as KotlinJvmCompilation
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("dev.kpui.benchmarks.MainKt")
    args(layout.buildDirectory.dir("results").get().asFile.absolutePath)
    // Pass scenario names to run a subset: ./gradlew :benchmarks:run -Pscenarios=bigList,idle
    providers.gradleProperty("scenarios").orNull?.let { args(it.split(',')) }
    // A fixed heap keeps collector behaviour, and with it the numbers, the same between runs.
    jvmArgs("-Xms2g", "-Xmx2g")
    systemProperty("java.awt.headless", "true")
    // Benchmarks are measurements, not build outputs: run them every time they are asked for.
    outputs.upToDateWhen { false }
}
