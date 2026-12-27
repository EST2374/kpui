package dev.kpui.native

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.InternalKpuiApi
import dev.kpui.Kpui
import dev.kpui.PropertiesText
import dev.kpui.SecretsHost
import dev.kpui.SettingsHost
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.remove
import platform.posix.rename

/**
 * Where a native program keeps [Kpui.settings] and [Kpui.secrets]. As on the JVM's desktop
 * (`dev.kpui.desktop.DesktopStorage`) a program has no identity the system gives it, so it names
 * itself once at the start:
 *
 * ```
 * fun main() {
 *     NativeStorage.install("my-app")
 *     application { ... }
 * }
 * ```
 *
 * The folder, the files and the keyring's entries are the JVM's, so a program built both ways
 * under one name finds as one what it kept as the other.
 */
object NativeStorage {
    /**
     * Keeps the settings of the program [app] in its folder of the user's configuration
     * ([FileSettingsHost.forApp]) and, on Linux with the Secret Service's `secret-tool`, its
     * secrets in the user's keyring (`SecretServiceSecrets`). Call it before the first use of
     * either.
     */
    @OptIn(ExperimentalKpuiApi::class)
    fun install(app: String) {
        Kpui.settingsHost = FileSettingsHost.forApp(app)
        val secrets = keyringSecrets(app)
        if (secrets != null && secrets.available) Kpui.secrets.host = secrets
    }

    /**
     * The folder for the program [app]'s files in the user's configuration:
     * `$XDG_CONFIG_HOME/app` (`~/.config/app` without it) on Linux, `%APPDATA%\app` on Windows.
     */
    fun configFolder(app: String): String = "${configHome()}/$app"
}

/**
 * Keeps [dev.kpui.SettingsStore] in properties files in [folder], one per store: `Kpui.settings` in
 * `settings.properties`, `Kpui.settings("notes")` in `notes.properties`, in the format of Java's
 * `Properties`, which the JVM's host of the same name writes. A file is read once and written
 * whole on every change, beside itself first and then moved into place, so a program that ends
 * while writing leaves the last complete file. One that cannot be read counts as empty, and
 * where the folder cannot be written the values last until the program ends.
 */
@ExperimentalKpuiApi
class FileSettingsHost(val folder: String) : SettingsHost {
    private val lock = SynchronizedObject()
    private val stores = HashMap<String, HashMap<String, String>>()

    private fun file(name: String): String {
        require(name.isNotEmpty() && name.none { it == '/' || it == '\\' } && name != "." && name != "..") {
            "A settings store's name is a file name: \"$name\""
        }
        return "$folder/$name.properties"
    }

    @OptIn(InternalKpuiApi::class)
    private fun load(name: String): HashMap<String, String> {
        val file = file(name)
        return stores.getOrPut(name) {
            // A properties file is ISO 8859-1: a character per byte.
            val text = readFile(file)?.let { bytes -> CharArray(bytes.size) { (bytes[it].toInt() and 0xff).toChar() }.concatToString() }
            HashMap(text?.let { runCatching { PropertiesText.decode(it) }.getOrNull() } ?: emptyMap())
        }
    }

    override fun read(name: String): Map<String, String> = synchronized(lock) { load(name).toMap() }

    @OptIn(InternalKpuiApi::class)
    override fun write(name: String, key: String, value: String?): Unit = synchronized(lock) {
        val values = load(name)
        if (value == null) values.remove(key) else values[key] = value
        val file = file(name)
        makeFolders(folder)
        val next = "$file.new"
        // Only ASCII comes out of the encoder.
        if (!writeFile(next, PropertiesText.encode(values).encodeToByteArray())) {
            remove(next)
            return
        }
        if (rename(next, file) != 0) {
            // Windows does not replace a file by renaming onto it.
            remove(file)
            rename(next, file)
        }
    }

    companion object {
        /** The settings of the program [app] in its configuration folder ([NativeStorage.configFolder]). */
        fun forApp(app: String): FileSettingsHost = FileSettingsHost(NativeStorage.configFolder(app))
    }
}

private fun readFile(path: String): ByteArray? {
    val file = fopen(path, "rb") ?: return null
    try {
        var all = ByteArray(0)
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = buffer.usePinned { fread(it.addressOf(0), 1.convert(), buffer.size.convert(), file) }.toInt()
            if (count <= 0) return all
            all += buffer.copyOf(count)
        }
    } finally {
        fclose(file)
    }
}

/** Whether all of [bytes] reached the file [path]. */
private fun writeFile(path: String, bytes: ByteArray): Boolean {
    val file = fopen(path, "wb") ?: return false
    val written = if (bytes.isEmpty()) 0 else bytes.usePinned { fwrite(it.addressOf(0), 1.convert(), bytes.size.convert(), file) }.toInt()
    // What is still in the C library's buffer fails only here, on a full disk for one.
    return (fclose(file) == 0) && written == bytes.size
}

// The folder with those above it: ~/.config is not there on a fresh account.
private fun makeFolders(folder: String) {
    for (end in folder.indices) {
        if (end > 0 && (folder[end] == '/' || folder[end] == '\\')) makeFolder(folder.substring(0, end))
    }
    makeFolder(folder)
}

/** The folder under which each program keeps its own with its configuration; [NativeStorage.configFolder]. */
internal expect fun configHome(): String

/** Makes the folder [path], for its user only where the system knows such a thing; one that is there stays as it is. */
internal expect fun makeFolder(path: String)

/** The user's keyring for the program [app], or null where this system has none kpui speaks to. */
@ExperimentalKpuiApi
internal expect fun keyringSecrets(app: String): SecretsHost?
