package dev.kpui.desktop

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.SettingsStore
import dev.kpui.SecretsUnavailableException
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalKpuiApi::class)
class DesktopStorageTest {
    private val folder: File = Files.createTempDirectory("kpui-storage").toFile()
    private val processes = ArrayList<Process>()

    @AfterTest
    fun tearDown() {
        processes.asReversed().forEach { it.destroy(); it.waitFor(5, TimeUnit.SECONDS) }
        folder.deleteRecursively()
    }

    @Test
    fun fileSettingsSurviveTheProgram() {
        val first = SettingsStore("notes", FileSettingsHost(File(folder, "app")))
        first["pinned"] = "a\nb"
        first.setLines("history", listOf("1+1 = 2", "x = y\\z"))
        first["gone"] = "soon"
        first.remove("gone")

        val file = File(folder, "app/notes.properties")
        assertTrue(file.isFile)
        assertFalse(File(folder, "app/notes.properties.new").exists())

        val next = SettingsStore("notes", FileSettingsHost(File(folder, "app")))
        assertEquals("a\nb", next["pinned"])
        assertEquals(listOf("1+1 = 2", "x = y\\z"), next.lines("history"))
        assertNull(next["gone"])
    }

    @Test
    fun aStoreNameIsAFileName() {
        val host = FileSettingsHost(folder)
        assertFailsWith<IllegalArgumentException> { host.write("../escape", "a", "b") }
        assertFailsWith<IllegalArgumentException> { host.read("") }
    }

    @Test
    fun anUnreadableFileCountsAsEmpty() {
        File(folder, "broken.properties").writeText("key=\\u12")
        assertEquals(emptyMap(), FileSettingsHost(folder).read("broken"))
    }

    @Test
    fun theConfigFolderFollowsXdgOnLinux() {
        if (!System.getProperty("os.name").lowercase().startsWith("linux")) return
        val config = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() }
            ?: File(System.getProperty("user.home"), ".config").path
        assertEquals(File(config, "my-app"), DesktopStorage.configFolder("my-app"))
    }

    /**
     * Against a real Secret Service: a GNOME Keyring of its own on a D-Bus of its own, in a
     * temporary home, so the user's keyring is never touched. Skipped where the programs are
     * missing.
     */
    @Test
    fun secretsRoundTripThroughTheSecretService() {
        val bus = privateKeyring() ?: return
        val secrets = SecretServiceSecrets("kpui-test", bus)
        assertTrue(secrets.available)

        runBlocking {
            assertNull(secrets.read("token"))
            secrets.write("token", "first")
            secrets.write("token", "line one\nline two\n")
            assertEquals("line one\nline two\n", secrets.read("token"), "replaced, byte for byte")
            secrets.write("other", "x")
            assertNull(SecretServiceSecrets("another-app", bus).read("token"), "apps do not see each other's secrets")
            secrets.delete("token")
            assertNull(secrets.read("token"))
            assertEquals("x", secrets.read("other"))
        }
    }

    @Test
    fun withoutAServiceWritingFails() {
        if (!onPath("secret-tool")) return
        // A bus address nobody listens at.
        val secrets = SecretServiceSecrets("kpui-test", mapOf("DBUS_SESSION_BUS_ADDRESS" to "unix:path=${folder.path}/none"))
        runBlocking {
            assertNull(secrets.read("token"))
            assertFailsWith<SecretsUnavailableException> { secrets.write("token", "x") }
        }
    }

    private fun onPath(program: String) = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).any { File(it, program).canExecute() }

    /**
     * Starts a D-Bus and an unlocked keyring for the test and returns their environment; `null`
     * only where the programs are missing, so a keyring that does not start fails the test.
     */
    private fun privateKeyring(): Map<String, String>? {
        if (!System.getProperty("os.name").lowercase().startsWith("linux")) return null
        if (!listOf("secret-tool", "dbus-daemon", "gnome-keyring-daemon").all(::onPath)) return null
        val home = File(folder, "home").apply { mkdirs() }
        val runtime = File(folder, "run").apply { mkdirs(); setReadable(false, false); setReadable(true, true); setExecutable(true, true) }
        val environment = mapOf(
            "HOME" to home.path,
            "XDG_DATA_HOME" to File(home, "data").path,
            "XDG_CONFIG_HOME" to File(home, "config").path,
            "XDG_RUNTIME_DIR" to runtime.path,
        )
        val dbus = ProcessBuilder("dbus-daemon", "--session", "--nofork", "--print-address=1")
            .apply { environment().putAll(environment) }.start().also { processes.add(it) }
        val address = dbus.inputStream.bufferedReader().readLine() ?: error("dbus-daemon gave no address")
        val withBus = environment + ("DBUS_SESSION_BUS_ADDRESS" to address)
        val keyring = ProcessBuilder("gnome-keyring-daemon", "--foreground", "--unlock", "--components=secrets")
            .apply { environment().putAll(withBus); redirectError(ProcessBuilder.Redirect.DISCARD) }.start().also { processes.add(it) }
        keyring.outputStream.use { it.write("test".toByteArray()) }
        // The keyring answers on the bus once it is ready; wait for its name there.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val probe = ProcessBuilder("secret-tool", "lookup", "kpui-probe", "x")
                .apply { environment().putAll(withBus); redirectErrorStream(true) }.start()
            val said = probe.inputStream.readBytes().decodeToString()
            probe.waitFor()
            if (!said.contains("org.freedesktop.secrets", ignoreCase = true) && !said.contains("not provided", ignoreCase = true)) return withBus
            Thread.sleep(100)
        }
        error("The test's keyring did not answer")
    }
}
