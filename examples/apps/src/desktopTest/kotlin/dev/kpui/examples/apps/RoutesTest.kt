package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.maps.Directions
import dev.kpui.examples.apps.maps.DirectionsPanels
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.HttpAnswer
import dev.kpui.examples.apps.maps.LegMode
import dev.kpui.examples.apps.maps.MapFix
import dev.kpui.examples.apps.maps.MapHttp
import dev.kpui.examples.apps.maps.MapPlace
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsPlatform
import dev.kpui.examples.apps.maps.MapsScreen
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.PlaceFinder
import dev.kpui.examples.apps.maps.PlaceKind
import dev.kpui.examples.apps.maps.Polyline
import dev.kpui.examples.apps.maps.PlaceTag
import dev.kpui.examples.apps.maps.RouteEnd
import dev.kpui.examples.apps.maps.RouteException
import dev.kpui.examples.apps.maps.RouteRequest
import dev.kpui.examples.apps.maps.Itinerary
import dev.kpui.examples.apps.maps.MapCamera
import dev.kpui.examples.apps.maps.RouteLeg
import dev.kpui.examples.apps.maps.RouteStop
import dev.kpui.examples.apps.maps.routeOnMap
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.SavedRoutes
import dev.kpui.examples.apps.maps.ServiceAlert
import dev.kpui.examples.apps.maps.TimeMode
import dev.kpui.examples.apps.maps.Transitous
import dev.kpui.examples.apps.maps.TravelMode
import dev.kpui.examples.apps.weather.Json
import dev.kpui.examples.apps.maps.mapsThemes
import dev.kpui.examples.apps.maps.thinned
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The maps app's directions (W8): Transitous's answers read as they come (three answers
 * recorded from the real server once, by hand, in `resources/transitous/`), what the app asks
 * and how often, the list, a route's details, the route on the map, swapping the ends, the
 * times, and what the user sees when no answer comes. The screens run against
 * [SampleMapServer], whose island has a tram and a bus; nothing here asks a real server.
 *
 * The recorded answers are Transitous's own, with its debug output and the walking
 * instructions (`steps`, which the app does not read) left out to keep them small:
 *
 * - `graz-wien.json`: Graz Hauptbahnhof to Wien Hauptbahnhof on 22 December 2026 at 09:00, the
 *   first route (a direct train) and the fifth (tram 6, a FlixBus coach and tram 18).
 * - `stephansplatz-schoenbrunn.json`: Vienna's Stephansplatz to Schönbrunn, the same morning.
 * - `munich-realtime.json`: Munich's Hauptbahnhof to Marienplatz on 21 December at 22:08,
 *   with live data: the S2 left three minutes late.
 */
class RoutesTest {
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

    private fun recorded(name: String): String =
        RoutesTest::class.java.getResource("/transitous/$name")!!.readText(Charsets.UTF_8)

