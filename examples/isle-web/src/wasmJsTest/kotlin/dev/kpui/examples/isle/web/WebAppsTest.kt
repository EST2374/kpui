package dev.kpui.examples.isle.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebAppsTest {
    /** Every app has an address of its own (`?app=`), which the launchers' names do not take. */
    @Test
    fun everyAppHasItsOwnAddress() {
        val ids = webApps.map { it.entry.id } + listOf("isle", "launcher")
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { id -> id.all { it in 'a'..'z' } }, "$ids")
    }

    /** Each one is made without the others, as its own page makes it. */
    @Test
    fun everyAppStarts() {
        val host = WebHost("", sampleWeather = true) { error("Nothing is asked of the window while an app is made") }
        val failed = webApps.mapNotNull { app -> runCatching { app.start(host) }.exceptionOrNull()?.let { "${app.entry.id}: $it" } }
        assertEquals(emptyList(), failed)
    }
}
