package dev.kpui.native

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.SecretsUnavailableException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import platform.posix.SIGTERM
import platform.posix.X_OK
import platform.posix.access
import platform.posix.fgets
import platform.posix.getenv
import platform.posix.kill
import platform.posix.pclose
import platform.posix.popen
import platform.posix.setenv
import platform.posix.unsetenv
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped

@OptIn(ExperimentalKpuiApi::class)
class SecretServiceSecretsTest {
    private val folder = TestFolder()
    private val started = ArrayList<Int>()

    @AfterTest
    fun tearDown() {
        started.asReversed().forEach { kill(it, SIGTERM) }
        // What the keyring and the bus left in their folders.
        popen("rm -rf '${folder.path}'", "r")?.let(::pclose)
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
            secrets.write("other", "Größe 東京")
            assertNull(SecretServiceSecrets("another-app", bus).read("token"), "apps do not see each other's secrets")
            secrets.delete("token")
            assertNull(secrets.read("token"))
            assertEquals("Größe 東京", secrets.read("other"))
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

    @Test
    fun aToolThatDoesNotListenDoesNotEndTheProgram() {
        // More than a pipe holds, for a program that ends without reading: the write fails with
        // SIGPIPE held back, where the signal would end this test's process.
        val secrets = SecretServiceSecrets("kpui-test", emptyMap(), program = "/bin/true")
        runBlocking { secrets.write("token", "x".repeat(1 shl 20)) }
        val refusing = SecretServiceSecrets("kpui-test", emptyMap(), program = "/bin/false")
        runBlocking {
            assertFailsWith<SecretsUnavailableException> { refusing.write("token", "x".repeat(1 shl 20)) }
            assertNull(refusing.read("token"))
        }
        val missing = SecretServiceSecrets("kpui-test", emptyMap(), program = "${folder.path}/no-such-tool")
        runBlocking { assertFailsWith<SecretsUnavailableException> { missing.write("token", "x") } }
    }

    @Test
    fun theConfigFolderFollowsXdg() {
        val before = getenv("XDG_CONFIG_HOME")?.toKString()
        try {
            setenv("XDG_CONFIG_HOME", "/somewhere/config", 1)
            assertEquals("/somewhere/config/my-app", NativeStorage.configFolder("my-app"))
            unsetenv("XDG_CONFIG_HOME")
            assertEquals("${getenv("HOME")?.toKString()}/.config/my-app", NativeStorage.configFolder("my-app"))
        } finally {
            if (before != null) setenv("XDG_CONFIG_HOME", before, 1) else unsetenv("XDG_CONFIG_HOME")
        }
    }

    private fun onPath(program: String) =
        getenv("PATH")?.toKString().orEmpty().split(':').any { access("$it/$program", X_OK) == 0 }

    /**
     * Starts a D-Bus and an unlocked keyring for the test and returns their environment; `null`
     * only where the programs are missing, so a keyring that does not start fails the test.
     */
    private fun privateKeyring(): Map<String, String>? {
        if (!listOf("secret-tool", "dbus-daemon", "gnome-keyring-daemon").all(::onPath)) return null
        val script = "${folder.path}/keyring.sh"
        // Prints the bus' address and the two programs' process numbers, once the keyring answers.
        put(
            script,
            """
            export HOME="$1/home" XDG_DATA_HOME="$1/home/data" XDG_CONFIG_HOME="$1/home/config" XDG_RUNTIME_DIR="$1/run"
            mkdir -p "${'$'}HOME" "${'$'}XDG_RUNTIME_DIR" && chmod 700 "${'$'}XDG_RUNTIME_DIR"
            set -- "$1" $(dbus-daemon --session --fork --print-address=1 --print-pid=1)
            export DBUS_SESSION_BUS_ADDRESS="$2"
            printf test | gnome-keyring-daemon --foreground --unlock --components=secrets >/dev/null 2>&1 &
            keyring=${'$'}!
            for i in $(seq 100); do
              case "$(secret-tool lookup kpui-probe x 2>&1)" in *org.freedesktop.secrets*|*"not provided"*) sleep 0.1 ;; *) break ;; esac
            done
            echo "$2 $3 ${'$'}keyring"
            """.trimIndent().encodeToByteArray(),
        )
        val pipe = popen("sh '$script' '${folder.path}' </dev/null", "r") ?: error("no shell for the test's keyring")
        val line = memScoped {
            val buffer = allocArray<ByteVar>(1024)
            fgets(buffer, 1024, pipe)?.toKString().orEmpty().trim()
        }
        pclose(pipe)
        val words = line.split(' ')
        check(words.size == 3) { "The test's keyring did not start: \"$line\"" }
        started += words[1].toInt()
        started += words[2].toInt()
        return mapOf(
            "HOME" to "${folder.path}/home",
            "XDG_DATA_HOME" to "${folder.path}/home/data",
            "XDG_CONFIG_HOME" to "${folder.path}/home/config",
            "XDG_RUNTIME_DIR" to "${folder.path}/run",
            "DBUS_SESSION_BUS_ADDRESS" to words[0],
        )
    }
}
