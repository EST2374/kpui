package dev.kpui.examples.apps.native

import dev.kpui.SettingsStore
import dev.kpui.examples.apps.maps.MapHttp
import dev.kpui.examples.apps.maps.TileStore
import dev.kpui.examples.apps.maps.VectorTileWriter
import dev.kpui.examples.apps.weather.RadarModel
import dev.kpui.examples.apps.weather.SampleRadar
import dev.kpui.examples.apps.weather.SampleWarnings
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.platform.HttpAnswer
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.kpuiTest
import dev.kpui.native.HeadlessWindow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import platform.posix.mkdir

/** The weather app as a program for Linux has it. */
class WeatherTest {
    // 6 December 2026, noon in Vienna.
    private val now = 1_796_554_800_000L

    @Test
    fun aPlaceIsSearchedAddedAndKeptForWithoutAConnection() = kpuiTest {
        val settings = SettingsStore.inMemory(emptyMap())
        val service = SampleWeather { now }
        val model = WeatherModel(service, settings, clock = { now }, warningService = SampleWarnings { now })
        val host = HeadlessWindow(420, 820, scale = 2f) { WeatherView(model) }
        model.resume()
        host.settle()
        // Nothing is asked before there is a place.
        assertEquals(0, service.fetches)
        picture(host, "weather-first")
        model.search("Graz")
        host.advance(2_000)
        host.settle()
        model.add(model.results.orEmpty().single())
        host.advance(2_000)
        assertTrue(host.shows("Graz"))
        assertEquals(1, service.fetches)
        host.settle()
        picture(host, "weather")
        assertEquals(1, model.warnings.size)
        assertTrue(host.shows("Orange wind warning · 1 more"), "the warning")
        val degrees = model.forecasts.values.single().now.temperature
        model.release()
        host.dispose()

        // The next start, offline, two hours later: the forecast is there, and the app says how old it is.
        service.offline = true
        val later = WeatherModel(service, settings, clock = { now + 2 * 3_600_000 })
        val again = HeadlessWindow(420, 820, scale = 2f) { WeatherView(later) }
        later.resume()
        again.advance(1_000)
        assertTrue(later.offline)
        assertEquals(degrees, later.forecasts.values.single().now.temperature)
        assertTrue(again.shows("Graz"))
        picture(again, "weather-offline")
        later.release()
        again.dispose()
    }

    @Test
    fun theRadarShowsTheRainOnTheMap() = kpuiTest {
        // A map server of one tile, the same everywhere: a lake, a road across it, and a town's name.
        val asked = ArrayList<String>()
        val tile = VectorTileWriter().apply {
            layer("water") { polygon(intArrayOf(400, 500, 1900, 300, 2300, 1500, 900, 2000), mapOf("class" to "lake")) }
            layer("transportation") { line(intArrayOf(-64, 3000, 1800, 2400, 4160, 2700), mapOf("class" to "motorway")) }
            layer("place") { point(3000, 1200, mapOf("class" to "town", "name" to "Testing", "rank" to 5)) }
        }.toByteArray()
        val server = MapHttp { url, _ ->
            asked += url
            if ("/planet/" in url) HttpAnswer(200, tile)
            else HttpAnswer(200, "{\"tiles\":[\"https://tiles.example/planet/{z}/{x}/{y}.pbf\"],\"maxzoom\":14}".encodeToByteArray())
        }
        // A new one each time: from what an earlier run kept, nothing would be asked for.
        val folder = PosixFolder("/tmp/kpui-radar-${Random.nextLong().toULong()}")
        val store = TileStore(folder)
        val radar = RadarModel(SampleRadar { now }, { now }, RadarModel.ground(server, store, ::drawTile, language = "en"))
        val model = WeatherModel(SampleWeather { now }, SettingsStore.inMemory(emptyMap()), clock = { now }, radar = radar)
        // High enough for the way to the radar, which is below the forecast.
        val host = HeadlessWindow(420, 1100, scale = 2f) { WeatherView(model) }
        model.resume()
        model.add(SampleWeather.PLACES[1])
        host.advance(2_000)
        host.settle()
        assertEquals(emptyList(), asked, "the map is not asked for before the radar is opened")
        host.click("open-radar")
        host.settle()
        host.advance(1_000)
        host.settle()
        assertTrue(radar.rain != null, "the rain")
        assertTrue(asked.size > 1, "$asked")
        assertTrue(store.size("79f2c303/tiles.json") != null, "what came is kept")
        repeat(4) { radar.show(it + 1) }
        host.settle()
        picture(host, "weather-radar")
        // The lake is where the tile has it: some of the map is in the water's colour.
        val water = host.pixels.argb.count { it and 0xFFFFFF == 0xC6DDF0 || it and 0xFFFFFF == 0x12293A }
        assertTrue(water > 100, "$water pixels of water")
        assertTrue(host.shows("Rain radar"))
        model.release()
        host.dispose()
        clear(folder)
        folder.delete("")
    }

    private fun clear(folder: PosixFolder, path: String = "") {
        for (entry in folder.list(path).orEmpty()) {
            val inside = if (path.isEmpty()) entry.name else "$path/${entry.name}"
            if (entry.isFolder) clear(folder, inside)
            folder.delete(inside)
        }
    }

    // For looking at, in examples/apps-native/build/apps/.
    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build", 0x1FFu)
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }
}
