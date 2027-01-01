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
    // What stands behind the chat with `--matrix`; without, its chats are made up.
    implementation(project(":examples:messenger-matrix"))
    // The toolbox (`--app=toolbox`) opens the code editor too (`--app=editor`). Not its program,
    // `:examples:editor:desktop`: a project of this one's name and group, which a dependency on
    // it would take for this one.
    implementation(project(":examples:editor:shared"))
    // The database client (`--app=database`) opens SQLite files.
    implementation(libs.sqlite.jdbc)
    runtimeOnly(skikoRuntime)
    runtimeOnly(project(":kpui-wgpu"))
}

// What the animation viewer (`--app=viewer`) shows without a file; the scripts that made them lie beside them.
tasks.processResources {
    from("viewer-samples") {
        into("viewer-samples")
        exclude("*.py")
    }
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

// The example apps in a window: `./gradlew :examples:desktop:runChat`, `runMusic`, `runPhotos`, `runCalculator`, `runCamera`, `runNotes`, `runFiles`, `runWeather`, `runSettings`, `runPdf`, `runMaps`, `runLauncher`, `runIsle`, `runClock`, `runCalendar`, `runHealth`, `runPhone`, `runMessages`, `runLogs`, `runDatabase`, `runViewer` or `runInstaller`;
// `runToolbox` shows them all on one page and opens each from there.
for ((task, app) in listOf("runChat" to "chat", "runMusic" to "music", "runPhotos" to "photos", "runCalculator" to "calculator", "runCamera" to "camera", "runNotes" to "notes", "runFiles" to "files", "runWeather" to "weather", "runSettings" to "settings", "runPdf" to "pdf", "runMaps" to "maps", "runLauncher" to "launcher", "runIsle" to "isle", "runClock" to "clock", "runCalendar" to "calendar", "runHealth" to "health", "runPhone" to "phone", "runContacts" to "contacts", "runMessages" to "messages", "runLogs" to "logs", "runDatabase" to "database", "runViewer" to "viewer", "runInstaller" to "installer", "runToolbox" to "toolbox")) {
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
    // `-Pshots=top-` renders only the shots whose names begin so.
    providers.gradleProperty("shots").orNull?.let { systemProperty("kpui.shots", it) }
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

// Films a day on Isle's island for the top of the site's start page: the frames into
// build/site-island, then the videos and their first pictures into site/images/island. Needs
// ffmpeg. `-Pat=3,8.5` writes only the frames at those seconds, to look at.
tasks.register<JavaExec>("siteIsland") {
    group = "documentation"
    description = "Films the island at the top of the project site into site/images/island."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.kpui.examples.desktop.SiteIslandKt")
    args(layout.buildDirectory.dir("site-island").get().asFile.absolutePath, rootProject.layout.projectDirectory.dir("site/images/island").asFile.absolutePath)
    providers.gradleProperty("at").orNull?.let { args(it) }
    systemProperty("java.awt.headless", "true")
}

// Films the gallery and the example apps for the site: the frames into build/site-films, then the
// videos and their first pictures into site/images/films. Needs ffmpeg with x264 and SVT-AV1.
// `-Pfilm=gallery` makes only that film, `-Pat=3,8.5` writes only the frames at those seconds.
tasks.register<JavaExec>("siteFilms") {
    group = "documentation"
    description = "Films the gallery and the example apps into site/images/films."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.kpui.examples.desktop.SiteFilmsKt")
    args(
        layout.buildDirectory.dir("site-films").get().asFile.absolutePath,
        rootProject.layout.projectDirectory.dir("site/images/films").asFile.absolutePath,
    )
    providers.gradleProperty("film").orNull?.let { systemProperty("kpui.film", it) }
    providers.gradleProperty("at").orNull?.let { systemProperty("kpui.at", it) }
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

// Programs in the desktop's application menu (Linux). `installToolbox` copies the program to
// ~/.local/share/kpui-toolbox (or under XDG_DATA_HOME), where it outlives `clean` and a change
// of branch, and writes the entry that starts it with the JDK this build compiles with: the
// program needs Java 22 or later, which `java` on the path need not be. `installViewer` does the
// same for the animation viewer, which file managers then open models with. Run
// them again after a change; `uninstallToolbox` and `uninstallViewer` remove what they installed.
// The calendar, the contacts and the notes come with the toolbox and get entries of their own, on the user's
// files in ~/.local/share/kpui: those are theirs and stay when the programs go.
val dataHome = providers.environmentVariable("XDG_DATA_HOME")
    .orElse(providers.systemProperty("user.home").map { "$it/.local/share" })

/**
 * Registers `install[task]` and `uninstall[task]` for the example app [app]: its entry is called
 * `kpui-[app].desktop`, and says [title] and [comment]; [more] are further lines of it, and
 * [arguments] what the program is started with after the app's name. An app that comes with
 * another one's [program] adds only its entry and the [icon]; [folder] is where it keeps what is
 * the user's, which nothing here removes.
 */
fun menuEntry(
    task: String,
    app: String,
    title: String,
    comment: String,
    categories: String,
    arguments: String = "",
    more: List<String> = emptyList(),
    program: String = app,
    icon: String = "kpui-$app.png",
    folder: String? = null,
) {
    val home = dataHome.map { "$it/kpui-$program" }
    val data = dataHome.map { "$it/kpui" }
    val entry = dataHome.map { "$it/applications/kpui-$app.desktop" }
    val filesTask = "install${program.replaceFirstChar { it.uppercase() }}Files"
    if (program == app) {
        tasks.register<Sync>(filesTask) {
            from(tasks.named("installDist"))
            into(home)
        }
    }
    tasks.named<Sync>(filesTask) { from("src/main/desktop") { include(icon) } }
    tasks.register("install$task") {
        group = "application"
        description = "Installs $title and adds it to the desktop's application menu (Linux)."
        dependsOn(filesTask)
        val javaHome = javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath.asFile.absolutePath }
        doLast {
            // A value of the entry in quotes, as the Desktop Entry Specification wants one with spaces written.
            fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("`", "\\`") + "\""
            val file = File(entry.get())
            file.parentFile.mkdirs()
            val own = if (folder == null) "" else " " + quoted("--folder=" + data.get() + "/" + folder)
            val lines = listOf(
                "[Desktop Entry]",
                "Type=Application",
                "Name=$title",
                "Comment=$comment",
                "Exec=env ${quoted("JAVA_HOME=" + javaHome.get())} ${quoted(home.get() + "/bin/desktop")} --app=$app$own$arguments",
                "Icon=${home.get()}/$icon",
                "Terminal=false",
                "Categories=$categories",
                "StartupWMClass=dev-kpui-examples-desktop-MainKt",
            ) + more
            file.writeText(lines.joinToString("\n", postfix = "\n"))
            println("$title is in the application menu: ${file.path}")
        }
    }
    tasks.register<Delete>("uninstall$task") {
        group = "application"
        description = "Removes what install$task installed."
        if (program == app) delete(home)
        delete(entry)
    }
}

menuEntry("Toolbox", "toolbox", "kpui Toolbox", "Every kpui example app and tool on one page", "Utility;")
menuEntry(
    "Calendar", "calendar", "kpui Calendar", "Your calendars, the same on every device with your kpui server", "Office;Calendar;", arguments = " %u",
    more = listOf("MimeType=text/calendar;x-scheme-handler/webcal;"), program = "toolbox", icon = "kpui-calendar.svg", folder = "calendar",
)
menuEntry(
    "Contacts", "contacts", "kpui Contacts", "Your contacts, the same on every device with your kpui server", "Office;ContactManagement;",
    program = "toolbox", icon = "kpui-contacts.svg", folder = "contacts",
)
menuEntry(
    "Notes", "notes", "kpui Notes", "Your notes, the same on every device with your kpui server", "Office;",
    program = "toolbox", icon = "kpui-notes.svg", folder = "notes",
)
tasks.named("installToolbox") { dependsOn("installCalendar", "installContacts", "installNotes") }
tasks.named("uninstallToolbox") { dependsOn("uninstallCalendar", "uninstallContacts", "uninstallNotes") }
// The timers that remind of events while the calendar is closed (DesktopReminders.kt) go with it.
tasks.named("uninstallCalendar") {
    val timers = providers.environmentVariable("XDG_CONFIG_HOME")
        .orElse(providers.environmentVariable("HOME").map { "$it/.config" }).map { "$it/systemd/user" }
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
}
// Models only: on a desktop without a program chosen for a type, an entry that names it becomes its
// default, and GIF, WebP and JSON files belong to other programs.
menuEntry(
    "Viewer", "viewer", "kpui Animation Viewer", "Models from Blender, Lottie, GIF and WebP", "Graphics;Viewer;", arguments = " %F",
    more = listOf("MimeType=model/gltf-binary;model/gltf+json;"),
)
