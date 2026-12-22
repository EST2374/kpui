package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.Journey
import dev.kpui.examples.apps.maps.MapFix
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsPlatform
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.RouteEnd
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.Transitous
import dev.kpui.examples.apps.maps.mapsThemes
import dev.kpui.examples.apps.weather.Json
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Travelling a route in the maps app (W8, "Start" on a route's details): a fake phone reports
 * places along the island's route from the Central Station to the harbour, and the journey's
 * card follows it leg by leg; "Next" moves on by hand, "End" and the back key leave; the screen
 * stays on meanwhile; a route with live data is asked for again once a minute. And the map's
 * buttons on a phone's short screen, which must not lie under the directions' card.
 */
class MapsJourneyTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    private val pixel = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==",
    )

    private val vienna: ZoneId = ZoneId.of("Europe/Vienna")

    // Monday, 21 December 2026, 21:00 in Vienna.
    private var now = Instant.parse("2026-12-21T20:00:00Z").toEpochMilli()

    @BeforeTest
    fun start() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        Kpui.images.clear()
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Phone : MapsPlatform {
        var onFix: ((MapFix) -> Unit)? = null

        override fun follow(onFix: (MapFix) -> Unit): AutoCloseable {
            this.onFix = onFix
            return AutoCloseable { this.onFix = null }
        }

        /** The phone says it is at [point]. */
        fun at(point: GeoPoint, bearing: Float? = null) {
            onFix?.invoke(MapFix(point, 10f, bearing))
        }

        override fun open(link: String) = true
    }

    private class Allowing : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A {
            request as PermissionRequest
            return PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A
        }

        override suspend fun openSettings() {}
    }

    private class Opened(val window: HeadlessWindow, val model: MapsModel, val server: SampleMapServer)

    private fun settings() = SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0"))

    private fun open(
        phone: Phone?,
        width: Int = 390,
        height: Int = 800,
        settings: SettingsStore = settings(),
        server: SampleMapServer = SampleMapServer { pixel },
    ): Opened {
        // A model that takes up a kept journey waits from its first moment on: the window's
        // clock is the one it has to wait by.
        val time = VirtualClock()
        Kpui.uiDispatcher = time
        val model = MapsModel(server, null, settings, phone, phone?.let { Allowing() }, clock = { now }, language = "en", zone = vienna)
        val view = MapsView(model, mapsThemes(ThemeMode.Light))
        host?.dispose()
        val window = HeadlessWindow(width, height, clock = time) { view }
        host = window
        window.settle()
        return Opened(window, model, server)
    }

    private fun HeadlessWindow.settle() {
        repeat(3) {
            advance(0)
            renderFrame()
        }
        advance(MOTION)
        renderFrame()
    }

    private fun HeadlessWindow.answered() {
        advance(Transitous.GAP_MILLIS + 300)
        renderFrame()
        settle()
    }

    // What the window shows, line by line, for a failure's message.
    private fun HeadlessWindow.text(): String = find { it.isVisible && it.text != null }.joinToString(" | ") { it.text!! }

    private val station get() = SampleTown.places.first { it.name == "Central Station" }
    private val harbour get() = SampleTown.places.first { it.name == "Harbour" }

    private fun clock(millis: Long): String = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(millis).atZone(vienna))

    // From the Central Station to the harbour, the first route in detail, and "Start".
    private fun Opened.travel() {
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, station)
        window.answered()
        window.click("route-0")
        window.settle()
        window.clickText("Start")
        window.settle()
    }

    @Test
    fun theJourneyFollowsThePhoneFromLegToLeg() {
        val phone = Phone()
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        assertTrue(journey.active)
        assertTrue(window.screenKeptOn, "the screen stays on")
        val route = assertNotNull(journey.route)
        val walk = route.legs[0]
        val tram = route.legs[1]
        val bus = route.legs[3]
        // The directions' panels give way to the journey's card and bar.
        assertTrue(window.find { it.key == "routes-sheet" }.isEmpty())
        assertTrue(window.shows("Walk to ${walk.to.name}"), window.text())
        assertTrue(window.shows("at ${clock(tram.start)}"), "when the tram leaves")
        assertTrue(window.shows("+3"), "and how late")
        assertTrue(window.shows("Arrive ${clock(route.end)}"), window.text())
        assertTrue(window.shows("step 1 of 5"), window.text())

        // The phone says where it is: the map follows it, close in, in the part the card and
        // the bar leave free.
        val start = SampleTown.point(-900.0, 250.0)
        phone.at(start, bearing = 180f)
        window.settle()
        assertEquals(MapsModel.JOURNEY_ZOOM, model.camera.zoom)
        assertTrue(abs(model.camera.offsetX(start)) < 1f, "x ${model.camera.offsetX(start)} y ${model.camera.offsetY(start)} following ${model.following} fix ${model.fix?.point} locating ${model.locating}")
        assertTrue(model.camera.offsetY(start) > 0f, "below the middle, under the card: ${model.camera.offsetY(start)} following ${model.following} fix ${model.fix}")
        assertEquals(180f, model.fix?.bearing, "the way the phone is going, drawn as a wedge on its dot")

        // At the stop: the tram, which has not left yet.
        phone.at(walk.to.point)
        window.settle()
        assertEquals(1, journey.leg)
        assertTrue(window.shows("towards Lighthouse"), window.text())
        assertTrue(window.shows("Leaves ${clock(tram.start)}"), window.text())
        assertTrue(window.shows("from ${tram.from.name} · Platform\u00A01"), window.text())
        assertTrue(window.shows("+3"), window.text())
        assertTrue(window.shows("${tram.stops.size + 1} stops left · arrives ${clock(tram.end)}"), window.text())

        // On the way, past a stop: the tram has left, and one stop fewer is left.
        now = tram.start + 60_000L
        phone.at(tram.stops[0].point)
        window.advance(Journey.TICK_MILLIS)
        window.settle()
        assertTrue(window.shows("Get off at Town Hall"), window.text())
        assertTrue(window.shows("${tram.stops.size} stops left"), window.text())

        // At the Town Hall the change is no way at all: straight on to the bus.
        phone.at(tram.to.point)
        window.settle()
        assertEquals(3, journey.leg)
        assertTrue(window.shows("towards Harbour"), window.text())
        assertTrue(window.shows("${bus.stops.size + 1} stops left"), window.text())

        // Off the bus, the last walk; then "Next" by hand, and the journey has arrived.
        phone.at(bus.to.point)
        window.settle()
        assertEquals(4, journey.leg)
        assertTrue(window.shows("Walk to Harbour"), window.text())
        // The card is a live region: a screen reader says the next step when it changes.
        val semantics = window.window.semantics()
        val card = semantics.nodes.single { it.liveRegion == LiveRegion.Polite && "Walk to Harbour" in semantics.spokenText(it.id) }
        assertTrue(card.bounds.width > 0f)
        window.click("journey-next")
        window.settle()
        assertTrue(journey.arrived)
        assertTrue(window.shows("You have arrived"), window.text())
        assertTrue(window.find { it.key == "journey-next" }.isEmpty())

        // "End": back to the route's details, and the screen may go dark again.
        window.clickText("End")
        window.settle()
        assertFalse(journey.active)
        assertFalse(window.screenKeptOn)
        assertTrue(window.find { it.key == "route-start" }.isNotEmpty())
    }

    @Test
    fun withoutThePhonesPlaceNextMovesOnAndBackEnds() {
        val opened = open(null)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        assertTrue(journey.active)
        // The map shows the leg to walk, since nothing says where the phone is.
        val walk = journey.route!!.legs[0]
        for (point in listOf(walk.from.point, walk.to.point)) {
            assertTrue(abs(model.camera.offsetX(point)) < 195f, "x of $point")
        }
        window.click("journey-next")
        window.settle()
        assertEquals(1, journey.leg)
        assertTrue(window.shows("towards Lighthouse"), window.text())
        val tram = journey.route!!.legs[1]
        assertTrue(abs(model.camera.offsetX(tram.from.point)) < 195f && abs(model.camera.offsetX(tram.to.point)) < 195f, "the tram's leg in view")
        // The back key leaves the journey before anything else.
        assertTrue(model.back())
        window.settle()
        assertFalse(journey.active)
        assertTrue(model.directions.open)
        assertEquals(0, model.directions.chosen)
    }

    @Test
    fun aRouteWithLiveDataIsAskedForAgainOnceAMinute() {
        val opened = open(null)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        assertEquals(3, model.journey.route!!.legs[1].delayMinutes)
        val asked = server.plansAsked.size
        server.tramDelay = 5
        // Within the minute, nothing is asked.
        now += 30_000L
        window.advance(30_000L)
        window.settle()
        assertEquals(asked, server.plansAsked.size)
        now += 31_000L
        window.advance(31_000L)
        window.answered()
        assertEquals(asked + 1, server.plansAsked.size)
        assertEquals(server.plansAsked.first(), server.plansAsked.last(), "the same question")
        assertEquals(5, model.journey.route!!.legs[1].delayMinutes, "the tram's new delay")
        assertTrue(window.shows("+5"), window.text())
        // Once it ended, nobody is asked any more.
        model.journey.end()
        now += 120_000L
        window.advance(120_000L)
        window.answered()
        assertEquals(asked + 1, server.plansAsked.size)
    }

    @Test
    fun aJourneyOutlastsTheApp() {
        val settings = settings()
        val first = open(Phone(), settings = settings)
        first.travel()
        val tram = first.model.journey.route!!.legs[1]
        // Onto the tram, which has left.
        first.window.settle()
        first.model.journey.next()
        now = tram.start + 60_000L
        first.window.advance(Journey.TICK_MILLIS)
        first.window.settle()
        assertEquals(1, first.model.journey.leg)
        val asked = first.server.plansAsked.size

        // The system ends the app, and it is opened again.
        val phone = Phone()
        val again = open(phone, settings = settings, server = first.server)
        val (window, model) = again.window to again.model
        // As the activity does once it shows.
        model.resume()
        window.settle()
        val journey = model.journey
        assertTrue(journey.active, "the journey is on again")
        assertEquals(1, journey.leg)
        assertTrue(window.screenKeptOn, "and the screen stays on again")
        assertTrue(window.shows("towards Lighthouse"), window.text())
        assertTrue(window.shows("Get off at Town Hall"), window.text())
        assertTrue(window.shows("step 2 of 5"), window.text())
        assertTrue(window.find { it.key == "routes-sheet" }.isEmpty())
        // Without the phone's place, the map shows the leg travelled.
        assertTrue(abs(model.camera.offsetX(tram.from.point)) < 195f && abs(model.camera.offsetX(tram.to.point)) < 195f, "the tram's leg in view")
        assertEquals(asked, again.server.plansAsked.size, "nobody was asked for a route to show it")

        // The phone says where it is: a stop passed counts, and the map follows as it did.
        phone.at(tram.stops[0].point)
        window.settle()
        assertTrue(window.shows("${tram.stops.size} stops left"), window.text())
        assertTrue(abs(model.camera.offsetX(tram.stops[0].point)) < 1f, "the map follows the phone")

        // What was kept is as old as the app was closed: the route's live data is asked for
        // at the first tick, with the question it was found with.
        again.server.tramDelay = 6
        now += Journey.TICK_MILLIS
        window.advance(Journey.TICK_MILLIS)
        window.answered()
        assertEquals(asked + 1, again.server.plansAsked.size)
        assertEquals(again.server.plansAsked.first(), again.server.plansAsked.last(), "the same question")
        assertEquals(6, journey.route!!.legs[1].delayMinutes)

        // "End" returns to the route's details, as it does without a restart ...
        window.click("journey-end")
        window.settle()
        assertFalse(journey.active)
        assertFalse(window.screenKeptOn)
        assertTrue(model.directions.open)
        assertEquals(0, model.directions.chosen)
        assertEquals("Central Station", model.directions.fromText)
        assertEquals("Harbour", model.directions.toText)
        assertTrue(window.find { it.key == "route-start" }.isNotEmpty(), window.text())

        // ... and an ended journey stays ended.
        val third = open(null, settings = settings, server = first.server)
        assertFalse(third.model.journey.active)
        assertFalse(third.model.directions.open)
    }

    @Test
    fun aJourneyLongOverOrArrivedIsNotTakenUpAgain() {
        val settings = settings()
        val first = open(null, settings = settings)
        first.travel()
        val route = first.model.journey.route!!
        assertNotNull(settings["journey"], "the journey is kept")

        // An hour after the arrival nobody is on the way any more.
        now = route.end + Journey.KEEP_MILLIS + 60_000L
        val late = open(null, settings = settings, server = first.server)
        assertFalse(late.model.journey.active)
        assertEquals(null, settings["journey"], "and what was kept is let go")
        assertEquals(null, settings["journey-at"])

        // One that arrived is over too.
        now = route.start
        late.travel()
        repeat(route.legs.size) { late.model.journey.next() }
        assertTrue(late.model.journey.arrived)
        val after = open(null, settings = settings, server = first.server)
        assertFalse(after.model.journey.active)

        // Something that is no journey, from an app to come or a file cut short, is let go.
        for (junk in listOf("{\"version\":99}", "{\"version\":1,\"itinerary\":{\"legs\":[", "not a journey")) {
            settings["journey"] = junk
            assertFalse(open(null, settings = settings, server = first.server).model.journey.active, junk)
            assertEquals(null, settings["journey"])
        }
    }

    @Test
    fun aRouteIsWrittenAsItWasRead() {
        val opened = open(null)
        opened.travel()
        val route = opened.model.journey.route!!
        val written = Json.write(Transitous.write(route))
        val read = assertNotNull(Transitous.itinerary(Json.parse(written)))
        assertEquals(written, Json.write(Transitous.write(read)), "nothing is lost on the way")
        assertEquals(route.legs.map { it.mode }, read.legs.map { it.mode })
        assertEquals(route.start to route.end, read.start to read.end)
        assertEquals(route.transfers, read.transfers)
        val (tram, kept) = route.legs[1] to read.legs[1]
        assertEquals(tram.line, kept.line)
        assertEquals(tram.color, kept.color)
        assertEquals(tram.headsign, kept.headsign)
        assertEquals(tram.from.track, kept.from.track)
        assertEquals(tram.start to tram.scheduledStart, kept.start to kept.scheduledStart)
        assertEquals(tram.stops.map { it.name to it.departure }, kept.stops.map { it.name to it.departure })
        assertEquals(tram.path.size, kept.path.size)
        assertTrue(tram.path.zip(kept.path).all { (a, b) -> abs(a.latitude - b.latitude) < 1e-6 && abs(a.longitude - b.longitude) < 1e-6 })
        // A name with everything JSON has to escape comes back as it was.
        val odd = "Platz \"der\" Züge\\Bahnen\n\tüber\u0001all"
        assertEquals(odd, (Json.parse(Json.write(mapOf("name" to odd))) as Map<*, *>)["name"])
    }

    @Test
    fun onAShortPhoneTheMapsButtonsStayClearOfTheDirectionsCard() {
        // The S24's screen: 384 × 832 at its density, with the status bar and the keys' bar
        // over the window; the map's box is what lies between them.
        SystemAppearance.safeArea = Edges(34f, 0f, 48f, 0f)
        val opened = open(Phone(), width = 384, height = 832)
        val (window, model) = opened.window to opened.model
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, station)
        window.answered()
        // The card ends below its time button, the sheet's list starts below its handle.
        val cardBottom = window.boundsOf("route-time").let { it.y + it.height } + 10f
        val list = window.boundsOf("route-list")
        val sheetTop = list.y - 12f
        // The sheet ends at the keys' bar, not under it.
        assertEquals(832f - 48f, list.y + list.height, 1f)
        for (key in listOf("zoom-in", "zoom-out", "locate", "credit")) {
            val box = window.find { it.key == key }.firstOrNull()?.let { window.boundsOf(key) } ?: continue
            assertTrue(box.y >= cardBottom, "$key at $box, under the card ending at $cardBottom")
            assertTrue(box.y + box.height <= sheetTop, "$key at $box, over the sheet from $sheetTop")
        }
        assertTrue(window.find { it.key == "locate" }.isNotEmpty(), "the crosshair stays")
    }

    private companion object {
        const val MOTION = 260L
    }
}
