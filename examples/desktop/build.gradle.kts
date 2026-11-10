import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":examples:gallery"))
    runtimeOnly(skikoRuntime)
}

application {
    mainClass.set("dev.kpui.examples.desktop.MainKt")
}

// Renders the gallery without opening a window and writes PNGs to <repo>/screenshots.
tasks.register<JavaExec>("screenshots") {
    group = "verification"
    description = "Renders the gallery headlessly into the screenshots directory."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.kpui.examples.desktop.ScreenshotsKt")
    args(rootProject.layout.projectDirectory.dir("screenshots").asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
}
