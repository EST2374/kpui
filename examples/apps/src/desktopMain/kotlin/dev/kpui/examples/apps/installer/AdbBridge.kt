package dev.kpui.examples.apps.installer

import dev.kpui.examples.apps.SaidException
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * [PhoneBridge] through the `adb` program: the one named by `ADB`, else the first on the path,
 * else the one of an Android SDK (`ANDROID_HOME`, `~/Android/Sdk`). Each call starts `adb` anew;
 * its server keeps the phones between them.
 */
class AdbBridge(private val adb: () -> File? = ::findAdb) : PhoneBridge {
    override fun phones(): List<Phone> = parseDevices(run(listOf("devices", "-l"), seconds = 20).output)

    override fun about(serial: String): PhoneInfo {
        val props = run(listOf("-s", serial, "shell", "getprop ro.product.manufacturer; getprop ro.build.version.release")).output
            .lines().map { it.trim() }.filter { it.isNotEmpty() }
        return PhoneInfo(
            maker = props.getOrNull(0)?.replaceFirstChar { it.uppercase() } ?: "",
            android = props.getOrNull(1) ?: "",
        )
    }

    override fun installedVersions(serial: String): Map<String, Long> =
        parsePackages(run(listOf("-s", serial, "shell", "pm", "list", "packages", "--show-versioncode")).output)

    override fun inCall(serial: String): Boolean =
        // A tablet without telephony has no such service; it is never in a call.
        parseInCall(run(listOf("-s", serial, "shell", "dumpsys", "telephony.registry")).output)

    override fun install(serial: String, apk: File): InstallOutcome {
        // -r installs over what is there; never -d, which would put an older version over a newer one.
        val done = run(listOf("-s", serial, "install", "-r", apk.absolutePath), seconds = 300)
        return parseInstall(done.output, done.exitCode)
    }

    override fun openHomeSettings(serial: String) {
        // `am` ends with 0 also when no page answers; it says so in words.
        val done = run(listOf("-s", serial, "shell", "am", "start", "-a", "android.settings.HOME_SETTINGS"))
        if (done.exitCode != 0 || done.output.contains("Error")) throw SaidException("The phone did not open the page. It is in its settings, under the default apps")
    }

    private class Done(val output: String, val exitCode: Int)

    private fun run(arguments: List<String>, seconds: Long = 30): Done {
        val program = adb() ?: throw SaidException("No adb was found on this computer")
        val process = try {
            ProcessBuilder(listOf(program.path) + arguments).redirectErrorStream(true).start()
        } catch (e: java.io.IOException) {
            throw SaidException("adb could not be started", e)
        }
        process.outputStream.close()
        // Read while it runs, so that a long output cannot fill the pipe and hold it up.
        val output = StringBuilder()
        val reader = Thread { output.append(process.inputStream.bufferedReader().readText()) }.apply { isDaemon = true; start() }
        if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw SaidException("adb did not answer within $seconds seconds")
        }
        reader.join(2_000)
        return Done(output.toString(), process.exitValue())
    }
}

/** Where `adb` is on this computer, or `null`. */
fun findAdb(environment: Map<String, String> = System.getenv(), home: String = System.getProperty("user.home")): File? {
    val windows = System.getProperty("os.name").startsWith("Windows")
    val name = if (windows) "adb.exe" else "adb"
    environment["ADB"]?.let { File(it) }?.takeIf { it.canExecute() }?.let { return it }
    environment["PATH"]?.split(File.pathSeparatorChar)?.forEach { directory ->
        File(directory, name).takeIf { it.isFile && it.canExecute() }?.let { return it }
    }
    val sdks = listOfNotNull(environment["ANDROID_HOME"], environment["ANDROID_SDK_ROOT"], "$home/Android/Sdk", "$home/Library/Android/sdk")
    return sdks.map { File(it, "platform-tools/$name") }.firstOrNull { it.isFile && it.canExecute() }
}
