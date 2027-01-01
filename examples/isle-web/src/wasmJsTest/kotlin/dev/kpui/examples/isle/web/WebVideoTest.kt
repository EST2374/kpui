package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.gallery.VideoListener
import dev.kpui.examples.apps.gallery.VideoPlayer
import dev.kpui.web.BrowserRenderer
import dev.kpui.web.BrowserWindow
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A video of the user's folder in the page: a real one, played by the browser that runs the test. */
class WebVideoTest {
    private class Heard : VideoListener {
        val events = ArrayList<String>()
        var size: Pair<Int, Int>? = null

        override fun prepared(durationMillis: Long) { events += "prepared ${durationMillis / 100}" }
        override fun sized(width: Int, height: Int) { size = width to height }
        override fun ended() { events += "ended" }
        override fun paused() { events += "paused" }
        override fun played() { events += "played" }
        override fun failed() { events += "failed" }
    }

    private class Stage(private val key: Any) : View() {
        override fun render(): Element = div { sizeFull(); platformView(key) { size(100.px) } }
    }

    private val heard = Heard()

    /** Waits until [wanted] was the last thing heard. */
    private suspend fun hear(wanted: String) {
        repeat(100) {
            if (heard.events.lastOrNull() == wanted) return
            pause(50).await<JsAny?>()
        }
        error("No $wanted: ${heard.events}")
    }

    private suspend fun playing(name: String, content: JsAny, test: suspend (VideoPlayer, BrowserWindow) -> Unit) {
        val files = FolderSource(emptyFolder("video-test").await<JsAny>(), readOnly = false)
        files.add("", name, content)
        makeCanvas("video-test")
        lateinit var player: VideoPlayer
        val key = "video:video-test/$name"
        val host = BrowserWindow.open("video-test", loadFonts("/kpui-page/"), renderer = BrowserRenderer.Cpu) { Stage(key) }
        try {
            val media = FolderMedia(files, SettingsStore.inMemory(), window = { host })
            player = assertNotNull(media.player(media.media().items.single(), heard))
            assertEquals(key, player.key)
            assertNull(host.platformView(key), "the thumbnail shows until there is a picture")
            test(player, host)
            player.release()
            assertNull(host.platformView(key))
        } finally {
            host.close()
            removeCanvas("video-test")
        }
    }

    @Test
    fun aVideoPlaysInThePage() = runTest {
        playing("a.webm", videoBlob(VIDEO)) { player, host ->
            // Asked for before the file is open. Without its sound, as no one has touched this page.
            player.mute(true)
            player.play()
            hear("prepared 10")
            assertEquals(32 to 24, heard.size)
            assertNotNull(host.platformView(player.key))
            hear("ended")
            assertTrue(player.position >= 900, "${player.position}")
            player.seekTo(500, exact = true)
            assertEquals(500, player.position)

            // It pauses and goes on by itself, as with a keyboard's play key; what the app asks for is no news.
            heard.events.clear()
            player.seekTo(0, exact = true)
            player.play()
            pause(200).await<JsAny?>()
            player.pause()
            pause(200).await<JsAny?>()
            assertEquals(emptyList(), heard.events)
            byItself(host.platformView(player.key)!!, true)
            hear("played")
            byItself(host.platformView(player.key)!!, false)
            hear("paused")
        }
    }

    @Test
    fun aVideoTheBrowserRefusesToPlayIsPaused() = runTest {
        playing("a.webm", videoBlob(VIDEO)) { player, host ->
            hear("prepared 10")
            refuse(host.platformView(player.key)!!)
            player.play()
            hear("paused")
        }
    }

    @Test
    fun aVideoThatStartsLaterStartsThere() = runTest {
        playing("a.webm", videoBlob(VIDEO)) { player, _ ->
            player.seekTo(700, exact = true)
            hear("prepared 10")
            assertEquals(700, player.position)
        }
    }

    @Test
    fun whatIsNoVideoFails() = runTest {
        playing("a.mp4", videoBlob("AAAA")) { player, host ->
            player.play()
            hear("failed")
            assertNull(host.platformView(player.key))
        }
    }
}

private fun makeCanvas(id: String) {
    js(
        """{
            const canvas = document.createElement('canvas');
            canvas.id = id;
            canvas.style.cssText = 'display: block; width: 200px; height: 200px;';
            const box = document.createElement('div');
            box.appendChild(canvas);
            document.body.appendChild(box);
        }""",
    )
}

private fun removeCanvas(id: String) { js("document.getElementById(id).parentElement.remove()") }

private fun videoBlob(content: String): JsAny = js("new Blob([Uint8Array.from(atob(content), c => c.charCodeAt(0))])")

private fun byItself(video: JsAny, play: Boolean) { js("{ if (play) video.play(); else video.pause(); }") }

private fun refuse(video: JsAny) { js("video.play = () => Promise.reject(new DOMException('', 'NotAllowedError'))") }

// A second of 32 x 24 pixels, red and then blue, with a tone.
private const val VIDEO =
    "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"
