import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// A prototype of a Linux desktop shell: a bar with its panels, and a wallpaper, as layers of a
// Wayland compositor (LayerOptions in kpui-native). Hyprland's workspaces, the rest from the
// system's own tools. One native program, no JVM.
// Run it with ./gradlew :examples:shell:runReleaseExecutableLinuxX64, see README.md.
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File
val accessKitDirectory = rootProject.extra["accessKitDirectory"] as File

kotlin {
    linuxX64 {
        // D-Bus for notifications, the tray, Bluetooth and power, the protocols of the night light, of idling and of the open windows, and PAM for the lock screen.
        for (name in listOf("sdbus", "nightlight", "idle", "toplevels", "pam")) compilations.getByName("main").cinterops.create(name) {
            definitionFile.set(project.file("src/nativeInterop/cinterop/$name.def"))
            packageName("dev.kpui.shell.$name")
        }
        binaries.executable {
            entryPoint = "dev.kpui.shell.main"
            baseName = "kpui-shell"
        }
        // wgpu-native next to the program; tests and debug builds also look where the build fetched it.
        binaries.all {
            val lib = wgpuNativeDirectory.resolve("lib")
            linkerOpts("-L$lib", "-rpath", "\$ORIGIN")
            if (buildType == NativeBuildType.DEBUG) linkerOpts("-rpath", "$lib", "-rpath", "${accessKitDirectory.resolve("lib")}")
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
                listOf("ICalendar", "IcalItem", "IcalTask", "EventColors", "RecurrenceRule", "Repeat", "Calendars", "CalendarFile")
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
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.matching { it.name.startsWith("link") }.configureEach { dependsOn(":fetchWgpuNative", ":fetchAccessKit") }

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
