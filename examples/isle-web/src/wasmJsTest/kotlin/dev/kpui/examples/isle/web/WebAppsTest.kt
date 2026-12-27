package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.Insults
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebAppsTest {
    /** Every app has an address of its own (`?app=`), which the launchers' names do not take. */
    @Test
    fun everyAppHasItsOwnAddress() {
        val ids = webApps.map { it.entry.id } + editorEntry.id + listOf("isle", "launcher")
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { id -> id.all { it in 'a'..'z' } }, "$ids")
    }

    @Test
    fun theEditorIsThePageBesideThisOne() {
        assertEquals("https://example.org/kpui/editor/", editorAddress("https://example.org/kpui/try/?app=notes#top"))
        assertEquals("http://localhost:8080/editor/?webgl=", editorAddress("http://localhost:8080/try/index.html?sample&webgl"))
    }

    /** Each one is made without the others, as its own page makes it. */
    @Test
    fun everyAppStarts() {
        val host = WebHost("", sample = true) { error("Nothing is asked of the window while an app is made") }
        val failed = webApps.mapNotNull { app -> runCatching { app.start(host) }.exceptionOrNull()?.let { "${app.entry.id}: $it" } }
        assertEquals(emptyList(), failed)
    }

    /** The feedback form's words are looked for with patterns, which Kotlin reads by itself in a browser. */
    @Test
    fun insultsAreFoundInTheBrowserToo() {
        for (text in listOf("So ein Idiot hat das gebaut", "1diot", "I d i o t", "Schei\u00dfe", "f*ck", "fuuuck", "Idi\u200Bot", "Halt's Maul", "k1ll yours3lf", "ich werde dich k1llen"))
            assertEquals(1, Insults.find(text).size, "$text -> ${Insults.find(text)}")
        for (text in listOf("Die App ist dumm und nervt", "Der Barsch", "A B C D E", "**wichtig**")) assertEquals(emptyList(), Insults.find(text), text)
    }
}
