package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.maps.Compass
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.Itinerary
import dev.kpui.examples.apps.maps.HeadingFilter
import dev.kpui.examples.apps.maps.Journey
import dev.kpui.examples.apps.maps.JourneyGlance
import dev.kpui.examples.apps.maps.JourneyPanels
import dev.kpui.examples.apps.maps.JourneyTrouble
import dev.kpui.examples.apps.maps.MapCamera
import dev.kpui.examples.apps.maps.MapFix
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsPlatform
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.RouteEnd
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.SavedJourney
import dev.kpui.examples.apps.maps.Transitous
import dev.kpui.examples.apps.maps.mapsThemes
import dev.kpui.examples.apps.weather.Json
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Travelling a route in the maps app (W8, "Start" on a route's details): a fake phone reports
 * places along the island's route from the Central Station to the harbour, and the journey's
 * card follows it leg by leg; "Next" moves on by hand, "End" and the back key leave; the screen
 * stays on meanwhile; a route with live data is asked for again, once a minute when something is
 * near. And the map's buttons on a phone's short screen, which must not lie under the directions' card.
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

    private class Phone(private val hasCompass: Boolean = false) : MapsPlatform {
        var onFix: ((MapFix) -> Unit)? = null
        var onHeading: ((Float, Long) -> Unit)? = null
        private var time = 0L

        override fun compass(onHeading: (Float, Long) -> Unit): AutoCloseable? {
            if (!hasCompass) return null
            this.onHeading = onHeading
            return AutoCloseable { this.onHeading = null }
        }

        /** The phone is held towards [degrees] for two seconds, with a hand's [sway] around it. */
        fun points(degrees: Float, sway: Float = 0f) {
            for (reading in 0 until 20) {
                time += 100
                onHeading?.invoke((degrees + (if (reading % 2 == 0) sway else -sway) + 360f) % 360f, time)
            }
        }

        override fun follow(onFix: (MapFix) -> Unit): AutoCloseable {
            this.onFix = onFix
            return AutoCloseable { this.onFix = null }
        }

        /** The phone says it is at [point]. */
        fun at(point: GeoPoint, bearing: Float? = null, speed: Float? = null) {
            onFix?.invoke(MapFix(point, 10f, bearing, speed))
        }

        override fun open(link: String) = true

        /** What a journey says outside the app, in order; `null` is "nothing any more". */
        val said = ArrayList<JourneyGlance?>()

        /** Whether this phone keeps the app running for a journey. */
        var accompanies = false

        /** How often the phone is asked for its place unseen, each time that changed. */
        val paces = ArrayList<Long>()

        /** The alarms set, by when they go off. */
        val alarms = LinkedHashMap<Long, () -> Unit>()

        override fun wakeAt(atMillis: Long, onWake: () -> Unit): AutoCloseable {
            alarms[atMillis] = onWake
            return AutoCloseable { alarms.remove(atMillis) }
        }

        override fun accompany(glance: JourneyGlance?): Boolean {
            said.add(glance)
            return accompanies && glance != null && !glance.arrived
        }

        override val accompanyPermission: String? get() = if (accompanies) "notes" else null

        override fun followUnseen(everyMillis: Long, onFix: (MapFix) -> Unit): AutoCloseable {
            paces.add(everyMillis)
            return follow(onFix)
        }
    }

    private class Allowing : PlatformAsker {
        val asked = ArrayList<List<String>>()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A {
            request as PermissionRequest
            asked.add(request.permissions)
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
        window.advance(MapsModel.TURN_MILLIS + 2 * MapsModel.FRAME_MILLIS)
        window.settle()
        assertEquals(MapsModel.JOURNEY_ZOOM, model.camera.zoom)
        assertTrue(abs(model.camera.screenX(start)) < 1f, "x ${model.camera.screenX(start)} y ${model.camera.screenY(start)} following ${model.following} fix ${model.fix?.point} locating ${model.locating}")
        val dot = 400f + model.camera.screenY(start)
        assertTrue(dot > JourneyPanels.CARD + 40f && dot < window.boundsOf("journey-sheet-top").y - 40f, "between the card and the sheet: $dot")
        assertEquals(180f, model.fix?.bearing, "the way the phone is going, drawn as a wedge on its dot")
        assertEquals(180f, model.camera.bearing, "and the way that is up on the map")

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
    fun aLongLineNameLeavesTheHeadlineItsRoom() {
        val server = SampleMapServer { pixel }
        server.lineNames = mapOf("1" to "IC 17106/7 Lubuszanin")
        val opened = open(null, width = 360, server = server)
        val window = opened.window
        opened.travel()
        window.click("journey-next")
        window.settle()
        val card = window.boundsOf("journey-card")
        val name = window.find { it.isVisible && it.text.orEmpty().startsWith("IC 17106/7") }.first { it.bounds.y < card.bottom }
        // It may take a second line, but it stays whole.
        assertEquals("towards Lighthouse", opened.model.journey.headline)
        val headline = window.find { it.isVisible && it.text.orEmpty().startsWith("towards") }.first { it.bounds.y < card.bottom }
        assertTrue(name.bounds.right < headline.bounds.x, "${name.bounds} covers ${headline.bounds}")
        assertTrue(card.right - headline.bounds.x > 130f, "only ${card.right - headline.bounds.x} are left for it")
        assertTrue(headline.bounds.right <= card.right, "${headline.bounds} leaves $card")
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
        // The back key leaves the journey before anything else, for the routes to choose from.
        assertTrue(window.window.back())
        window.settle()
        assertFalse(journey.active)
        assertTrue(model.directions.open)
        assertNull(model.directions.chosen)
        assertTrue(window.shows("2 routes"), window.text())
    }

    @Test
    fun backLeadsToTheRoutesAndTheJourneyCanBeGoneOnWith() {
        val settings = settings()
        val opened = open(null, settings = settings)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        val journey = model.journey
        opened.travel()
        window.click("journey-next")
        window.settle()
        val asked = server.plansAsked.size
        assertTrue(window.window.back())
        window.settle()
        assertTrue(window.shows("On the way to Harbour"), window.text())
        assertEquals(asked, server.plansAsked.size, "the list is a fresh one: nobody is asked")
        assertTrue(open(null, settings = settings).model.journey.route == null, "a journey that was left is not taken up after a restart")
    }

    @Test
    fun aJourneyLeftByMistakeGoesOnWhereItWas() {
        val opened = open(null)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        val journey = model.journey
        opened.travel()
        val route = journey.route
        window.click("journey-next")
        window.settle()
        assertTrue(window.window.back())
        window.settle()
        window.click("journey-go-on")
        window.settle()
        assertTrue(journey.active)
        assertEquals(1, journey.leg)
        assertSame(route, journey.route)
        assertNull(journey.left)
        // Its end leads to its details, as without the way round.
        window.click("journey-end")
        window.settle()
        assertEquals(0, model.directions.chosen)

        // Another route chosen instead, or the directions closed: the one left is let go.
        window.clickText("Start")
        window.settle()
        window.window.back()
        window.settle()
        window.click("route-1")
        window.settle()
        assertNotNull(journey.left)
        window.clickText("Start")
        window.settle()
        assertNull(journey.left)
        window.window.back()
        window.settle()
        window.window.back()
        window.settle()
        assertFalse(model.directions.open)
        assertNull(journey.left)

        // Left after a long while, the list is asked for anew: what has left is no choice.
        opened.travel()
        val asked = server.plansAsked.size
        now += 6 * 60_000L
        window.window.back()
        window.answered()
        assertEquals(asked + 1, server.plansAsked.size)
        assertTrue(window.shows("On the way to Harbour"), window.text())
        window.click("journey-go-on")
        window.settle()
        assertTrue(journey.active)
    }

    @Test
    fun theSheetSaysWhereOnTheRouteOneIs() {
        val phone = Phone()
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        val route = journey.route!!
        val walk = route.legs[0]
        val tram = route.legs[1]
        // Before the phone says anything, the timetable has to do.
        assertTrue(window.shows("By the timetable you are here"), window.text())
        assertTrue(window.shows("On the way to ${walk.to.name}"), window.text())
        // What is ahead: the tram, the bus and the harbour, with their platforms.
        assertTrue(window.shows("Platform 1"), window.text())
        window.window.scroll(195f, 700f, 0f, 600f)
        window.settle()
        assertTrue(window.shows("Harbour"))
        window.window.scroll(195f, 700f, 0f, -600f)

        phone.at(walk.to.point.let { GeoPoint(it.latitude + 0.002, it.longitude) })
        window.settle()
        assertTrue(window.shows("You are here"), window.text())
        assertEquals("220 m from ${walk.to.name}", journey.place?.words)

        phone.at(walk.to.point)
        window.settle()
        assertEquals("At ${tram.from.name}", journey.place?.words)
        assertFalse(journey.place!!.aboard)
        // What lies behind is folded away until it is asked for.
        assertTrue(window.shows("1 step done"), window.text())
        assertFalse(window.shows("Central Station"), window.text())
        window.click("journey-done")
        window.settle()
        assertTrue(window.shows("Central Station"), window.text())
        window.click("journey-done")
        window.settle()

        // Aboard: past a stop, then between two; the stops still to come are listed.
        now = tram.start + 30_000L
        phone.at(tram.stops[0].point)
        window.advance(Journey.TICK_MILLIS)
        window.settle()
        assertEquals("At ${tram.stops[0].name}", journey.place?.words)
        assertEquals(1, journey.place?.stops)
        assertTrue(journey.place!!.aboard)
        assertTrue(window.find { it.text == "You are here" }.single().isVisible, "in view without scrolling")
        val next = tram.stops.getOrNull(1) ?: tram.to
        phone.at(GeoPoint((tram.stops[0].point.latitude + next.point.latitude) / 2, (tram.stops[0].point.longitude + next.point.longitude) / 2))
        window.settle()
        assertEquals("Between ${tram.stops[0].name} and ${next.name}", journey.place?.words)
    }

    @Test
    fun theJourneysSheetGoesDownToItsHeaderAndUpAgain() {
        val opened = open(null)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        assertTrue(journey.sheetOpen, "it shows the route's steps from the start")
        val up = window.boundsOf("journey-sheet-top").y
        window.swipe("journey-sheet-top", 0f, 160f)
        window.settle()
        assertFalse(journey.sheetOpen)
        assertTrue(journey.active, "a drag never ends the journey")
        val down = window.boundsOf("journey-sheet-top")
        assertEquals(800f - JourneyPanels.BAR, down.y, 1f)
        assertTrue(window.shows("Arrive ${clock(journey.route!!.end)}"))
        // The buttons on the map come down with it.
        assertTrue(window.boundsOf("credit").let { it.y + it.height } <= down.y)
        window.click("journey-sheet-top")
        window.settle()
        assertTrue(journey.sheetOpen)
        assertEquals(up, window.boundsOf("journey-sheet-top").y, 1f)
        // A tap on the map lowers it as well.
        window.window.mouseDown(60f, 260f)
        window.window.mouseUp(60f, 260f)
        window.settle()
        assertFalse(journey.sheetOpen)
    }

    @Test
    fun theJourneysSheetGoesOnAsFastAsTheFinger() {
        val opened = open(null)
        val window = opened.window
        opened.travel()
        fun top() = window.boundsOf("journey-sheet-top").y
        // 160 px in 120 ms: some 10 px in 8 ms.
        window.swipe("journey-sheet-top", 0f, 160f)
        window.renderFrame()
        val steps = ArrayList<Float>()
        var last = top()
        repeat(50) {
            window.advance(8)
            window.renderFrame()
            steps.add(top() - last)
            last = top()
        }
        assertTrue(steps[0] in 6f..20f, "it neither stands still nor jumps: $steps")
        assertTrue(steps.all { it >= 0f }, "and never swings back: $steps")
        assertEquals(800f - JourneyPanels.BAR, last, 0.5f)
    }

    @Test
    fun aRouteWithLiveDataIsAskedForAgainOnceAMinute() {
        val opened = open(null)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        assertEquals(3, model.journey.route!!.legs[1].delayMinutes)
        // Four minutes before the tram leaves: soon enough for every minute to count.
        now = model.journey.route!!.legs[1].start - 4 * 60_000L
        window.advance(Journey.TICK_MILLIS)
        window.answered()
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
    fun aJourneyGoesOnUnseenWhereThePhoneShowsIt() {
        val phone = Phone().also { it.accompanies = true }
        val opened = open(phone)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        val journey = model.journey
        val route = journey.route!!
        val walk = route.legs[0]
        val tram = route.legs[1]
        val bus = route.legs[3]
        val first = phone.said.last()!!
        assertEquals("Walk to ${walk.to.name}", first.title)
        assertTrue(first.text.endsWith("then Tram 1 at ${clock(tram.start)} +3"), first.text)
        assertEquals(clock(tram.start), first.short)

        // The app is left. The phone is still asked, and the journey moves on by its places.
        model.pause()
        assertEquals(listOf(Journey.PACE_MILLIS), phone.paces, "on foot, often")
        val camera = model.camera
        phone.at(walk.to.point)
        window.advance(0)
        assertEquals(1, journey.leg)
        assertEquals("Tram 1 towards ${tram.headsign}", phone.said.last()!!.title)
        assertTrue(phone.said.last()!!.text.startsWith("Leaves ${clock(tram.start)} +3 from ${tram.from.name}"), phone.said.last()!!.text)
        now = tram.start + 1_000L
        phone.at(tram.stops[0].point)
        window.advance(0)
        assertEquals("${tram.stops.size} stops", phone.said.last()!!.short)
        assertTrue(phone.said.last()!!.text.startsWith("Get off at ${tram.to.name} · "), phone.said.last()!!.text)
        assertEquals(camera, model.camera, "the map rests")

        // The delays stay current: a new place does what the sleeping clock did not.
        val asked = server.plansAsked.size
        server.cancelled.add(bus.trip!!)
        now += 61_000L
        phone.at(tram.stops[0].point)
        repeat(4) { window.answered() }
        assertEquals(asked + 1, server.plansAsked.size)
        assertEquals("Bus 7 at ${clock(bus.start)} is cancelled", phone.said.last()!!.trouble)

        // Looked at again, the map is where the phone is.
        model.resume()
        window.settle()
        assertTrue(model.following && model.locating)
        val here = SampleTown.point(-600.0, 0.0)
        phone.at(here)
        window.settle()
        assertEquals(here, model.here?.point)

        // Its end takes it away, once.
        val said = phone.said.size
        journey.end()
        assertNull(phone.said.last())
        assertEquals(said + 1, phone.said.size)
        model.pause()
        assertNull(phone.onFix, "without a journey nobody is asked")
        assertEquals(said + 1, phone.said.size)
    }

    @Test
    fun arrivedUnseenThePhoneRests() {
        val phone = Phone().also { it.accompanies = true }
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        model.pause()
        phone.at(model.journey.route!!.legs.last().to.point)
        repeat(4) { if (!model.journey.arrived) model.journey.next() }
        window.advance(0)
        if (!model.journey.arrived) phone.at(model.journey.route!!.legs.last().to.point)
        window.advance(0)
        assertTrue(model.journey.arrived)
        val last = phone.said.last()!!
        assertTrue(last.arrived)
        assertEquals("You have arrived" to "Harbour", last.title to last.text)
        assertNull(phone.onFix, "nothing is asked any more")
        val said = phone.said.size
        now += 120_000L
        window.advance(120_000L)
        assertEquals(said, phone.said.size)
    }

    @Test
    fun aJourneyRestsUnseenWhereThePhoneDoesNotShowIt() {
        val phone = Phone()
        val opened = open(phone)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        model.pause()
        assertNull(phone.onFix)
        val asked = server.plansAsked.size
        now += 600_000L
        window.advance(600_000L)
        assertEquals(asked, server.plansAsked.size)
        model.resume()
        window.settle()
        assertNotNull(phone.onFix)

        // Or where it stops doing so: the user took the leave back, say.
        phone.accompanies = true
        model.resume()
        window.settle()
        model.pause()
        assertNotNull(phone.onFix)
        model.accompanyLost()
        assertNull(phone.onFix)
        assertTrue(model.journey.active, "it is still there to come back to")
    }

    @Test
    fun beforeTheExitTheJourneySaysSo() {
        val phone = Phone().also { it.accompanies = true }
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        val tram = journey.route!!.legs[1]
        phone.at(tram.from.point)
        window.settle()
        now = tram.start + 5_000L
        window.advance(Journey.TICK_MILLIS)
        window.settle()
        assertEquals(1, journey.leg)
        assertFalse(journey.getsOff, "stops lie before it")
        // At the stop before, the doors are still open.
        phone.at(tram.stops.last().point)
        window.settle()
        assertFalse(journey.getsOff)
        val last = tram.stops.last().point
        phone.at(GeoPoint(last.latitude + (tram.to.point.latitude - last.latitude) * 0.4, last.longitude + (tram.to.point.longitude - last.longitude) * 0.4))
        window.settle()
        assertTrue(journey.getsOff)
        assertTrue(window.shows("Get off at the next stop"), window.text())
        val said = phone.said.last()!!
        assertTrue(said.getsOff)
        assertEquals("Get off", said.short)
        assertTrue(said.text.startsWith("${tram.to.name} · arrives ") && " · then Bus 7 at " in said.text, said.text)
        // Said once: the next step begins without it.
        phone.at(tram.to.point)
        window.settle()
        assertFalse(journey.getsOff)
        assertFalse(window.shows("Get off at the next stop"))
        assertFalse(phone.said.last()!!.getsOff)
    }

    @Test
    fun undergroundAnAlarmWakesThePhoneForTheExit() {
        val phone = Phone().also { it.accompanies = true }
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        journey.next()
        journey.next()
        journey.next()
        val bus = journey.route!!.legs[3]
        assertEquals(3, journey.leg)
        phone.at(bus.from.point)
        window.settle()
        assertTrue(phone.alarms.isEmpty(), "whoever looks needs none")
        model.pause()
        // Once the last stop before the exit is behind: it is less than two minutes from there.
        val at = bus.stops.last().let { it.departure ?: it.arrival!! } + 1L
        assertEquals(listOf(at), phone.alarms.keys.toList())

        // No place comes any more, and the app's own clock sleeps: only the alarm goes off.
        now = at
        assertFalse(phone.said.last()!!.getsOff)
        phone.alarms.remove(at)!!.invoke()
        assertTrue(phone.said.last()!!.getsOff, "${phone.said.last()}")
        assertTrue(phone.alarms.isEmpty())
        // With the journey over there is nothing left to wake for.
        journey.end()
        assertTrue(phone.alarms.isEmpty())
    }

    @Test
    fun aLineThatIsLateWithoutSayingSoIsNotLeftTooEarly() {
        val phone = Phone().also { it.accompanies = true }
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        repeat(3) { journey.next() }
        val bus = journey.route!!.legs[3]
        // By the timetable it is at the last stop before the exit; the phone is at the first.
        now = bus.end - 10_000L
        phone.at(bus.stops.first().point)
        window.advance(Journey.TICK_MILLIS)
        window.settle()
        assertFalse(journey.getsOff)
    }

    @Test
    fun onALongRideThePhoneIsAskedSeldom() {
        val phone = Phone().also { it.accompanies = true }
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        repeat(4) { journey.next() }
        window.settle()
        // On the last walk, close to nothing: on foot it is asked often all the same.
        model.pause()
        assertEquals(Journey.PACE_MILLIS, phone.paces.last())
        model.resume()
        journey.end()
        window.settle()
        window.clickText("Start")
        window.settle()
        journey.next()
        // Half an hour before the tram.
        now = journey.route!!.legs[1].start - 30 * 60_000L
        model.pause()
        assertEquals(Journey.PACE_REST, phone.paces.last())
        // Near its departure, often again.
        now = journey.route!!.legs[1].start - 3 * 60_000L
        window.advance(Journey.TICK_MILLIS)
        repeat(3) { window.answered() }
        assertEquals(Journey.PACE_MILLIS, phone.paces.last())
    }

    // Four minutes before the tram leaves, a minute after the last question: what the server says now.
    private fun Opened.asked() {
        now = maxOf(now + 61_000L, model.journey.route!!.legs[1].start - 4 * 60_000L)
        window.advance(Journey.TICK_MILLIS)
        repeat(4) { window.answered() }
    }

    @Test
    fun aCancelledLineAheadIsSaidAndAnotherWayIsFoundFromWhereOneIs() {
        val phone = Phone()
        val opened = open(phone)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        val journey = model.journey
        val route = journey.route!!
        val walk = route.legs[0]
        val bus = route.legs[3]
        assertNull(journey.trouble)
        assertTrue(server.tripsAsked.isEmpty())
        phone.at(GeoPoint(walk.to.point.latitude + 0.002, walk.to.point.longitude))
        window.settle()

        server.cancelled.add(bus.trip!!)
        opened.asked()
        // The connection is gone from the answer, so its two lines were asked for themselves.
        assertEquals(2, server.tripsAsked.size)
        val said = "Bus 7 at ${clock(bus.start)} is cancelled"
        assertEquals(JourneyTrouble(said), journey.trouble)
        assertTrue(window.shows(said), window.text())
        window.window.scroll(195f, 700f, 0f, 400f)
        window.settle()
        assertTrue(window.shows("Cancelled"), "and at the ride itself: ${window.text()}")
        assertSame(route.legs[0], journey.route!!.legs[0])
        assertEquals(route.legs.size, journey.route!!.legs.size)
        // It is kept with the journey.
        assertTrue(SavedJourney.read(SavedJourney(journey.route!!, "Harbour", null, null, null).write())!!.route.legs[3].cancelled)

        val plans = server.plansAsked.size
        window.click("journey-replan")
        window.answered()
        assertFalse(journey.active)
        assertEquals(plans + 1, server.plansAsked.size)
        val here = model.fix!!.point
        assertTrue("fromPlace=${here.latitude}" in server.plansAsked.last() || "fromPlace=%.6f".format(java.util.Locale.US, here.latitude) in server.plansAsked.last(), server.plansAsked.last())
        assertTrue("arriveBy" !in server.plansAsked.last())
        assertEquals("Your location", model.directions.fromText)
        assertEquals("Harbour", model.directions.toText)
        assertTrue(model.directions.options.isNotEmpty())
        assertTrue(model.directions.options.none { it.rides.any { ride -> ride.trip == bus.trip } })
        // The way it was can still be gone on with, trouble and all.
        window.click("journey-go-on")
        window.settle()
        assertEquals(said, journey.trouble?.words)
    }

    @Test
    fun aboardALineAnotherWayStartsAtItsNextStop() {
        val opened = open(null)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        val journey = model.journey
        val tram = journey.route!!.legs[1]
        window.click("journey-next")
        now = tram.start + 30_000L
        window.advance(Journey.TICK_MILLIS)
        window.settle()
        val aboard = journey.place!!
        assertTrue(aboard.aboard)
        val next = tram.stops.getOrNull(aboard.stops) ?: tram.to
        // Without any trouble, too: the button is at the end of the steps.
        assertNull(journey.trouble)
        journey.replan()
        window.answered()
        assertEquals(next.name, model.directions.fromText)
        assertEquals("Harbour", model.directions.toText)
        assertTrue(model.directions.options.isNotEmpty())
        val asked = java.net.URLDecoder.decode(server.plansAsked.last(), "UTF-8")
        val wanted = maxOf(now, next.arrival!!) / 60_000L * 60_000L
        assertTrue("time=${Instant.ofEpochMilli(wanted)}" in asked, "$asked wanted ${Instant.ofEpochMilli(wanted)}")
    }

    @Test
    fun aChangeThatCannotBeMadeAnyMoreIsSaid() {
        val opened = open(null)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        val journey = model.journey
        val bus = journey.route!!.legs[3]
        // The tram runs later and later. The server has the same tram with a later bus.
        server.tramDelay = 14
        opened.asked()
        val later = journey.route!!.legs[3]
        assertTrue(later.scheduledStart > bus.scheduledStart)
        val said = journey.trouble!!
        assertEquals("Bus 7 at ${clock(bus.start)} cannot be reached any more: now the one at ${clock(later.start)}", said.words)
        assertFalse(said.ended)
        assertTrue(window.shows("now the one at ${clock(later.start)}"), window.text())
        // On the next step it was said often enough.
        window.click("journey-next")
        window.settle()
        assertNull(journey.trouble)

        // Without a later one, by the lines themselves: the tram arrives after the bus has left.
        server.planAnswer = "{\"itineraries\":[],\"direct\":[]}"
        server.tramDelay = 30
        opened.asked()
        assertEquals("Tram 1 is late: Bus 7 at ${clock(later.scheduledStart)} will be gone", journey.trouble?.words)
        assertTrue(journey.trouble!!.ended)
    }

    @Test
    fun aLineThatLeftBeforeOneIsAtItsStopIsSaid() {
        val phone = Phone()
        val opened = open(phone)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        val journey = model.journey
        val route = journey.route!!
        val tram = route.legs[1]
        phone.at(GeoPoint(tram.from.point.latitude + 0.003, tram.from.point.longitude))
        now = tram.start + 90_000L
        window.advance(Journey.TICK_MILLIS)
        window.answered()
        assertEquals("Tram 1 at ${clock(tram.scheduledStart)} has left", journey.trouble?.words)
        // A server that does not answer is no trouble of the route's.
        phone.at(tram.from.point)
        window.settle()
        assertNull(journey.trouble)
        server.offline = true
        opened.asked()
        assertNull(journey.trouble)
    }

    @Test
    fun whatTheOperatorSaysIsShownWithItsLine() {
        val opened = open(null, server = SampleMapServer { pixel }.also { it.notices = true })
        val (window, model) = opened.window to opened.model
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, station)
        window.answered()
        assertTrue(window.shows("Bus 7: works on View Street"), window.text())
        window.click("route-0")
        window.settle()
        // Its words are there for a tap, and what is only about the stops is behind one line.
        window.click("notices-1-stops")
        window.settle()
        assertTrue(window.shows("Town Hall: the lift is out of order"), window.text())
        window.window.scroll(195f, 700f, 0f, 260f)
        window.settle()
        assertFalse(window.shows("The bus goes by"), window.text())
        window.click("notice-3-0")
        window.settle()
        assertTrue(window.shows("It may take 5 minutes longer."), window.text())
        // On the journey, the card has it once its line comes next.
        window.clickText("Start")
        window.settle()
        assertTrue(window.find { it.key == "journey-notice" }.isEmpty())
        repeat(2) { window.click("journey-next") }
        window.settle()
        assertEquals("Bus 7: works on View Street", model.journey.notice?.title)
        window.click("journey-notice")
    }

    @Test
    fun whileNothingIsNearLiveDataIsAskedForSeldomAndNeverInTheBackground() {
        val opened = open(null)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        opened.travel()
        // The same route, set out on forty minutes before its tram leaves.
        model.journey.end()
        window.settle()
        val leaves = model.directions.options[0].legs[1].start
        now = leaves - 40 * 60_000L
        window.clickText("Start")
        window.settle()
        fun asksIn(minutes: Int): Int {
            val before = server.plansAsked.size
            repeat(minutes * 4) {
                now += Journey.TICK_MILLIS
                window.advance(Journey.TICK_MILLIS)
            }
            window.answered()
            return server.plansAsked.size - before
        }
        assertEquals(4, asksIn(20), "every five minutes, where it was twenty requests")
        val nearer = asksIn(15)
        assertTrue(nearer in 5..9, "more and more often towards the departure: $nearer")
        assertEquals(4, asksIn(4), "and once a minute before it")
        // It should have left, and has not: its delay is what counts now.
        assertEquals(5, asksIn(5))

        // Nobody looks at an app that is not on screen.
        model.pause()
        val asked = server.plansAsked.size
        now += 30 * 60_000L
        window.advance(30 * 60_000L)
        assertEquals(asked, server.plansAsked.size)
        server.tramDelay = 7
        model.resume()
        window.answered()
        assertEquals(7, model.journey.route!!.legs[1].delayMinutes, "back on screen, the delay is there at once")
    }

    @Test
    fun onAJourneyTheWayThePhoneGoesIsUp() {
        val phone = Phone()
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        fun turnedBy() {
            window.advance(MapsModel.TURN_MILLIS + 2 * MapsModel.FRAME_MILLIS)
            window.settle()
        }

        // Standing still, the phone says no way: north stays up, and there is no compass.
        val start = SampleTown.point(-900.0, 250.0)
        phone.at(start)
        turnedBy()
        assertEquals(0f, model.camera.bearing)
        assertFalse(model.turned)
        assertTrue(window.find { it.key == "map-north" }.isEmpty())
        val x = model.camera.screenX(start)
        val y = model.camera.screenY(start)

        // Going east: east is up. The map turned around the phone's dot, which stayed.
        phone.at(start, bearing = 90f)
        turnedBy()
        assertEquals(90f, model.camera.bearing)
        assertTrue(model.turned)
        assertTrue(abs(model.camera.screenX(start) - x) < 1f && abs(model.camera.screenY(start) - y) < 1f, "the dot stays where it was")
        val ahead = SampleTown.point(-800.0, 250.0)
        assertTrue(abs(model.camera.screenX(ahead) - x) < 2f, "what lies ahead is straight above the dot")
        assertTrue(model.camera.screenY(ahead) < y - 50f, "${model.camera.screenY(ahead)} above $y")
        assertTrue(window.find { it.key == "map-north" }.isNotEmpty(), "the compass shows")
        // A turned map's tiles are other pictures, where the map is drawn here: without the
        // streets' names, which are written over them. The ones of before lie under them
        // for a moment.
        val source = assertNotNull(model.tiles)
        val some = model.camera.tiles(100f, 100f, source.maxLevel).first().tile
        assertEquals(source.picture(some, false, 256f).key == source.picture(some, false, 256f, true).key, source.palette(false) == null)
        assertTrue(model.changing)
        window.advance(MapsModel.SWAP_MILLIS)
        window.settle()
        assertFalse(model.changing, "long drawn by now")

        // The turned map fills the box into its corners.
        val box = window.boundsOf("map")
        val camera = model.camera
        val tiles = camera.tiles(camera.coveredWidth(box.width, box.height), camera.coveredHeight(box.width, box.height), 20)
        for ((cornerX, cornerY) in listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)) {
            val corner = camera.pointAt(cornerX * (box.width / 2f - 1f), cornerY * (box.height / 2f - 1f))
            val east = camera.offsetX(corner)
            val south = camera.offsetY(corner)
            assertTrue(tiles.any { east >= it.left && east <= it.left + it.width && south >= it.top && south <= it.top + it.height }, "a tile under the corner $cornerX, $cornerY")
        }

        // A change the phone's trembling makes is none.
        phone.at(start, bearing = 92f)
        turnedBy()
        assertEquals(90f, model.camera.bearing)

        // A finger moves the turned map the way it moves: what was in the middle goes up with it.
        val middle = model.camera.pointAt(0f, 0f)
        window.drag("map", 0f, -100f, holdMillis = 300)
        window.settle()
        assertFalse(model.following)
        assertTrue(abs(model.camera.screenX(middle)) < 1.5f && abs(model.camera.screenY(middle) + 100f) < 1.5f, "${model.camera.screenX(middle)}, ${model.camera.screenY(middle)}")
        assertEquals(90f, model.camera.bearing, "and the map stays turned")

        // The compass: north up, and it stays up whatever way the phone goes.
        window.click("map-north")
        turnedBy()
        assertEquals(0f, model.camera.bearing)
        assertFalse(model.turning)
        assertTrue(window.find { it.key == "map-north" }.isEmpty())
        model.locate()
        phone.at(start, bearing = 180f)
        turnedBy()
        assertTrue(model.following)
        assertEquals(180f, model.camera.bearing, "the crosshair gives the map back to the way the phone goes")
        assertTrue(model.turning)

        // Through north the shorter way: from 180 over 270 to 350, not back over 90.
        phone.at(start, bearing = 350f)
        window.advance(MapsModel.TURN_MILLIS / 2)
        assertTrue(model.camera.bearing > 180f && model.camera.bearing < 350f, "on its way: ${model.camera.bearing}")
        turnedBy()
        assertEquals(350f, model.camera.bearing)

        // The journey's end shows the route whole, north up.
        window.click("journey-end")
        window.settle()
        assertEquals(0f, model.camera.bearing)
        assertFalse(model.turned)
    }

    @Test
    fun aPhoneThatStandsStillTurnsTheMapByItsCompass() {
        val phone = Phone(hasCompass = true)
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        fun turned() {
            window.advance(MapsModel.TURN_MILLIS + 2 * MapsModel.FRAME_MILLIS)
            window.settle()
        }
        // Nobody asks the compass while the phone's place does not show.
        assertEquals(null, phone.onHeading)
        opened.travel()
        val start = SampleTown.point(-900.0, 250.0)
        phone.at(start)
        phone.points(90f)
        turned()
        assertEquals(90f, assertNotNull(model.facing), 2f)
        assertEquals(90f, model.camera.bearing, MapsModel.MIN_TURN, "the way it points is up, without a step taken")

        // Walking, the hand sways and the fixes have a way of their own: neither turns the map.
        phone.points(90f, sway = 12f)
        phone.at(start, bearing = 140f, speed = 1.3f)
        turned()
        assertEquals(90f, model.camera.bearing, MapsModel.MIN_TURN)
        assertEquals(90f, assertNotNull(model.facing), 2f)

        // On the tram the way it goes is up, whatever the hand does with the phone.
        phone.at(start, bearing = 200f, speed = 9f)
        assertEquals(null, phone.onHeading, "the compass rests on a ride")
        turned()
        assertEquals(200f, model.camera.bearing)
        // It stops, and a fix without a way changes nothing, until the stop has lasted.
        phone.at(start, speed = 0f)
        window.advance(MapsModel.RIDE_REST / 2)
        assertEquals(null, phone.onHeading)
        assertEquals(200f, model.camera.bearing)
        window.advance(MapsModel.RIDE_REST / 2)
        phone.points(10f)
        turned()
        assertEquals(10f, model.camera.bearing, MapsModel.MIN_TURN, "off the tram, the compass is asked again")

        // North up is north up, and with the app away the compass rests.
        window.click("map-north")
        phone.points(120f)
        turned()
        assertEquals(0f, model.camera.bearing)
        assertEquals(120f, assertNotNull(model.facing), 2f, "the wedge still shows it")
        model.pause()
        assertEquals(null, phone.onHeading)
        assertEquals(null, model.facing)
        model.resume()
        window.settle()
        assertNotNull(phone.onHeading)
    }

    @Test
    fun theCrosshairTurnsTheMapWithThePhoneWithoutAJourney() {
        val phone = Phone(hasCompass = true)
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        fun turned() {
            window.advance(MapsModel.TURN_MILLIS + 2 * MapsModel.FRAME_MILLIS)
            window.settle()
        }
        fun named(label: String) = window.window.semantics().nodes.any { it.label == label }
        val start = SampleTown.point(100.0, 100.0)
        window.click("locate")
        window.settle()
        phone.at(start)
        phone.points(60f)
        turned()
        assertTrue(model.following)
        assertEquals(0f, model.camera.bearing, "first the place, north up")
        assertTrue(named("Turn the map with the phone"))

        window.click("locate")
        turned()
        assertTrue(model.headingUp)
        assertEquals(60f, model.camera.bearing, MapsModel.MIN_TURN)
        assertTrue(abs(model.camera.screenX(start)) < 1f && abs(model.camera.screenY(start)) < 1f, "around the dot")
        phone.points(150f)
        turned()
        assertEquals(150f, model.camera.bearing, MapsModel.MIN_TURN)
        assertTrue(named("North up"))

        window.click("locate")
        turned()
        assertFalse(model.headingUp)
        assertTrue(model.following, "the map stays on the phone")
        assertEquals(0f, model.camera.bearing)

        // A finger that takes the map away ends it; the map stays as it lies.
        window.click("locate")
        turned()
        window.drag("map", 0f, -100f, holdMillis = 300)
        window.settle()
        assertFalse(model.headingUp)
        phone.points(300f)
        turned()
        assertEquals(150f, model.camera.bearing, MapsModel.MIN_TURN)
        assertTrue(named("Show my place"))
    }

    @Test
    fun aHeadingFollowsAHandAndNotItsTrembling() {
        // Lying flat with its top to the north, the phone's axes are the world's.
        val flat = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        assertEquals(0f, Compass.heading(flat))
        // With the picture turned, another edge is the top of what is read.
        assertEquals(90f, assertNotNull(Compass.heading(flat, 1)), 0.01f)
        assertEquals(180f, assertNotNull(Compass.heading(flat, 2)), 0.01f)
        assertEquals(270f, assertNotNull(Compass.heading(flat, 3)), 0.01f)
        // Tilted up step by step until it stands, its back to the east: always east.
        for (tilt in 0..90 step 15) {
            val c = cos(tilt * PI / 180).toFloat()
            val s = sin(tilt * PI / 180).toFloat()
            // x points south, y east and up, z up and west.
            val held = floatArrayOf(0f, c, -s, -1f, 0f, 0f, 0f, s, c)
            assertEquals(90f, assertNotNull(Compass.heading(held)), 0.01f, "tilted by $tilt")
        }

        assertEquals(20f, Compass.turn(350f, 10f))
        assertEquals(-20f, Compass.turn(10f, 350f))

        val filter = HeadingFilter()
        var time = 0L
        fun said(count: Int, reading: (Int) -> Float): List<Float> =
            (0 until count).mapNotNull { filter.add((reading(it) + 360f) % 360f, time).also { time += 100 } }
        assertEquals(listOf(2f), said(1) { 2f }.map { Math.round(it).toFloat() })
        assertEquals(emptyList(), said(100) { if (it % 2 == 0) 9f else -9f }, "a hand's sway across north says nothing")
        val turned = said(20) { 90f }
        assertTrue(turned.size in 3..8, "a turn is a few steps: $turned")
        assertEquals(90f, turned.last(), HeadingFilter.STEP)
        assertEquals(turned.sorted(), turned, "and never the long way round")
    }

    @Test
    fun aTurnedCameraKeepsTheBoxAndTheMapTogether() {
        val north = MapCamera(SampleTown.point(0.0, 0.0), 16f)
        for (bearing in listOf(0f, 30f, 90f, 200f, 359f)) {
            val camera = north.turned(bearing)
            // A point is where the camera says it shows.
            val point = camera.pointAt(40f, -70f)
            assertEquals(40f, camera.screenX(point), 0.05f, "x at $bearing")
            assertEquals(-70f, camera.screenY(point), 0.05f, "y at $bearing")
            // A drag takes what was in the middle with it.
            val dragged = camera.moved(25f, 10f)
            assertEquals(25f, dragged.screenX(camera.center), 0.05f)
            assertEquals(10f, dragged.screenY(camera.center), 0.05f)
            assertEquals(camera.bearing, dragged.bearing)
            // Two fingers zoom about the point between them.
            val closer = camera.zoomed(17.3f, 40f, -70f)
            assertEquals(40f, closer.screenX(point), 0.05f)
            assertEquals(-70f, closer.screenY(point), 0.05f)
            // What is drawn of the map reaches the box's corners.
            for ((cornerX, cornerY) in listOf(-195f to -400f, 195f to -400f, -195f to 400f, 195f to 400f)) {
                val corner = camera.pointAt(cornerX, cornerY)
                assertTrue(abs(camera.offsetX(corner)) <= camera.coveredWidth(390f, 800f) / 2f + 0.05f, "width at $bearing")
                assertTrue(abs(camera.offsetY(corner)) <= camera.coveredHeight(390f, 800f) / 2f + 0.05f, "height at $bearing")
            }
        }
        // East at the top: what lies east of the middle shows above it.
        val east = north.turned(90f)
        val eastwards = SampleTown.point(200.0, 0.0)
        assertTrue(abs(east.screenX(eastwards)) < 0.05f && east.screenY(eastwards) < -50f)
        assertEquals(390f, north.coveredWidth(390f, 800f))
        assertEquals(800f, east.coveredWidth(390f, 800f), 0.01f)
        assertEquals(0f, north.turned(360f).bearing)
        assertEquals(270f, north.turned(-90f).bearing)
        assertEquals(0f, north.turned(-0f).bearing)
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

    // How long the route of [travel] is kept after its arrival: as long again as it takes.
    private fun kept(route: Itinerary): Long = (route.end - route.start).coerceIn(Journey.KEEP_LEAST, Journey.KEEP_MILLIS)

    @Test
    fun aShortJourneyIsForgottenSoonerThanALongOne() {
        val settings = settings()
        val first = open(null, settings = settings)
        first.travel()
        val route = first.model.journey.route!!
        assertTrue(kept(route) < Journey.KEEP_MILLIS, "a way through the town, ${kept(route) / 60_000L} min")
        now = route.end + kept(route)
        assertTrue(open(null, settings = settings, server = first.server).model.journey.active, "somebody may be late")
        now = route.end + kept(route) + 1_000L
        assertFalse(open(null, settings = settings, server = first.server).model.journey.active)
        assertEquals(null, settings["journey"])
    }

    @Test
    fun aForgottenJourneyDoesNotAskThePhoneForever() {
        val phone = Phone().also { it.accompanies = true }
        val opened = open(phone)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        val route = journey.route!!
        val exit = route.legs[0].to.point
        fun north(metres: Double) = GeoPoint(exit.latitude + metres / 111_195.0, exit.longitude)
        phone.at(north(900.0))
        window.advance(0)
        model.pause()

        // Late, but coming closer: still on the way.
        now = route.end + kept(route) - 60_000L
        phone.at(north(700.0))
        window.answered()
        now += 120_000L
        phone.at(north(690.0))
        window.answered()
        assertTrue(journey.active)
        assertNotNull(phone.onFix)

        // Nobody came any further for as long again: the phone is left alone.
        now += kept(route)
        phone.at(north(695.0))
        window.answered()
        assertFalse(journey.active)
        assertNull(phone.onFix, "nobody is asked any more")
        assertNull(phone.said.last(), "and the notification goes")
        assertTrue(phone.alarms.isEmpty())
    }

    @Test
    fun aForgottenJourneyIsGoneWhenTheMapIsOpenedAgainAndNotBefore() {
        val opened = open(null)
        val (window, model) = opened.window to opened.model
        opened.travel()
        val journey = model.journey
        val route = journey.route!!
        // Looked at, it stays for as long as it is looked at.
        now = route.end + kept(route) + 60_000L
        window.advance(Journey.TICK_MILLIS)
        window.answered()
        assertTrue(journey.active)
        model.pause()
        model.resume()
        window.settle()
        assertFalse(journey.active)
        assertTrue(model.directions.open, "the route is still there")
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
        const val MOTION = 340L
    }
}
