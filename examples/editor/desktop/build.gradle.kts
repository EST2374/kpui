import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The editor on the desktop (roadmap track E). On Java 22 or later like the desktop gallery, so
// it can draw with WebGPU (KPUI_RENDERER=gpu) through kpui-wgpu.
kotlin {
    jvmToolchain(25)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_22) }
}

java {
    targetCompatibility = JavaVersion.VERSION_22
}

dependencies {
    implementation(project(":examples:editor:shared"))
    runtimeOnly(skikoRuntime)
    runtimeOnly(project(":kpui-wgpu"))
}

application {
    mainClass.set("dev.kpui.editor.desktop.MainKt")
    applicationDefaultJvmArgs = listOf(
        "--enable-native-access=ALL-UNNAMED",
        "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
        "--add-exports=java.desktop/sun.awt.X11=ALL-UNNAMED",
    )
}

// `./gradlew :examples:editor:desktop:run --args=path/to/folder` opens a project (or a file in its folder); a relative path
// is taken from the directory Gradle was started in, not from this module's.
tasks.named<JavaExec>("run") {
    workingDir = rootProject.layout.projectDirectory.asFile
    providers.environmentVariable("PWD").orNull?.let { workingDir = File(it) }
}
