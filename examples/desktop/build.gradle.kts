import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The app runs on Java 22 or later because it can draw with WebGPU (KPUI_RENDERER=gpu), and
// kpui-wgpu needs Java's foreign function interface for that. kpui's libraries stay on 17.
kotlin {
    jvmToolchain(25)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_22) }
}

java {
    targetCompatibility = JavaVersion.VERSION_22
}

dependencies {
    implementation(project(":examples:gallery"))
    implementation(project(":examples:apps"))
    // The database client (`--app=database`) opens SQLite files.
    implementation(libs.sqlite.jdbc)
    runtimeOnly(skikoRuntime)
    runtimeOnly(project(":kpui-wgpu"))
}

application {
    mainClass.set("dev.kpui.examples.desktop.MainKt")
    // What the WebGPU renderer needs: calls into wgpu-native, and the native window behind the
    // AWT canvas (X11 on Linux, an HWND on Windows), which AWT does not publish. Harmless when
    // drawing with Skia. Only this OS's package is exported: the JVM warns about a missing one.
    val awtPeers = if (System.getProperty("os.name").lowercase().startsWith("windows")) "sun.awt.windows" else "sun.awt.X11"
    applicationDefaultJvmArgs = listOf(
        "--enable-native-access=ALL-UNNAMED",
        "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
        "--add-exports=java.desktop/$awtPeers=ALL-UNNAMED",
        // For the apps' feedback reports, which name the version they came from.
        "-Dkpui.version=${project.version}",
    )
}

// The example apps in a window: `./gradlew :examples:desktop:runChat`, `runMusic`, `runPhotos`, `runCalculator`, `runCamera`, `runNotes`, `runFiles`, `runWeather`, `runSettings`, `runPdf`, `runMaps`, `runLauncher`, `runIsle`, `runLogs` or `runDatabase`.
for ((task, app) in listOf("runChat" to "chat", "runMusic" to "music", "runPhotos" to "photos", "runCalculator" to "calculator", "runCamera" to "camera", "runNotes" to "notes", "runFiles" to "files", "runWeather" to "weather", "runSettings" to "settings", "runPdf" to "pdf", "runMaps" to "maps", "runLauncher" to "launcher", "runIsle" to "isle", "runLogs" to "logs", "runDatabase" to "database")) {
    tasks.register<JavaExec>(task) {
        group = "application"
        description = "Runs the $app example app."
        classpath = sourceSets["main"].runtimeClasspath
        mainClass.set(application.mainClass)
        jvmArgs(application.applicationDefaultJvmArgs)
        args("--app=$app")
    }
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

// Renders the site's demos (SiteDemos) into the pictures of its components' overview, which a
// page also shows until its live demo draws and where a browser has no WebGPU.
tasks.register<JavaExec>("siteImages") {
    group = "documentation"
    description = "Renders the project site's component demos into site/components/images."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.kpui.examples.desktop.SiteImagesKt")
    args(rootProject.layout.projectDirectory.dir("site/components/images").asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
}

// Renders the example apps with their made-up data into the pictures of the site's apps section.
tasks.register<JavaExec>("appImages") {
    group = "documentation"
    description = "Renders the example apps into site/images/apps."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.kpui.examples.desktop.AppImagesKt")
    args(rootProject.layout.projectDirectory.dir("site/images/apps").asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
}

// What the log viewer costs on a log of a million lines (roadmap W11): a Markdown table on the
// console and in build/results/logs-bench.md. `-Plines=200000` measures a smaller log,
// `-Psource=memory` one handed over as logcat's lines are, in place of a file.
tasks.register<JavaExec>("logsBench") {
    group = "verification"
    description = "Measures the log viewer on a log of a million lines against the frame budget."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.kpui.examples.desktop.LogsBenchKt")
    args(
        layout.buildDirectory.file("results/logs-bench.md").get().asFile.absolutePath,
        providers.gradleProperty("lines").orNull ?: "1000000",
        providers.gradleProperty("source").orNull ?: "file",
    )
    systemProperty("java.awt.headless", "true")
    maxHeapSize = "2g"
}