    private fun clock(millis: Long): String = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(millis).atZone(vienna))

    // -----------------------------------------------------------------------------------------
    // Reading Transitous's answers
    // -----------------------------------------------------------------------------------------

    @Test
    fun polylinesDecodeAtTheirPrecision() {
        // Google's own example, at a precision of 5.
        val points = Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5)
        assertEquals(listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453)), points)
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", Polyline.encode(points, 5))
        // And back again at MOTIS's 6, with negative steps.
        val path = listOf(GeoPoint(47.072601, 15.416601), GeoPoint(47.0716, 15.418674), GeoPoint(-0.000001, -0.5))
        assertEquals(path, Polyline.decode(Polyline.encode(path)))
    }

    @Test
    fun aRecordedAnswerFromGrazToViennaIsRead() {
        val plan = Transitous.read(recorded("graz-wien.json"))
        assertEquals(2, plan.transit.size)
        assertEquals(emptyList(), plan.direct, "too far to walk")

        val train = plan.transit[0]
        assertEquals(listOf(LegMode.Walk, LegMode.RegionalRail, LegMode.Walk), train.legs.map { it.mode })
        assertEquals("09:14", clock(train.start))
        assertEquals("11:48", clock(train.end))
        assertEquals(0, train.transfers)
        val ride = train.rides.single()
        assertEquals("WB 1002", ride.line)
        assertEquals("Graz Hauptbahnhof", ride.from.name)
        assertTrue(ride.to.name.startsWith("Wien"), ride.to.name)
        assertFalse(ride.realTime)
        assertEquals(0, ride.delayMinutes)
        // The line's way: thousands of points at a precision of 6, from Graz to Vienna.
        assertTrue(ride.path.size > 1000, "${ride.path.size} points")
        assertTrue(abs(ride.path.first().latitude - 47.07) < 0.01 && abs(ride.path.first().longitude - 15.42) < 0.01, "${ride.path.first()}")
        assertTrue(abs(ride.path.last().latitude - 48.18) < 0.02 && abs(ride.path.last().longitude - 16.38) < 0.02, "${ride.path.last()}")
        // The route's box holds both cities.
        val box = assertNotNull(train.box)
        assertTrue(box.south < 47.08 && box.north > 48.18 && box.west < 15.42 && box.east > 16.37, "$box")

        val coach = plan.transit[1]
        assertEquals(2, coach.transfers)
        assertEquals(listOf("6", "FlixBus 096", "18"), coach.rides.map { it.line })
        assertEquals(listOf(LegMode.Tram, LegMode.Coach, LegMode.Tram), coach.rides.map { it.mode })
        assertEquals(rgb(0x939300), coach.rides[0].color)
        assertEquals(rgb(0x73D700), coach.rides[1].color)
        // A line that names no colour gets its kind's.
        assertEquals(LegMode.Tram.color, coach.rides[2].color)
        assertEquals("A", coach.rides[0].from.track)
        assertEquals("Schulzentrum St. Peter", coach.rides[0].headsign)
        assertEquals("Graz Jakominiplatz", coach.rides[0].to.name)
        assertTrue(coach.walkMinutes > 0)
    }

    @Test
    fun theOperatorsNoticesInParisAreRead() {
        val route = Transitous.read(recorded("paris-alerts.json")).transit.single()
        val rer = route.rides.first { it.line == "A" }
        val loud = rer.notices.loud
        assertEquals("RER A : trafic perturbé sur toute la ligne", loud.first().title)
        // The web page's markup is gone, and its codes are letters.
        assertTrue(loud.first().text!!.startsWith("Le trafic est perturbé sur l'ensemble de la ligne.\nPour plus d'informations"), loud.first().text)
        assertTrue(rer.notices.quiet.any { "ascenseur" in it.title }, "a lift out of order is at hand, not in the way")
        assertTrue(loud.none { "ascenseur" in it.title })
        assertTrue(rer.trip!!.isNotEmpty())
        // A notice counts while its time covers the ride's.
        val alert = loud.first()
        assertTrue(alert.during(rer.start, rer.end))
        assertFalse(alert.during(rer.start + 86_400_000L, rer.end + 86_400_000L))
        // An end in 1970 is none at all.
        val lift = rer.notices.quiet.first { "ascenseur" in it.title }
        assertTrue(lift.during(rer.start + 86_400_000L, rer.end + 86_400_000L))
        // A kept journey keeps them.
        val again = Transitous.itinerary(Json.parse(Json.write(Transitous.write(route))))!!
        assertEquals(loud.map { it.title to it.text }, again.rides.first { it.line == "A" }.notices.loud.map { it.title to it.text })
        assertTrue(again.rides.first { it.line == "A" }.notices.quiet.first { it.title == lift.title }.during(rer.end + 86_400_000L, rer.end + 86_400_000L))
        assertEquals("a < b & c\n» done &nosuch;", ServiceAlert.plain("<p>a &lt; b &amp;&nbsp; c</p><b>&#187; done</b> &nosuch;"))
    }

    @Test
    fun aRecordedAnswerInViennaHasLinesColoursAndStops() {
        val plan = Transitous.read(recorded("stephansplatz-schoenbrunn.json"))
        assertEquals(3, plan.transit.size)
        val change = plan.transit[0]
        assertEquals(listOf("U1", "U4"), change.rides.map { it.line })
        assertEquals(rgb(0xE3000F), change.rides[0].color)
        assertEquals(rgb(0x319F49), change.rides[1].color)
        assertEquals(Color.White, change.rides[1].textColor)
        assertEquals("Wien Hütteldorf", change.rides[1].headsign)
        assertEquals("Wiener Linien GmbH & Co KG", change.rides[1].agency)
        val u4 = change.rides[1]
        assertEquals("Wien Karlsplatz", u4.from.name)
        assertEquals("2", u4.from.track)
        assertEquals("Wien Schönbrunn", u4.to.name)
        assertEquals(5, u4.stops.size)
        assertEquals("Wien Kettenbrückengasse", u4.stops.first().name)
        assertEquals("09:14", clock(u4.stops.first().departure!!))
        assertEquals(1, change.transfers)
        assertEquals("33 min", Directions.duration(change.duration))

        // The third goes by the U3 and tram 60, which names no colour.
        assertEquals(listOf(LegMode.Subway, LegMode.Tram), plan.transit[2].rides.map { it.mode })
    }

    @Test
    fun liveDataShowsAsDelays() {
        val plan = Transitous.read(recorded("munich-realtime.json"))
        val s2 = plan.transit[0].rides.single()
        assertEquals("S2", s2.line)
        assertEquals(LegMode.Suburban, s2.mode)
        assertTrue(s2.realTime)
        assertEquals(3, s2.delayMinutes)
        assertEquals("22:09", clock(s2.scheduledStart))
        assertEquals("22:12", clock(s2.start))
        assertTrue(plan.transit[0].realTime)
        // Walking all the way is offered beside the trains, as MOTIS's `direct`.
        val walk = plan.direct.single()
        assertTrue(walk.direct)
        assertEquals(LegMode.Walk, walk.legs.single().mode)
        // 1062 seconds as MOTIS's whole minutes have it.
        assertEquals("17 min", Directions.duration(walk.duration))
        assertEquals(3, plan.all.size)
        // The cursors for the connections before and after, as MOTIS writes them.
        assertEquals("EARLIER|1797887160", plan.earlier)
        assertEquals("LATER|1797888120", plan.later)
    }

    @Test
    fun aTrainIsCalledWhatTheSignsAtThePlatformSay() {
        // As Transitous names them: the route's short name, the name for display, the run's own.
        fun line(short: String, display: String, run: String): String? {
            val end = """"name":"A","lat":50.1,"lon":8.6"""
            val leg = """{"mode":"HIGHSPEED_RAIL","from":{$end},"to":{$end},"startTime":"2026-12-21T20:00:00Z","endTime":"2026-12-21T21:00:00Z",""" +
                """"routeShortName":"$short","displayName":"$display","tripShortName":"$run"}"""
            val ride = Transitous.read("""{"itineraries":[{"legs":[$leg]}],"direct":[]}""").transit.single()
            // A kept journey calls it the same.
            assertEquals(ride.rides.single().line, Transitous.itinerary(Json.parse(Json.write(Transitous.write(ride))))!!.rides.single().line)
            return ride.rides.single().line
        }
        assertEquals("ICE 276", line("12", "ICE 276", "ICE 276"))
        assertEquals("NJ 468", line("NJ", "NJ 468", "NJ 468"))
        assertEquals("OUIGO 7805", line("", "OUIGO 7805", "7805"))
        assertEquals("RE5", line("RE5", "RE5 (79404)", "079404"))
        assertEquals("IC1", line("IC1", "IC1", "732"))
        assertNull(line("", "GN004500", "GN004500"), "a code, said by nobody")
    }

    @Test
    fun whatIsNotAnAnswerSaysSo() {
        assertFailsWith<RouteException> { Transitous.read("<html>busy</html>") }
        assertFailsWith<RouteException> { Transitous.read("{\"error\":\"x\"}") }
        val empty = Transitous.read("{\"itineraries\":[],\"direct\":[]}")
        assertEquals(0, empty.all.size)
    }

    // -----------------------------------------------------------------------------------------
    // What the app asks Transitous, and how often
    // -----------------------------------------------------------------------------------------

    private class Recorder(var answer: HttpAnswer = HttpAnswer(200, "{\"itineraries\":[],\"direct\":[]}".toByteArray())) : MapHttp {
        val asked = ArrayList<String>()
        var offline = false

        override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer {
            asked.add(url)
            if (offline) throw IOException("No connection")
            return answer
        }
    }

    @Test
    fun theRequestNamesThePlacesTheTimeAndTheWay() {
        val transitous = Transitous("https://api.transitous.org/", Recorder(), "de", clock = { now })
        val graz = GeoPoint(47.0726, 15.4166)
        val vienna = GeoPoint(48.1851, 16.3762)
        val at = Instant.parse("2026-12-22T08:00:30Z").toEpochMilli()
        assertEquals(
            "https://api.transitous.org/api/v5/plan?fromPlace=47.072600,15.416600&toPlace=48.185100,16.376200" +
                "&time=2026-12-22T08%3A00%3A00Z&transitModes=TRANSIT&directModes=WALK&language=de",
            transitous.address(RouteRequest(graz, vienna, at)),
        )
        val arrive = transitous.address(RouteRequest(graz, vienna, at, TimeMode.ArriveBy))
        assertTrue("&arriveBy=true" in arrive, arrive)
        // A way without transit asks for no transit, and a longer way than a walk to a stop.
        val car = transitous.address(RouteRequest(graz, vienna, at, travel = TravelMode.Car))
        assertTrue("&transitModes=&directModes=CAR&maxDirectTime=3600" in car, car)
        assertTrue("directModes=BIKE" in transitous.address(RouteRequest(graz, vienna, at, travel = TravelMode.Bike)))
        // A page before or after: the same question with the answer's cursor.
        val later = transitous.address(RouteRequest(graz, vienna, at, cursor = "LATER|1797932760"))
        assertTrue(later.endsWith("&pageCursor=LATER%7C1797932760"), later)
    }

    @Test
    fun theSameQuestionIsAnsweredFromMemoryAndRequestsKeepTheirDistance(): Unit = runBlocking {
        val http = Recorder(HttpAnswer(200, recorded("munich-realtime.json").toByteArray()))
        val waits = ArrayList<Long>()
        val transitous = Transitous(Transitous.SERVER, http, "en", clock = { now }, wait = { waits.add(it); now += it })
        val request = RouteRequest(GeoPoint(48.1402, 11.56), GeoPoint(48.1374, 11.5755), now)
        transitous.plan(request)
        transitous.plan(request)
        assertEquals(1, transitous.requests)
        assertEquals(emptyList(), waits)
        // Another question at once waits for the gap.
        transitous.plan(request.copy(travel = TravelMode.Walk))
        assertEquals(2, transitous.requests)
        assertEquals(listOf(Transitous.GAP_MILLIS), waits)
        // A minute later the first answer is no longer taken.
        now += Transitous.KEEP_MILLIS
        transitous.plan(request)
        assertEquals(3, transitous.requests)
    }

    @Test
    fun refusalsAreReadOut(): Unit = runBlocking {
        val http = Recorder(HttpAnswer(400, "{\"error\":\"toPlace not found\"}".toByteArray()))
        val transitous = Transitous(Transitous.SERVER, http, "en", clock = { now }, wait = { now += it })
        val request = RouteRequest(GeoPoint(48.0, 11.0), GeoPoint(48.1, 11.1), now)
        assertEquals("The route server said: toPlace not found", assertFailsWith<RouteException> { transitous.plan(request) }.message)
        http.answer = HttpAnswer(429, ByteArray(0))
        assertEquals("The route server is busy. Try again in a minute.", assertFailsWith<RouteException> { transitous.plan(request) }.message)
        http.answer = HttpAnswer(503, ByteArray(0))
        assertEquals("The route server has a problem (503). Try again later.", assertFailsWith<RouteException> { transitous.plan(request) }.message)
        http.offline = true
        assertFailsWith<IOException> { transitous.plan(request) }
    }

    // -----------------------------------------------------------------------------------------
    // The screens
    // -----------------------------------------------------------------------------------------

    private class Phone(val at: GeoPoint? = null) : MapsPlatform {
        var onFix: ((MapFix) -> Unit)? = null
        val opened = ArrayList<String>()

        override fun follow(onFix: (MapFix) -> Unit): AutoCloseable {
            this.onFix = onFix
            return AutoCloseable { this.onFix = null }
        }

        /** The phone says where it is. */
        fun report() {
            onFix?.invoke(MapFix(at!!, 20f))
        }

        override fun open(link: String): Boolean {
            opened.add(link)
            return true
        }
    }

    private class Allowing(var answer: PermissionState = PermissionState.Granted) : PlatformAsker {
        var asked = 0
        var settingsOpened = 0

        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A {
            request as PermissionRequest
            if (request.ask) asked++
            // A look without asking cannot tell that it was refused for good.
            val state = if (request.ask || answer == PermissionState.Granted) answer else PermissionState.Denied
            return PermissionAnswer(request.permissions.associateWith { state }) as A
        }

        override suspend fun openSettings() {
            settingsOpened++
        }
    }

    private class Opened(val window: HeadlessWindow, val model: MapsModel, val server: SampleMapServer, val phone: Phone?)

    private fun open(phone: Phone? = null, width: Int = 390, height: Int = 800, settings: SettingsStore = SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0")), server: SampleMapServer = SampleMapServer { pixel }, user: Allowing = Allowing()): Opened {
        val model = MapsModel(server, null, settings, phone, phone?.let { user }, clock = { now }, language = "en", zone = vienna)
        val view = MapsView(model, mapsThemes(ThemeMode.Light))
        // Another start of the app: the window before is gone, and with it what it waited for.
        host?.dispose()
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { view }
        host = window
        window.settle()
        return Opened(window, model, server, phone)
    }

    // Whether a screen reader finds [text], however it is broken into lines.
    private fun HeadlessWindow.says(text: String): Boolean = text in window.semantics().dump()

    // Scrolls the list [key] down by a sheet's height.
    private fun HeadlessWindow.scrollDown(key: String) {
        val box = boundsOf(key)
        window.scroll(box.x + box.width / 2f, box.y + box.height / 2f, 0f, 400f)
        settle()
    }

    // Past the gap a second request waits for, and the panels' motion.
    private fun HeadlessWindow.answered() {
        advance(Transitous.GAP_MILLIS + 300)
        renderFrame()
        settle()
    }

    private val museum get() = SampleTown.places.first { it.name == "Canvas Museum" }
    private val harbour get() = SampleTown.places.first { it.name == "Harbour" }

    @Test
    fun directionsFromAPlaceListTheRoutesAndShowOneInDetail() {
        val (window, model, server) = open().let { Triple(it.window, it.model, it.server) }
        model.choose(harbour)
        window.settle()
        window.click("place-directions")
        window.settle()
        val directions = model.directions
        assertTrue(directions.open)
        assertEquals("Harbour", directions.to?.name)
        // Without a way to know the phone's place, the start is typed first.
        assertNull(directions.from)
        assertEquals(RouteEnd.From, directions.editing)
        assertEquals(emptyList(), server.plansAsked, "nothing to ask with one end")

        directions.type(RouteEnd.From, "museum")
        window.settle()
        window.advance(PlaceFinder.PAUSE_MILLIS)
        window.settle()
        // Without Enter: the places come while they are typed.
        assertEquals(1, server.suggestionsAsked.size)
        assertEquals(emptyList(), server.searchesAsked)
        assertTrue(window.shows("Canvas Museum"))
        window.clickText("Canvas Museum")
        window.answered()
        assertEquals("Canvas Museum", directions.from?.name)
        assertEquals(1, server.plansAsked.size)
        val asked = server.plansAsked.single()
        assertTrue("fromPlace=${museum.point.latitude.fmt()},${museum.point.longitude.fmt()}" in asked, asked)
        assertTrue("toPlace=${harbour.point.latitude.fmt()},${harbour.point.longitude.fmt()}" in asked, asked)
        assertTrue("time=2026-12-21T20%3A00%3A00Z" in asked, asked)

        // Two ways by tram and bus, and the walk, since the places are close.
        assertEquals(3, directions.options.size)
        val first = directions.options[0]
        assertTrue(window.shows("${clock(first.start)} – ${clock(first.end)}"), "the first route's times")
        assertEquals("21:00", clock(first.start))
        assertTrue(window.shows("1 change"))
        assertTrue(window.shows("+3"), "the tram's delay")
        window.scrollDown("route-list")
        assertTrue(window.shows("Routes by Transitous, from the timetables of its sources · Sources"))
        // The map draws the first route and fits itself around it, above the sheet.
        assertEquals(directions.options[0], directions.shown)
        assertTrue(window.find { it.key == "route" }.isNotEmpty())
        val box = directions.options[0].box!!
        for (corner in listOf(GeoPoint(box.south, box.west), GeoPoint(box.north, box.east))) {
            val x = model.camera.offsetX(corner)
            val y = model.camera.offsetY(corner)
            assertTrue(abs(x) < 195f, "x $x")
            // Between the card at the top and the sheet at the bottom.
            assertTrue(y > -400f + 196f && y < 400f - 368f, "y $y")
        }

        // A screen reader hears what is in a row, not only when it leaves and arrives.
        val offered = directions.options[0]
        val row = window.window.semantics().nodes.first { it.label.startsWith("${directions.clockTime(offered.start)} to ") }.label
        for (words in listOf("Tram 1, then Bus 7", "1 change", "min walk", "from Element Avenue 1 at ", "3 min late")) assertTrue(words in row, row)

        window.click("route-0")
        window.settle()
        assertEquals(0, directions.chosen)
        val read = window.window.semantics().nodes.map { it.label }
        assertTrue("Tram 1 to Central Station" in read, "$read")
        assertTrue("${directions.clockTime(offered.rides[0].start)}, 3 min late, Element Avenue 1, platform 1, show its departures" in read, "$read")
        assertTrue(window.shows("Platform 1"))
        assertTrue(window.shows("→ Central Station") || window.shows("→ Lighthouse"))
        assertTrue(window.shows("Null Island Transport"))
        assertTrue(window.shows("Canvas Museum"), "the start's own name, not MOTIS's START")
        assertTrue(window.shows("Harbour"))
        val stops = directions.options[0].rides[1].stops
        assertTrue(stops.isNotEmpty())
        assertFalse(window.shows(stops.first().name))
        // The bus is further down the sheet.
        window.scrollDown("route-legs")
        window.click("stops-3")
        window.settle()
        assertTrue(window.shows(stops.first().name), "the bus's stops in between")
        assertEquals(1, server.plansAsked.size, "the details ask nobody")

        // Back: the list, then the map with its search.
        assertTrue(model.back())
        window.settle()
        assertNull(directions.chosen)
        assertTrue(model.back())
        window.settle()
        assertFalse(directions.open)
        assertNull(directions.shown)
        assertTrue(window.find { it.key == "search-field" }.isNotEmpty())
    }

    @Test
    fun earlierAndLaterConnectionsComeAPageATap() {
        val (window, model, server) = open().let { Triple(it.window, it.model, it.server) }
        val directions = model.directions
        model.directionsTo(harbour)
        directions.pick(RouteEnd.From, museum)
        window.answered()
        assertEquals(2, directions.plan!!.transit.size)
        val first = directions.plan!!.transit.map { it.start }
        assertTrue(directions.canPageEarlier && directions.canPageLater)

        window.click("route-later")
        window.answered()
        assertEquals(2, server.plansAsked.size, "one request a tap")
        assertTrue("pageCursor=LATER%7C" in server.plansAsked.last(), server.plansAsked.last())
        val transit = directions.plan!!.transit
        assertEquals(4, transit.size)
        assertEquals(first, transit.take(2).map { it.start }, "the later ones come behind")
        assertEquals(transit.map { it.start }.sorted(), transit.map { it.start })
        // The walk all the way stays at the end of the list.
        assertTrue(directions.options.last().direct)

        // Earlier ones come in front; the details keep showing the route they showed.
        window.click("route-1")
        window.settle()
        val shown = directions.shown
        directions.earlier()
        window.answered()
        assertEquals(3, server.plansAsked.size)
        assertTrue("pageCursor=EARLIER%7C" in server.plansAsked.last())
        assertEquals(6, directions.plan!!.transit.size)
        assertTrue(directions.plan!!.transit.first().start < first.first())
        assertEquals(shown, directions.shown)
        directions.unchoose()
        window.settle()
        assertTrue(window.shows("Earlier") && window.shows("Later"))

        // The same question again within a minute costs no request.
        directions.chooseTravel(TravelMode.Walk)
        window.answered()
        directions.chooseTravel(TravelMode.Transit)
        window.answered()
        assertEquals(4, server.plansAsked.size, "the transit routes came from memory")
        assertEquals(2, directions.plan!!.transit.size)
        // A walk has no pages.
        directions.chooseTravel(TravelMode.Walk)
        window.answered()
        assertFalse(directions.canPageLater)
        assertEquals(emptyList(), window.find { it.key == "route-later" })
    }

    @Test
    fun swappingTheEndsAsksTheOtherWay() {
        val (window, model, server) = open().let { Triple(it.window, it.model, it.server) }
        val directions = model.directions
        model.directionsTo(harbour)
        directions.pick(RouteEnd.From, museum)
        window.answered()
        window.click("route-swap")
        window.answered()
        assertEquals("Harbour", directions.from?.name)
        assertEquals("Canvas Museum", directions.to?.name)
        assertEquals("Harbour", directions.fromText)
        assertEquals(2, server.plansAsked.size)
        assertTrue("fromPlace=${harbour.point.latitude.fmt()}" in server.plansAsked.last())
    }

    @Test
    fun aPlaceThatIsTheOtherEndChangesSides() {
        val (window, model, server) = open().let { Triple(it.window, it.model, it.server) }
        val directions = model.directions
        // Without a destination yet there is nothing to change with: the start is open again.
        directions.start()
        directions.pick(RouteEnd.From, museum)
        directions.pick(RouteEnd.To, museum)
        assertEquals(null, directions.from)
        assertEquals(" to Canvas Museum", "${directions.fromText} to ${directions.toText}")
        model.directionsTo(harbour)
        directions.pick(RouteEnd.From, museum)
        window.answered()
        directions.pick(RouteEnd.To, museum)
        window.answered()
        assertEquals("Harbour to Canvas Museum", "${directions.fromText} to ${directions.toText}")
        assertTrue("fromPlace=${harbour.point.latitude.fmt()}" in server.plansAsked.last())
        // Half a name typed over the destination: what stood there becomes the start.
        directions.type(RouteEnd.To, "Har")
        directions.pick(RouteEnd.To, harbour)
        window.answered()
        assertEquals("Canvas Museum to Harbour", "${directions.fromText} to ${directions.toText}")
    }

    @Test
    fun aRouteFromHereDoesNotWaitForAPlaceThatIsRefused() {
        val phone = Phone(museum.point)
        val user = Allowing(PermissionState.Denied)
        val opened = open(phone, user = user)
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        val directions = model.directions
        // The question was closed without an answer.
        model.directionsTo(harbour)
        window.settle()
        assertEquals(1, user.asked)
        assertFalse(directions.waiting)
        assertTrue(window.says("Maps may not see where you are"), "the route says why there is none")
        // Another way to travel does not ask again, nor open the settings.
        user.answer = PermissionState.DeniedForGood
        directions.chooseTravel(TravelMode.Walk)
        window.settle()
        assertEquals(1, user.asked)
        // The button does, and once it is refused for good it leads to the settings.
        window.click("route-allow-place")
        window.settle()
        assertEquals(2, user.asked)
        assertEquals(0, user.settingsOpened)
        user.answer = PermissionState.Granted
        window.click("route-allow-place")
        window.settle()
        assertEquals(1, user.settingsOpened)
        assertTrue(window.says("Waiting for the phone"))
        // A phone whose location is switched off says nothing: after a while that is said.
        window.advance(Directions.PATIENCE_MILLIS)
        window.settle()
        assertTrue(window.says("Is its location switched on?"))
        phone.report()
        window.answered()
        assertFalse(directions.waiting)
        assertEquals(1, server.plansAsked.size)
        assertFalse(window.says("Waiting for the phone") || window.says("Is its location switched on?"))
    }

    @Test
    fun yourLocationAsTheDestinationIsTheWayBack() {
        val opened = open(Phone(museum.point))
        val (window, model) = opened.window to opened.model
        model.directionsTo(harbour)
        window.settle()
        opened.phone!!.report()
        window.answered()
        window.click("route-to")
        window.settle()
        window.click("suggest-here")
        window.answered()
        assertEquals("Harbour to Your location", "${model.directions.fromText} to ${model.directions.toText}")
        assertEquals(null, model.directions.editing, "the suggestions go")
        assertEquals(emptyList(), window.find { it.key == "route-suggestions" })
        assertEquals(2, opened.server.plansAsked.size)
    }

    @Test
    fun theTimeCanBeADepartureOrAnArrivalTodayOrTomorrow() {
        val (window, model, server) = open().let { Triple(it.window, it.model, it.server) }
        val directions = model.directions
        model.directionsTo(harbour)
        directions.pick(RouteEnd.From, museum)
        window.answered()
        assertTrue(window.shows("Leave now"))

        window.click("route-time")
        window.settle()
        assertTrue(directions.timeOpen)
        // The dialog starts at the next five minutes.
        assertEquals(21, directions.hour)
        assertEquals(0, directions.minute)
        directions.chooseTimeMode(TimeMode.ArriveBy)
        window.settle()
        window.click("day-tomorrow")
        directions.chooseTime(9, 30)
        window.settle()
        assertEquals(1, server.plansAsked.size, "nothing is asked while the dialog is open")
        window.click("time-done")
        window.answered()
        assertFalse(directions.timeOpen)
        assertEquals("Arrive by 09:30 tomorrow", directions.timeLabel)
        assertTrue(window.shows("Arrive by 09:30 tomorrow"))
        val asked = server.plansAsked.last()
        // 09:30 in Vienna is 08:30 in UTC.
        assertTrue("time=2026-12-22T08%3A30%3A00Z" in asked && "arriveBy=true" in asked, asked)
        // The routes arrive by then.
        assertTrue(directions.options.filter { !it.direct }.all { it.end <= Instant.parse("2026-12-22T08:30:00Z").toEpochMilli() })

        directions.chooseTravel(TravelMode.Bike)
        window.answered()
        assertTrue("transitModes=&directModes=BIKE" in server.plansAsked.last())
        assertEquals(listOf(LegMode.Bike), directions.options.single().legs.map { it.mode })
    }

    @Test
    fun withoutAnAnswerTheLastRoutesStayAndSaySo() {
        val (window, model, server) = open().let { Triple(it.window, it.model, it.server) }
        val directions = model.directions
        model.directionsTo(harbour)
        directions.pick(RouteEnd.From, museum)
        window.answered()
        val found = directions.options
        assertEquals(3, found.size)

        server.offline = true
        now += 5 * 60_000L
        directions.chooseTravel(TravelMode.Walk)
        window.answered()
        assertEquals("No connection to the route server.", directions.note)
        assertEquals(found, directions.options, "the routes found before stay")
        assertTrue(window.shows("No connection to the route server."))
        assertTrue(window.shows("Showing the routes found at 21:00."))

        // A server that finds nothing says so plainly, and nothing older is shown as its answer.
        server.offline = false
        server.planAnswer = "{\"itineraries\":[],\"direct\":[]}"
        directions.chooseTravel(TravelMode.Transit)
        window.answered()
        assertEquals(0, directions.options.size)
        assertNull(directions.keptAt)
        assertTrue(window.shows("No connection found at this time."))

        server.planAnswer = "Service Unavailable"
        directions.chooseTravel(TravelMode.Car)
        window.answered()
        assertTrue(window.shows("The route server's answer was not readable."))
    }

    @Test
    fun theStartIsThePhonesPlaceAndAPressOnTheMapIsAnEnd() {
        val here = SampleTown.point(-1200.0, 300.0)
        val opened = open(Phone(here))
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        val directions = model.directions
        window.click("directions-open")
        window.settle()
        assertEquals(PlaceKind.Here, directions.from?.kind)
        assertEquals("Your location", directions.fromText)
        assertEquals(RouteEnd.To, directions.editing)
        // A press on the map while the destination is typed is the destination.
        model.dropPin(40f, 60f)
        window.settle()
        assertEquals("Point on the map", directions.to?.name)
        // The phone did not say where it is yet: the route waits for it.
        assertTrue(directions.waiting)
        assertTrue(window.shows("Waiting for the phone to say where it is..."))
        assertEquals(emptyList(), server.plansAsked)
        opened.phone!!.report()
        window.answered()
        assertFalse(directions.waiting)
        assertEquals(1, server.plansAsked.size)
        assertTrue("fromPlace=${here.latitude.fmt()},${here.longitude.fmt()}" in server.plansAsked.single(), server.plansAsked.single())
        assertTrue(directions.options.isNotEmpty())

        // The phone's place is offered for an end typed in.
        window.click("route-to")
        window.settle()
        assertTrue(window.shows("Your location"))
        window.click("suggest-here")
        window.answered()
        assertEquals(PlaceKind.Here, directions.to?.kind)
    }

    @Test
    fun whatIsTypedReplacesThePhonesPlaceAndAPointOnTheMap() {
        val opened = open(Phone(SampleTown.point(-1200.0, 300.0)))
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        val directions = model.directions
        window.click("directions-open")
        window.settle()
        model.dropPin(40f, 60f)
        window.settle()
        opened.phone!!.report()
        window.answered()
        assertEquals(1, server.plansAsked.size)

        // A tap alone changes nothing: the field says what stays chosen, and the way back has it again.
        window.click("route-from")
        window.settle()
        assertEquals("", directions.words(RouteEnd.From))
        assertEquals("Your location", directions.unnamed(RouteEnd.From)?.name)
        window.window.keyDown(Keys.Enter)
        window.answered()
        assertFalse(directions.searching)
        assertNull(directions.results, "nobody typed anything to search for")
        window.click("route-to")
        window.settle()
        assertEquals("Your location", directions.words(RouteEnd.From))
        assertEquals("", directions.words(RouteEnd.To))
        assertEquals(PlaceKind.Here, directions.from?.kind)

        // Words typed there are all the field holds, also while a keyboard still composes them.
        window.click("route-from")
        window.settle()
        assertTrue(window.window.setComposition("Canvas"))
        window.settle()
        window.window.finishComposition()
        window.settle()
        assertEquals("Canvas", directions.fromText)
        assertNull(directions.from)
        window.click("route-to")
        window.settle()
        window.window.textInput("Museum")
        window.settle()
        assertEquals("Museum", directions.toText)
        assertNull(directions.to)

        // The other field's words are looked for again when it is typed in again.
        window.advance(5_000)
        window.click("route-from")
        window.advance(5_000)
        window.settle()
        assertEquals(listOf("Canvas Museum"), directions.results?.map { it.name })
    }

    @Test
    fun placesShowWhileAKeyboardComposesThemAndDeletingItAllBringsThePhonesPlaceBack() {
        val opened = open(Phone(SampleTown.point(-1200.0, 300.0)))
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        val directions = model.directions
        window.click("directions-open")
        window.settle()
        window.click("route-from")
        window.settle()
        for (word in listOf("L", "Li", "Lig")) {
            assertTrue(window.window.setComposition(word))
            window.settle()
        }
        window.advance(PlaceFinder.PAUSE_MILLIS)
        window.settle()
        assertTrue(window.shows("Lighthouse"))
        assertEquals(1, server.suggestionsAsked.size)
        assertNull(directions.from)
        window.window.setComposition("")
        window.settle()
        assertEquals(PlaceKind.Here, directions.from?.kind)
        assertNull(directions.results)
    }

    @Test
    fun aKeyboardThatLetsGoOfNothingKeepsThePhonesPlace() {
        val opened = open(Phone(SampleTown.point(-1200.0, 300.0)))
        val (window, model) = opened.window to opened.model
        val directions = model.directions
        window.click("directions-open")
        window.settle()
        window.click("route-from")
        window.settle()
        assertTrue(window.window.setComposition("x"))
        window.settle()
        window.window.setComposition("")
        window.window.finishComposition()
        window.settle()
        assertEquals(PlaceKind.Here, directions.from?.kind)
        window.click("route-to")
        window.settle()
        assertEquals("Your location", directions.words(RouteEnd.From))
    }

    // Holds a finger on the window at [x], [y] until it is a long press, and lifts it.
    private fun HeadlessWindow.hold(x: Float, y: Float) {
        window.touchDown(0, x, y, 10_000_000_000L)
        advance(600)
        renderFrame()
        window.touchUp(0, x, y, 10_600_000_000L)
        settle()
    }

    @Test
    fun aPointHeldOnTheMapWhileAWordIsComposedIsTheDestination() {
        val opened = open(Phone(SampleTown.point(-1200.0, 300.0)))
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        val directions = model.directions
        window.click("directions-open")
        window.settle()
        window.click("route-to")
        window.settle()
        // The keyboard still composes the word when the finger goes to the map instead.
        assertTrue(window.window.setComposition("Mus"))
        window.settle()
        window.hold(200f, 700f)
        assertFalse(window.window.setCompositionRange(0, 3), "the keyboard has no field any more")
        opened.phone!!.report()
        window.answered()
        assertEquals("Point on the map", directions.to?.name)
        assertEquals("Point on the map", directions.toText)
        assertNull(directions.editing)
        assertTrue(window.find { it.key == "route-suggestions" }.isEmpty(), "the suggestions would cover the route")
        assertEquals(1, server.plansAsked.size)

        // Swapping the ends ends the typing too: the next tap into the field starts it again.
        window.click("route-to")
        window.window.setComposition("x")
        window.settle()
        assertTrue(window.find { it.key == "route-suggestions" }.isNotEmpty())
        window.click("route-swap")
        window.window.finishComposition()
        window.answered()
        assertEquals("Your location", directions.toText)
        assertNull(directions.editing)
        assertTrue(window.find { it.key == "route-suggestions" }.isEmpty())
        window.click("route-to")
        window.settle()
        assertEquals(RouteEnd.To, directions.editing)
    }

    @Test
    fun theSystemsBackClosesWhatLiesOverTheMap() {
        val (window, model) = open().let { it.window to it.model }
        val directions = model.directions
        fun back() {
            assertTrue(window.window.handlesBack, "Android asks before it calls")
            assertTrue(window.window.back())
            window.settle()
        }
        // The map alone leaves back to the system: Android goes home.
        assertFalse(window.window.handlesBack)
        assertFalse(window.window.back())

        // The search with a word still composed, which must not open its panel again.
        window.click("search-field")
        window.window.setComposition("Mus")
        window.settle()
        assertTrue(model.searchOpen)
        back()
        assertFalse(model.searchOpen)
        window.window.finishComposition()
        window.settle()
        assertFalse(model.searchOpen)
        assertFalse(window.window.handlesBack)
        // A tap into the field opens the panel again.
        window.click("search-field")
        window.settle()
        assertTrue(model.searchOpen)
        back()

        // A place's card.
        model.choose(harbour)
        window.settle()
        back()
        assertNull(model.place)

        // A route's details, the list of routes, and the map.
        model.directionsTo(harbour)
        directions.pick(RouteEnd.From, museum)
        window.answered()
        window.click("route-0")
        window.settle()
        assertEquals(0, directions.chosen)
        back()
        assertNull(directions.chosen)
        assertTrue(directions.open)
        window.click("route-to")
        window.settle()
        back()
        assertNull(directions.editing)
        assertTrue(directions.open)
        back()
        assertFalse(directions.open)
        assertFalse(window.window.handlesBack)

        // The settings lie over the map with its card: back is theirs first.
        model.choose(harbour)
        model.nav.push(MapsScreen.Settings)
        window.settle()
        back()
        assertEquals(MapsScreen.Map, model.nav.top)
        assertEquals("Harbour", model.place?.name)
        back()
        assertNull(model.place)
        assertFalse(window.window.back())
    }

    @Test
    fun theSourcesAreCreditedAndTheServerIsASetting() {
        val opened = open(Phone())
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, museum)
        window.answered()
        window.scrollDown("route-list")
        window.click("route-credit")
        assertEquals(listOf(Transitous.SOURCES), opened.phone!!.opened)
        model.directions.close()

        model.setServers(model.tileServer, model.searchServer, "")
        window.settle()
        assertNull(model.routes)
        model.choose(harbour)
        window.settle()
        assertEquals(emptyList(), window.find { it.key == "place-directions" }, "no directions without a server")
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, museum)
        window.settle()
        assertEquals("Routes are switched off in the settings.", model.directions.note)
        assertEquals(1, server.plansAsked.size)
        model.resetServers()
        assertEquals(Transitous.SERVER, model.routeServer)
    }

    // A finger on [key] dragged [dy] pixels down (up when negative), unhurried, and lifted.
    private fun HeadlessWindow.drag(key: String, dy: Float) {
        drag(key, 0f, dy)
        settle()
    }

    @Test
    fun theRoutesSheetClosesWithItsButtonAndOnBackAndADragOnlyLowersIt() {
        val (window, model) = open().let { it.window to it.model }
        val directions = model.directions
        fun routes() {
            model.directionsTo(harbour)
            directions.pick(RouteEnd.From, museum)
            window.answered()
            assertTrue(directions.open)
            assertFalse(directions.collapsed)
        }
        routes()
        assertTrue(window.shows("3 routes"))
        // The cross closes the directions: the plain map, its search, and no route on it.
        window.click("routes-close")
        window.settle()
        assertFalse(directions.open)
        assertNull(directions.shown)
        assertTrue(window.find { it.key == "route" }.isEmpty())
        assertTrue(window.find { it.key == "search-field" }.isNotEmpty())

        // Dragged down by its header, the sheet goes down to it; the cross under the finger is not tapped.
        routes()
        val up = window.boundsOf("routes-sheet-top").y
        window.drag("routes-close", 200f)
        assertTrue(directions.open, "a drag is not a tap on the cross")
        assertTrue(directions.collapsed)
        val down = window.boundsOf("routes-sheet-top").y
        assertTrue(down > up + 250f, "down to its header: $up -> $down")
        assertTrue(down > 800f - 80f, "its header at the bottom: $down")
        assertTrue(window.shows("3 routes"), "the header still shows")
        // A tap on the header brings it up again, and so does a drag up.
        window.click("routes-sheet-top")
        window.settle()
        assertFalse(directions.collapsed)
        assertEquals(up, window.boundsOf("routes-sheet-top").y)
        window.drag("routes-sheet-top", 200f)
        assertTrue(directions.collapsed)
        window.drag("routes-sheet-top", -200f)
        assertFalse(directions.collapsed)
        // A drag short of half the way glides back up.
        window.drag("routes-sheet-top", 60f)
        assertFalse(directions.collapsed)
        assertEquals(up, window.boundsOf("routes-sheet-top").y)

        // A tap on the map lowers it to its header and does not close it.
        val middle = window.boundsOf("map").center
        window.window.mouseDown(middle.x, middle.y - 60f)
        window.window.mouseUp(middle.x, middle.y - 60f)
        window.settle()
        assertTrue(directions.open)
        assertTrue(directions.collapsed)
        // The map's buttons came down with it, and the room the sheet left is the map's.
        val zoomIn = window.boundsOf("zoom-in")
        assertTrue(zoomIn.y > up, "the zoom where the sheet was: ${zoomIn.y}")
        val zoom = model.camera.zoom
        window.click("zoom-in")
        window.settle()
        assertTrue(model.camera.zoom > zoom, "the zoom button is pressed, not the sheet")
        // From there, a drag further down does not take it off the map: the header stays where
        // it is, and the route with it.
        val shown = directions.shown
        assertNotNull(shown)
        window.drag("routes-sheet-top", 120f)
        assertTrue(directions.open, "a drag down never closes the directions")
        assertTrue(directions.collapsed)
        assertSame(shown, directions.shown)
        assertEquals(down, window.boundsOf("routes-sheet-top").y)
        assertTrue(window.find { it.key == "route" }.isNotEmpty(), "the route is still on the map")
        // While the finger pulls on it there, it gives a little and no more.
        val top = window.boundsOf("routes-sheet-top")
        window.window.mouseDown(top.center.x, top.y + 12f)
        window.window.mouseMove(top.center.x, top.y + 40f)
        window.window.mouseMove(top.center.x, top.y + 300f)
        window.renderFrame()
        val pulled = window.boundsOf("routes-sheet-top").y
        assertTrue(pulled > down && pulled <= down + DirectionsPanels.GIVE, "gives a little: $down -> $pulled")
        window.window.mouseUp(top.center.x, top.y + 300f)
        window.settle()
        assertTrue(directions.open)
        assertEquals(down, window.boundsOf("routes-sheet-top").y)

        // A flick down lowers it, and a second one leaves it there.
        directions.expand()
        window.settle()
        window.swipe("routes-sheet-top", 0f, 120f)
        window.settle()
        assertTrue(directions.collapsed)
        window.swipe("routes-sheet-top", 0f, 60f)
        window.settle()
        assertTrue(directions.open, "a flick down never closes the directions")
        assertTrue(directions.collapsed)
        assertSame(shown, directions.shown)
        // The cross on the lowered header is the way out.
        window.click("routes-close")
        window.settle()
        assertFalse(directions.open)
        assertNull(directions.shown)
        assertTrue(window.find { it.key == "routes-sheet" }.isEmpty())

        // A route's details have the cross too, beside "Start".
        routes()
        window.click("route-0")
        window.settle()
        assertEquals(0, directions.chosen)
        window.click("routes-close")
        window.settle()
        assertFalse(directions.open)

        // Back closes the sheet lowered to its header as well.
        routes()
        directions.collapse()
        window.settle()
        assertTrue(model.back())
        window.settle()
        assertFalse(directions.open)
        assertFalse(directions.collapsed, "the next directions open with the sheet up")
    }

    @Test
    fun thePlacesCardGoesWhenDraggedDown() {
        val (window, model) = open().let { it.window to it.model }
        model.choose(harbour)
        window.settle()
        // A short drag lets it glide back, and the button it started on is not tapped.
        window.drag("place-directions", 30f)
        assertEquals("Harbour", model.place?.name)
        assertFalse(model.directions.open)
        // Far enough down, the card goes, and the marker with it. Found by
        // its name, since a card on its way out takes no input.
        fun card() = window.find { it.text == "Harbour" }.maxOf { it.bounds.y }
        val rest = card()
        window.drag("place-card", 0f, 90f)
        assertNull(model.place)
        // It goes on the way it was thrown while it fades, not back up.
        window.renderFrame()
        window.advance(60)
        window.renderFrame()
        val gone = card()
        assertTrue(gone > rest + 100f, "from $rest to $gone")
        window.settle()
        // The next place's card is where it belongs again.
        model.choose(harbour)
        window.settle()
        assertEquals(rest, card(), 0.5f)
        model.closePlace()
        window.settle()
        assertTrue(window.find { it.key == "marker" }.isEmpty())
    }

    /** The panels know the card's own height, not a guess of it. */
    @Test
    fun theCardIsMeasured() {
        val model = MapsModel(SampleMapServer { pixel }, null, SettingsStore.inMemory(), null, null, clock = { now }, language = "en", zone = vienna)
        val panels = DirectionsPanels(model)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) {
            object : View() {
                override fun render() = div { sizeFull(); relative(); with(panels) { panels(390f, 800f) } }
            }
        }
        host = window
        model.directionsTo(harbour)
        window.settle()
        // From 12 below the top to the padding of 10 under its last line.
        assertEquals(window.boundsOf("route-time").bottom + 10f - 12f, panels.cardHeight, 0.01f)
    }

    @Test
    fun aWideWindowShowsTheDirectionsInAColumn() {
        val (window, model) = open(width = 1100, height = 700).let { it.window to it.model }
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, museum)
        window.answered()
        val column = window.boundsOf("route-list")
        assertTrue(column.x < 20f && column.width <= 380f && column.height > 300f, "$column")
        assertTrue(window.find { it.key == "routes-sheet" }.isEmpty())
        // The route is fitted to the right of the column.
        val box = model.directions.options[0].box!!
        val west = model.camera.offsetX(GeoPoint(box.south, box.west))
        assertTrue(west > -550f + 404f, "west $west")
    }

    @Test
    fun aStopOfARouteShowsWhatLeavesItWhenTheRouteIsThere() {
        val (window, model, server) = open().let { Triple(it.window, it.model, it.server) }
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, museum)
        window.answered()
        window.click("route-1")
        window.settle()
        val route = model.directions.shown!!
        val camera = model.camera
        val change = route.rides.first()

        // The start is no stop, the change is one; a screen reader hears that it opens.
        assertTrue(window.window.semantics().dump().contains("${change.to.name}, platform ${change.to.track}, show its departures"), window.window.semantics().dump())
        window.click("stop-1-to")
        window.answered()
        assertFalse(model.directions.open)
        assertEquals(change.to.name, model.place?.name)
        val asked = server.departuresAsked.single()
        val time = java.net.URLEncoder.encode(Instant.ofEpochMilli(change.end).toString(), "UTF-8")
        assertTrue("time=$time" in asked, "$asked at $time")
        assertTrue(window.find { it.text?.startsWith("Departures from ${clock(change.end)}, as of ${clock(now)}") == true }.isNotEmpty())
        assertTrue(model.departures.coming.isNotEmpty() && model.departures.coming.all { it.time >= change.end - 60_000L })

        // Back leads to the route as it was, by the arrow and by the phone's own gesture.
        assertTrue(window.find { it.key == "place-close" }.isEmpty())
        window.click("route-return")
        window.settle()
        assertTrue(model.directions.open)
        assertSame(route, model.directions.shown)
        assertEquals(1, model.directions.chosen)
        assertNull(model.place)
        assertEquals(camera, model.camera)
        window.click("stop-1-from")
        window.answered()
        assertEquals(change.from.name, model.place?.name)
        assertTrue(model.back())
        window.settle()
        assertEquals(1, model.directions.chosen)
        assertEquals(1, server.plansAsked.size, "the route is not asked for again")

        // Whoever looks for another place from there is done with the route.
        window.click("stop-1-to")
        window.answered()
        model.openSearch()
        model.closeSearch()
        model.closePlace()
        window.settle()
        assertFalse(model.directions.open)
    }

    // -----------------------------------------------------------------------------------------
    // Saved for where there is no connection
    // -----------------------------------------------------------------------------------------

    // The first route from the museum to the harbour, saved from its details.
    private fun Opened.save() {
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, museum)
        window.answered()
        window.click("route-0")
        window.settle()
        window.click("route-save")
        window.settle()
        assertTrue(window.shows("Route saved, its map needs a connection"))
    }

    private fun MapsModel.steps() = directions.shown!!.legs.map { listOf(it.mode, it.line, it.from.name, clock(it.start), it.from.track, clock(it.end), it.to.name) }

    @Test
    fun aSavedRouteOpensWithoutAConnectionAfterARestart() {
        val settings = SettingsStore.inMemory()
        val before = open(settings = settings).apply { save() }
        val steps = before.model.steps()

        // Another start, without a connection: it is offered before anything is typed.
        now += 3 * 60_000L
        val server = SampleMapServer { pixel }.apply { offline = true }
        val (window, model) = open(settings = settings, server = server).let { it.window to it.model }
        model.directions.start()
        window.settle()
        assertTrue(window.shows("Saved routes") && window.shows("from Canvas Museum"))
        assertTrue(window.shows("Today, 21:00 – ${clock(before.model.directions.shown!!.end)} · Tram 1, Bus 7"))
        window.clickText("Harbour")
        window.answered()
        assertEquals(steps, model.steps(), "every line, time and platform")
        assertEquals("Canvas Museum" to "Harbour", model.directions.from?.name to model.directions.to?.name)
        assertEquals(1, server.plansAsked.size, "asked once how it runs now")
        assertTrue(window.shows("No connection to the route server.") && window.shows("Times as of 21:00"))

        // The connection is back, and the tram later than it was.
        server.offline = false
        server.tramDelay = 6
        window.click("route-check")
        window.answered()
        assertNull(model.directions.savedAt)
        assertFalse(window.shows("Times as of 21:00"))
        assertEquals(6, model.directions.shown!!.rides.first().delayMinutes)
        // What is kept is as new.
        assertEquals(6, SavedRoutes(settings) { now }.let { it.read(it.list.single().id) }!!.route.rides.first().delayMinutes)

        // Back leads to the ways there are now, not to a list of the one.
        assertTrue(model.back())
        window.answered()
        assertEquals(3, model.directions.options.size)
    }

    @Test
    fun theWayHomeIsOneTapInTheDirections() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        for ((index, place) in SampleTown.places.take(8).withIndex()) model.savedPlaces.save(place, if (index == 0) PlaceTag.Home else PlaceTag.Other)
        model.directions.start()
        model.directions.pick(RouteEnd.From, SampleTown.places[1])
        model.directions.edit(RouteEnd.To)
        window.settle()
        // The first few of many, so that the saved routes and the last places stay in reach.
        assertEquals(5, window.find { it.key.toString().startsWith("suggest-saved-") }.size)
        window.click("places-all")
        window.settle()
        assertEquals(8, window.find { it.key.toString().startsWith("suggest-saved-") }.size)
        window.clickText("Home")
        window.answered()
        assertEquals(SampleTown.places[0].name, model.directions.to?.name)
        assertEquals(1, opened.server.plansAsked.size)
        assertEquals(emptyList(), model.recents, "a saved place does not push out the last ones")
    }

    @Test
    fun aSavedRouteThatHasRunLeadsToNewOnes() {
        val settings = SettingsStore.inMemory()
        open(settings = settings).save()
        now += 3 * 86_400_000L
        val (window, model, server) = open(settings = settings).let { Triple(it.window, it.model, it.server) }
        model.directions.start()
        window.settle()
        assertTrue(window.find { it.text?.startsWith("21 Dec, 21:00") == true }.isNotEmpty())
        window.clickText("Harbour")
        window.answered()
        assertTrue(window.shows("This one ran 21 Dec.") && window.shows("Times as of 21 Dec, 21:00"))
        assertEquals(0, server.plansAsked.size, "nothing to ask about it any more")
        window.click("route-look-anew")
        window.answered()
        assertEquals(1, server.plansAsked.size)
        assertEquals(3, model.directions.options.size)
        assertNull(model.directions.savedAt)
        assertTrue(model.directions.shown!!.start >= now)
    }

    @Test
    fun aSearchWithoutAConnectionOffersTheSavedRoutes() {
        val settings = SettingsStore.inMemory()
        // A walk has no timetable: opened later, it starts then.
        val walk = open(settings = settings).run {
            save()
            model.directions.back()
            window.settle()
            model.directions.choose(2)
            window.settle()
            window.click("route-save")
            window.settle()
            model.directions.shown!!
        }
        now += 3_600_000L
        val (window, model) = open(settings = settings, server = SampleMapServer { pixel }.apply { offline = true }).let { it.window to it.model }
        model.directionsTo(harbour)
        model.directions.pick(RouteEnd.From, museum)
        window.answered()
        assertTrue(window.shows("Saved routes"), "under the words that say why there are no others")
        assertTrue(window.shows("Walk · ${Directions.duration(walk.duration)}"))
        val row = model.savedRoutes.list.first()
        assertTrue(row.direct)

        // Taken out by mistake, and for good.
        window.click("saved-remove-${row.id}")
        window.settle()
        assertTrue(window.shows("Removed the route to Harbour"))
        window.click("saved-undo")
        window.settle()
        window.click("saved-${row.id}")
        window.settle()
        assertEquals(now, model.directions.shown!!.start)
        assertEquals(walk.duration, model.directions.shown!!.duration)
        assertNull(model.directions.savedAt)
        model.directions.close()
        model.savedRoutes.remove(row.id)
        model.directions.start()
        model.directions.close()
        assertEquals(1, model.savedRoutes.list.size)
    }

    @Test
    fun onlySoManyRoutesAreKeptAndTheirWaysThinned() {
        val settings = SettingsStore.inMemory()
        val saved = SavedRoutes(settings) { now }
        val question = RouteRequest(museum.point, harbour.point, now, TimeMode.Now, TravelMode.Transit)
        val route = Transitous.read(runBlocking { SampleMapServer { pixel }.get("https://routes.example/plan?fromPlace=${museum.point.latitude},${museum.point.longitude}&toPlace=${harbour.point.latitude},${harbour.point.longitude}&time=2026-12-21T20%3A00%3A00Z", emptyMap()) }.body.decodeToString()).transit[0]
        fun day(day: Int) = Transitous.itinerary(Json.parse(Json.write(Transitous.write(route)).replace("2026-12-21", "2026-12-${10 + day}")))!!
        for (day in 0..SavedRoutes.MOST) saved.save(dev.kpui.examples.apps.maps.SavedJourney(day(day), "Harbour", question, museum, harbour))
        assertEquals(SavedRoutes.MOST, saved.list.size)
        assertFalse(saved.holds(day(0)), "the one saved first has left long ago")
        assertTrue(saved.holds(day(SavedRoutes.MOST)))
        assertEquals(SavedRoutes.MOST, SavedRoutes(settings) { now }.list.size)
        assertNull(saved.read("nothing"))

        // Where a place is about to be typed, the newest, and all of them for who asks.
        val window = open(settings = settings).apply { model.directions.start() }.window
        window.settle()
        fun rows() = window.find { it.text == "from Canvas Museum" }.size
        assertEquals(3, rows())
        window.clickText("Show all ${SavedRoutes.MOST}")
        window.settle()
        assertEquals(SavedRoutes.MOST, rows())

        val straight = List(1_000) { GeoPoint(48.0 + it * 0.0001, 16.0) }
        val bent = straight + List(1_000) { GeoPoint(48.0999, 16.0 + it * 0.0001) }
        assertEquals(listOf(bent.first(), straight.last(), bent.last()), bent.thinned(2.0))
        assertEquals(bent, bent.thinned(0.0))
    }

    private fun Double.fmt() = String.format(java.util.Locale.US, "%.6f", this)

    // What Json read, as maps and lists that can be changed.
    private fun loose(value: Any?): Any? = when (value) {
        is Map<*, *> -> value.entries.associateTo(LinkedHashMap<String, Any?>()) { it.key as String to loose(it.value) }
        is List<*> -> value.mapTo(ArrayList()) { loose(it) }
        else -> value
    }

    @Test
    fun aRouteNamesOnlyPlacesOnEarth() {
        val route = Transitous.read(runBlocking { SampleMapServer { pixel }.get("https://routes.example/plan?fromPlace=${museum.point.latitude},${museum.point.longitude}&toPlace=${harbour.point.latitude},${harbour.point.longitude}&time=2026-12-21T20%3A00%3A00Z", emptyMap()) }.body.decodeToString()).transit[0]
        val text = Json.write(Transitous.write(route))
        val whole = Transitous.itinerary(Json.parse(text))!!
        assertTrue(whole.legs.size > 1 && whole.legs[0].path.size > 2, "the sample's route has legs with a way")

        // The route as a server or a kept journey could give it, with one thing in its first leg changed.
        @Suppress("UNCHECKED_CAST")
        fun read(change: (MutableMap<String, Any?>) -> Unit): Itinerary? {
            val answer = loose(Json.parse(text)) as MutableMap<String, Any?>
            change((answer["legs"] as List<*>)[0] as MutableMap<String, Any?>)
            return Transitous.itinerary(answer)
        }
        @Suppress("UNCHECKED_CAST")
        fun MutableMap<String, Any?>.part(name: String) = this[name] as MutableMap<String, Any?>
        fun onEarth(point: GeoPoint) = point.latitude in -90.0..90.0 && point.longitude in -180.0..180.0

        // An end that is nowhere: the leg is not taken, as one without an end is not.
        for (nowhere in listOf("lat" to 91.0, "lat" to -1e308, "lat" to Double.NaN, "lon" to 1e6, "lon" to -180.5, "lon" to Double.POSITIVE_INFINITY)) {
            for (end in listOf("from", "to")) {
                val read = read { it.part(end)[nowhere.first] = nowhere.second }!!
                assertEquals(whole.legs.size - 1, read.legs.size, "$end $nowhere")
                assertTrue(read.legs.all { leg -> onEarth(leg.from.point) && onEarth(leg.to.point) && leg.path.all(::onEarth) }, "$end $nowhere")
            }
        }
        // A way with a point that is nowhere: the leg goes straight from its start to its end.
        val odd = read { it.part("legGeometry")["points"] = Polyline.encode(listOf(museum.point, GeoPoint(47.0, 5000.0), harbour.point)) }!!
        assertEquals(listOf(whole.legs[0].from.point, whole.legs[0].to.point), odd.legs[0].path)
        // A precision that is none is the usual one: with 10^-300 every point was far outside.
        for (precision in listOf(-300.0, 0.0, 400.0, Double.NaN)) {
            val read = read { it.part("legGeometry")["precision"] = precision }!!
            assertEquals(whole.legs[0].path, read.legs[0].path, "$precision")
        }
        // The edges of the map are places.
        val edge = read { it.part("from")["lat"] = -90.0; it.part("from")["lon"] = 180.0 }!!
        assertEquals(GeoPoint(-90.0, 180.0), edge.legs[0].from.point)
    }

    @Test
    fun aWalkDrawsOnlyTheDotsOnTheMap() {
        val sydney = GeoPoint(-33.87, 151.21)
        fun walk(path: List<GeoPoint>) = Itinerary(
            listOf(RouteLeg(LegMode.Walk, RouteStop("Here", path.first()), RouteStop("There", path.last()), now, now + 60_000L, now, now + 60_000L, path = path)),
            now, now + 60_000L, 0,
        )
        // How much of the picture is the walk's grey.
        fun dots(route: Itinerary, zoom: Float): Int {
            val window = HeadlessWindow(390, 800, clock = VirtualClock()) {
                object : View() {
                    override fun render(): Element = div {
                        size(390.px, 800.px); bg(Color.White)
                        div { absolute(); left(195.px); top(400.px); routeOnMap(MapCamera(museum.point, zoom), 390f, 800f, route) }
                    }
                }
            }
            val began = System.nanoTime()
            val picture = org.jetbrains.skia.Image.makeFromEncoded(window.renderPng())
            assertTrue((System.nanoTime() - began) / 1_000_000 < 5_000, "a frame took ${(System.nanoTime() - began) / 1_000_000} ms")
            val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(picture)
            val grey = LegMode.Walk.color.argb and 0xFFFFFF
            var count = 0
            for (y in 0 until picture.height) for (x in 0 until picture.width) if (bitmap.getColor(x, y) and 0xFFFFFF == grey) count++
            return count
        }
        // A walk of a few streets, wholly on the map: as many dots as before.
        val near = dots(walk(listOf(museum.point, GeoPoint(museum.point.latitude + 0.0004, museum.point.longitude + 0.0002))), 19f)
        assertTrue(near > 50, "$near")
        // To the other side of the world, drawn from close in: 60 million pixels of way, of which
        // the map shows 400. Every dot of it was made, and the app ran out of memory.
        val far = dots(walk(listOf(museum.point, sydney)), 19f)
        assertTrue(far in 50..near * 4, "$far beside $near")
        // The same from a way that comes back onto the map, and with points that are nowhere,
        // which the reader no longer takes and the drawing must not hang on either.
        assertTrue(dots(walk(listOf(sydney, museum.point, sydney)), 19f) > far)
        for (nowhere in listOf(GeoPoint(47.0, 1e12), GeoPoint(47.0, Double.POSITIVE_INFINITY), GeoPoint(47.0, Double.NaN), GeoPoint(47.0, 1e300))) {
            assertTrue(dots(walk(listOf(museum.point, nowhere, museum.point, harbour.point)), 17f) > 20, "$nowhere")
        }
    }
}
