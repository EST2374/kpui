package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.maps.Departure
import dev.kpui.examples.apps.maps.Departures
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.HttpAnswer
import dev.kpui.examples.apps.maps.LegMode
import dev.kpui.examples.apps.maps.LineRun
import dev.kpui.examples.apps.maps.MapFix
import dev.kpui.examples.apps.maps.MapHttp
import dev.kpui.examples.apps.maps.MapPlace
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsPlatform
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.Mercator
import dev.kpui.examples.apps.maps.Nominatim
import dev.kpui.examples.apps.maps.PlaceKind
import dev.kpui.examples.apps.maps.RouteException
import dev.kpui.examples.apps.maps.RouteLeg
import dev.kpui.examples.apps.maps.RouteStop
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.TilePicture
import dev.kpui.examples.apps.maps.Transitous
import dev.kpui.examples.apps.maps.mapsThemes
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What leaves a stop (W8): Transitous's `stoptimes` read as they come, what is asked and how
 * often, a tap on the map that finds the stop under it, and its card, whose minutes count down
 * without a request. The screens run against [SampleMapServer]'s island; nothing here asks a
 * real server. `transitous/wien-hbf-departures.json` was recorded once, by hand: Wien
 * Hauptbahnhof on 23 December 2026 at 13:00, its first fourteen lines, with the fields the app
 * does not read left out; `helsinki-departures.json` the same evening at the main railway station
 * there, a run of each line, for what HSL says about its lines.
 */
class DeparturesTest {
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
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun recorded(): String =
        DeparturesTest::class.java.getResource("/transitous/wien-hbf-departures.json")!!.readText(Charsets.UTF_8)

    // -----------------------------------------------------------------------------------------
    // Transitous
    // -----------------------------------------------------------------------------------------

    @Test
    fun aRecordedBoardIsRead() {
        val board = Transitous.readDepartures(recorded())
        assertEquals(14, board.departures.size)
        assertEquals("LATER|1798027740", board.later)
        val tram = board.departures[1]
        assertEquals(LegMode.Tram, tram.mode)
        assertEquals("62", tram.line)
        assertEquals("Wien Lainz, Wolkersbergenstraße", tram.headsign)
        assertEquals("H", tram.track)
        assertEquals("Wien Hauptbahnhof", tram.stop)
        assertEquals(Instant.parse("2026-12-23T12:00:00Z").toEpochMilli(), tram.time)
        assertFalse(tram.realTime)
        // Many lines name no colour and get their kind's; those that do keep their own.
        assertEquals(LegMode.Tram.color, tram.color)
        val underground = board.departures.first { it.line == "U1" }
        assertEquals(rgb(0xE3000F), underground.color)
        val coach = board.departures.first { it.mode == LegMode.Coach }
        assertTrue(coach.realTime)
        assertEquals(rgb(0x000000), coach.textColor)
        assertEquals(0, coach.delayMinutes)
        // Around a station lie more stops than its own.
        assertTrue(board.departures.any { it.stop == "Wien Gertrude-Fröhlich-Sandner-Straße" })
    }

    @Test
    fun whatTheOperatorSaysComesWithTheLines() {
        val text = DeparturesTest::class.java.getResource("/transitous/helsinki-departures.json")!!.readText(Charsets.UTF_8)
        val board = Transitous.readDepartures(text)
        val bus = board.departures.first { it.line == "67" }
        assertEquals(2, bus.alerts.size)
        assertTrue(bus.alerts[0].title.startsWith("School holidays will affect bus services"))
        assertTrue(bus.alerts.all { !it.quiet && it.during(bus.time, bus.time) })
        // One that begins next week does not count tonight.
        val metro = board.departures.first { it.line == "M2" }
        assertEquals(listOf(false, true), metro.alerts.map { it.during(metro.time, metro.time) })
        assertEquals(emptyList(), board.departures.first { it.line == "E" }.alerts)
    }

    @Test
    fun arrivalsAreLeftOutAndCancelledLinesSaySo() {
        fun entry(place: String, more: String = "") = "{\"mode\":\"BUS\",\"headsign\":\"Harbour\",\"place\":{\"name\":\"A\",\"lat\":1.0,\"lon\":2.0$place}$more}"
        val late = entry(",\"departure\":\"2026-12-21T20:07:00Z\",\"scheduledDeparture\":\"2026-12-21T20:03:00Z\"", ",\"realTime\":true,\"routeShortName\":\"7\"")
        val gone = entry(",\"departure\":\"2026-12-21T20:01:00Z\"", ",\"tripCancelled\":true")
        val ends = entry(",\"arrival\":\"2026-12-21T20:00:00Z\"")
        val board = Transitous.readDepartures("{\"stopTimes\":[$late,$ends,$gone]}")
        // Soonest first by when they really leave.
        assertEquals(listOf(null, "7"), board.departures.map { it.line })
        assertEquals(listOf(true, false), board.departures.map { it.cancelled })
        assertEquals(listOf(0, 4), board.departures.map { it.delayMinutes })
        assertNull(board.later)
        assertFailsWith<IOException> { Transitous.readDepartures("<html>busy</html>") }
        assertFailsWith<IOException> { Transitous.readDepartures("{\"error\":\"x\"}") }
    }

