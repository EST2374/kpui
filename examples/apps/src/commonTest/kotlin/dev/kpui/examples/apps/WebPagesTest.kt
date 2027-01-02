package dev.kpui.examples.apps

import dev.kpui.examples.apps.links.WebAnswer
import dev.kpui.examples.apps.links.pageAbout
import dev.kpui.examples.apps.links.resolve
import dev.kpui.examples.apps.links.secure
import dev.kpui.examples.apps.links.textOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * What a link's preview reads of a page, on every system the apps are built for: the JVM, Linux
 * without one and a browser. The encodings are each system's own.
 */
class WebPagesTest {
    // "Größe" as Western European pages of before UTF-8 wrote it.
    private fun old(before: String) = before.encodeToByteArray() + byteArrayOf(0x47, 0x72, 0xF6.toByte(), 0xDF.toByte(), 0x65) + "</title>".encodeToByteArray()

    @Test
    fun aPageIsReadInTheEncodingItNames() {
        // The server names it, the page's head names it, or nobody does and it is UTF-8.
        assertEquals("<title>Größe</title>", textOf(WebAnswer(200, "text/html; charset=ISO-8859-1", null, old("<title>"))))
        assertEquals("Größe", pageAbout(textOf(WebAnswer(200, "text/html", null, old("<meta charset=windows-1252><title>"))))?.title)
        assertEquals("Größe", pageAbout(textOf(WebAnswer(200, "text/html", null, "<title>Größe</title>".encodeToByteArray())))?.title)
        // A name no system knows is no reason to show nothing.
        assertEquals("<title>Ok</title>", textOf(WebAnswer(200, "text/html; charset=x-made-up", null, "<title>Ok</title>".encodeToByteArray())))
    }

    @Test
    fun addressesAreResolvedAndOnlyTheWebsAreFollowed() {
        assertEquals("https://a.example/x/pic.png", resolve("https://a.example/x/y?q=/1", "pic.png"))
        assertEquals("https://a.example/pic.png", resolve("https://a.example", "pic.png"))
        assertEquals("https://a.example/x?p=2", resolve("https://a.example/x?p=1", "?p=2"))
        assertEquals("https://b.example/z", resolve("https://a.example/x", "//b.example/z"))
        assertEquals("https://a.example/x", secure("http://a.example/x"))
        assertEquals("https://a.example/x", secure("HTTPS://a.example/x"))
        assertNull(secure("file:///etc/hosts"))
        assertNull(secure("intent://scan/#Intent;end"))
        assertNull(secure("https://"))
    }
}
