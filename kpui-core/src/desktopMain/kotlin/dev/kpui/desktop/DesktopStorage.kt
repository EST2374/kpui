package dev.kpui.desktop

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.SecretsHost
import dev.kpui.SecretsUnavailableException
import dev.kpui.SettingsHost
import java.io.File
import java.io.IOException
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/**
 * Where a desktop program keeps [Kpui.settings] and [Kpui.secrets]. A desktop program has no
 * identity the system gives it, as an Android app has, so it names itself once at the start:
 *
 * ```
 * fun main() {
 *     DesktopStorage.install("my-app")
 *     application { ... }
 * }
 * ```
 */
object DesktopStorage {
    /**
     * Keeps the settings of the program [app] in its folder of the user's configuration
     * ([FileSettingsHost.forApp]) and, on Linux with the Secret Service's `secret-tool`, its
     * secrets in the user's keyring ([SecretServiceSecrets]). Call it before the first use of
     * either.
     */
    @OptIn(ExperimentalKpuiApi::class)
    fun install(app: String) {
        Kpui.settingsHost = FileSettingsHost.forApp(app)
        val secrets = SecretServiceSecrets(app)
        if (secrets.available) Kpui.secrets.host = secrets
    }

    /**
     * The folder for the program [app]'s files in the user's configuration:
     * `$XDG_CONFIG_HOME/app` (`~/.config/app` without it) on Linux,
     * `~/Library/Application Support/app` on macOS, `%APPDATA%\app` on Windows.
     */
    fun configFolder(app: String): File {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val home = System.getProperty("user.home")
        val base = when {
            os.startsWith("windows") -> System.getenv("APPDATA")?.takeIf { it.isNotEmpty() } ?: File(home, "AppData/Roaming").path
            os.startsWith("mac") -> File(home, "Library/Application Support").path
            else -> System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() } ?: File(home, ".config").path
        }
        return File(base, app)
    }
}

/**
 * Keeps [dev.kpui.SettingsStore] in properties files in [folder], one per store: `Kpui.settings` in
 * `settings.properties`, `Kpui.settings("notes")` in `notes.properties`. A file is read once and
 * written whole on every change, beside itself first and then moved into place, so a program
 * that ends while writing leaves the last complete file. One that cannot be read counts as empty.
 */
@ExperimentalKpuiApi
class FileSettingsHost(val folder: File) : SettingsHost {
    private val stores = HashMap<String, Properties>()

    private fun file(name: String): File {
        require(name.isNotEmpty() && name.none { it == '/' || it == '\\' } && name != "." && name != "..") {
            "A settings store's name is a file name: \"$name\""
        }
        return File(folder, "$name.properties")
    }

    private fun load(name: String): Properties = stores.getOrPut(name) {
        Properties().apply {
            val file = file(name)
            if (file.isFile) runCatching { file.inputStream().use { load(it) } }
        }
    }

    @Synchronized
    override fun read(name: String): Map<String, String> =
        load(name).stringPropertyNames().associateWith { load(name).getProperty(it) }

    @Synchronized
    override fun write(name: String, key: String, value: String?) {
        val values = load(name)
        if (value == null) values.remove(key) else values.setProperty(key, value)
        val file = file(name)
        folder.mkdirs()
        val next = File(file.path + ".new")
        next.outputStream().use { values.store(it, null) }
        if (!next.renameTo(file)) {
            // Windows does not replace a file by renaming onto it.
            file.delete()
            next.renameTo(file)
        }
    }

    companion object {
        /** The settings of the program [app] in its configuration folder ([DesktopStorage.configFolder]). */
        fun forApp(app: String): FileSettingsHost = FileSettingsHost(DesktopStorage.configFolder(app))
    }
}

/**
 * Keeps [dev.kpui.Secrets] in the Secret Service of a Linux desktop (GNOME Keyring, KWallet and
 * KeePassXC answer it), which the user's login unlocks. It talks to it through `secret-tool`
 * (libsecret's, in most distributions' `libsecret-tools` or `libsecret` package) rather than
 * through a D-Bus library of its own; without it the host is not [available]. Each secret is an
 * item labelled "app: key" with the attributes `kpui-app` and `kpui-key`, so the keyring's own
 * program shows and removes it. The secret goes to `secret-tool` on its input, never on its
 * command line.
 */
@ExperimentalKpuiApi
class SecretServiceSecrets internal constructor(
    val app: String,
    private val environment: Map<String, String>,
) : SecretsHost {
    /** The secrets of the program [app] in the user's keyring. */
    constructor(app: String) : this(app, emptyMap())

    private val tool: String? by lazy {
        if (!System.getProperty("os.name").orEmpty().lowercase().startsWith("linux")) return@lazy null
        System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
            .map { File(it, "secret-tool") }
            .firstOrNull { it.canExecute() }?.path
    }

    override val available: Boolean get() = tool != null

    override suspend fun read(key: String): String? {
        val result = run(listOf("lookup", "kpui-app", app, "kpui-key", key), input = null)
        return if (result.code == 0) result.output else null
    }

    override suspend fun write(key: String, value: String) {
        val result = run(listOf("store", "--label=$app: $key", "kpui-app", app, "kpui-key", key), input = value)
        if (result.code != 0) throw SecretsUnavailableException("The Secret Service refused: ${result.error.trim()}")
    }

    override suspend fun delete(key: String) {
        run(listOf("clear", "kpui-app", app, "kpui-key", key), input = null)
    }

    private class Result(val code: Int, val output: String, val error: String)

    private suspend fun run(arguments: List<String>, input: String?): Result = runInterruptible(Dispatchers.IO) {
        val tool = tool ?: throw SecretsUnavailableException("No secret-tool on this machine: install libsecret's tools")
        val process = try {
            ProcessBuilder(listOf(tool) + arguments).apply { environment().putAll(environment) }.start()
        } catch (e: IOException) {
            throw SecretsUnavailableException("Could not start secret-tool: ${e.message}", e)
        }
        try {
            process.outputStream.use { if (input != null) it.write(input.encodeToByteArray()) }
            val error = StringBuilder()
            val errors = Thread { error.append(process.errorStream.bufferedReader().readText()) }.apply { start() }
            val output = process.inputStream.readBytes().decodeToString()
            val code = process.waitFor()
            errors.join()
            Result(code, output, error.toString())
        } finally {
            // A coroutine cancelled while the keyring asks the user leaves no secret-tool behind.
            process.destroy()
        }
    }
}
