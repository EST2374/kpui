// Skiko ships its native Skia binary in one artifact per OS and CPU. Libraries depend only on
// the platform-neutral API; whatever actually runs on a desktop JVM (tests, applications) adds
// the runtime for the machine it runs on. Apply this script and read `skikoRuntime` from `extra`.
val os = System.getProperty("os.name").lowercase()
val arch = when (val name = System.getProperty("os.arch")) {
    "x86_64", "amd64" -> "x64"
    "aarch64", "arm64" -> "arm64"
    else -> error("Unsupported architecture: $name")
}
val target = when {
    os.contains("mac") -> "macos"
    os.contains("win") -> "windows"
    else -> "linux"
}
val version = the<VersionCatalogsExtension>().named("libs").findVersion("skiko").get().requiredVersion
extra["skikoRuntime"] = "org.jetbrains.skiko:skiko-awt-runtime-$target-$arch:$version"
