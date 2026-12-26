package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.weather.DwdRadar
import dev.kpui.examples.apps.weather.GeoBox
import dev.kpui.examples.apps.weather.GeoSphereRadar
import dev.kpui.examples.apps.weather.Place
import dev.kpui.examples.apps.weather.RadarMap
import dev.kpui.examples.apps.weather.RadarModel
import dev.kpui.examples.apps.weather.RadarService
import dev.kpui.examples.apps.weather.SampleRadar
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherScreen
import dev.kpui.examples.apps.weather.WeatherView
import kotlinx.coroutines.Dispatchers
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The weather app's rain radar (APPS-ROADMAP.md, W5): GeoSphere's answers, the rain's outlines, and the page. */
class RadarTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private var now = SampleDates.DEC_6_2026_NOON
    private val radar = SampleRadar { now }
    private val graz = SampleWeather.PLACES[1]
    private val lisbon = SampleWeather.PLACES[4]

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(settings: SettingsStore = SettingsStore.inMemory()): Pair<HeadlessWindow, WeatherModel> {
        val model = WeatherModel(
            SampleWeather { now }, settings, clock = { now },
            radar = RadarModel(radar, { now }, worker = Dispatchers.Unconfined),
        )
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { WeatherView(model, animate = false) }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    // Twice the area an outline goes around, positive one way round and negative the other.
    private fun turned(line: FloatArray): Float {
        var sum = 0f
        val count = line.size / 2
        for (i in 0 until count) {
            val j = (i + 1) % count
            sum += line[i * 2] * line[j * 2 + 1] - line[j * 2] * line[i * 2 + 1]
        }
        return sum
    }

    @Test
    fun outlinesGoAroundTheRainAndItsHoles() {
        // One cell of rain: a small diamond around its middle.
        val one = RadarMap.outlines(floatArrayOf(0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f), 3, 3, 1f).single()
        assertEquals(8, one.size)
        for (i in 0 until 4) assertEquals(0.5f, abs(one[i * 2] - 1.5f) + abs(one[i * 2 + 1] - 1.5f), 1e-5f)

        // A ring: its hole turns the other way.
        val ring = FloatArray(25) { if (it % 5 in 1..3 && it / 5 in 1..3 && it != 12) 2f else 0f }
        val lines = RadarMap.outlines(ring, 5, 5, 1f)
        assertEquals(2, lines.size)
        assertTrue(turned(lines[0]) * turned(lines[1]) < 0, "the hole turns the other way")

        // Rain all over closes along the grid's edge; none has no outline.
        assertEquals(1, RadarMap.outlines(FloatArray(12) { 2f }, 4, 3, 1f).size)
        assertEquals(0, RadarMap.outlines(FloatArray(12), 4, 3, 1f).size)

        // Two cells that touch at a corner: apart when little falls between them, one when much does.
        assertEquals(2, RadarMap.outlines(floatArrayOf(1.5f, 0f, 0f, 1.5f), 2, 2, 1f).size)
        assertEquals(1, RadarMap.outlines(floatArrayOf(5f, 0f, 0f, 5f), 2, 2, 1f).size)
    }

    @Test
    fun scatteredPointsBecomeTheMapsGrid() {
        // Points a kilometre apart on a grid that lies askew; it rains in the eastern half.
        val box = GeoBox(47.0, 15.0, 47.2, 15.3)
        val points = ArrayList<GeoPoint>()
        for (c in 0..23) for (r in 0..23) points.add(GeoPoint(46.99 + r * 0.009 + c * 0.0003, 15.0 + c * 0.0132 - r * 0.0003))
        val map = RadarMap.of(box, points, longArrayOf(0L), listOf(FloatArray(points.size) { if (points[it].longitude > 15.15) 4f else 0f }))
        assertEquals(23, map.columns)
        assertEquals(22, map.rows)
        assertEquals(4f, map.at(GeoPoint(47.1, 15.25), 0), 0.01f)
        assertEquals(0f, map.at(GeoPoint(47.1, 15.05), 0), 0.01f)
        assertEquals(0f, map.at(GeoPoint(48.0, 15.25), 0), "off the map")
        // No gaps between the points: the rain is one area.
        assertEquals(1, map.steps[0].bands[0].size)
    }

    @Test
    fun readsGeoSpheresRadar() {
        // An answer as the service sent it on 2026-12-25, shortened to four cells and three times, with rain put in.
        fun cell(lon: String, lat: String, data: String) =
            "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[$lon,$lat]}," +
                "\"properties\":{\"parameters\":{\"rr\":{\"name\":\"precipitation sum\",\"unit\":\"kg m-2\",\"data\":[$data]}}}}"
        val text = "{\"reference_time\":\"2026-12-25T20:30+00:00\",\"media_type\":\"application/json\",\"type\":\"FeatureCollection\",\"version\":\"v1\"," +
            "\"timestamps\":[\"2026-12-25T20:45+00:00\",\"2026-12-25T21:00+00:00\",\"2026-12-25T21:15+00:00\"],\"features\":[" +
            cell("16.207386016845703", "48.10272216796875", "0.0,0.5,1.0") + "," + cell("16.207881927490234", "48.11171340942383", "0.0,0.5,null") + "," +
            cell("16.220808029174805", "48.10239028930664", "0.0,0.5,1.0") + "," + cell("16.22130584716797", "48.11137771606445", "0.0,0.5,1.0") +
            "],\"datapoints\":12,\"bbox\":[16.2,48.1,16.25,48.13]}"
        val map = GeoSphereRadar.parse(text)
        assertEquals(1_798_231_500_000L, map.times[0], "20:45 UTC")
        assertEquals(900_000L, map.times[1] - map.times[0])
        assertFalse(map.steps[0].wet)
        assertEquals(2f, map.at(GeoPoint(48.107, 16.214), 1), 0.2f, "half a millimetre in a quarter of an hour is two an hour")
        assertTrue(map.steps[2].wet)
        for (bad in listOf("", "{}", "{\"detail\":\"Too many requests\"}", "{\"timestamps\":[],\"features\":[]}")) {
            assertTrue(runCatching { GeoSphereRadar.parse(bad) }.isFailure, bad)
        }
    }

    @Test
    fun readsTheDwdsRadar() {
        // An answer as Bright Sky sent it on 2026-12-26 for 48.14° N, 11.58° E and 2 km around, shortened to three
        // moments, with rain put in: the north at first, then one cell alone, then the west.
        fun moment(time: String, rain: (row: Int, column: Int) -> Int) =
            "{\"timestamp\":\"2026-12-26T$time:00+00:00\",\"source\":\"RADARCOMP::RV::2026-12-26T10:30:00+00:00\",\"precipitation_5\":" +
                (0 until 5).joinToString(",", "[", "]") { row -> (0 until 5).joinToString(",", "[", "]") { rain(row, it).toString() } } + "}"
        val text = "{\"radar\":[" + moment("10:30") { row, _ -> if (row < 2) 50 else 0 } + "," +
            moment("10:35") { row, column -> if (row == 3 && column == 1) 600 else 0 } + "," +
            moment("10:40") { _, column -> if (column < 3) 50 else 0 } + "]," +
            "\"geometry\":{\"type\":\"Polygon\",\"coordinates\":[[11.55058,48.16505],[11.54888,48.12302],[11.61166,48.12186],[11.61342,48.16389]]}," +
            "\"bbox\":[933,667,937,671],\"latlon_position\":{\"x\":1.921,\"y\":2.414}}"
        val map = DwdRadar.parse(text)
        assertEquals(1_798_281_000_000L, map.times[0], "10:30 UTC")
        assertEquals(300_000L, map.times[1] - map.times[0])
        // Half a millimetre in five minutes is six an hour. The rows go from north to south.
        assertEquals(6f, map.at(GeoPoint(48.158, 11.58), 0), 0.6f)
        assertEquals(0f, map.at(GeoPoint(48.127, 11.58), 0), 0.6f)
        assertFalse(map.steps[1].wet, "a kilometre of rain with none around it is no rain")
        // The place asked for lies in the third column, as the answer says, so in the rain; two cells east it is dry.
        assertTrue(map.at(GeoPoint(48.14, 11.58), 2) > 4.5f, "${map.at(GeoPoint(48.14, 11.58), 2)}")
        assertTrue(map.at(GeoPoint(48.14, 11.606), 2) < 1f, "${map.at(GeoPoint(48.14, 11.606), 2)}")
        // GeoJSON would have the corners in a list of rings.
        assertEquals(map.at(GeoPoint(48.14, 11.58), 2), DwdRadar.parse(text.replace("[[11.55058", "[[[11.55058").replace("48.16389]]", "48.16389]]]")).at(GeoPoint(48.14, 11.58), 2))
        for (bad in listOf("", "{}", "{\"radar\":[]}", "{\"radar\":[{\"timestamp\":\"2026-12-26T10:30:00+00:00\",\"precipitation_5\":[[0]]}]}")) {
            assertTrue(runCatching { DwdRadar.parse(bad) }.isFailure, bad)
        }
    }

    @Test
    fun aPlaceIsAskedOfTheServiceOfItsCountry() {
        val munich = Place("Munich", "Bavaria, Germany", 48.14, 11.58)
        assertEquals(
            "https://api.brightsky.dev/radar?lat=48.15&lon=11.6&distance=60000&format=plain&date=2026-12-06T12:00",
            DwdRadar.url(munich, SampleDates.DEC_6_2026_NOON + 4 * 60_000L),
        )
        val dwd = DwdRadar({ "" }, { now })
        val geoSphere = GeoSphereRadar { "" }
        val both = listOf(dwd, geoSphere)
        fun at(latitude: Double, longitude: Double) = RadarService.of(both, Place("", "", latitude, longitude))
        // Both reach Munich and Salzburg; each has the towns of its own country.
        assertEquals(dwd, RadarService.of(both, munich))
        assertEquals(dwd, at(52.52, 13.41), "Berlin")
        assertEquals(dwd, at(48.57, 13.46), "Passau")
        assertEquals(dwd, at(47.49, 11.10), "Garmisch-Partenkirchen")
        assertEquals(dwd, at(47.63, 13.00), "Berchtesgaden")
        assertEquals(geoSphere, at(47.80, 13.04), "Salzburg")
        assertEquals(geoSphere, at(47.50, 9.75), "Bregenz")
        assertEquals(geoSphere, at(47.58, 12.17), "Kufstein")
        assertEquals(geoSphere, RadarService.of(both, graz))
        // Beyond both countries the one that reaches there is asked.
        assertEquals(dwd, at(47.37, 8.54), "Zürich")
        assertEquals(geoSphere, at(46.05, 14.51), "Ljubljana")
        assertEquals(null, RadarService.of(both, lisbon))
        val model = RadarModel(both, { now }, worker = Dispatchers.Unconfined)
        assertTrue(model.covers(munich) && model.covers(graz) && !model.covers(lisbon))
    }

    @Test
    fun asksForTheRegionAndNotForThePlace() {
        assertEquals(
            "https://dataset.api.hub.geosphere.at/v1/grid/forecast/nowcast-v1-15min-1km?parameters=rr&bbox=46.5,14.9,47.6,16.0&output_format=geojson",
            GeoSphereRadar.url(graz),
        )
        // Two places of one town ask for the same map.
        assertEquals(GeoSphereRadar.url(graz), GeoSphereRadar.url(graz.copy(latitude = 47.061, longitude = 15.431)))
        val service = GeoSphereRadar { "" }
        assertTrue(service.covers(graz) && service.covers(Place("Munich", "", 48.14, 11.58)))
        assertFalse(service.covers(lisbon) || service.covers(SampleWeather.PLACES[3]))
        // Near the edge the box ends where the service does.
        assertEquals(8.15, GeoSphereRadar.box(Place("", "", 47.0, 8.4)).west)
    }

    @Test
    fun theRadarOpensFromThePageAndRunsThroughItsTimes() {
        val (window, model) = open()
        model.add(graz)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(0, radar.fetches, "nothing is fetched before the page opens")
        window.renderFrame()
        window.window.scroll(195f, 400f, 0f, 700f)
        window.renderFrame()
        window.click("open-radar")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val shown = model.radar!!
        assertEquals(WeatherScreen.Radar, model.nav.top)
        assertEquals(1, radar.fetches)
        assertEquals(12, shown.rain!!.times.size)
        assertTrue(window.shows("Rain here from 14:00"), window.find { it.text != null }.map { it.text }.toString())
        assertTrue(window.shows("13:15"))

        // Play: one time after the other, and it ends by itself at the last.
        window.click("radar-play")
        assertTrue(shown.playing)
        window.advance(RadarModel.STEP_MILLIS * 2 + 50)
        assertEquals(2, shown.step)
        window.advance(RadarModel.STEP_MILLIS * 12)
        assertEquals(11, shown.step)
        assertFalse(shown.playing)
        window.click("radar-play")
        assertEquals(0, shown.step, "once more from the start")
        window.advance(RadarModel.STEP_MILLIS + 50)
        model.pause()
        window.advance(RadarModel.STEP_MILLIS * 3)
        assertEquals(1, shown.step, "nothing runs on behind the app")

        // A drag moves the map, not past the rain's edge, and the button goes back.
        assertFalse(shown.moved)
        window.drag(200f, 300f, 60f, 300f)
        window.advance(0)
        assertTrue(shown.moved)
        window.click("radar-center")
        assertFalse(shown.moved)
        shown.panBy(-9_000f, 0f)
        val rain = shown.rain!!
        assertEquals(rain.left + rain.columns * rain.cell, shown.camera.x, 1e-9)

        // Back, and in again: the same radar for ten minutes, then a new one.
        window.click("radar-back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(WeatherScreen.Home, model.nav.top)
        model.openRadar()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(1, radar.fetches)
        now += 11 * 60_000
        model.resume()
        window.advance(0)
        assertEquals(2, radar.fetches)
    }

    @Test
    fun aRadarThatDoesNotComeSaysSoAndCanBeTriedAgain() {
        val (window, model) = open()
        model.add(graz)
        window.advance(0)
        radar.offline = true
        model.openRadar()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("The radar could not be loaded."))
        radar.offline = false
        radar.dry = true
        window.click("radar-retry")
        window.advance(0)
        assertTrue(window.shows("No rain here until 16:00"), window.find { it.text != null }.map { it.text }.toString())
        assertTrue(window.shows("No rain on the map"))
    }

    @Test
    fun placesOutsideTheRadarHaveNone() {
        val (window, model) = open()
        model.add(lisbon)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse(model.hasRadar)
        assertEquals(emptyList(), window.find { it.key == "open-radar" })
        model.openRadar()
        assertEquals(WeatherScreen.Home, model.nav.top)
    }

    @Test
    fun theRadarIsThereAgainAfterAndroidDroppedTheApp() {
        val settings = SettingsStore.inMemory()
        val (first, model) = open(settings)
        model.add(graz)
        model.openRadar()
        first.advance(Nav.SLIDE_MILLIS.toLong())
        val kept = SavedState().also { model.stateSaver().save(it) }
        first.dispose()
        val (window, again) = open(settings)
        again.stateSaver().restore(kept)
        again.resume()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(WeatherScreen.Radar, again.nav.top)
        assertTrue(window.shows("Rain here from 14:00"))
    }
}
