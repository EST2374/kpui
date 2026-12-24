package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.links.LinkHttp
import dev.kpui.examples.apps.links.PageAbout
import dev.kpui.examples.apps.links.WebAnswer
import dev.kpui.examples.apps.links.WebLinks
import dev.kpui.examples.apps.links.isPublic
import dev.kpui.examples.apps.links.pageAbout
import dev.kpui.examples.apps.links.resolve
import dev.kpui.examples.apps.links.written
import dev.kpui.examples.apps.messages.LinkPreview
import dev.kpui.examples.apps.messages.LinkReader
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.TextTarget
import dev.kpui.examples.apps.messages.hostOf
import dev.kpui.examples.apps.messages.linksIn
import dev.kpui.examples.apps.messages.siteOf
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.InetAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The links in messages (S1): finding them in a text, reading a page's preview, and the chip and card under a message. */
class MessagesLinksTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
        host = null
    }

    // -----------------------------------------------------------------------------------------
    // Finding them
    // -----------------------------------------------------------------------------------------

    @Test
    fun linksAreFoundWithoutTheSentenceAroundThem() {
        fun found(text: String) = linksIn(text).map { text.substring(it.start, it.end) to it.address }
        fun same(text: String, vararg links: String) = assertEquals(links.toList(), linksIn(text).map { it.address }, text)

        same("Look: https://example.com/a?b=c&d=e#f", "https://example.com/a?b=c&d=e#f")
        same("(see https://example.com/a).", "https://example.com/a")
        same("https://de.wikipedia.org/wiki/Graz_(Begriffsklärung), or not?", "https://de.wikipedia.org/wiki/Graz_(Begriffsklärung)")
        same("HTTP://EXAMPLE.COM!", "HTTP://EXAMPLE.COM")
        same("two: https://a.example/1 https://b.example/2", "https://a.example/1", "https://b.example/2")
        same("„https://example.com/x“", "https://example.com/x")
        assertEquals(listOf("www.example.com" to "https://www.example.com"), found("Go to www.example.com."))
        assertEquals(listOf("dhl.de/abc123" to "https://dhl.de/abc123"), found("Ihr Paket: dhl.de/abc123"))
        assertEquals(listOf("müller.example/x" to "https://müller.example/x"), found("müller.example/x"))
    }

    @Test
    fun whatOnlyLooksLikeALinkIsText() {
        for (text in listOf(
            "Bis morgen.Dann reden wir", "1.5/2 Liter", "z.B./usw", "anna@example.com/x", "example.com", "https://", "https://localhost/x",
            "https://.com", "www.", "12.10./13.10.", "und/oder", "no dots here", "http://a..b/c",
        )) assertEquals(emptyList(), linksIn(text), text)
    }

    @Test
    fun theHostIsWhereALinkLeadsAndNotWhatItSays() {
        assertEquals("evil.example", hostOf("https://bank.at@evil.example/login"))
        assertEquals("evil.example", hostOf("https://evil.example\\@bank.at/"))
        assertEquals("example.com", siteOf("https://www.Example.com:8443/x"))
        // A character that turns the writing around cannot make a link read as another.
        assertEquals("https://example.com/a", linksIn("https://example.com/a\u202Egpj.exe").single().address)
    }

    // -----------------------------------------------------------------------------------------
    // Reading a page
    // -----------------------------------------------------------------------------------------

    @Test
    fun aPageSaysWhatItIs() {
        val page = """
            <!doctype html><HTML><head><meta charset="utf-8"><title>The page &mdash; a site</title>
            <meta name="description" content="Its own words">
            <meta property=og:title content='Caf&eacute; &amp; Kuchen &#x1F382;' />
            <META content="Two
               lines" property="og:description"><meta property="og:image" content="/pic.png?a=1&amp;b=2">
            </head><body><meta property="og:title" content="not this one"></body>
        """.trimIndent()
        assertEquals(PageAbout("Café & Kuchen 🎂", "Two lines", "/pic.png?a=1&b=2"), pageAbout(page))
        assertEquals(PageAbout("Just a title", "", null), pageAbout("<title>\n Just a  title </title>"))
        assertEquals(PageAbout("a > b", "", null), pageAbout("<meta name=x content='>'><meta property='og:title' content='a > b'>"))
        assertNull(pageAbout("<html><body>Nothing said</body></html>"))
        assertNull(pageAbout("<title>"))
        assertNull(pageAbout("<meta property='og:title' content='"))
        assertEquals("a".repeat(160) + "…", pageAbout("<title>${"a".repeat(5000)}</title>")?.title)
        // A name ends within ten characters or is none, however far away the next semicolon is.
        assertEquals(PageAbout("&; & &amp &abcdefghij; <", "", null), pageAbout("<title>&; &amp; &amp &abcdefghij; &lt;</title>"))
        assertEquals("&".repeat(160) + "…", pageAbout("<title>${"&".repeat(200_000)}</title>")?.title)
    }

    // The addresses asked for, in their order, and what each answers.
    private class Web(vararg val answers: Pair<String, WebAnswer>) : LinkHttp {
        val asked = ArrayList<String>()
        override suspend fun get(address: String): WebAnswer {
            asked.add(address)
            return answers.firstOrNull { it.first == address }?.second ?: throw IOException("nobody at $address")
        }
    }

    private fun html(body: String, type: String = "text/html; charset=utf-8", charset: java.nio.charset.Charset = Charsets.UTF_8) =
        WebAnswer(200, type, null, body.toByteArray(charset))

    private fun to(address: String) = WebAnswer(302, "", address, ByteArray(0))
    private val picture = Image(200, 100, Any())
    private fun read(web: Web, address: String) = runBlocking { WebLinks(web, { if (it.size == 3) picture else null }, {}).read(address) }

    @Test
    fun aShortLinkIsFollowedToItsPageOverHttps() {
        val web = Web(
            "https://sho.rt/x" to to("http://shop.example/item"),
            "https://shop.example/item" to html("<title>A lamp</title><meta property='og:image' content='img/lamp.jpg'>"),
            "https://shop.example/img/lamp.jpg" to WebAnswer(200, "image/jpeg", null, ByteArray(3)),
        )
        val preview = assertNotNull(read(web, "http://sho.rt/x"))
        assertEquals("A lamp", preview.title)
        assertEquals("shop.example", preview.site, "where it leads, not what the message said")
        assertEquals("https://shop.example/item", preview.address)
        assertEquals(picture, preview.picture)
        assertTrue(web.asked.all { it.startsWith("https://") })
        assertEquals(3, web.asked.size)
    }

    @Test
    fun whatIsNoPageHasNoPreview() {
        val web = Web(
            "https://a.example/pdf" to WebAnswer(200, "application/pdf", null, ByteArray(0)),
            "https://a.example/gone" to WebAnswer(404, "text/html", null, ByteArray(0)),
            "https://a.example/circle" to to("/circle"),
            "https://a.example/app" to to("intent://scan/#Intent;end"),
            "https://a.example/file" to to("file:///etc/hosts"),
            "https://a.example/busy" to WebAnswer(503, "text/html", null, ByteArray(0)),
            "https://a.example/photo" to WebAnswer(200, "image/png", null, ByteArray(3)),
            "https://a.example/bare" to html("<title>Bare</title><meta property='og:image' content='https://b.example/missing.png'>"),
            "https://a.example/old" to html("<title>Größe</title>", "text/html; charset=ISO-8859-1", Charsets.ISO_8859_1),
            "https://a.example/older" to html("<meta charset=windows-1252><title>Größe</title>", "text/html", Charsets.ISO_8859_1),
        )
        for (path in listOf("pdf", "gone", "circle", "app", "file")) assertNull(read(web, "https://a.example/$path"), path)
        assertFailsWith<IOException> { read(web, "https://a.example/busy") }
        assertFailsWith<IOException> { read(web, "https://offline.example/") }
        assertEquals(picture, read(web, "https://a.example/photo")?.picture)
        assertEquals("Bare", read(web, "https://a.example/bare")?.title, "a page without its picture is still one")
        assertNull(read(web, "https://a.example/bare")?.picture)
        assertEquals("Größe", read(web, "https://a.example/old")?.title)
        assertEquals("Größe", read(web, "https://a.example/older")?.title)
    }

    @Test
    fun addressesAreResolvedAndWritten() {
        assertEquals("https://a.example/x/pic.png", resolve("https://a.example/x/y?q=/1", "pic.png"))
        assertEquals("https://a.example/pic.png", resolve("https://a.example", "pic.png"))
        assertEquals("https://a.example/x?p=2", resolve("https://a.example/x?p=1", "?p=2"))
        assertEquals("https://b.example/z", resolve("https://a.example/x", "//b.example/z"))
        assertEquals("https://xn--mller-kva.example/stra%C3%9Fe?a=%20%7C", written("https://müller.example/straße?a= |#top"))
        assertEquals("https://evil.example:8443/x%41", written("https://bank.at@evil.example:8443/x%41"))
    }

    @Test
    fun aMessageDoesNotMakeThePhoneTalkToItsOwnNetwork() {
        for (own in listOf("127.0.0.1", "10.1.2.3", "192.168.0.1", "172.16.0.1", "169.254.1.1", "100.64.0.1", "0.0.0.0", "::1", "fe80::1", "fd00::1"))
            assertFalse(isPublic(InetAddress.getByName(own)), own)
        for (out in listOf("93.184.216.34", "100.128.0.1", "2606:4700::1111")) assertTrue(isPublic(InetAddress.getByName(out)), out)
    }

    // -----------------------------------------------------------------------------------------
    // On the screen
    // -----------------------------------------------------------------------------------------

    private class Links : LinkReader {
        val opened = ArrayList<String>()
        val targets = ArrayList<TextTarget>()
        val read = ArrayList<String>()
        var answer: () -> LinkPreview? = { LinkPreview("https://lake.example/weather", "Weather at the lake", "Sunny, 24 degrees") }
        override fun open(target: TextTarget) {
            targets.add(target)
            if (target is TextTarget.Web) opened.add(target.address)
        }
        override suspend fun read(address: String): LinkPreview? {
            read.add(address)
            return answer()
        }
    }

    private fun open(links: LinkReader?, spam: Boolean = false, text: String = "See https://sho.rt/lake for Sunday"): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val store = SampleMessages()
        store.receive(4, Message("l1", listOf(MessagePart.Text(text)), SampleDates.DEC_6_2026_NOON - 1000, outgoing = false))
        if (spam) store.spamThreads += 4L
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, SampleDates(), links = links)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        host = window
        model.resume()
        window.advance(0)
        model.openConversation(model.conversationOf(4)!!)
        // Past the screen's slide in.
        window.advance(1000)
        window.renderFrame()
        return window to model
    }

    private fun HeadlessWindow.settle() = repeat(3) {
        advance(16)
        renderFrame()
    }

    @Test
    fun aPreviewIsLoadedOnlyWhenAskedFor() {
        val links = Links()
        val (window, _) = open(links)
        assertTrue(window.window.shows("Preview of sho.rt"))
        assertEquals(emptyList(), links.read, "showing a message asks nobody")

        window.window.click("preview-l1")
        window.settle()
        assertEquals(listOf("https://sho.rt/lake"), links.read)
        assertTrue(window.window.shows("Weather at the lake"))
        assertTrue(window.window.shows("Sunny, 24 degrees"))
        assertTrue(window.window.shows("lake.example"), "the site at the end of the short link")
        assertFalse(window.window.shows("Preview of sho.rt"))
        assertEquals(emptyList(), links.opened)

        window.window.click("preview-card-l1")
        assertEquals(listOf("https://lake.example/weather"), links.opened)
    }

    @Test
    fun aTapOnTheLinkOpensItAndHoldingItChoosesTheMessage() {
        val links = Links()
        val (window, model) = open(links)
        window.window.click("link-l1-4")
        assertEquals(listOf("https://sho.rt/lake"), links.opened)
        assertEquals(emptyList(), links.read)
        assertNull(model.chosen)

        // A finger held on it: the message's sheet, and the link stays closed.
        val box = window.window.boundsOf("link-l1-4")
        val x = box.x + box.width / 2f
        val y = box.y + box.height / 2f
        window.window.touchDown(0, x, y, window.timeNanos / 1_000_000)
        window.advance(TouchSettings().longPressMillis + 100)
        window.renderFrame()
        window.window.touchUp(0, x, y, window.timeNanos / 1_000_000)
        window.settle()
        assertEquals("l1", model.chosen?.id)
        assertEquals(1, links.opened.size)
    }

    @Test
    fun withoutAnAnswerATapTriesAgain() {
        val links = Links()
        links.answer = { throw IOException("offline") }
        val (window, _) = open(links)
        window.window.click("preview-l1")
        window.settle()
        assertTrue(window.window.shows("Couldn't load · Try again"))
        links.answer = { null }
        window.window.click("preview-l1")
        window.settle()
        assertEquals(2, links.read.size)
        assertTrue(window.window.shows("No preview for sho.rt"))
    }

    @Test
    fun spamHasNoLinks() {
        val links = Links()
        val (window, _) = open(links, spam = true)
        assertTrue(window.window.shows("See https://sho.rt/lake for Sunday"))
        assertFalse(window.window.shows("Preview of sho.rt"))
        assertTrue(window.window.find { it.key == "link-l1-4" }.isEmpty())
    }

    @Test
    fun withoutAReaderLinksAreText() {
        val (window, _) = open(null)
        assertTrue(window.window.shows("See https://sho.rt/lake for Sunday"))
        assertFalse(window.window.shows("Preview of sho.rt"))
    }

    @Test
    fun whatElseIsTappableGoesToItsAppAndHasNoPreview() {
        val links = Links()
        val text = "Tomorrow at 7 pm, Herrengasse 16. Call 0664 1234567 or write to anna@example.com"
        val (window, _) = open(links, text = text)
        for (at in listOf(0, 18, 39, 64)) window.window.click("link-l1-$at")
        val day = SampleDates.DEC_6_2026_NOON / SampleDates.DAY + 1
        assertEquals(
            listOf(
                TextTarget.Event(day, 19 * 60, null, null, text, text, "Herrengasse 16"),
                TextTarget.Place("Herrengasse 16"), TextTarget.Phone("06641234567"), TextTarget.Email("anna@example.com"),
            ),
            links.targets,
        )
        assertTrue(window.window.find { it.key == "preview-l1" }.isEmpty())
    }

    @Test
    fun spamHasNothingToTap() {
        val (window, _) = open(Links(), spam = true, text = "You won! Call 0664 1234567")
        assertTrue(window.window.find { it.key == "link-l1-14" }.isEmpty())
    }
}
