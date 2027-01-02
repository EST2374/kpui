package dev.kpui.editor.desktop

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals

/** What `--serve` prints, and where `--remote=` takes its token from. */
class ServingTest {
    private val worth = "Whoever has this token can change these files and so run programs on this computer. Replace it with --new-token."

    @Test
    fun servingSaysWhatTheTokenIsWorth() {
        val near = Serving.words("/work/app", InetAddress.getByName("127.0.0.1"), 7341, "abcd", listOf("clangd", "gopls"))
        assertEquals(
            listOf(
                "Serving /work/app on 127.0.0.1:7341", "Token: abcd", worth, "Language servers: clangd, gopls",
                "From a phone on USB: adb reverse tcp:7341 tcp:7341, then connect to 127.0.0.1:7341",
            ),
            near,
        )
    }

    @Test
    fun servingTheNetworkSaysSoToo() {
        val open = Serving.words("/work/app", InetAddress.getByName("0.0.0.0"), 7341, "abcd", emptyList())
        assertEquals(
            listOf(
                "Serving /work/app on 0.0.0.0:7341", "Token: abcd", worth,
                "The port is open to the network: with the token, that goes for everyone who can reach this computer.", "Language servers: none installed",
            ),
            open,
        )
    }

    @Test
    fun theTokenComesFromTheCommandLineOrTheEnvironment() {
        val environment = mapOf("KPUI_EDITOR_TOKEN" to "from-the-environment\n")
        assertEquals("from-the-environment", Serving.tokenFor(listOf("--remote=pc:7341"), environment::get))
        assertEquals("typed", Serving.tokenFor(listOf("--remote=pc:7341", "--token=typed"), environment::get))
        assertEquals("", Serving.tokenFor(listOf("--remote=pc:7341")) { null })
    }
}
