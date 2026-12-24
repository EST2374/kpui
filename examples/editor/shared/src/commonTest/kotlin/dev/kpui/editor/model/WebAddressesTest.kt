package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class WebAddressesTest {
    private fun found(line: String): List<String> = WebAddresses.find(line).onEach { assertEquals(it.url, line.substring(it.start, it.end)) }.map { it.url }

    @Test
    fun whatProgramsPrint() {
        assertEquals(listOf("http://localhost:5173/"), found("  ➜  Local:   http://localhost:5173/"))
        assertEquals(listOf("http://127.0.0.1:8000/?token=a1&b=%20c#top"), found("Serving at http://127.0.0.1:8000/?token=a1&b=%20c#top"))
        assertEquals(listOf("https://github.com/me/shop/pull/new/feat/cart"), found("remote:      https://github.com/me/shop/pull/new/feat/cart        "))
        assertEquals(listOf("http://a.test", "HTTPS://B.test/x"), found("http://a.test, HTTPS://B.test/x"))
        assertEquals(listOf("http://[::1]:3000"), found("on http://[::1]:3000."))
    }

    @Test
    fun whatStandsAroundAnAddressIsNotPartOfIt() {
        assertEquals(listOf("https://kpui.dev/docs"), found("See https://kpui.dev/docs."))
        assertEquals(listOf("https://kpui.dev/docs"), found("(see https://kpui.dev/docs)."))
        assertEquals(listOf("https://kpui.dev/docs"), found("<a href=\"https://kpui.dev/docs\">"))
        assertEquals(listOf("https://kpui.dev"), found("[docs](https://kpui.dev)"))
        assertEquals(listOf("https://kpui.dev"), found("│ https://kpui.dev│"))
        // A bracket that the address opened itself belongs to it.
        assertEquals(listOf("https://en.wikipedia.org/wiki/Kotlin_(language)"), found("(https://en.wikipedia.org/wiki/Kotlin_(language))"))
    }

    @Test
    fun whatIsNoWebAddress() {
        assertEquals(emptyList(), found("file:///work/App.kt:3 ftp://a.test/x git@github.com:me/shop.git"))
        assertEquals(emptyList(), found("it starts with https:// or http://."))
        assertEquals(emptyList(), found("xhttp://a.test"))
        assertEquals(emptyList(), found(""))
    }

    @Test
    fun aLongLineIsLookedThroughInTime() {
        assertEquals(1, found("http://a" + ")".repeat(20_000)).size)
        assertEquals(5_000, found("http://a.b ".repeat(5_000)).size)
    }
}