    @Test
    fun aLineIsCalledWhatTheStopsSignsCallIt() {
        fun line(display: String, short: String = "") = Transitous.readDepartures(
            "{\"stopTimes\":[{\"mode\":\"REGIONAL_RAIL\",\"displayName\":\"$display\",\"routeShortName\":\"$short\"," +
                "\"place\":{\"name\":\"A\",\"lat\":1.0,\"lon\":2.0,\"departure\":\"2026-12-23T12:00:00Z\"}}]}",
        ).departures.single().line
        // Berlin's, Prague's and Warsaw's trains on 24 December 2026.
        assertEquals("RB14", line("RB14 (18623)", "RB14"))
        assertEquals("S61", line("S61 (Os 28251)", "S61"))
        assertEquals("IC 17106/7 Lubuszanin", line("IC 17106/7 Lubuszanin (Px04)", "IC"))
        // A number that is no aside stays: it is how one finds the train.
        assertEquals("ICE 129", line("ICE 129", "ICE"))
        assertEquals("(12)", line("(12)"))
    }

    @Test
    fun aTrainOfSeveralTimetablesIsListedOnce() {
        fun row(feed: String, display: String, short: String, headsign: String, mode: String, time: String, track: String? = null, late: Int? = null) =
            "{\"mode\":\"$mode\",\"displayName\":\"$display\",\"tripShortName\":\"$short\",\"headsign\":\"$headsign\",\"tripId\":\"20261225_00:00_${feed}_$display$short\"," +
                "\"realTime\":${late != null},\"place\":{\"name\":\"A\",\"lat\":1.0,\"lon\":2.0,\"scheduledDeparture\":\"2026-12-25T$time:00Z\"," +
                "\"departure\":\"2026-12-25T$time:${if (late == null) "00" else "30"}Z\"${if (track == null) "" else ",\"track\":\"$track\""}}}"
        // Vienna's and Salzburg's main stations on 25 December 2026.
        val board = Transitous.readDepartures(
            "{\"stopTimes\":[" + listOf(
                row("sk-zsr", "RRR 7781", "7781", "Bratislava-Petržalka", "REGIONAL_RAIL", "00:10"),
                row("at-Railway", "S60", "S 7781", "Bratislava-Petržalka", "SUBURBAN", "00:10", track = "10"),
                row("at-Railway", "S80", "S 25080", "Wien Aspern Nord", "SUBURBAN", "00:20", track = "12"),
                row("at-Railway", "S80", "S 25480", "Wien Aspern Nord", "SUBURBAN", "00:20", track = "4"),
                row("at-Railway", "EN 414", "EN 414", "Stuttgart Hauptbahnhof", "NIGHT_RAIL", "02:55"),
                row("de-DELFI", "62N", "000414", "Hauptbahnhof", "LONG_DISTANCE", "02:55", track = "5", late = 0),
                row("si-nap", "EN 414", "EN 414", "Jesenice - Stuttgart Hbf", "REGIONAL_RAIL", "02:55", late = 0),
                row("de-DELFI", "ICE 461", "ICE 461", "Flughafen Wien", "HIGHSPEED_RAIL", "03:11", late = 0),
                row("de-DELFI", "90", "000461", "Flughafen Wien", "HIGHSPEED_RAIL", "03:11"),
                // One train in two parts, and a number that comes again an hour later.
                row("de-DELFI", "RE 7", "RE 5607", "Bonn", "REGIONAL_RAIL", "04:00"),
                row("de-DELFI", "RE 7", "RE 5607", "Krefeld", "REGIONAL_RAIL", "04:00"),
                row("at-Railway", "RE 7", "RE 5607", "Bonn", "REGIONAL_RAIL", "05:00"),
                row("a", "7", "12", "Harbour", "BUS", "06:00"),
                row("b", "7", "12", "Harbour", "BUS", "06:00"),
            ).joinToString(",") + "]}",
        )
        assertEquals(
            listOf(
                "S60 Bratislava-Petržalka 10", "S80 Wien Aspern Nord 12", "S80 Wien Aspern Nord 4", "EN 414 Stuttgart Hauptbahnhof 5",
                "ICE 461 Flughafen Wien null", "RE 7 Bonn null", "RE 7 Krefeld null", "RE 7 Bonn null", "7 Harbour null", "7 Harbour null",
            ),
            board.departures.map { "${it.line} ${it.headsign} ${it.track}" },
        )
        val night = board.departures.first { it.line == "EN 414" }
        assertTrue(night.realTime)
        assertEquals(LegMode.NightRail, night.mode)
        assertEquals("20261225_00:00_de-DELFI_62N000414", night.trip)
    }

    @Test
    fun theSameStopIsAskedForOnceAMinute(): Unit = runBlocking {
        val asked = ArrayList<String>()
        var status = 200
        val http = object : MapHttp {
            override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer {
                asked.add(url)
                return HttpAnswer(status, recorded().toByteArray())
            }
        }
        val waits = ArrayList<Long>()
        val transitous = Transitous(Transitous.SERVER, http, "de", clock = { now }, wait = { waits.add(it); now += it })
        val stop = GeoPoint(48.1852, 16.3761)
        val at = now + 30_000L
        transitous.departures(stop, at)
        transitous.departures(stop, at)
        assertEquals(
            listOf(
                "https://api.transitous.org/api/v5/stoptimes?center=48.185200,16.376100&radius=${Departures.RADIUS_METRES}" +
                    "&n=${Departures.PAGE}&time=2026-12-21T20%3A00%3A00Z&language=de",
            ),
            asked,
        )
        assertEquals(emptyList(), waits)
        // The page after it is another question, a second later.
        transitous.departures(stop, at, "LATER|1798027740")
        assertTrue(asked.last().endsWith("&pageCursor=LATER%7C1798027740"), asked.last())
        assertEquals(listOf(Transitous.GAP_MILLIS), waits)
        status = 429
        now += Transitous.KEEP_MILLIS
        assertEquals("The route server is busy. Try again in a minute.", assertFailsWith<RouteException> { transitous.departures(stop, at) }.message)
    }

    // -----------------------------------------------------------------------------------------
    // The places
    // -----------------------------------------------------------------------------------------

    @Test
    fun stationsAndStopsAreKnownInASearchAndAmongTheLastPlaces() {
        fun found(category: String, type: String) =
            Nominatim.read("[{\"lat\":\"48.1\",\"lon\":\"16.3\",\"name\":\"X\",\"display_name\":\"X, Y\",\"category\":\"$category\",\"type\":\"$type\"}]").single().kind
        assertEquals(PlaceKind.Stop, found("railway", "station"))
        assertEquals(PlaceKind.Stop, found("railway", "tram_stop"))
        assertEquals(PlaceKind.Stop, found("highway", "bus_stop"))
        assertEquals(PlaceKind.Found, found("railway", "rail"))
        assertEquals(PlaceKind.Found, found("highway", "residential"))

        val stop = MapPlace("Hall", "Stop", GeoPoint(1.0, 2.0), kind = PlaceKind.Stop)
        assertEquals(PlaceKind.Stop, assertNotNull(MapPlace.ofLine(stop.line())).kind)
        // Lines written before there were stops have four parts.
        assertEquals(PlaceKind.Found, assertNotNull(MapPlace.ofLine("Hall\tTown\t1.0\t2.0")).kind)
    }

    // -----------------------------------------------------------------------------------------
    // The card
    // -----------------------------------------------------------------------------------------

    private class Phone : MapsPlatform {
        val opened = ArrayList<String>()

        override fun follow(onFix: (MapFix) -> Unit): AutoCloseable = AutoCloseable { }

        override fun open(link: String): Boolean {
            opened.add(link)
            return true
        }

        // The map has to be a drawn one: only then does the app know its stops.
        override val drawTiles: ((TilePicture) -> Image?)? = { null }
    }

    private class Opened(val window: HeadlessWindow, val model: MapsModel, val server: SampleMapServer, val phone: Phone)

    private fun open(settings: SettingsStore = SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t16.0"))): Opened {
        val server = SampleMapServer { pixel }
        val phone = Phone()
        val model = MapsModel(server, null, settings, phone, null, clock = { now }, language = "en", zone = vienna)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { MapsView(model, mapsThemes(ThemeMode.Light)) }
        host = window
        window.loaded()
        return Opened(window, model, server, phone)
    }

    private fun HeadlessWindow.loaded() {
        repeat(600) {
            advance(0)
            renderFrame()
            if (Kpui.images.pendingCount == 0) {
                settle()
                return
            }
            Thread.sleep(5)
        }
        error("tiles are still loading")
    }

    // Past the gap a second request waits for.
    private fun HeadlessWindow.answered() {
        advance(Transitous.GAP_MILLIS)
        settle()
    }

    private fun HeadlessWindow.scrollDown(key: String) {
        val box = boundsOf(key)
        window.scroll(box.x + box.width / 2f, box.y + box.height / 2f, 0f, 4_000f)
        settle()
    }

    // Taps the map [dx], [dy] pixels beside the point [east], [north] of the island.
    private fun Opened.tapAt(east: Double, north: Double, dx: Float = 0f, dy: Float = 0f) {
        val point = SampleTown.point(east, north)
        window.click(195f + model.camera.screenX(point) + dx, 400f + model.camera.screenY(point) + dy)
        window.settle()
    }

    @Test
    fun aStopSaysWhatIsWrongWithItsLines() {
        val opened = open()
        val (window, departures) = opened.window to opened.model.departures
        opened.server.notices = true
        // Found by its name, as the map draws no stop there.
        opened.model.choose(MapPlace("Town Hall", "Stop", SampleTown.point(0.0, 0.0), kind = PlaceKind.Stop))
        window.answered()
        assertTrue(window.shows("2 notices"))
        // Behind one line: the departures come first.
        assertFalse(window.shows("Bus 7: works on View Street"))
        val works = departures.notices.first()
        assertEquals(listOf("7"), works.lines.map { it.line })
        assertEquals(listOf("Bus 7: works on View Street"), works.alerts.map { it.title })
        // The lift is a matter of the stop: said once, and after what may change a ride.
        assertEquals(setOf("1", "7"), departures.notices.last().lines.map { it.line }.toSet())

        window.click("departures-notices")
        window.settle()
        assertTrue(window.shows("Bus 7: works on View Street"))
        assertTrue(window.shows("Town Hall: the lift is out of order"))
        assertFalse(window.shows("5 minutes longer"))
        window.clickText("Bus 7: works on View Street")
        window.settle()
        assertTrue(window.shows("5 minutes longer"))
        window.clickText("More from the operator")
        assertEquals("https://transport.example/works", opened.phone.opened.last())
        window.click("departures-notices")
        window.settle()
        assertFalse(window.shows("Bus 7: works on View Street"))

        // Another stop starts anew, and one without notices says nothing of them.
        window.click("departures-notices")
        opened.tapAt(300.0, 0.0)
        window.answered()
        assertFalse(departures.noticesOpen)
        assertEquals(emptyList(), departures.notices)
        assertFalse(window.shows("notice"))
        assertEquals(2, opened.server.departuresAsked.size, "no request of their own")
    }

    @Test
    fun aMapOpenedAgainStillKnowsItsNamesAndStops() {
        open()
        assertTrue(host!!.shows("Element Avenue 1"))
        host?.dispose()
        // The app was closed and opened once more: its tiles' pictures are still in memory.
        val again = open()
        assertTrue(again.window.shows("Element Avenue 1"))
        assertTrue(again.window.shows("Sample map"), "whose map it is")
        assertEquals(emptyList(), again.server.asked, "nothing is fetched for it")
        again.tapAt(300.0, 0.0)
        assertEquals("Element Avenue 1", again.model.place?.name)
    }

    @Test
    fun aTapOnAStopShowsWhatLeavesIt() {
        val opened = open()
        assertTrue(opened.window.shows("Element Avenue 1"))
        assertEquals(emptyList(), opened.server.departuresAsked, "nothing is asked ahead")
        // Next to every stop is no stop.
        opened.tapAt(150.0, -200.0)
        assertNull(opened.model.place)

        opened.tapAt(300.0, 0.0, dy = 12f)
        val stop = assertNotNull(opened.model.place)
        assertEquals("Element Avenue 1", stop.name)
        assertEquals(PlaceKind.Stop, stop.kind)
        assertEquals(1, opened.server.departuresAsked.size)
        // The tram both ways, three minutes late towards the lighthouse.
        val first = opened.model.departures.coming.first { it.headsign == "Lighthouse" }
        assertEquals("1", first.line)
        assertEquals(3, first.delayMinutes)
        assertTrue(opened.window.shows("Lighthouse"))
        assertTrue(opened.window.shows("West Beach"))
        assertTrue(opened.window.shows(opened.model.departures.whenText(first)))
        assertTrue(opened.window.shows(opened.model.departures.clockTime(first.scheduled)))
        assertTrue(opened.window.shows("Departures, as of 21:00"))

        // A tap on a name counts as one on its mark.
        opened.tapAt(-300.0, 0.0, dx = 60f)
        assertEquals("Element Avenue -1", opened.model.place?.name)
        opened.window.answered()
        assertEquals(2, opened.server.departuresAsked.size)

        opened.window.click("place-close")
        opened.window.settle()
        assertNull(opened.model.place)
        assertFalse(opened.window.shows("West Beach"))
        // Where the list was, a finger moves the map again.
        opened.tapAt(0.0, -900.0)
        assertNull(opened.model.place)
        assertTrue(opened.window.find { it.key == "departures" }.isEmpty())
        // Among the last places it says what kind of stop it is, as its mark on the map does.
        opened.tapAt(350.0, 250.0)
        assertEquals("Canvas Museum", opened.model.place?.name)
        assertEquals("Underground station", opened.model.place?.detail)
    }

    @Test
    fun aLongLineNameLeavesTheDestinationItsRoom() {
        val opened = open()
        val window = opened.window
        opened.server.lineNames = mapOf("1" to "Hammersmith & City")
        opened.tapAt(300.0, 0.0)
        val names = window.find { it.isVisible && it.text.orEmpty().startsWith("Hammersmith") }
        val destinations = window.find { it.isVisible && (it.text == "Lighthouse" || it.text == "West Beach") }
        // Of the row that the sheet's edge cuts through, the destination can show while the badge, in its middle, does not.
        assertTrue(names.isNotEmpty() && destinations.size - names.size in 0..1, "${names.size} names, ${destinations.size} destinations: ${window.find { it.isVisible && it.text != null }.map { it.text }}")
        for ((name, destination) in names zip destinations) {
            assertTrue(name.bounds.right < destination.bounds.x, "${name.bounds} covers ${destination.bounds}")
            assertTrue(destination.bounds.width > 60f, "the destination is cut to ${destination.bounds.width}")
        }
    }

    @Test
    fun aStopThatShowsOnlyItsMarkSaysItsNameWhenTapped() {
        val opened = open(SettingsStore.inMemory(mapOf("camera" to "${0.5 + 200.0 / (256 shl 17)}\t0.5\t17.0")))
        opened.tapAt(255.0, -18.0)
        assertEquals("Element Avenue East", opened.model.place?.name)
        assertEquals("Bus stop", opened.model.place?.detail)
        opened.window.click("place-close")
        opened.window.settle()
        // Beside the mark a tap means the map, or the stop whose name stands there.
        opened.tapAt(255.0, -18.0, dx = -30f)
        assertNull(opened.model.place)
        opened.tapAt(255.0, -18.0, dx = 60f)
        assertEquals("Element Avenue 1", opened.model.place?.name)
    }

    @Test
    fun theMinutesCountDownWithoutARequest() {
        val opened = open()
        opened.tapAt(300.0, 0.0)
        val departures = opened.model.departures
        val first = departures.coming.first()
        val count = departures.coming.size
        now = first.time - 180_000L
        opened.window.advance(10_000)
        opened.window.renderFrame()
        assertEquals("3 min", departures.whenText(first))
        assertTrue(opened.window.shows("3 min"))
        now = first.time + 10_000L
        opened.window.advance(10_000)
        assertEquals("now", departures.whenText(first))
        // What has left is no longer there.
        now = first.time + 60_000L
        opened.window.advance(10_000)
        opened.window.renderFrame()
        assertEquals(count - 1, departures.coming.size)
        assertEquals(1, opened.server.departuresAsked.size)

        // Refresh asks for the lines from now on, and "Later" for the page after them.
        opened.window.click("departures-refresh")
        opened.window.settle()
        assertEquals(2, opened.server.departuresAsked.size)
        val page = departures.coming.size
        opened.window.scrollDown("departures")
        opened.window.click("departures-later")
        opened.window.answered()
        assertEquals(3, opened.server.departuresAsked.size)
        assertTrue("pageCursor=LATER" in opened.server.departuresAsked.last())
        assertTrue(departures.coming.size > page)
        assertEquals(departures.coming.size, departures.coming.distinctBy { it.headsign to it.time }.size, "no line twice")
        assertEquals(departures.coming.map { it.time }.sorted(), departures.coming.map { it.time })
    }

    @Test
    fun withoutAnAnswerWhatWasThereStays() {
        val opened = open()
        opened.server.offline = true
        opened.tapAt(300.0, 0.0)
        assertTrue(opened.window.shows("The timetable did not answer. Is there a connection?"))
        opened.server.offline = false
        now += 60_000L
        opened.window.click("departures-refresh")
        opened.window.settle()
        assertTrue(opened.window.shows("Lighthouse"))
        assertFalse(opened.window.shows("The timetable did not answer. Is there a connection?"))
        opened.server.offline = true
        now += 60_000L
        opened.window.click("departures-refresh")
        opened.window.settle()
        assertTrue(opened.window.shows("The timetable did not answer. Is there a connection?"))
        assertTrue(opened.window.shows("Lighthouse"))
    }

    @Test
    fun aStopsCardThrownDownGoesOnDown() {
        val opened = open()
        val window = opened.window
        opened.tapAt(300.0, 0.0)
        assertEquals("Element Avenue 1", opened.model.place?.name)
        // Found by its name, since a card on its way out takes no input.
        fun card() = window.find { it.text == "Element Avenue 1" }.maxOf { it.bounds.y }
        val rest = card()
        window.swipe("place-card", 0f, 120f)
        assertNull(opened.model.place)
        window.renderFrame()
        window.advance(60)
        window.renderFrame()
        val gone = card()
        assertTrue(gone > rest + 150f, "from $rest to $gone")
        window.settle()
        // The next stop's card is where it belongs again.
        opened.tapAt(300.0, 0.0)
        assertEquals(rest, card(), 0.5f)
    }

    @Test
    fun aStopUnderItsCardMovesUpAndDirectionsStartFromTheCard() {
        // The town's middle further up, so that the avenue lies low on the map.
        val opened = open(SettingsStore.inMemory(mapOf("camera" to "0.5\t${0.5 - 250.0 / (256 shl 16)}\t16.0")))
        opened.tapAt(300.0, 0.0)
        assertEquals("Element Avenue 1", opened.model.place?.name)
        val card = opened.window.boundsOf("place-card")
        val shown = 400f + opened.model.camera.screenY(SampleTown.point(300.0, 0.0))
        assertTrue(shown < card.top - 20f, "the stop shows at $shown, the card begins at ${card.top}")

        opened.window.click("place-directions")
        opened.window.settle()
        assertEquals("Element Avenue 1", opened.model.directions.to?.name)
        assertNull(opened.model.place)
        // With the directions open a stop on the map is only a part of the map.
        val asked = opened.server.departuresAsked.size
        assertFalse(opened.model.tapStop(opened.model.camera.screenX(SampleTown.point(300.0, 0.0)), opened.model.camera.screenY(SampleTown.point(300.0, 0.0))))
        assertEquals(asked, opened.server.departuresAsked.size)
    }

    @Test
    fun withoutARouteServerAStopIsJustAName() {
        val opened = open(SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t16.0", "routes" to "")))
        opened.tapAt(300.0, 0.0)
        assertNull(opened.model.place)
        assertEquals(emptyList(), opened.server.departuresAsked)
    }

    // -----------------------------------------------------------------------------------------
    // The way of a line
    // -----------------------------------------------------------------------------------------

    private fun HeadlessWindow.has(key: String) = find { it.key == key }.isNotEmpty()

    @Test
    fun aTapOnADepartureShowsItsWayAndItsStops() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        val departures = model.departures
        opened.tapAt(300.0, 0.0)
        window.scrollDown("departures")
        window.window.scroll(195f, 600f, 0f, -4_000f)
        window.settle()
        assertEquals(emptyList(), opened.server.tripsAsked, "no way is asked for ahead")
        val before = model.camera
        val index = departures.coming.indexOfFirst { it.headsign == "Lighthouse" }
        val tapped = departures.coming[index]
        window.click("departure-$index")
        window.answered()
        assertEquals(1, opened.server.tripsAsked.size)
        val run = assertNotNull(departures.way)
        // From one end of the avenue to the other, and this stop where the tram is now due.
        assertEquals(20, run.calls.size)
        assertEquals(10, run.here)
        assertEquals("Element Avenue 1", run.calls[run.here].name)
        assertEquals(tapped.time, run.calls[run.here].departure)
        assertTrue(window.has("line-way-map"))
        assertTrue(window.shows("Null Island Transport"))
        assertTrue(window.shows("Element Avenue 1"))
        assertTrue(window.shows("Render Bridge"))
        assertTrue(window.shows(departures.clockTime(tapped.time)))
        assertTrue(window.shows(departures.clockTime(tapped.scheduled)), "it is late")
        // What lies ahead is all in sight between the search bar and the card.
        for (call in run.calls.drop(run.here)) {
            val x = 195f + model.camera.screenX(call.point)
            val y = 400f + model.camera.screenY(call.point)
            assertTrue(x in 0f..(390f - 64f), "${call.name} is at $x")
            assertTrue(y > MapsModel.SEARCH_BAR && y < window.boundsOf("place-card").top, "${call.name} is at $y")
        }

        // The stops before wait behind one line.
        assertFalse(window.has("way-stop-9"))
        assertTrue(window.shows("10 stops before · from Element Avenue -9"))
        window.click("way-earlier")
        window.settle()
        assertTrue(window.has("way-stop-9") && window.has("way-stop-0"))

        // A minute later the live data is asked for again, and the map stays where it is.
        model.panBy(30f, 20f)
        val moved = model.camera
        now += Transitous.KEEP_MILLIS
        opened.server.tramDelay = 7
        window.click("departures-refresh")
        window.answered()
        assertEquals(2, opened.server.tripsAsked.size)
        assertEquals(1, opened.server.departuresAsked.size)
        assertEquals(tapped.scheduled + 7 * 60_000L, departures.way?.let { it.calls[it.here].departure })
        assertEquals(moved, model.camera)

        // Back to the list, to where the map was, and only then does the card close.
        assertTrue(model.back())
        window.settle()
        assertNull(departures.way)
        assertFalse(window.has("line-way-map"))
        assertTrue(window.has("departure-$index"))
        assertEquals(before, model.camera)
        assertEquals(1, opened.server.departuresAsked.size)
        assertTrue(model.back())
        assertNull(model.place)
    }

    @Test
    fun aStopOnTheWayOpensItsOwnDepartures() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        opened.tapAt(300.0, 0.0)
        window.click("departure-${model.departures.coming.indexOfFirst { it.headsign == "Lighthouse" }}")
        window.answered()
        window.click("way-stop-12")
        window.answered()
        assertEquals("Element Avenue 3", model.place?.name)
        assertNull(model.departures.followed)
        assertFalse(window.has("line-way-map"))
        assertEquals(2, opened.server.departuresAsked.size)
        assertTrue(window.has("departure-0"))

        // The card's cross closes all of it, and the same stop starts with its list again.
        window.click("departure-0")
        window.answered()
        assertTrue(window.has("line-way-map"))
        val shown = model.camera
        window.click("place-close")
        window.settle()
        assertNull(model.place)
        assertFalse(window.has("line-way-map"))
        assertEquals(shown, model.camera)
        model.choose(MapPlace("Element Avenue 3", "Stop", SampleTown.point(900.0, 0.0), kind = PlaceKind.Stop))
        window.answered()
        assertNull(model.departures.followed)
        assertTrue(window.has("departure-0"))
    }

    @Test
    fun aWayThatDoesNotComeSaysSo() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        opened.tapAt(300.0, 0.0)
        val before = model.camera
        opened.server.offline = true
        window.click("departure-0")
        window.answered()
        assertTrue(window.shows("The timetable did not answer. Is there a connection?"))
        assertEquals(before, model.camera)
        opened.server.offline = false
        window.click("departures-refresh")
        window.answered()
        assertNotNull(model.departures.way)
        assertFalse(window.shows("The timetable did not answer. Is there a connection?"))
        window.click("way-back")
        window.settle()
        assertTrue(window.has("departure-0"))
        assertEquals(before, model.camera)
    }

    @Test
    fun aRunIsCutWhereItsStopIs() {
        fun stop(name: String, east: Double, north: Double, minute: Int) =
            RouteStop(name, SampleTown.point(east, north), arrival = now + minute * 60_000L, departure = now + minute * 60_000L, scheduledDeparture = now + minute * 60_000L)

        fun leg(calls: List<RouteStop>, path: List<GeoPoint>) =
            RouteLeg(LegMode.Tram, calls.first(), calls.last(), now, now, now, now, stops = calls.subList(1, calls.size - 1), path = path)

        fun leaving(stop: RouteStop, name: String = stop.name) = Departure(LegMode.Tram, "1", "Loop", name, stop.departure!!)

        // Round a square and through its first stop once more.
        val calls = listOf(stop("Gate", 0.0, 0.0, 0), stop("Mill", 1000.0, 0.0, 3), stop("Hill", 1000.0, 1000.0, 6), stop("Gate", 0.0, 0.0, 12), stop("End", -500.0, 0.0, 14))
        val corners = listOf(0.0 to 0.0, 1000.0 to 0.0, 1000.0 to 1000.0, 0.0 to 1000.0, 0.0 to 0.0, -500.0 to 0.0).map { (x, y) -> SampleTown.point(x, y) }
        val loop = leg(calls, corners)
        assertEquals(0, LineRun(loop, leaving(calls[0]), calls[0].point).here)
        val second = LineRun(loop, leaving(calls[3]), calls[3].point)
        assertEquals(3, second.here)
        val gate = Mercator.x(calls[0].point.longitude)
        assertTrue(second.aheadX.all { it <= gate + 1e-9 }, "the loop is behind")
        assertEquals(Mercator.x(calls[1].point.longitude), second.passedX.max(), 1e-9)
        // Another name at the same minute, and the cut between two corners.
        val mid = stop("Mill", 400.0, 10.0, 1)
        val between = LineRun(leg(listOf(calls[0], mid, calls[4]), corners), leaving(mid, "Mill, platform 2"), mid.point)
        assertEquals(1, between.here)
        assertEquals(2, between.passedX.size)
        assertEquals(Mercator.x(mid.point.longitude), between.aheadX.first(), 1e-9)
        // Without a shape the line goes from stop to stop.
        val plain = LineRun(leg(calls, emptyList()), leaving(calls[2]), calls[2].point)
        assertEquals(3, plain.aheadX.size)
        assertEquals(4, plain.passedX.size)
    }

    // -----------------------------------------------------------------------------------------
    // Read aloud
    // -----------------------------------------------------------------------------------------

    private fun HeadlessWindow.read(): List<String> = window.semantics().dump().lines().map { it.trim() }

    private fun HeadlessWindow.press(label: String) {
        val tree = window.semantics()
        assertTrue(window.performAccessibilityAction(assertNotNull(tree.find(label), "no \"$label\" in\n${tree.dump()}").id, AccessibilityAction.Default))
        settle()
    }

    @Test
    fun aScreenReaderFindsTheStopsOnTheMap() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        assertTrue("Button \"Element Avenue 1, Tram stop\"" in window.read(), "${window.read()}")
        // Not while the map is dragged, and then where it came to rest.
        window.window.mouseDown(195f, 300f)
        window.window.mouseMove(195f, 330f)
        window.renderFrame()
        assertTrue(window.read().none { "Tram stop" in it })
        window.window.mouseUp(195f, 330f)
        window.settle()
        val button = window.window.semantics().find("Element Avenue 1, Tram stop")!!.bounds
        val point = SampleTown.point(300.0, 0.0)
        assertEquals(195f + model.camera.screenX(point), button.x + button.width / 2f, 1f)
        assertEquals(400f + model.camera.screenY(point), button.y + button.height / 2f, 1f)
        window.press("Element Avenue 1, Tram stop")
        assertEquals("Element Avenue 1", model.place?.name)
        assertEquals(1, opened.server.departuresAsked.size)
        // The card says what came up, and its stop is the pin on the map now.
        val tree = window.window.semantics()
        val card = tree.nodes.single { it.liveRegion == LiveRegion.Polite && "Element Avenue 1" in tree.spokenText(it.id) }
        assertEquals("Element Avenue 1 Departures, as of 21:00", tree.spokenText(card.id))
        assertNull(tree.find("Element Avenue 1, Tram stop"))
        assertTrue("Heading \"Element Avenue 1\"" in window.read())
        // With the directions open a stop is only a part of the map, for a finger as well.
        window.click("place-directions")
        window.settle()
        assertTrue(window.read().none { "Tram stop" in it }, "${window.read()}")
    }

    @Test
    fun aLinesWayIsReadAStopAtATime() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        opened.tapAt(300.0, 0.0)
        val tram = model.departures.coming.first { it.headsign == "Lighthouse" }
        window.press("Tram 1 to Lighthouse, platform 1, ${model.departures.whenText(tram)}, 3 min late, show its stops")
        window.answered()
        val read = window.read()
        assertTrue("Heading \"Tram 1 to Lighthouse\"" in read, "$read")
        assertTrue("Text \"This stop, Element Avenue 1, ${model.departures.clockTime(tram.time)}, 3 min late, platform 1\"" in read, "$read")
        assertTrue(read.any { it.startsWith("Button \"Render Bridge, ") && it.endsWith("3 min late, show its departures\"") }, "$read")
        assertTrue(read.any { "the last stop" in it })
        window.press("10 stops before, from Element Avenue -9, show")
        assertTrue(window.has("way-stop-9"))
        window.press("Back to the departures")
        assertNull(model.departures.followed)
    }

    @Test
    fun anOpenNoticeIsReadToItsEnd() {
        val opened = open()
        val window = opened.window
        opened.server.notices = true
        opened.model.choose(MapPlace("Town Hall", "Stop", SampleTown.point(0.0, 0.0), kind = PlaceKind.Stop))
        window.answered()
        window.press(window.window.semantics().nodes.first { it.label.startsWith("2 notices, about ") }.label)
        assertTrue(window.window.semantics().nodes.none { "5 minutes longer" in it.label })
        window.press("Bus 7: works on View Street")
        assertTrue(window.window.semantics().nodes.any { it.label.startsWith("Bus 7: works on View Street. ") && "5 minutes longer" in it.label })
        assertNotNull(window.window.semantics().find("The operator's page"))
    }
}
