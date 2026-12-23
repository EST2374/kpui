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

// What the editor asks of a real shell, shared with the native program's tests.
kotlin.sourceSets.test { kotlin.srcDir("../shared/src/shellTest/kotlin") }

dependencies {
    implementation(project(":examples:editor:shared"))
    runtimeOnly(skikoRuntime)
    runtimeOnly(project(":kpui-wgpu"))
    testImplementation(kotlin("test"))
}

tasks.test { jvmArgs("--enable-native-access=ALL-UNNAMED") }

application {
    mainClass.set("dev.kpui.editor.desktop.MainKt")
    // The WebGPU renderer's options (see examples/desktop); only this OS's AWT package is exported.
    val awtPeers = if (System.getProperty("os.name").lowercase().startsWith("windows")) "sun.awt.windows" else "sun.awt.X11"
    applicationDefaultJvmArgs = listOf(
        "--enable-native-access=ALL-UNNAMED",
        "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
        "--add-exports=java.desktop/$awtPeers=ALL-UNNAMED",
    )
}

// `./gradlew :examples:editor:desktop:run --args=path/to/folder` opens a project (or a file in its folder); a relative path
// is taken from the directory Gradle was started in, not from this module's.
tasks.named<JavaExec>("run") {
    workingDir = rootProject.layout.projectDirectory.asFile
    providers.environmentVariable("PWD").orNull?.let { workingDir = File(it) }
}
