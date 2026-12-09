// linuxArm64Test for a module with a linuxArm64 target (roadmap M11). Kotlin/Native builds the
// ARM64 test program on an x86-64 machine but has no task that runs it there; this one runs it
// under qemu-aarch64 (user mode), in the Debian arm64 sysroot that the root project fetches
// (gradle/linux-arm64-sysroot.gradle.kts), which has the C library and the libraries
// kpui-native links. -Pkpui.qemuAarch64=<path> names another qemu; on an ARM64 machine,
// -Pkpui.qemuAarch64= (empty) runs the program directly.
val sysroot = rootProject.extra["linuxArm64Sysroot"] as File
val qemu = providers.gradleProperty("kpui.qemuAarch64").getOrElse("qemu-aarch64")
// A module whose tests draw a lot (kpui-native's gallery) sets linuxArm64ReleaseTests before
// applying this and adds a release test binary: emulated, optimised code is several times faster.
val release = extra.has("linuxArm64ReleaseTests")
val buildType = if (release) "release" else "debug"
val program = layout.buildDirectory.file("bin/linuxArm64/${buildType}Test/test.kexe")

tasks.register<Exec>("linuxArm64Test") {
    group = "verification"
    description = "Runs the linuxArm64 tests under qemu-aarch64."
    dependsOn(if (release) "linkReleaseTestLinuxArm64" else "linkDebugTestLinuxArm64", ":fetchLinuxArm64Sysroot")
    inputs.file(program)
    // The tests read files relative to the module (screenshots, fonts), as linuxX64Test does.
    workingDir = projectDir
    val command = if (qemu.isEmpty()) listOf(program.get().asFile.absolutePath)
    else listOf(qemu, "-L", sysroot.absolutePath, program.get().asFile.absolutePath)
    commandLine(command)
    // The sysroot's loader looks in its own multiarch directory; qemu puts the sysroot in front.
    environment("LD_LIBRARY_PATH", "/usr/lib/aarch64-linux-gnu")
    // A test run is a check, not an output: run it whenever it is asked for.
    outputs.upToDateWhen { false }
}
