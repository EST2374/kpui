package dev.kpui.editor.model.debug

import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assume.assumeTrue
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** [AndroidApps] with an `adb` that is only a script. */
class AndroidAppsTest {
    private val folder = createTempDirectory("adb").toFile()

    @AfterTest
    fun reset() {
        folder.deleteRecursively()
    }

    private inner class PlainShells : Shells {
        override val name = "sh"

        override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
            val builder = ProcessBuilder("sh", "-c", checkNotNull(command)).directory(File(folder))
            builder.environment()["PATH"] = folder + ":" + System.getenv("PATH")
            val process = builder.start()
            return object : Shell {
                override suspend fun run(output: suspend (ByteArray) -> Unit): Int {
                    // A terminal ends its lines so.
                    output(process.inputStream.readBytes().decodeToString().replace("\n", "\r\n").encodeToByteArray())
                    return process.waitFor()
                }

                override fun send(bytes: ByteArray) {}
                override fun resize(columns: Int, rows: Int) {}
                override fun hangUp() = process.destroy()
            }
        }
    }

    private fun adb(script: String) {
        File(folder, "adb").apply { writeText("#!/bin/sh\n$script\n"); setExecutable(true) }
    }

    @Test
    fun findsWhatCanBeDebuggedOnEachDevice() = runBlocking {
        // On Windows the editor has no terminal to ask adb in, and a script is no program that stands in for adb.
        assumeTrue(File.separatorChar == '/')
        adb(
            """
            echo "${'$'}*" >> $folder/calls
            case "${'$'}*" in
              devices) printf 'List of devices attached\nR5C\tdevice\nemulator-5554\tdevice\nABC\tunauthorized\n\n' ;;
              "-s R5C jdwp") printf '120\n4711\n'; exec sleep 20 ;;
              "-s emulator-5554 jdwp") printf '7\n'; exec sleep 20 ;;
              "-s R5C shell ps"*) printf '  PID NAME\r\n    1 init\r\n  120 dev.kpui.examples.gallery\r\n  471 com.other\r\n 4711 dev.kpui.examples.gallery:widgets\r\n' ;;
              "-s emulator-5554 shell ps"*) printf 'PID NAME\n7 org.app\n' ;;
              "-s R5C forward tcp:0 jdwp:120") echo 40123 ;;
              *) exit 1 ;;
            esac
            """.trimIndent(),
        )
        val apps = AndroidApps(PlainShells(), folder.path)
        val found = apps.running()
        assertEquals(
            listOf(AndroidApp("R5C", 120, "dev.kpui.examples.gallery"), AndroidApp("R5C", 4711, "dev.kpui.examples.gallery:widgets"), AndroidApp("emulator-5554", 7, "org.app")),
            found,
        )
        assertEquals(40123, apps.open(found[0]))
        assertNull(apps.open(found[2]))
        apps.close(found[0], 40123)
        assertEquals("-s R5C forward --remove tcp:40123", File(folder, "calls").readLines().last())
    }

    @Test
    fun withoutADeviceThereIsNoApp() = runBlocking {
        adb("printf 'List of devices attached\\n\\n'")
        assertEquals(emptyList(), AndroidApps(PlainShells(), folder.path).running())
    }
}
