package dev.kpui.examples.apps

import dev.kpui.examples.apps.maps.Nominatim
import dev.kpui.examples.apps.maps.Transitous
import dev.kpui.examples.apps.weather.Json
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The apps' JSON reader with text that is not JSON. What the route server, the place search and
 * the weather service send comes over a phone's connection, and an answer that was cut off on
 * the way must be "not readable" to the models, which catch that and nothing else.
 */
class JsonTest {
    private val answer = """{"stopTimes":[{"place":{"name":"Wien Hbf \"1\" \u00e4\n","lat":48.185,"lon":1.6e1,"track":null},""" +
        """"realTime":true,"cancelled":false,"alerts":[],"more":{}}],"nextPageCursor":"x"}"""

    @Test
    fun textCutOffAnywhereIsNoJson() {
        assertEquals("Wien Hbf \"1\" ä\n", (((Json.parse(answer) as Map<*, *>)["stopTimes"] as List<*>)[0] as Map<*, *>).let { (it["place"] as Map<*, *>)["name"] })
        for (length in 0 until answer.length) {
            val cut = answer.substring(0, length)
            assertFailsWith<IllegalArgumentException>("cut after $length: $cut") { Json.parse(cut) }
        }
    }

    @Test
    fun aCutOffAnswerIsOneTheModelsExpect() {
        val cut = answer.substring(0, answer.length / 2)
        assertFailsWith<IOException> { Transitous.readDepartures(cut) }
        assertFailsWith<IOException> { Transitous.readTrip(cut) }
        assertFailsWith<IOException> { Transitous.read(cut) }
        assertFailsWith<IOException> { Nominatim.read("[{\"lat\":\"48.2\",\"lon\":") }
    }

    @Test
    fun bracketsWithoutEndDoNotUseUpTheStack() {
        assertFailsWith<IllegalArgumentException> { Json.parse("[".repeat(200_000)) }
        assertFailsWith<IllegalArgumentException> { Json.parse("{\"a\":".repeat(200_000)) }
        // As deep as answers go, and deeper, is read.
        val deep = "[".repeat(100) + "1" + "]".repeat(100)
        assertEquals(deep, Json.write(Json.parse(deep)).replace("1.0", "1"))
    }
}
