import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The benchmark scenarios written with Compose Desktop, so that "faster than Compose" is measured
// (roadmap P1). Compose is a dependency of this module only; nothing else may depend on it, and
// `verify` does not build it.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

kotlin {
    // As :benchmarks, whose report and views this module reuses.
    jvmToolchain(25)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_22) }
}

java { targetCompatibility = JavaVersion.VERSION_22 }

dependencies {
    implementation(project(":benchmarks"))
    // For the colours of the editor's tokens, which are kpui colours.
    implementation(project(":kpui-core"))
    implementation(libs.compose.foundation.desktop)
    runtimeOnly(skikoRuntime)
    testImplementation(kotlin("test"))
}

tasks.test {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    systemProperty("java.awt.headless", "true")
}

// The Compose numbers beside kpui's: results go to benchmarks/build/results/compose.
tasks.register<JavaExec>("run") {
    group = "verification"
    description = "Runs the frame benchmarks written with Compose Desktop and writes JSON results to benchmarks/build/results/compose."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("dev.kpui.benchmarks.compose.MainKt")
    args(project(":benchmarks").layout.buildDirectory.dir("results/compose").get().asFile.absolutePath)
    providers.gradleProperty("scenarios").orNull?.let { args(it.split(',')) }
    // The same fixed heap as kpui's run, so the collectors behave alike.
    jvmArgs("-Xms2g", "-Xmx2g", "--enable-native-access=ALL-UNNAMED")
    systemProperty("java.awt.headless", "true")
    outputs.upToDateWhen { false }
}
