package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.maps.MapPlace
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.PlaceKind
import dev.kpui.examples.apps.maps.RouteEnd
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.Transitous
import dev.kpui.examples.apps.maps.TravelMode
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Maps on a phone held sideways (see [HeldSidewaysTest] for its measures): what belongs to the
 * map stands beside it instead of along its bottom, and under a keyboard a field and what it
 * finds stand side by side.
 */
class MapsSidewaysTest {
    private val pixel = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==",
    )
    private val model = MapsModel(
        SampleMapServer { pixel }, null, SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0")), null, null,
        clock = { Instant.parse("2026-12-21T07:45:00Z").toEpochMilli() }, language = "en", zone = ZoneId.of("Europe/Vienna"),
    )
    private lateinit var window: HeadlessWindow
    private val page = Rect(32f, 28f, 780f - 32f - 48f, 360f - 28f)

    private val museum = SampleTown.places.first { it.name == "Canvas Museum" }
    private val harbour = SampleTown.places.first { it.name == "Harbour" }

    @BeforeTest
    fun start() {
        Kpui.images.clear()
        keyboard(0f)
        window = HeadlessWindow(780, 360, clock = VirtualClock()) { MapsView(model) }
        settle()
    }

    @AfterTest
    fun reset() {
        window.dispose()
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
    }

    private fun keyboard(height: Float) {
        SystemAppearance.safeArea = Edges(28f, 48f, height, 32f)
        SystemAppearance.keyboardHeight = height
    }

    private fun settle() {
        repeat(3) {
            window.advance(Transitous.GAP_MILLIS + 300)
            window.renderFrame()
        }
    }

    private fun press(key: String) {
        window.click(key)
        settle()
    }

    /** That all of the element [key] is seen, no lower than [bottom]; answers where. */
    private fun whole(key: String, bottom: Float = page.bottom): Rect {
        val found = window.find { it.key == key }.firstOrNull { it.isVisible } ?: error("$key is not shown")
        assertEquals(found.bounds.height, found.visibleBounds.height, 0.5f, "$key is cut off")
        assertEquals(found.bounds.width, found.visibleBounds.width, 0.5f, "$key is cut off")
        val b = found.bounds
        assertTrue(b.left >= page.left && b.right <= page.right && b.top >= page.top && b.bottom <= bottom + 0.5f, "$key at $b")
        return b
    }

    private fun route() {
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, museum)
        settle()
    }

    @Test
    fun theRoutesStandBesideTheMapWithTheirEndsAndTheTime() {
        route()
        for (key in listOf("route-from", "route-to", "route-swap", "route-time")) whole(key)
        for (mode in TravelMode.entries) whole("travel-${mode.name.lowercase()}")
        val first = window.find { it.key == "route-0" }.single()
        assertTrue(first.visibleBounds.height > 24f, "$first")
        assertTrue(first.bounds.right < page.center.x + 20f, "$first")
        // The route is in the part of the map that is free, between the column and the buttons.
        val zoom = whole("zoom-in")
        for (stop in model.directions.options[0].legs.flatMap { it.path }) {
            val x = page.center.x + model.camera.screenX(stop)
            val y = page.center.y + model.camera.screenY(stop)
            assertTrue(x > first.bounds.right && x < zoom.left && y > page.top && y < page.bottom, "$x $y")
        }

        // Its steps have the whole column, and its header leads back.
        press("route-0")
        whole("route-start")
        assertTrue(window.find { it.key == "route-ends" && it.isVisible }.isEmpty())
        press("route-back")
        whole("route-from")
    }

    @Test
    fun aJourneyStandsBesideTheMap() {
        route()
        model.directions.choose(0)
        model.directions.startJourney()
        settle()
        assertTrue(whole("journey-end").right < page.center.x)
        whole("zoom-in")
    }

    @Test
    fun aStopsDeparturesStandBesideIt() {
        model.choose(MapPlace("Town Hall", "Stop", SampleTown.point(0.0, 0.0), kind = PlaceKind.Stop))
        settle()
        val button = whole("place-directions")
        assertTrue(button.right < page.center.x)
        assertTrue(window.boundsOf("departures").height >= 100f)
        // The stop is in the middle of the map beside the card.
        val x = page.center.x + model.camera.screenX(SampleTown.point(0.0, 0.0))
        assertTrue(x > button.right + 40f && x < page.right - 64f, "$x")
        assertTrue(abs(model.camera.screenY(SampleTown.point(0.0, 0.0))) < 1f)
    }

    @Test
    fun aSearchShowsItsPlacesBesideTheKeyboardsField() {
        press("search-field")
        keyboard(216f)
        settle()
        window.window.textInput("isl")
        settle()
        val field = whole("search-field", page.bottom - 216f)
        val rows = window.find { it.key.toString().startsWith("result-") && it.visibleBounds.height > 40f && it.isVisible }
        assertTrue(rows.size >= 2, "$rows")
        assertTrue(rows.all { it.bounds.left > field.right && it.visibleBounds.bottom <= page.bottom - 216f }, "$rows")
        window.click(rows[1].bounds.center.x, rows[1].visibleBounds.center.y)
        keyboard(0f)
        settle()
        assertTrue(model.place != null)
        whole("search-field")
        whole("directions-open")
    }

    @Test
    fun anEndOfARouteIsTypedWithItsSuggestionsInSight() {
        press("directions-open")
        press("route-to")
        keyboard(216f)
        settle()
        window.window.textInput("mus")
        settle()
        // The field kept the focus while the other one made room.
        assertEquals("mus", model.directions.typed(RouteEnd.To))
        val field = whole("route-to", page.bottom - 216f)
        assertTrue(window.find { it.key == "route-from" && it.isVisible }.isEmpty())
        val hit = window.find { it.text == "Canvas Museum" && it.isVisible }.first()
        assertTrue(hit.bounds.left > field.right && hit.bounds.bottom <= page.bottom - 216f, "$hit")
        window.click(hit.bounds.center.x, hit.bounds.center.y)
        keyboard(0f)
        settle()
        assertEquals("Canvas Museum", model.directions.to?.name)
        whole("route-from")
    }
}
