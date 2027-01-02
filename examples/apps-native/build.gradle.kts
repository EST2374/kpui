import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.KonanTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Example apps as native programs for Linux, without a JVM, on 64-bit x86 and ARM (roadmap M11,
// part 5): one program for each app that has moved off Java's classes (movedApps in examples/apps).
// Run the notes with ./gradlew :examples:apps-native:runNotesReleaseExecutableLinuxX64, with
// -PrunArgs=--folder=/path/to/notes for a folder of Markdown files instead of made-up ones; the others
// likewise, runCalculatorReleaseExecutableLinuxX64 and so on. The calendar can be installed too (installCalendar).
val apps = listOf("calculator", "calendar", "clock", "files", "logs", "notes", "weather")

val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File

kotlin {
    for (target in listOf(linuxX64(), linuxArm64())) target.apply {
        val arm64 = konanTarget == KonanTarget.LINUX_ARM64
        for (app in apps) binaries.executable(app) {
            entryPoint = "dev.kpui.examples.apps.native.$app"
            baseName = "kpui-$app"
        }
        // wgpu-native next to the program; tests and debug builds also look where the build fetched it.
        binaries.all {
            val lib = (if (arm64) wgpuNativeLinuxArm64Directory else wgpuNativeDirectory).resolve("lib")
            linkerOpts("-L$lib", "-rpath", "\$ORIGIN")
            if (arm64) linkerOpts("-L${linuxArm64Sysroot.resolve("usr/lib/aarch64-linux-gnu")}")
            if (buildType == NativeBuildType.DEBUG) {
                linkerOpts("-rpath", "$lib")
                // AccessKit has no aarch64 build, so there the programs run without a screen reader.
                if (!arm64) linkerOpts("-rpath", "${accessKitDirectory.resolve("lib")}")
            }
        }
    }

    sourceSets {
        all { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi") }

        commonMain {
            // Zip files, in a folder of their own: examples/apps tests them on the JVM against Java's.
            kotlin.srcDir("src/zip/kotlin")
            dependencies {
                implementation(project(":kpui-native"))
                implementation(project(":examples:apps"))
                // Zip files: Okio's deflate.
                implementation(libs.okio)
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.matching { it.name.startsWith("link") }.configureEach { dependsOn(":fetchWgpuNative", ":fetchAccessKit") }
tasks.matching { it.name.startsWith("link") && it.name.endsWith("LinuxArm64") }.configureEach {
    dependsOn(":fetchLinuxArm64Sysroot", ":fetchWgpuNativeLinuxArm64")
}
apply(from = rootProject.file("gradle/linux-arm64-test.gradle.kts"))

// The release programs run from the build find wgpu-native and AccessKit where the build fetched them, and
// take their arguments as -PrunArgs="--folder=...": a native run task has no --args.
val runArgs = providers.gradleProperty("runArgs").orNull?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
tasks.matching { it.name.startsWith("run") && it.name.endsWith("ExecutableLinuxX64") }.configureEach {
    (this as AbstractExecTask<*>).args(runArgs)
    environment(
        "LD_LIBRARY_PATH",
        listOf(wgpuNativeDirectory, accessKitDirectory).joinToString(":") { it.resolve("lib").absolutePath },
    )
}

// The calendar put on this computer, where a timer can start it to remind of events while it is closed
// (FolderReminders.kt): the program under ~/.local/share/kpui-native-calendar, with its libraries beside it,
// and an entry in the application menu. Its calendars are those of `installToolbox` of examples/desktop, in
// ~/.local/share/kpui/calendar; they are the user's and stay when the program goes.
val dataHome = providers.environmentVariable("XDG_DATA_HOME").orElse(providers.systemProperty("user.home").map { "$it/.local/share" })
val calendarHome = dataHome.map { "$it/kpui-native-calendar" }
val calendarEntry = dataHome.map { "$it/applications/kpui-native-calendar.desktop" }

// Without their symbols, which are more than half of them, and under the name the program knows itself installed by.
val stripCalendar = tasks.register<Exec>("stripCalendar") {
    description = "Strips the release program of the calendar, and AccessKit's library, for installing them."
    dependsOn("linkCalendarReleaseExecutableLinuxX64")
    val program = layout.buildDirectory.file("bin/linuxX64/calendarReleaseExecutable/kpui-calendar.kexe").get().asFile
    val library = accessKitDirectory.resolve("lib/libaccesskit.so")
    val stripped = layout.buildDirectory.dir("dist/calendar").get().asFile
    inputs.files(program, library)
    outputs.dir(stripped)
    commandLine(
        "sh", "-c", "mkdir -p \"\$1\" && strip -o \"\$1/kpui-calendar\" \"\$2\" && strip -o \"\$1/libaccesskit.so\" \"\$3\"",
        "sh", stripped.path, program.path, library.path,
    )
}
val installCalendarFiles = tasks.register<Sync>("installCalendarFiles") {
    dependsOn(":fetchWgpuNative")
    from(stripCalendar) { filePermissions { unix("rwxr-xr-x") } }
    from(wgpuNativeDirectory.resolve("lib")) { include("libwgpu_native.so") }
    from(rootProject.file("examples/desktop/src/main/desktop/kpui-calendar.svg"))
    into(calendarHome)
}
tasks.register("installCalendar") {
    group = "application"
    description = "Installs the calendar without a JVM and adds it to the desktop's application menu (Linux)."
    dependsOn(installCalendarFiles)
    val (home, entry, data) = Triple(calendarHome, calendarEntry, dataHome.map { "$it/kpui/calendar" })
    doLast {
        // A value of the entry in quotes, as the Desktop Entry Specification wants one with spaces written.
        fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("`", "\\`") + "\""
        val file = File(entry.get())
        file.parentFile.mkdirs()
        file.writeText(
            listOf(
                "[Desktop Entry]",
                "Type=Application",
                "Name=kpui Calendar (native)",
                "Comment=Your calendars, in a program without Java",
                "Exec=${quoted(home.get() + "/kpui-calendar")} ${quoted("--folder=" + data.get())} %u",
                "Icon=${home.get()}/kpui-calendar.svg",
                "Terminal=false",
                "Categories=Office;Calendar;",
                "MimeType=text/calendar;x-scheme-handler/webcal;",
            ).joinToString("\n", postfix = "\n"),
        )
        println("kpui Calendar (native) is in the application menu: ${file.path}")
    }
}
tasks.register<Delete>("uninstallCalendar") {
    group = "application"
    description = "Removes what installCalendar installed, and the timers the calendar set."
    val timers = providers.environmentVariable("XDG_CONFIG_HOME")
        .orElse(providers.environmentVariable("HOME").map { "$it/.config" }).map { "$it/systemd/user" }
    doFirst {
        val units = File(timers.get()).listFiles { file -> file.name.startsWith("kpui-native-calendar-") }.orEmpty().sortedBy { it.name }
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
    delete(calendarHome, calendarEntry)
}
