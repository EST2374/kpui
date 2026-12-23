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
    // The toolbox (`--app=toolbox`) opens the code editor too (`--app=editor`). Not its program,
    // `:examples:editor:desktop`: a project of this one's name and group, which a dependency on
    // it would take for this one.
    implementation(project(":examples:editor:shared"))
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

// The example apps in a window: `./gradlew :examples:desktop:runChat`, `runMusic`, `runPhotos`, `runCalculator`, `runCamera`, `runNotes`, `runFiles`, `runWeather`, `runSettings`, `runPdf`, `runMaps`, `runLauncher`, `runIsle`, `runClock`, `runCalendar`, `runPhone`, `runMessages`, `runLogs` or `runDatabase`;
// `runToolbox` shows them all on one page and opens each from there.
for ((task, app) in listOf("runChat" to "chat", "runMusic" to "music", "runPhotos" to "photos", "runCalculator" to "calculator", "runCamera" to "camera", "runNotes" to "notes", "runFiles" to "files", "runWeather" to "weather", "runSettings" to "settings", "runPdf" to "pdf", "runMaps" to "maps", "runLauncher" to "launcher", "runIsle" to "isle", "runClock" to "clock", "runCalendar" to "calendar", "runPhone" to "phone", "runMessages" to "messages", "runLogs" to "logs", "runDatabase" to "database", "runToolbox" to "toolbox")) {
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

// The toolbox in the desktop's application menu (Linux). `installToolbox` copies the program to
// ~/.local/share/kpui-toolbox (or under XDG_DATA_HOME), where it outlives `clean` and a change
// of branch, and writes the entry that starts it with the JDK this build compiles with: the
// program needs Java 22 or later, which `java` on the path need not be. Run it again after a
// change; `uninstallToolbox` removes them. The calendar and the notes get entries of their own, on
// the user's calendars and notes in ~/.local/share/kpui: those are theirs and stay when the
// programs go.
val toolboxDataHome = providers.environmentVariable("XDG_DATA_HOME")
    .orElse(providers.systemProperty("user.home").map { "$it/.local/share" })
val toolboxHome = toolboxDataHome.map { "$it/kpui-toolbox" }
val toolboxData = toolboxDataHome.map { "$it/kpui" }
// Where the calendar keeps the timers that remind of events while it is closed (DesktopReminders.kt).
val toolboxTimers = providers.environmentVariable("XDG_CONFIG_HOME")
    .orElse(providers.environmentVariable("HOME").map { "$it/.config" }).map { "$it/systemd/user" }
val toolboxEntries = toolboxDataHome.map { "$it/applications" }

val installToolboxFiles = tasks.register<Sync>("installToolboxFiles") {
    from(tasks.named("installDist"))
    from("src/main/desktop") { include("kpui-toolbox.png", "kpui-calendar.svg", "kpui-notes.svg") }
    into(toolboxHome)
}

tasks.register("installToolbox") {
    group = "application"
    description = "Installs the toolbox of the example apps and adds it, the calendar and the notes to the desktop's application menu (Linux)."
    dependsOn(installToolboxFiles)
    val home = toolboxHome
    val data = toolboxData
    val entries = toolboxEntries
    val javaHome = javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath.asFile.absolutePath }
    doLast {
        // A value of the entry in quotes, as the Desktop Entry Specification wants one with spaces written.
        fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("`", "\\`") + "\""
        fun entry(app: String, name: String, comment: String, icon: String, categories: String, folder: String?, opens: String? = null) {
            val file = File(entries.get(), "kpui-$app.desktop")
            file.parentFile.mkdirs()
            val arguments = "--app=$app" + (if (folder == null) "" else " " + quoted("--folder=" + data.get() + "/" + folder)) + (if (opens == null) "" else " %u")
            file.writeText(
                """
                [Desktop Entry]
                Type=Application
                Name=$name
                Comment=$comment
                Exec=env ${quoted("JAVA_HOME=" + javaHome.get())} ${quoted(home.get() + "/bin/desktop")} $arguments
                Icon=${home.get()}/$icon
                Terminal=false
                Categories=$categories
                StartupWMClass=dev-kpui-examples-desktop-MainKt
                """.trimIndent() + "\n" + if (opens == null) "" else "MimeType=$opens;\n",
            )
            println("$name is in the application menu: ${file.path}")
        }
        entry("toolbox", "kpui Toolbox", "Every kpui example app and tool on one page", "kpui-toolbox.png", "Utility;", null)
        entry("calendar", "kpui Calendar", "Your calendars, the same on every device with your kpui server", "kpui-calendar.svg", "Office;Calendar;", "calendar", "text/calendar;x-scheme-handler/webcal")
        entry("notes", "kpui Notes", "Your notes, the same on every device with your kpui server", "kpui-notes.svg", "Office;", "notes")
    }
}

tasks.register<Delete>("uninstallToolbox") {
    group = "application"
    description = "Removes what installToolbox installed; the calendars and notes stay."
    val timers = toolboxTimers
    doFirst {
        val units = File(timers.get()).listFiles { file -> file.name.startsWith("kpui-calendar-") }.orEmpty().sortedBy { it.name }
        if (units.isEmpty()) return@doFirst
        fun systemctl(vararg arguments: String) = ProcessBuilder("systemctl", "--user", "--quiet", *arguments).inheritIO().start().waitFor()
        systemctl("disable", "--now", *units.filter { it.extension == "timer" }.map { it.name }.toTypedArray())
        for (unit in units) {
            unit.delete()
            // The link that "enable" made, should systemd not have answered.
            File(unit.parentFile, "timers.target.wants/${unit.name}").delete()
        }
        systemctl("daemon-reload")
    }
    delete(toolboxHome)
    for (app in listOf("toolbox", "calendar", "notes")) delete(toolboxEntries.map { "$it/kpui-$app.desktop" })
}
