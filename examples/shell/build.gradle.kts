import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.KonanTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// A prototype of a Linux desktop shell: a bar with its panels, and a wallpaper, as layers of a
// Wayland compositor (LayerOptions in kpui-native). Hyprland's workspaces, the rest from the
// system's own tools. One native program, no JVM.
// Run it with ./gradlew :examples:shell:runReleaseExecutableLinuxX64, see README.md.
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File
// 64-bit ARM (roadmap M11), cross-compiled against the arm64 sysroot the root project fetches.
val linuxArm64Sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val wgpuNativeLinuxArm64Directory = rootProject.extra["wgpuNativeLinuxArm64Directory"] as File

kotlin {
    for (target in listOf(linuxX64(), linuxArm64())) target.apply {
        val arm64 = konanTarget == KonanTarget.LINUX_ARM64
        // D-Bus for notifications, the tray, Bluetooth and power, the protocols of the night light, of idling and of the open windows, and PAM for the lock screen.
        for (name in listOf("sdbus", "nightlight", "idle", "toplevels", "pam")) compilations.getByName("main").cinterops.create(name) {
            definitionFile.set(project.file("src/nativeInterop/cinterop/$name.def"))
            packageName("dev.kpui.shell.$name")
        }
        binaries.executable {
            entryPoint = "dev.kpui.shell.main"
            baseName = "kpui-shell"
        }
        // Optimized for the films of the project's site (ShellFilms), of which the CPU draws every picture.
        if (!arm64 && providers.gradleProperty("films").isPresent) binaries.test(listOf(NativeBuildType.RELEASE))
        // wgpu-native next to the program; tests and debug builds also look where the build fetched it.
        binaries.all {
            val lib = (if (arm64) wgpuNativeLinuxArm64Directory else wgpuNativeDirectory).resolve("lib")
            linkerOpts("-L$lib", "-rpath", "\$ORIGIN")
            if (arm64) linkerOpts("-L${linuxArm64Sysroot.resolve("usr/lib/aarch64-linux-gnu")}")
            if (buildType == NativeBuildType.DEBUG) {
                linkerOpts("-rpath", "$lib")
                // AccessKit has no aarch64 build, so there the shell runs without a screen reader.
                if (!arm64) linkerOpts("-rpath", "${accessKitDirectory.resolve("lib")}")
            }
        }
    }

    sourceSets {
        all { languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi") }

        // The calendar's events are read by kpui Calendar's own code, compiled here once more from
        // where it is, as examples/isle-web does it: the few classes of Java's library it uses are
        // in src/linuxMain/kotlin/java, and what the JVM brings into a file unasked in JavaLang.kt.
        linuxMain {
            kotlin.srcDir(rootProject.file("examples/apps/src/commonMain/kotlin"))
            kotlin.include("java/**", "dev/kpui/shell/**", "**/JavaLang.kt")
            kotlin.include(
                listOf("ICalendar", "IcalItem", "IcalTask", "EventColors", "RecurrenceRule", "Repeat", "Calendars", "CalendarText", "CalendarFile")
                    .map { "dev/kpui/examples/apps/calendar/$it.kt" },
            )
        }

        // The widget "Weather in 3D" is the weather app's own scene, in the same way.
        commonMain {
            kotlin.srcDir(rootProject.file("examples/apps/src/commonMain/kotlin"))
            kotlin.include("dev/kpui/shell/**", "**/JavaLang.kt")
            kotlin.include(listOf("DayScene", "DayStage", "WeatherKind", "*Models").map { "dev/kpui/examples/apps/weather/$it.kt" })
        }
        commonMain.dependencies {
            implementation(project(":kpui-native"))
            implementation(project(":kpui-components"))
        }
        // The time zones of the calendar's events: java.util.TimeZone here stands on kotlinx-datetime.
        linuxMain.dependencies {
            implementation(libs.datetime)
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

// The release program run from the build finds wgpu-native and AccessKit where the build fetched them.
tasks.matching { it.name == "runReleaseExecutableLinuxX64" }.configureEach {
    (this as AbstractExecTask<*>).environment(
        "LD_LIBRARY_PATH",
        listOf(wgpuNativeDirectory, accessKitDirectory).joinToString(":") { it.resolve("lib").absolutePath },
    )
}

// A native run task is a plain Exec task without --args: the program's arguments come in as
// -PrunArgs="--wallpaper picture.png".
val runArgs = providers.gradleProperty("runArgs").orNull?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
tasks.matching { it.name.startsWith("run") && it.name.endsWith("ExecutableLinuxX64") }.configureEach {
    (this as AbstractExecTask<*>).args(runArgs)
}
