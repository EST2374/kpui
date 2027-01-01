package dev.kpui.examples.apps

import com.sun.net.httpserver.HttpServer
import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.maps.DarkMap
import dev.kpui.examples.apps.maps.GeoBox
import dev.kpui.examples.apps.maps.GeoLink
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.HttpAnswer
import dev.kpui.examples.apps.maps.LegMode
import dev.kpui.examples.apps.maps.MapCamera
import dev.kpui.examples.apps.maps.MapDefaults
import dev.kpui.examples.apps.maps.MapFix
import dev.kpui.examples.apps.maps.MapHttp
import dev.kpui.examples.apps.maps.MapPlace
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsPlatform
import dev.kpui.examples.apps.maps.MapsScreen
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.Mercator
import dev.kpui.examples.apps.maps.Nominatim
import dev.kpui.examples.apps.maps.PlaceFinder
import dev.kpui.examples.apps.maps.PlaceKind
import dev.kpui.examples.apps.maps.PlaceSuggestions
import dev.kpui.examples.apps.maps.PlaceTag
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.SavedPlaces
import dev.kpui.examples.apps.maps.ScaleBar
import dev.kpui.examples.apps.maps.TileId
import dev.kpui.examples.apps.maps.TileStore
import dev.kpui.examples.apps.maps.UrlHttp
import dev.kpui.examples.apps.maps.WebTiles
import dev.kpui.examples.apps.maps.awayFrom
import dev.kpui.examples.apps.maps.mapsThemes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W8 of APPS-ROADMAP.md: the map moves under the finger and the wheel, shows only the tiles in
 * view, keeps them as the tile server's policy asks, searches only when a search is sent off
 * and not more than once a second, shows the phone's place, and takes `geo:` links. The
 * servers are [SampleMapServer], which answers as a tile server and Nominatim would; nothing
 * here asks a real one.
 */
class MapsTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val folders = ArrayList<File>()

    // The smallest picture there is: every tile of the tests is this one pixel.
    private val pixel = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==",
    )

    @BeforeTest
    fun start() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        // The loader is the process's: what another test loaded would not be asked for here.
        Kpui.images.clear()
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        folders.forEach { it.deleteRecursively() }
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun folder(): File = Files.createTempDirectory("kpui-maps-test").toFile().also { folders.add(it) }

    private val town = "0.5\t0.5\t15.0"

    private class Phone : MapsPlatform {
        var onFix: ((MapFix) -> Unit)? = null
        var closed = 0
        val opened = ArrayList<String>()

        override fun follow(onFix: (MapFix) -> Unit): AutoCloseable {
            this.onFix = onFix
            return AutoCloseable {
                this.onFix = null
                closed++
            }
        }

        override fun open(link: String): Boolean {
            opened.add(link)
            return true
        }

        /** What makes tiles dark here; `null` for a platform without a colour filter. */
        var darken: ((ByteArray) -> Image?)? = null

        override val darkTiles: ((ByteArray) -> Image?)? get() = darken
    }

    /** A user who allows the rough location when asked, unless [state] is a refusal for good. */
    private class User(var state: PermissionState) : PlatformAsker {
        val asked = ArrayList<PermissionRequest>()
        var settingsOpened = 0

        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A {
            request as PermissionRequest
            asked.add(request)
            if (request.ask && state == PermissionState.Denied) state = PermissionState.Granted
            return PermissionAnswer(
                request.permissions.associateWith { if (it == MapsModel.COARSE_LOCATION) state else PermissionState.Denied },
            ) as A
        }

        override suspend fun openSettings() {
            settingsOpened++
            state = PermissionState.Granted
        }
    }

    private class Opened(val window: HeadlessWindow, val model: MapsModel, val server: SampleMapServer, val settings: SettingsStore)

    private var now = 1_000_000L

    private fun open(
        server: SampleMapServer = SampleMapServer { pixel },
        settings: SettingsStore = SettingsStore.inMemory(mapOf("camera" to town)),
        store: TileStore? = null,
        phone: Phone? = null,
        user: User? = null,
        mode: ThemeMode = ThemeMode.Light,
    ): Opened {
        val model = MapsModel(server, store, settings, phone, user, clock = { now }, language = "en")
        val view = MapsView(model, mapsThemes(mode))
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { view }
        host = window
        window.loaded()
        return Opened(window, model, server, settings)
    }

    /** Renders until no picture is on its way: tiles are read off the UI thread. */
    private fun HeadlessWindow.loaded() {
        repeat(600) {
            settle()
            if (Kpui.images.pendingCount == 0) {
                settle()
                return
            }
            Thread.sleep(5)
        }
        error("tiles are still loading")
    }

    private fun HeadlessWindow.slide() {
        advance(Nav.SLIDE_MILLIS.toLong())
        renderFrame()
    }

    private fun near(expected: Double, actual: Double, by: Double = 1e-6) =
        assertTrue(abs(expected - actual) <= by, "expected $expected, was $actual")

    // -----------------------------------------------------------------------------------------
    // The projection and the camera
    // -----------------------------------------------------------------------------------------

    @Test
    fun theProjectionGoesBothWays() {
        near(0.5, Mercator.x(0.0))
        near(0.5, Mercator.y(0.0))
        near(0.0, Mercator.y(Mercator.MAX_LATITUDE), 1e-6)
        near(1.0, Mercator.y(-90.0), 1e-6)
        for (point in listOf(GeoPoint(47.0708, 15.4395), GeoPoint(-33.86, 151.21), GeoPoint(64.1, -21.9))) {
            near(point.latitude, Mercator.latitude(Mercator.y(point.latitude)))
            near(point.longitude, Mercator.longitude(Mercator.x(point.longitude)))
        }
        // A tile of level 0 is the world: 40,075 km in 256 pixels at the equator.
        near(156_543.03, Mercator.metresPerPixel(0.0, 0f), 0.01)
        assertEquals("47.07080° N, 15.43950° E", GeoPoint(47.0708, 15.4395).label())
        assertEquals("33.86000° S, 70.50000° W", GeoPoint(-33.86, -70.5).label())
    }

    @Test
    fun zoomingKeepsThePointUnderTheFinger() {
        val camera = MapCamera(GeoPoint(47.0, 15.0), 12f)
        val under = camera.pointAt(120f, -80f)
        val closer = camera.zoomed(14.5f, 120f, -80f)
        val still = closer.pointAt(120f, -80f)
        near(under.latitude, still.latitude)
        near(under.longitude, still.longitude)
        assertEquals(14.5f, closer.zoom)
        // The middle moved towards the finger.
        assertTrue(closer.center.longitude > camera.center.longitude)
        assertEquals(MapCamera.MAX_ZOOM, camera.zoomed(99f).zoom)
        assertEquals(MapCamera.MIN_ZOOM, camera.zoomed(-5f).zoom)
        // Dragged to the right, the map shows what lies to the west.
        assertTrue(camera.moved(100f, 0f).center.longitude < 15.0)
        near(100.0, camera.offsetX(camera.moved(-100f, 0f).center).toDouble(), 0.01)
    }

    @Test
    fun theTilesCoverTheBoxAndMeet() {
        val camera = MapCamera(SampleTown.point(130.0, -70.0), 15.3f)
        val tiles = camera.tiles(390f, 700f, MapDefaults.MAX_LEVEL)
        assertTrue(tiles.all { it.tile.level == 15 }, "the level nearest to the zoom")
        assertTrue(tiles.minOf { it.left } <= -195f && tiles.maxOf { it.left + it.width } >= 195f)
        assertTrue(tiles.minOf { it.top } <= -350f && tiles.maxOf { it.top + it.height } >= 350f)
        // No more than what the box shows: nothing is fetched ahead.
        val size = (Mercator.worldSize(15.3f) / (1 shl 15)).toFloat()
        assertTrue(tiles.all { it.left < 195f && it.left + it.width > -195f - size && it.top < 350f && it.top + it.height > -350f - size })
        assertTrue(tiles.size <= 12, "${tiles.size} tiles for a phone's screen")
        // Neighbours share an edge to the pixel.
        val rows = tiles.groupBy { it.top }
        for (row in rows.values) {
            val sorted = row.sortedBy { it.left }
            for (i in 1 until sorted.size) assertEquals(sorted[i - 1].left + sorted[i - 1].width, sorted[i].left)
        }
        assertEquals(tiles.size, tiles.map { it.key }.toSet().size)

        // Past the deepest level the tiles of that level are stretched.
        assertTrue(MapCamera(GeoPoint(0.0, 0.0), 20f).tiles(390f, 700f, 19).all { it.tile.level == 19 && it.width > 400f })
        // At the date line the columns go round the world.
        val world = MapCamera(GeoPoint(0.0, 179.9), 3f).tiles(600f, 300f, 19)
        assertTrue(world.all { it.tile.x in 0..7 && it.tile.y in 0..7 })
        assertTrue(world.any { it.tile.x == 0 } && world.any { it.tile.x == 7 })
        assertEquals(TileId(2, 1, 3), TileId(3, 3, 6).parent)
        assertNull(TileId(0, 0, 0).parent)
    }

    @Test
    fun aBoxIsFittedAndAScaleIsRound() {
        val island = SampleTown.places.last().box!!
        val camera = MapCamera.fitting(island, 390f, 700f)
        // 6.8 km across in at most 312 of 390 pixels.
        assertTrue(Mercator.metresPerPixel(0.0, camera.zoom) * 390 * 0.8 >= 6_800 * 0.99, "zoom ${camera.zoom}")
        assertTrue(camera.zoom > 12f)
        assertEquals(18f, MapCamera.fitting(GeoBox(0.0, 0.00001, 0.0, 0.00001), 390f, 700f).zoom, "a house is not shown closer than its street")

        val bar = ScaleBar.fitting(0.0, 15f)
        assertEquals("200 m", bar.label)
        assertTrue(bar.pixels in 30f..96f)
        assertEquals("2000 km", ScaleBar.fitting(0.0, 2f).label)
        assertEquals("10 m", ScaleBar.fitting(0.0, 19f, 60f).label)
    }

    @Test
    fun geoLinksAreRead() {
        assertEquals(GeoLink(GeoPoint(47.0708, 15.4395)), GeoLink.parse("geo:47.0708,15.4395"))
        assertEquals(GeoLink(GeoPoint(47.0708, 15.4395), zoom = 17f), GeoLink.parse("geo:47.0708,15.4395?z=17"))
        assertEquals(GeoLink(GeoPoint(47.0708, 15.4395)), GeoLink.parse("geo:47.0708,15.4395,350;crs=wgs84;u=20"))
        assertEquals(GeoLink(GeoPoint(47.0708, 15.4395), label = "Town hall"), GeoLink.parse("geo:0,0?q=47.0708,15.4395(Town+hall)"))
        assertEquals(GeoLink(GeoPoint(47.0708, 15.4395), label = "Café Müller"), GeoLink.parse("geo:0,0?q=47.0708,15.4395(Caf%C3%A9%20M%C3%BCller)"))
        assertEquals(GeoLink(null, query = "Hauptplatz 1, Graz"), GeoLink.parse("geo:0,0?q=Hauptplatz%201%2C%20Graz"))
        assertEquals(GeoLink(GeoPoint(47.0, 15.0), query = "pharmacy"), GeoLink.parse("GEO:47.0,15.0?q=pharmacy"))
        assertNull(GeoLink.parse("geo:"))
        assertNull(GeoLink.parse("geo:north,east"))
        assertNull(GeoLink.parse("geo:91,0"))
        assertNull(GeoLink.parse("https://example.org/47.0,15.0"))

        val link = GeoLink.of(MapPlace("Café Müller", "Graz", GeoPoint(47.0708, 15.4395)))
        assertEquals("geo:47.070800,15.439500?q=47.070800,15.439500(Caf%C3%A9%20M%C3%BCller)", link)
        assertEquals(GeoLink(GeoPoint(47.0708, 15.4395), label = "Café Müller"), GeoLink.parse(link))
    }

    // -----------------------------------------------------------------------------------------
    // Tiles: what the tile server's policy asks
    // -----------------------------------------------------------------------------------------

    @Test
    fun aTileIsFreshAsLongAsTheServerSays() {
        fun answer(vararg headers: Pair<String, String>) = HttpAnswer(200, pixel, mapOf(*headers))
        assertEquals(5_000L + 3_600_000L, WebTiles.freshUntil(answer("cache-control" to "public, max-age=3600"), 5_000L))
        assertEquals(784_111_777_000L, WebTiles.freshUntil(answer("expires" to "Sun, 06 Nov 1994 08:49:37 GMT"), 5_000L))
        assertEquals(5_000L + 60_000L, WebTiles.freshUntil(answer("cache-control" to "max-age=60", "expires" to "Sun, 06 Nov 1994 08:49:37 GMT"), 5_000L))
        assertEquals(5_000L + WebTiles.KEEP_MILLIS, WebTiles.freshUntil(answer(), 5_000L), "seven days when the server says nothing")
        assertEquals(5_000L + WebTiles.KEEP_MILLIS, WebTiles.freshUntil(answer("expires" to "soon"), 5_000L))
        assertEquals(5_000L, WebTiles.freshUntil(answer("cache-control" to "no-cache"), 5_000L))
    }

    @Test
    fun aTileIsFetchedOnceAndAskedAgainOnlyWhenItIsStale() = runBlocking {
        val server = SampleMapServer { pixel }
        val directory = folder()
        val tiles = WebTiles(MapDefaults.TILES, server, TileStore(directory), clock = { now })
        val tile = TileId(15, 16384, 16384)
        assertEquals("https://tile.openstreetmap.org/15/16384/16384.png", tiles.url(tile))

        assertContentEquals(pixel, tiles.bytes(tile))
        assertEquals(listOf("https://tile.openstreetmap.org/15/16384/16384.png"), server.asked)
        // What the first request carries: nothing that tells the server not to cache, no referrer.
        val first = server.sent.single().keys.map { it.lowercase() }
        assertFalse("cache-control" in first || "pragma" in first || "referer" in first, "$first")
        assertFalse("if-none-match" in first)

        // Fresh for the hour the server said: no request, also not after a restart.
        now += 3_599_000
        assertContentEquals(pixel, tiles.bytes(tile))
        assertContentEquals(pixel, WebTiles(MapDefaults.TILES, server, TileStore(directory), clock = { now }).bytes(tile))
        assertEquals(1, server.asked.size)

        // Stale: asked with what the server said last, answered without a picture.
        now += 2_000
        assertContentEquals(pixel, tiles.bytes(tile))
        assertEquals(2, server.asked.size)
        assertEquals("\"1-15-16384-16384\"", server.sent[1]["If-None-Match"])
        // And that answer made it fresh again.
        assertContentEquals(pixel, tiles.bytes(tile))
        assertEquals(2, server.asked.size)

        // The map changed: the stale tile is replaced.
        val changed = pixel + byteArrayOf(0)
        val other = SampleMapServer { changed }.also { it.version = 2 }
        val again = WebTiles(MapDefaults.TILES, other, TileStore(directory), clock = { now })
        assertContentEquals(pixel, again.bytes(tile), "still fresh")
        now += 3_601_000
        assertContentEquals(changed, again.bytes(tile))
        assertEquals("\"1-15-16384-16384\"", other.sent.single()["If-None-Match"])
        assertNull(again.trouble)

        // Another server's tiles are others.
        val elsewhere = WebTiles("https://tiles.example/{z}/{x}/{y}.png", server, TileStore(directory), clock = { now })
        assertContentEquals(pixel, elsewhere.bytes(tile))
        assertEquals("https://tiles.example/15/16384/16384.png", server.asked.last())
    }

    @Test
    fun theDarkMapKeepsWaterBlueAndLandDark() {
        fun Color.light() = (red + green + blue) / 3
        val land = DarkMap.color(rgb(0xF2EFE9))
        val water = DarkMap.color(rgb(0xAAD3DF))
        val road = DarkMap.color(Color.White)
        val name = DarkMap.color(Color.Black)
        assertTrue(land.light() < 60, "$land")
        assertTrue(road.light() < land.light(), "roads darker than the land around them")
        assertTrue(name.light() > 200, "names light: $name")
        assertTrue(water.blue > water.red + 20, "water stays blue: $water")
        val park = DarkMap.color(rgb(0xC8FACC))
        assertTrue(park.green > park.red && park.green > park.blue, "parks stay green: $park")
        assertEquals(0x80, DarkMap.color(Color.White.withAlpha(0.5f)).alpha, "alpha as it was")
    }

    @Test
    fun aDarkTileIsAnotherPictureOfTheSameBytes() = runBlocking {
        val server = SampleMapServer { pixel }
        val darkened = ArrayList<Int>()
        val tiles = WebTiles(MapDefaults.TILES, server, null, clock = { now }, darken = { bytes ->
            darkened.add(bytes.size)
            decodeImage(bytes)
        })
        val tile = TileId(15, 16384, 16384)
        assertTrue(tiles.darkens)
        val light = tiles.picture(tile, dark = false, shown = 256f)
        val dark = tiles.picture(tile, dark = true, shown = 256f)
        assertEquals(light.key, tiles.picture(tile).key)
        assertFalse(light.key == dark.key, "the dark picture is kept apart from the light one")
        assertNotNull(dark.load(256, 256))
        assertEquals(listOf(pixel.size), darkened)
        assertNotNull(light.load(256, 256))
        assertEquals(1, darkened.size, "the light picture is decoded as it is")

        // Without a platform's colour filter a dark picture is the light one; the map dims it.
        val plain = WebTiles(MapDefaults.TILES, server, null, clock = { now })
        assertFalse(plain.darkens)
        assertEquals(plain.picture(tile, dark = false, shown = 256f).key, plain.picture(tile, dark = true, shown = 256f).key)
    }

    @Test
    fun aSharperServerGivesDenseScreensTilesOfTwiceThePixels() = runBlocking {
        val asked = ArrayList<String>()
        val http = MapHttp { url, _ -> synchronized(asked) { asked.add(url) }; HttpAnswer(200, pixel) }
        val template = "https://tiles.example/{z}/{x}/{y}{r}.png"
        val tiles = WebTiles(template, http, TileStore(folder()), clock = { now })
        val tile = TileId(15, 16384, 16384)
        assertEquals("https://tiles.example/15/16384/16384.png", tiles.url(tile))
        assertEquals("https://tiles.example/15/16384/16384@2x.png", tiles.url(tile, dense = true))

        // 256 points wide in 512 pixels: a screen of two pixels a point.
        tiles.picture(tile, dark = false, shown = 256f).load(512, 512)
        assertEquals(listOf("https://tiles.example/15/16384/16384@2x.png"), asked)
        // One pixel a point, or a tile shown larger on such a screen: the ordinary tile.
        tiles.picture(TileId(15, 16385, 16384), dark = false, shown = 400f).load(400, 400)
        assertEquals("https://tiles.example/15/16385/16384.png", asked.last())
        // Both sizes are kept, each under its own name.
        tiles.bytes(tile, dense = false)
        assertEquals("https://tiles.example/15/16384/16384.png", asked.last())
        tiles.bytes(tile, dense = true)
        assertEquals(3, asked.size, "the dense tile is still kept")

        // OpenStreetMap's server has one size: a dense screen asks for the same tile, once.
        val osm = WebTiles(MapDefaults.TILES, http, null, clock = { now })
        assertFalse(osm.hasDense)
        osm.picture(tile, dark = false, shown = 256f).load(768, 768)
        assertEquals("https://tile.openstreetmap.org/15/16384/16384.png", asked.last())
        assertEquals(4, asked.size)
    }

    /** How light the map is at its left edge, halfway down, where nothing lies on it: 0..255. */
    private fun HeadlessWindow.mapLight(): Int {
        val picture = org.jetbrains.skia.Image.makeFromEncoded(renderPng())
        val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(picture)
        val argb = bitmap.getColor(picture.width * 20 / 390, picture.height / 2)
        return (((argb shr 16) and 0xFF) + ((argb shr 8) and 0xFF) + (argb and 0xFF)) / 3
    }

    @Test
    fun aDarkThemeShowsADarkMap() {
        val phone = Phone()
        // Tiles of one grey without any see-through, so the ground under them does not count.
        val grey = org.jetbrains.skia.Surface.makeRasterN32Premul(1, 1).let { surface ->
            surface.canvas.clear(0xFF9A9A9A.toInt())
            surface.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes
        }
        fun again(mode: ThemeMode): Opened {
            host?.dispose()
            host = null
            Kpui.images.clear()
            return open(server = SampleMapServer { grey }, phone = phone, mode = mode)
        }
        val light = again(ThemeMode.Light)
        val asked = light.server.tilesAsked.size
        val bright = light.window.mapLight()

        // Where nothing can darken the tiles, the map dims them.
        val dimmed = again(ThemeMode.Dark).window.mapLight()
        assertTrue(dimmed < bright * 0.6, "dimmed $dimmed against $bright")

        // Where the platform darkens them, each tile in view once, and nothing dims them on top.
        val darkened = ArrayList<Int>()
        phone.darken = { bytes -> synchronized(darkened) { darkened.add(1) }; decodeImage(bytes) }
        val dark = again(ThemeMode.Dark)
        assertEquals(asked, darkened.size)
        assertEquals(bright, dark.window.mapLight(), "the picture as the platform made it")
        assertTrue(dark.window.shows("© OpenStreetMap contributors"))

        // In the light theme the platform's filter is not used.
        again(ThemeMode.Light)
        assertEquals(asked, darkened.size)
    }

    @Test
    fun withoutAConnectionTheKeptTileShows() = runBlocking {
        val server = SampleMapServer { pixel }
        val tiles = WebTiles(MapDefaults.TILES, server, TileStore(folder()), clock = { now })
        val tile = TileId(15, 16384, 16384)
        tiles.bytes(tile)
        server.offline = true
        now += 30L * 24 * 3_600_000
        assertContentEquals(pixel, tiles.bytes(tile), "a month old, and still better than nothing")
        assertEquals("No connection to the map server", tiles.trouble)
        assertNull(tiles.bytes(TileId(15, 16385, 16384)), "a tile never seen cannot show")
        server.offline = false
        assertContentEquals(pixel, tiles.bytes(TileId(15, 16385, 16384)))
        assertNull(tiles.trouble)

        // A tile the server does not have is no trouble, and no picture.
        val holes = WebTiles(MapDefaults.TILES, SampleMapServer { null }, null, clock = { now })
        assertNull(holes.bytes(tile))
        assertNull(holes.trouble)
    }

    @Test
    fun aLevelPassedThroughIsNotAskedForAndATileOnItsWayIsKept() = runBlocking {
        val server = SampleMapServer { pixel }
        val sent = CompletableDeferred<Unit>()
        val slow = CompletableDeferred<Unit>()
        val http = object : MapHttp {
            override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer {
                if ("/11/" in url) {
                    sent.complete(Unit)
                    slow.await()
                }
                return server.get(url, headers)
            }
        }
        val tiles = WebTiles(MapDefaults.TILES, http, TileStore(folder()), clock = { now })
        // Where the map opens nothing waits.
        assertNotNull(tiles.bytes(TileId(15, 1, 1)))
        // Two fingers zoom out: each level's tile leaves the screen before the next one's comes.
        for (level in 14 downTo 12) {
            val passed = launch(Dispatchers.IO) { tiles.bytes(TileId(level, 1, 1)) }
            delay(WebTiles.LEVEL_REST_MILLIS / 10)
            passed.cancelAndJoin()
        }
        assertEquals(1, tiles.requests, "nobody saw those levels")
        // The level it stays on is asked for; a tile whose request is out when it leaves the
        // screen is there when the map comes back to it.
        val left = launch(Dispatchers.IO) { tiles.bytes(TileId(11, 1, 1)) }
        sent.await()
        left.cancel()
        slow.complete(Unit)
        left.join()
        assertEquals(2, tiles.requests)
        assertContentEquals(pixel, tiles.bytes(TileId(11, 1, 1)))
        assertEquals(2, tiles.requests, "paid for once")
    }

    @Test
    fun aRefusalStopsTheRequestsForAMinute() = runBlocking {
        val server = SampleMapServer { pixel }
        val tiles = WebTiles(MapDefaults.TILES, server, null, clock = { now })
        server.refusal = 429
        assertNull(tiles.bytes(TileId(15, 1, 1)))
        assertEquals("The map server is busy. The map comes back by itself", tiles.trouble)
        server.refusal = 0
        assertNull(tiles.bytes(TileId(15, 2, 1)))
        assertNull(tiles.bytes(TileId(15, 3, 1)))
        assertEquals(1, server.asked.size, "nothing is asked while the server wants to be left alone")
        now += WebTiles.PAUSE_MILLIS
        assertContentEquals(pixel, tiles.bytes(TileId(15, 2, 1)))
        assertEquals(2, server.asked.size)
        assertNull(tiles.trouble)
    }

    @Test
    fun theStoreKeepsWithinItsSize() {
        val directory = folder()
        val store = TileStore(directory, maxBytes = 4_000)
        val tile = ByteArray(1_000)
        for (i in 0 until 6) {
            store.write("a/15/$i/0", dev.kpui.examples.apps.maps.StoredTile(tile, 5L, "\"e$i\"", null))
            File(directory, "a/15/$i/0").setLastModified(1_000_000L + i * 1_000L)
        }
        assertEquals("\"e3\"", store.read("a/15/3/0")?.etag)
        assertEquals(5L, store.read("a/15/3/0")?.expires)
        store.trim()
        assertNull(store.read("a/15/0/0"), "the oldest went first")
        assertNotNull(store.read("a/15/5/0"))
        assertTrue(directory.walkTopDown().filter { it.isFile }.sumOf { it.length() } <= 3_000 + 6 * 16)
        assertNull(store.read("a/15/99/0"))
    }

    @Test
    fun theClientNamesTheAppAndSendsNothingAgainstCaching() = runBlocking {
        val seen = ArrayList<Map<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            synchronized(seen) { seen.add(exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString(",") }) }
            if (exchange.requestHeaders.getFirst("If-None-Match") == "\"v1\"") {
                exchange.responseHeaders.add("ETag", "\"v1\"")
                exchange.sendResponseHeaders(304, -1)
            } else {
                exchange.responseHeaders.add("ETag", "\"v1\"")
                exchange.responseHeaders.add("Cache-Control", "max-age=120")
                exchange.sendResponseHeaders(200, pixel.size.toLong())
                exchange.responseBody.use { it.write(pixel) }
            }
            exchange.close()
        }
        server.start()
        try {
            val http = UrlHttp()
            val url = "http://127.0.0.1:${server.address.port}/15/1/2.png"
            val answer = http.get(url, mapOf("Accept" to "image/png"))
            assertEquals(200, answer.status)
            assertContentEquals(pixel, answer.body)
            assertEquals("\"v1\"", answer.headers["etag"])
            assertEquals("max-age=120", answer.headers["cache-control"])
            val unchanged = http.get(url, mapOf("If-None-Match" to "\"v1\""))
            assertEquals(304, unchanged.status)
            assertEquals(0, unchanged.body.size)

            val sent = seen.first()
            assertEquals(MapDefaults.USER_AGENT, sent["user-agent"])
            assertTrue(MapDefaults.USER_AGENT.startsWith("kpui-maps-example/"), "an app's own name, not a library's")
            assertEquals("image/png", sent["accept"])
            assertFalse("referer" in sent, "a referrer is for websites")
            assertFalse("cache-control" in sent || "pragma" in sent, "$sent")
            assertEquals("\"v1\"", seen[1]["if-none-match"])
        } finally {
            server.stop(0)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Search: what Nominatim's policy asks
    // -----------------------------------------------------------------------------------------

    @Test
    fun theSearchWaitsASecondBetweenRequestsAndKeepsItsAnswers() = runBlocking {
        val server = SampleMapServer { pixel }
        val waited = ArrayList<Long>()
        val search = Nominatim(MapDefaults.SEARCH + "/", server, language = "de", clock = { now }, wait = { waited.add(it); now += it })

        val parks = search.search("  entity   PARK ")
        assertEquals(listOf("Entity Park"), parks.map { it.name })
        assertEquals("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=10&accept-language=de&q=entity+PARK", server.asked.single())
        assertEquals("application/json", server.sent.single()["Accept"])
        assertEquals(emptyList<Long>(), waited, "the first search goes at once")

        // The same words again: from memory.
        assertEquals(parks, search.search("Entity park"))
        assertEquals(1, search.requests)

        // Other words 300 ms later wait for the rest of the second.
        now += 300
        assertEquals("Harbour", search.search("harbour").single().name)
        assertEquals(listOf(700L), waited)
        // And after a second they do not wait at all.
        now += 1_000
        search.search("lighthouse")
        assertEquals(listOf(700L), waited)
        assertEquals(3, search.requests)
        assertEquals(emptyList(), search.search("   "))
        assertEquals(3, search.requests)
    }

    @Test
    fun nominatimsAnswersAreRead() {
        val places = Nominatim.read(
            """[{"place_id":1,"licence":"Data © OpenStreetMap contributors, ODbL 1.0.","lat":"47.0708101","lon":"15.4382786",
               "category":"place","type":"square","name":"Hauptplatz","display_name":"Hauptplatz, Innere Stadt, Graz, Steiermark, 8010, Österreich",
               "boundingbox":["47.0702","47.0714","15.4374","15.4391"]},
               {"lat":"48.2","lon":"16.37","name":"","display_name":"Wien, Österreich"},
               {"lat":"north","lon":"16.37","name":"Broken"},
               {"lat":1.5,"lon":2.5,"name":"Numbers","display_name":"Somewhere else"}]""",
        )
        assertEquals(3, places.size)
        assertEquals("Hauptplatz", places[0].name)
        assertEquals("Innere Stadt, Graz, Steiermark, 8010, Österreich", places[0].detail)
        assertEquals(GeoPoint(47.0708101, 15.4382786), places[0].point)
        assertEquals(GeoBox(47.0702, 47.0714, 15.4374, 15.4391), places[0].box)
        assertEquals("Wien" to "Österreich", places[1].name to places[1].detail)
        assertNull(places[1].box)
        assertEquals("Somewhere else", places[2].detail)
        assertEquals(emptyList(), Nominatim.read("[]"))
        assertTrue(runCatching { Nominatim.read("<html>Too many requests</html>") }.isFailure)
        assertTrue(runCatching { Nominatim.read("{\"error\":\"x\"}") }.isFailure)
    }

    // -----------------------------------------------------------------------------------------
    // The app
    // -----------------------------------------------------------------------------------------

    @Test
    fun theMapShowsTheTilesInViewAndWhoseMapItIs() {
        val (window, model, server) = open().let { Triple(it.window, it.model, it.server) }
        assertTrue(window.shows("© OpenStreetMap contributors"))
        assertTrue(window.shows("200 m"))
        val asked = server.tilesAsked
        val inView = model.camera.tiles(390f, 800f, 19)
        assertEquals(inView.map { "https://tile.openstreetmap.org/${it.tile.level}/${it.tile.x}/${it.tile.y}.png" }.toSet(), asked.toSet())
        assertEquals(asked.size, asked.toSet().size, "each tile once")
        assertTrue(asked.size <= 12)
        assertEquals(emptyList<String>(), server.searchesAsked)

        // Rendering again asks for nothing.
        window.loaded()
        assertEquals(asked.size, server.tilesAsked.size)

        // The credit opens the licence where the platform can open pages; here it has none to ask.
        window.click("credit")
        window.settle()
    }

    @Test
    fun aDragMovesTheMapAndAFlingCarriesItOn() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        val box = window.boundsOf("map")
        val x = box.x + box.width / 2f
        val y = box.y + box.height / 2f
        val before = model.camera
        window.window.mouseDown(x, y)
        window.window.mouseMove(x + 60f, y + 20f)
        window.window.mouseMove(x + 120f, y + 40f)
        window.window.mouseUp(x + 120f, y + 40f)
        window.settle()
        near(-120.0, model.camera.offsetX(before.center).toDouble() * -1.0, 0.5)
        near(120.0, model.camera.offsetX(before.center).toDouble(), 0.5)
        near(40.0, model.camera.offsetY(before.center).toDouble(), 0.5)
        assertEquals(before.zoom, model.camera.zoom)
        // A mouse lets go without speed: the map rests, and where it rests is remembered.
        assertEquals("${model.camera.x}\t${model.camera.y}\t15.0", opened.settings["camera"])
        window.loaded()

        // A finger's flick glides on and slows down.
        val rested = model.camera
        model.fling(1_500f, 0f)
        window.advance(MapsModel.FRAME_MILLIS)
        val one = model.camera.offsetX(rested.center)
        near(24.0, one.toDouble(), 0.1)
        window.advance(MapsModel.FRAME_MILLIS)
        val two = model.camera.offsetX(rested.center) - one
        assertTrue(two < one && two > 0f, "the second step is shorter: $one, $two")
        repeat(200) { window.advance(MapsModel.FRAME_MILLIS) }
        val far = model.camera.offsetX(rested.center)
        assertTrue(far in 250f..350f, "glided $far pixels")
        window.advance(1_000)
        assertEquals(far, model.camera.offsetX(rested.center), "and then it rests")
        assertEquals("${model.camera.x}\t${model.camera.y}\t15.0", opened.settings["camera"])

        // A press stops a glide where it is.
        model.fling(1_500f, 0f)
        window.advance(MapsModel.FRAME_MILLIS)
        model.press()
        val stopped = model.camera
        window.advance(1_000)
        assertEquals(stopped, model.camera)
        window.loaded()
    }

    @Test
    fun aFingerThatTremblesOnATapDoesNotMoveTheMap() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        val before = model.camera
        window.drag("map", 4f, 5f)
        window.settle()
        assertEquals(before, model.camera)
    }

    @Test
    fun oneFingerMovesTheMapAndTwoZoomIt() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        val box = window.boundsOf("map")
        val x = box.x + box.width / 2f
        val y = box.y + box.height / 2f
        val touch = window.window

        // One finger up and a little sideways, slowly: the map follows it and keeps its zoom.
        val before = model.camera
        touch.touchDown(0, x, y, 0)
        for (step in 1..10) touch.touchMove(0, x + step * 3f, y - step * 20f, step * 16L)
        touch.touchUp(0, x + 30f, y - 200f, 600)
        window.settle()
        assertEquals(before.zoom, model.camera.zoom, "a finger's swipe does not zoom")
        // Without the 8 pixels after which a press is a drag, or it would begin with a hop.
        near(28.8, model.camera.offsetX(before.center).toDouble(), 0.5)
        near(-192.1, model.camera.offsetY(before.center).toDouble(), 0.5)
        window.loaded()

        // A fast flick glides on, and still only moves.
        val flicked = model.camera
        touch.touchDown(0, x, y, 1_000)
        for (step in 1..5) touch.touchMove(0, x, y + step * 30f, 1_000 + step * 10L)
        touch.touchUp(0, x, y + 150f, 1_060)
        repeat(100) { window.advance(MapsModel.FRAME_MILLIS) }
        assertEquals(flicked.zoom, model.camera.zoom)
        assertTrue(model.camera.offsetY(flicked.center) > 200f, "glided ${model.camera.offsetY(flicked.center)} pixels")
        window.loaded()

        // Two fingers spreading to twice their distance zoom one level closer.
        val pinched = model.camera
        touch.touchDown(0, x - 40f, y, 3_000)
        touch.touchDown(1, x + 40f, y, 3_010)
        for (step in 1..8) {
            touch.touchMove(0, x - 40f - step * 5f, y, 3_010 + step * 16L)
            touch.touchMove(1, x + 40f + step * 5f, y, 3_010 + step * 16L)
        }
        touch.touchUp(1, x + 80f, y, 3_200)
        touch.touchUp(0, x - 80f, y, 3_210)
        window.settle()
        near(pinched.zoom + 1.0, model.camera.zoom.toDouble(), 1e-3)
        window.loaded()

        // Two quick taps of one finger go a level closer, as the wheel and the buttons do.
        val tapped = model.camera.zoom
        touch.touchDown(0, x, y, 5_000)
        touch.touchUp(0, x, y, 5_060)
        touch.touchDown(0, x, y, 5_150)
        touch.touchUp(0, x, y, 5_210)
        window.advance(MapsModel.ZOOM_MILLIS + MapsModel.FRAME_MILLIS)
        assertEquals(kotlin.math.round(tapped) + 1f, model.camera.zoom)
        window.loaded()
    }

    @Test
    fun twoFingersTurnTheMapOnceTheyMeanIt() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        val touch = window.window
        val box = window.boundsOf("map")
        val x = box.x + box.width / 2 + 60f
        val y = box.y + box.height / 2 + 40f
        var time = 0L
        // Two fingers 120 pixels apart about (x, y), whose line turns from one angle to another.
        fun twist(from: Int, to: Int) {
            fun put(degrees: Float, first: Boolean) {
                val dx = 60f * cos(degrees * PI / 180).toFloat()
                val dy = 60f * sin(degrees * PI / 180).toFloat()
                time += 8
                if (first) {
                    touch.touchDown(0, x - dx, y - dy, time)
                    touch.touchDown(1, x + dx, y + dy, time)
                } else {
                    touch.touchMove(0, x - dx, y - dy, time)
                    touch.touchMove(1, x + dx, y + dy, time)
                }
            }
            put(from.toFloat(), first = true)
            for (step in 1..40) put(from + (to - from) * step / 40f, first = false)
            touch.touchUp(1, x, y, time + 8)
            touch.touchUp(0, x, y, time + 16)
            time += 1_000
            window.settle()
        }

        // Fingers that only waver leave north up.
        twist(0, 9)
        assertEquals(0f, model.camera.bearing)
        // Fingers that turn take the map along, without a jump by the degrees it waited for.
        val under = model.camera.pointAt(60f, 40f)
        val before = model.camera
        twist(0, 60)
        window.advance(MapsModel.TURN_MILLIS + 32)
        window.settle()
        val up = model.camera.bearing
        assertTrue(up in 310f..314f, "turned clockwise under the fingers: $up is up")
        near(before.zoom.toDouble(), model.camera.zoom.toDouble(), 0.05)
        assertTrue(model.turned)
        val now = model.camera.pointAt(60f, 40f)
        near(under.latitude, now.latitude, 1e-4)
        near(under.longitude, now.longitude, 1e-4)
        window.loaded()

        // Back to almost north, and it goes all the way; the compass's button is gone then.
        twist(0, -55)
        window.advance(MapsModel.TURN_MILLIS + 32)
        window.settle()
        assertEquals(0f, model.camera.bearing)
        assertFalse(model.turned)
    }

    @Test
    fun aMouseTurnsTheMapWithCtrl() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        val box = window.boundsOf("map")
        val x = box.x + box.width / 2
        val y = box.y + box.height / 2
        val ctrl = Modifiers(control = true)
        val before = model.camera
        fun drag(by: Float, modifiers: Modifiers) {
            window.window.mouseDown(x, y, modifiers = modifiers)
            for (step in 1..10) window.window.mouseMove(x + by * step / 10, y, modifiers)
            window.window.mouseUp(x + by, y, modifiers = modifiers)
            window.advance(MapsModel.TURN_MILLIS + 32)
            window.settle()
        }
        drag(100f, ctrl)
        assertEquals(320f, model.camera.bearing, 0.01f)
        near(before.x, model.camera.x, 1e-9)
        near(before.y, model.camera.y, 1e-9)
        window.loaded()
        // Without it the mouse moves the map, as it lies.
        drag(50f, Modifiers.None)
        assertEquals(320f, model.camera.bearing, 0.01f)
        assertTrue(abs(model.camera.screenX(before.center) - 50f) < 0.5f)
        // Let go near north, it goes all the way.
        drag(-90f, ctrl)
        assertEquals(0f, model.camera.bearing)
        assertFalse(model.turned)
        window.loaded()
    }

    @Test
    fun theWheelZoomsAboutThePointerAndTheButtonsGlide() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        val box = window.boundsOf("map")
        val under = model.camera.pointAt(100f, -150f)
        window.window.scroll(box.x + box.width / 2f + 100f, box.y + box.height / 2f - 150f, 0f, -200f)
        window.settle()
        assertEquals(16f, model.camera.zoom)
        val still = model.camera.pointAt(100f, -150f)
        near(under.latitude, still.latitude, 1e-7)
        near(under.longitude, still.longitude, 1e-7)
        // The wheel's steps are remembered once it stops turning.
        assertEquals(town, opened.settings["camera"])
        window.advance(400)
        assertTrue(opened.settings["camera"]!!.endsWith("\t16.0"))
        // The level left stays under the closer tiles until they have come, and costs no request:
        // its tiles were on screen a moment ago.
        assertEquals(15, model.backdrop)
        window.loaded()
        val asked = opened.server.tilesAsked
        assertEquals(asked.size, asked.toSet().size)
        assertEquals(model.camera.tiles(390f, 800f, 19).size, asked.count { "/16/" in it })
        // A drag takes it away, and so does zooming out again.
        model.panBy(4f, 0f)
        assertNull(model.backdrop)
        model.pinchBy(0f, 0f, 1.2f, 0f, 0f)
        assertEquals(16, model.backdrop)
        model.pinchBy(10f, 0f, -1.2f, 0f, 0f)
        assertNull(model.backdrop)
        window.loaded()

        window.click("zoom-in")
        window.advance(MapsModel.FRAME_MILLIS)
        assertTrue(model.camera.zoom > 16f && model.camera.zoom < 17f, "on its way: ${model.camera.zoom}")
        window.advance(MapsModel.ZOOM_MILLIS)
        assertEquals(17f, model.camera.zoom)
        window.loaded()
        window.click("zoom-out")
        window.advance(MapsModel.ZOOM_MILLIS + MapsModel.FRAME_MILLIS)
        window.click("zoom-out")
        window.advance(MapsModel.ZOOM_MILLIS + MapsModel.FRAME_MILLIS)
        assertEquals(15f, model.camera.zoom)
        window.loaded()

        // A double click goes a level closer, where the pointer is.
        window.window.mouseDown(box.x + 50f, box.y + 300f, clickCount = 2)
        window.window.mouseUp(box.x + 50f, box.y + 300f, clickCount = 2)
        window.advance(MapsModel.ZOOM_MILLIS + MapsModel.FRAME_MILLIS)
        assertEquals(16f, model.camera.zoom)
        window.loaded()
    }

    @Test
    fun nominatimIsAskedOnlyWhenTheWordsAreSentOff() {
        val opened = open()
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        for (typed in listOf("p", "pa", "par", "park")) {
            model.type(typed)
            window.settle()
        }
        assertEquals(emptyList<String>(), server.searchesAsked, "typing does not ask Nominatim")
        assertNull(model.results)

        window.click("search-field")
        window.window.keyDown(Keys.Enter)
        window.settle()
        assertEquals(1, server.searchesAsked.size)
        assertTrue(window.shows("Entity Park"))
        assertTrue(window.shows("Search by Nominatim, © OpenStreetMap contributors"))

        window.clickText("Entity Park")
        window.settle()
        // The panel fades away with what it showed, and takes no presses on its way.
        assertTrue(window.shows("Search by Nominatim, © OpenStreetMap contributors"))
        assertEquals(emptyList(), window.find { it.key.toString().startsWith("result-") })
        window.loaded()
        assertFalse(model.searchOpen)
        assertEquals("Entity Park", model.place?.name)
        assertTrue(window.shows("Entity Park"))
        assertTrue(window.shows("0.00719° S, 0.00674° W"))
        // The map went there, as close as the park is large.
        near(0.0, model.camera.offsetX(SampleTown.point(-750.0, -800.0)).toDouble(), 0.5)
        assertTrue(model.camera.zoom in 15f..17f, "zoom ${model.camera.zoom}")
        assertEquals(1, opened.settings.lines("recents").size)

        // The same words again cost no request; other words that find nothing say so.
        window.click("search-field")
        window.window.keyDown(Keys.Enter)
        window.settle()
        assertEquals(1, server.searchesAsked.size)
        model.type("zebra")
        model.submit()
        window.settle()
        // The second request waits for its second.
        assertNotNull(window.window.semantics().find("Searching"), "rows stand in for the places")
        assertEquals(1, server.searchesAsked.size)
        window.advance(Nominatim.GAP_MILLIS)
        window.settle()
        assertEquals(2, server.searchesAsked.size)
        assertTrue(window.shows("No place matches."))

        // With nothing typed, the panel offers the last places.
        window.click("clear")
        window.settle()
        assertTrue(window.shows("Last places"))
        window.click(window.find { it.key.toString().startsWith("recent-Entity Park") }.single().key.toString())
        window.loaded()
        assertEquals("Entity Park", model.place?.name)
        assertEquals(2, server.searchesAsked.size, "a last place is not searched again")
        model.openSearch()
        window.settle()
        window.click("recents-clear")
        window.settle()
        assertTrue(window.shows("Clear the last places?"))
        assertTrue(model.recents.isNotEmpty(), "asked first")
        window.click("confirm-action")
        window.settle()
        assertEquals(emptyList(), model.recents)
        assertFalse(model.searchOpen && model.recents.isNotEmpty())
        // The panel has nothing left to offer and fades away; nothing on it can be pressed.
        assertEquals(emptyList(), window.find { it.key.toString().startsWith("recent-") || it.key == "recents-clear" })
        assertEquals(emptyList(), opened.settings.lines("recents"))
    }

    private fun HeadlessWindow.key(start: String): String = find { it.key.toString().startsWith(start) }.single().key.toString()

    @Test
    fun aSavedPlaceIsOfferedFirstAndStaysAfterARestart() {
        val settings = SettingsStore.inMemory(mapOf("camera" to town))
        val harbour = SampleTown.places.first { it.name == "Harbour" }
        val park = SampleTown.places.first { it.name == "Entity Park" }
        open(settings = settings).apply {
            model.choose(harbour)
            window.settle()
            window.click("place-star")
            window.settle()
            assertTrue(window.shows("Save this place"))
            window.click("place-tag-home")
            window.settle()
            window.click("place-save")
            window.settle()
            assertEquals("Harbour", model.savedPlaces.tagged(PlaceTag.Home)?.place?.name)
            assertTrue("Saved as Home, change" in window.window.semantics().dump())
            model.choose(park)
            window.settle()
            window.click("place-star")
            window.settle()
            // Without a word more it keeps its own name.
            window.click("place-save")
            window.loaded()
            window.dispose()
        }
        val (window, model, server) = open(settings = settings).let { Triple(it.window, it.model, it.server) }
        assertEquals(listOf("Home", "Entity Park"), model.savedPlaces.list.map { it.title })
        model.openSearch()
        window.settle()
        window.renderFrame()
        assertTrue(window.shows("Home"))
        // Chosen before as well, each is there once, and there is no list of last places for them.
        assertFalse(window.shows("Last places"))
        window.click(window.key("saved-place-Harbour"))
        window.loaded()
        assertEquals("Harbour", model.place?.name)
        // The name it was given finds it, and so does its own.
        model.type("hom")
        window.settle()
        assertTrue(window.key("saved-place-Harbour").isNotEmpty())
        model.type("harb")
        window.advance(PlaceFinder.PAUSE_MILLIS)
        window.settle()
        assertEquals(1, server.suggestionsAsked.size)
        assertEquals(1, window.find { "Harbour@" in it.key.toString() }.size, "found by the server too, it is there once")
    }

    @Test
    fun aPointOnTheMapIsSavedByAName() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        model.dropPin(40f, 60f)
        window.settle()
        window.click("place-star")
        window.settle()
        // It has no name to be saved by, so its field waits for one.
        window.window.textInput(" ")
        window.settle()
        window.click("place-save")
        window.settle()
        assertEquals(emptyList(), model.savedPlaces.list)
        window.click("place-name")
        window.window.textInput("Cottage")
        window.settle()
        window.click("place-save")
        window.settle()
        val saved = model.savedPlaces.list.single()
        assertEquals("Cottage", saved.title)
        assertEquals("Cottage", model.place?.name)
        assertEquals(PlaceKind.Pin, SavedPlaces(opened.settings).list.single().place.kind)
        // Another point beside it is another place.
        model.dropPin(60f, 60f)
        assertNull(model.savedPlaces.of(model.place!!))
        model.choose(saved.place)
        window.settle()
        window.click("place-star")
        window.settle()
        window.click("place-remove")
        window.settle()
        assertEquals(emptyList(), model.savedPlaces.list)
        assertEquals(emptyList(), opened.settings.lines("savedPlaces"))
        // Over the card, whose buttons stay in reach, and it comes back from there.
        assertTrue(window.window.shows("Cottage removed"))
        assertTrue(window.window.boundsOf("said").bottom <= window.window.boundsOf("place-card").y)
        window.window.clickText("Undo")
        window.settle()
        assertEquals("Cottage", model.savedPlaces.list.single().title)
        assertEquals("Cottage", SavedPlaces(opened.settings).list.single().title)
    }

    @Test
    fun aSavedPlaceHasItsSignOnTheMap() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        val museum = SampleTown.places.first { it.name == "Canvas Museum" }
        model.savedPlaces.save(museum, PlaceTag.Work)
        window.settle()
        val sign = window.window.boundsOf(window.key("saved-sign-"))
        near(model.camera.screenX(museum.point) + 195.0, sign.center.x.toDouble(), 1.0)
        // A finger that comes down on it moves the map, and opens nothing.
        val before = model.camera
        window.drag(sign.center.x, sign.center.y, sign.center.x - 60f, sign.center.y)
        window.advance(2_000)
        window.settle()
        assertTrue(model.camera.x > before.x)
        assertNull(model.place)
        val moved = window.window.boundsOf(window.key("saved-sign-"))
        window.click(moved.center.x, moved.center.y)
        window.settle()
        assertEquals("Canvas Museum", model.place?.name)
        // Now the marker stands there.
        assertEquals(emptyList(), window.find { it.key.toString().startsWith("saved-sign-") })
        model.closePlace()
        model.zoomBy(-7f)
        window.settle()
        assertEquals(emptyList(), window.find { it.key.toString().startsWith("saved-sign-") }, "too far out to tell home from work")
        window.loaded()
    }

    @Test
    fun aNewHomeKeepsTheOldOneAmongTheOthers() {
        val places = SavedPlaces(SettingsStore.inMemory())
        val (first, second) = SampleTown.places.take(2)
        places.save(first, PlaceTag.Home)
        places.save(second, PlaceTag.Home)
        assertEquals(listOf("Home" to second.name, first.name to first.name), places.list.map { it.title to it.place.name })
        // Saved again as something else, a place is still there once.
        places.save(second, PlaceTag.Work)
        assertEquals(listOf("Work", first.name), places.list.map { it.title })
    }

    // Types [text] as a keyboard does, a key every 100 ms.
    private fun Opened.keys(text: String) {
        for (end in 1..text.length) {
            model.type(text.take(end))
            // Not `settle`: it waits for the placeholder to fade in, longer than anybody waits between two keys.
            window.advance(100)
            window.renderFrame()
        }
    }

    @Test
    fun placesShowWhileTheyAreTyped() {
        val opened = open()
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        window.click("search-field")
        opened.keys("hit")
        assertEquals(emptyList(), server.suggestionsAsked, "nobody is asked between two keys")
        assertNotNull(window.window.semantics().find("Searching"), "rows stand in for the places")
        window.advance(PlaceFinder.PAUSE_MILLIS)
        window.settle()
        // Without Enter, and without Nominatim, which must not be asked for this.
        assertEquals(
            listOf("https://api.transitous.org/api/v1/geocode?text=hit&language=en&place=0.00,0.00&placeBias=3"),
            server.suggestionsAsked,
        )
        assertEquals(emptyList<String>(), server.searchesAsked)
        assertTrue(window.shows("Hitbox Stadium"))
        assertTrue(window.shows("Suggestions by Transitous, © OpenStreetMap contributors"))

        // The next keys sift what is there at once, before anybody is asked again.
        model.type("hitb")
        window.settle()
        assertTrue(window.shows("Hitbox Stadium"))
        assertEquals(1, server.suggestionsAsked.size)
        model.type("hitx")
        window.settle()
        assertFalse(window.shows("Hitbox Stadium"))
        window.advance(2_000)
        window.settle()
        assertTrue(window.shows("No suggestions. Press Enter to search."))
        assertEquals(2, server.suggestionsAsked.size)

        // Back to words that were answered: from memory.
        model.type("hit")
        window.advance(PlaceFinder.PAUSE_MILLIS)
        window.settle()
        assertTrue(window.shows("Hitbox Stadium"))
        assertEquals(2, server.suggestionsAsked.size)

        window.clickText("Hitbox Stadium")
        window.loaded()
        assertEquals("Hitbox Stadium", model.place?.name)
        assertFalse(model.searchOpen)

        // A place chosen before shows at the first letter, without asking anyone, and once.
        model.type("")
        assertNull(model.results)
        model.type("s")
        window.settle()
        assertTrue(window.shows("Hitbox Stadium"))
        window.advance(5_000)
        assertEquals(2, server.suggestionsAsked.size, "too short to ask for")
        opened.keys("sta")
        window.advance(2_000)
        window.settle()
        assertEquals(listOf("Central Station", "Hitbox Stadium"), model.results?.map { it.name })
        assertEquals(1, window.find { "Hitbox Stadium" in it.key.toString() }.size)
        assertEquals(1, window.find { "Central Station" in it.key.toString() }.size)
        assertEquals(PlaceKind.Stop, model.results?.first()?.kind)
        window.loaded()
    }

    @Test
    fun enterStillSearchesFurtherAndKeepsWhatFits() {
        val opened = open()
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        // Enter before the pause is over: the suggestions are not asked for any more.
        opened.keys("harb")
        model.submit()
        window.advance(3_000)
        window.settle()
        assertEquals(emptyList(), server.suggestionsAsked)
        assertEquals(1, server.searchesAsked.size)
        assertTrue(window.shows("Search by Nominatim, © OpenStreetMap contributors"))

        // A search that fails or finds nothing leaves the suggestions where they are.
        model.type("harbo")
        window.advance(PlaceFinder.PAUSE_MILLIS)
        window.settle()
        assertTrue(window.shows("Suggestions by Transitous, © OpenStreetMap contributors"))
        server.offline = true
        model.submit()
        window.advance(3_000)
        window.settle()
        assertTrue(window.shows("Harbour"))
        assertFalse(model.searching)

        // Typing without a connection says so, and what Enter would do.
        model.type("lighth")
        window.advance(3_000)
        window.settle()
        assertTrue(window.shows("No suggestions right now. Press Enter to search."))
        window.loaded()
    }

    @Test
    fun aFingerOnARowMeansThePlaceItWentDownOn() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        model.type("entity")
        window.advance(PlaceFinder.PAUSE_MILLIS)
        window.settle()
        window.advance(300)
        window.renderFrame()
        val row = window.window.boundsOf(window.find { it.key.toString().startsWith("result-Entity Park") }.single().key.toString())
        window.window.mouseDown(row.x + 60f, row.y + 10f)
        // Another answer comes before the finger lifts.
        model.type("render")
        window.advance(3_000)
        window.settle()
        assertTrue(window.shows("Render Bridge"))
        window.window.mouseUp(row.x + 60f, row.y + 10f)
        window.settle()
        assertNull(model.place)
        window.loaded()
    }

    @Test
    fun suggestionsCanBeSwitchedOffAndStayAwayFromAServerOfOnesOwn() {
        val opened = open()
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        assertTrue(model.suggesting)
        model.setServers(MapDefaults.TILES, "https://geocoder.example")
        assertFalse(model.suggesting, "the words go to the user's own server only")
        opened.keys("harbour")
        window.advance(3_000)
        assertEquals(emptyList(), server.suggestionsAsked)
        // Unless the user wants them.
        window.click("settings")
        window.slide()
        window.click("suggest-switch")
        window.settle()
        assertTrue(model.suggesting)
        model.clearSearch()
        opened.keys("harbour")
        window.advance(3_000)
        assertEquals(1, server.suggestionsAsked.size)
        window.click("suggest-switch")
        model.resetServers()
        assertFalse(model.suggesting, "what the user decided stays")
        model.clearSearch()
        opened.keys("harbour")
        window.advance(3_000)
        assertEquals(1, server.suggestionsAsked.size)
        window.loaded()
    }

    @Test
    fun suggestionsGoEasyOnTheirServer() = runBlocking {
        val server = SampleMapServer { pixel }
        val waited = ArrayList<Long>()
        val source = PlaceSuggestions("https://motis.example/", server, language = "de", clock = { now }, wait = { waited.add(it); now += it })
        assertEquals("https://motis.example/api/v1/geocode?text=null+isl&language=de&place=48.21,16.37&placeBias=3", source.address("null isl", GeoPoint(48.20812, 16.37161)))
        assertEquals(10, source.suggest("  null   ISL").size)
        now += 400
        source.suggest("harb")
        assertEquals(listOf(600L), waited)
        source.suggest("harb")
        assertEquals(2, server.asked.size)

        // A refusal is a minute's silence, but for what is known.
        now += 5_000
        server.refusal = 429
        assertTrue(runCatching { source.suggest("light") }.isFailure)
        server.refusal = 0
        now += PlaceSuggestions.SILENCE_MILLIS - 1
        assertTrue(runCatching { source.suggest("light") }.isFailure)
        assertEquals("Harbour", source.suggest("harb").single().name)
        assertEquals(3, server.asked.size)
        now += 1
        assertEquals("Lighthouse", source.suggest("light").single().name)

        assertFalse(PlaceSuggestions.worthAsking("st"))
        assertTrue(PlaceSuggestions.worthAsking("ulm"))
        assertTrue(PlaceSuggestions.worthAsking("東京"))
    }

    @Test
    fun motisPlacesAreRead() {
        fun areas(vararg of: Pair<Int, String>, town: String) =
            of.joinToString(",", "[", "]") { (level, name) -> "{\"name\":\"$name\",\"adminLevel\":$level.0,\"default\":${name == town}}" }
        val vienna = areas(2 to "Österreich", 4 to "Wien", 9 to "Innere Stadt", 10 to "Katastralgemeinde Innere Stadt", town = "Wien")
        val graz = areas(2 to "Österreich", 4 to "Steiermark", 6 to "Graz", 9 to "Lend", town = "Graz")
        val places = PlaceSuggestions.read(
            """[{"type":"STOP","name":"Wien Stephansplatz","id":"a","lat":4.820808593E1,"lon":1.637160741E1,"zip":"1010;1020","areas":$vienna,"modes":["SUBWAY","BUS"]},
               {"type":"STOP","name":"Nobody Halt","id":"b","lat":48.2,"lon":16.3,"areas":$vienna,"modes":[]},
               {"type":"PLACE","category":"place_6","name":"Graz","id":"c","lat":47.07,"lon":15.44,"zip":"8010","areas":$graz},
               {"type":"PLACE","category":"country","name":"Österreich","id":"d","lat":47.59,"lon":14.12,"zip":"8982","areas":$graz},
               {"type":"ADDRESS","name":"Hofer","street":"Keplerstraße","houseNumber":"1","id":"e","lat":47.075,"lon":15.43,"zip":"8020","areas":$graz},
               {"type":"ADDRESS","name":"Hofer","street":"Keplerstraße","houseNumber":"1","id":"f","lat":47.0751,"lon":15.4301,"zip":"8020","areas":$graz},
               {"type":"PLACE","category":"supermarket_14","name":"Hofer","id":"g","lat":47.05,"lon":15.43,"zip":"8020","areas":$graz},
               {"type":"PLACE","name":"Nowhere"}]""",
        )
        assertEquals(listOf("Wien Stephansplatz", "Graz", "Österreich", "Hofer", "Hofer"), places.map { it.name })
        assertEquals(
            listOf("Innere Stadt, 1010 Wien, Österreich", "Steiermark, Österreich", "", "Keplerstraße 1, Lend, 8020 Graz, Österreich", "Lend, 8020 Graz, Österreich"),
            places.map { it.detail },
        )
        assertEquals(PlaceKind.Stop, places[0].kind)
        assertEquals(PlaceKind.Found, places[1].kind)
        assertEquals(listOf(LegMode.Subway, LegMode.Bus), places[0].lines)
        assertEquals(emptyList(), places[1].lines)
        // A town is shown whole, a shop from as close as any place.
        assertTrue(MapCamera.fitting(places[1].box!!, 390f, 700f).zoom in 9f..12.5f)
        assertNull(places[4].box)
        assertTrue(runCatching { PlaceSuggestions.read("{\"error\":\"x\"}") }.isFailure)
        assertTrue(runCatching { PlaceSuggestions.read("<html>") }.isFailure)
    }

    @Test
    fun aStopIsKnownForItsWeightiestLines() {
        fun lines(vararg modes: String) = PlaceSuggestions.read(
            """[{"type":"STOP","name":"A","id":"a","lat":48.0,"lon":16.0,"modes":[${modes.joinToString(",") { "\"$it\"" }}]}]""",
        ).single().lines
        // The main station of Vienna, as the server lists it.
        assertEquals(
            listOf(LegMode.RegionalRail, LegMode.Subway, LegMode.Tram, LegMode.Bus),
            lines("HIGHSPEED_RAIL", "LONG_DISTANCE", "COACH", "NIGHT_RAIL", "REGIONAL_RAIL", "SUBURBAN", "SUBWAY", "TRAM", "BUS"),
        )
        assertEquals(listOf(LegMode.Bus), lines("COACH", "ODM"))
        assertEquals(emptyList(), lines("ODM"))
        val pier = """[{"lat":"1.0","lon":"2.0","name":"Pier","display_name":"Pier","category":"amenity","type":"ferry_terminal"}]"""
        assertEquals(listOf(LegMode.Ferry), Nominatim.read(pier).single().lines)
    }

    @Test
    fun theDistanceIsSaidWhereItHelps() {
        val here = GeoPoint(48.2, 16.37)
        fun away(north: Double, box: GeoBox? = null) = MapPlace("A", "", GeoPoint(48.2 + north / 111_320.0, 16.37), box).awayFrom(here)
        assertEquals("10 m", away(2.0))
        assertEquals("350 m", away(355.0))
        assertEquals("4.2 km", away(4_200.0))
        assertEquals("10 km", away(9_980.0))
        assertEquals("312 km", away(312_300.0))
        // In the town that was found, its middle is no way to go.
        assertNull(away(4_200.0, GeoBox(48.1, 48.3, 16.2, 16.5)))
        assertNull(MapPlace("A", "", here).awayFrom(null))
    }

    @Test
    fun hitsSayWhatTheyAreAndHowFar() {
        val phone = Phone()
        val opened = open(phone = phone, user = User(PermissionState.Granted))
        val (window, model) = opened.window to opened.model
        window.click("search-field")
        opened.keys("cen")
        window.advance(PlaceFinder.PAUSE_MILLIS)
        window.settle()
        assertFalse(window.shows("km"), "nobody knows from where")
        assertEquals("Central Station, Train, Underground, Bus, Null Island", spokenRow(window, "Central Station"))
        model.locate()
        window.settle()
        phone.onFix!!(MapFix(SampleTown.point(-900.0, -1_700.0), 10f))
        window.settle()
        assertTrue(window.shows("2.0 km"))
        assertEquals("Central Station, Train, Underground, Bus, Null Island, 2.0 km away", spokenRow(window, "Central Station"))
    }

    private fun spokenRow(window: HeadlessWindow, name: String): String? =
        window.window.semantics().nodes.firstNotNullOfOrNull { node -> node.label.takeIf { it.startsWith("$name, ") } }

    @Test
    fun aPlaceFitsWhatBeginsItsWords() {
        val place = MapPlace("Schloßstraße 12", "Schönbrunn, 1130 Wien", GeoPoint(0.0, 0.0))
        for (typed in listOf("", "s", "schloss", "SCHLOSSSTR 1", "schonb", "wien schloß", "1130, schl")) assertTrue(place.matches(typed), typed)
        for (typed in listOf("straße", "schlosx", "schloss graz")) assertFalse(place.matches(typed), typed)
    }

    @Test
    fun coordinatesAreAPlaceWithoutASearchAndAFailedSearchSaysSo() {
        val opened = open()
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        model.type("0.004, -0.003")
        model.submit()
        window.loaded()
        assertEquals(emptyList<String>(), server.searchesAsked)
        assertEquals(GeoPoint(0.004, -0.003), model.place?.point)
        assertTrue(window.shows("Coordinates"))
        assertTrue(window.shows("0.00400° N, 0.00300° W"))
        assertEquals(emptyList(), model.recents)

        server.offline = true
        model.type("harbour")
        model.submit()
        window.settle()
        assertTrue(window.shows("The search did not answer."))
        // Sent off again with a connection, it answers.
        server.offline = false
        model.submit()
        window.advance(Nominatim.GAP_MILLIS)
        window.settle()
        assertTrue(window.shows("Harbour"))
        window.loaded()
    }

    @Test
    fun aPlaceHasACardThatClosesAndAPinDropsWhereThePressWas() {
        val phone = Phone()
        val opened = open(phone = phone)
        val (window, model) = opened.window to opened.model
        assertEquals(emptyList(), window.find { it.key == "place-close" })
        model.show(SampleTown.places.first())
        window.loaded()
        assertTrue(window.shows("Town Hall"))
        assertTrue(window.shows("Null Island"))
        window.click("place-elsewhere")
        assertEquals(listOf("geo:0.000359,0.000000?q=0.000359,0.000000(Town%20Hall)"), phone.opened)

        window.click("place-close")
        window.settle()
        assertNull(model.place)
        // On its way out the card takes no presses.
        assertEquals(emptyList(), window.find { it.key == "place-close" || it.key == "place-elsewhere" })
        window.advance(200)
        window.renderFrame()
        // Faded, it is not in the way either: a drag that starts where it was moves the map.
        val rested = model.camera
        window.window.mouseDown(195f, 760f)
        window.window.mouseMove(195f, 700f)
        window.window.mouseUp(195f, 700f)
        window.loaded()
        near(60.0, model.camera.offsetY(rested.center).toDouble() * -1.0, 0.5)

        val before = model.camera
        model.dropPin(60f, -90f)
        window.settle()
        assertEquals(PlaceKind.Pin, model.place?.kind)
        assertTrue(window.shows("Dropped pin"))
        assertEquals(before, model.camera, "a pin does not move the map")
        near(60.0, model.camera.offsetX(model.place!!.point).toDouble(), 0.01)
        near(-90.0, model.camera.offsetY(model.place!!.point).toDouble(), 0.01)
        assertTrue(window.shows(model.place!!.point.label()))
        // Back takes the card away before it leaves the app.
        assertTrue(model.back())
        assertNull(model.place)
        assertFalse(model.back())
        window.settle()
    }

    @Test
    fun backEmptiesTheSearchBeforeItLeavesTheApp() {
        val opened = open()
        val (window, model) = opened.window to opened.model
        assertFalse(model.closesOnBack)
        window.click("search-field")
        model.type("harbour")
        window.settle()
        assertTrue(window.window.back())
        window.settle()
        assertEquals("", model.query)
        assertFalse(model.searchOpen, "one back closes the panel with its words")

        // Words that led to a place stay beside its card, and go after it.
        model.type("harbour")
        model.choose(model.results?.firstOrNull() ?: MapPlace("Harbour", "", GeoPoint(0.0, 0.0), kind = PlaceKind.Pin), remember = false)
        window.settle()
        assertEquals("harbour", model.query)
        assertTrue(window.window.back())
        assertNull(model.place)
        window.settle()
        assertTrue(window.window.back())
        assertEquals("", model.query)
        window.settle()
        assertFalse(window.window.handlesBack, "and only then the app")
    }

    @Test
    fun geoLinksFromOtherAppsShowTheirPlaceOrSearch() {
        val opened = open()
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        assertTrue(model.open("geo:0.004,0.003?z=17"))
        window.loaded()
        assertEquals("Shared place", model.place?.name)
        assertEquals(17f, model.camera.zoom)
        near(0.004, model.camera.center.latitude, 1e-9)
        assertTrue(window.shows("Shared place"))

        assertTrue(model.open("geo:0,0?q=-0.002,0.001(Depot)"))
        window.loaded()
        assertEquals("Depot", model.place?.name)
        assertEquals(MapCamera.PLACE_ZOOM, model.camera.zoom)
        assertEquals(emptyList<String>(), server.searchesAsked)

        // Words are searched for, once, as if typed and sent off.
        model.openSettings()
        window.slide()
        assertTrue(model.open("geo:0,0?q=harbour"))
        window.slide()
        window.settle()
        assertEquals(MapsScreen.Map, model.nav.top)
        assertEquals("harbour", model.query)
        assertEquals(1, server.searchesAsked.size)
        assertTrue(window.shows("Harbour"))

        assertFalse(model.open("https://example.org"))
        assertFalse(model.open("geo:nowhere"))
        window.loaded()
    }

    @Test
    fun thePhonesPlaceIsShownOnceItMayBeRead() {
        val phone = Phone()
        val user = User(PermissionState.Denied)
        val opened = open(phone = phone, user = user)
        val (window, model) = opened.window to opened.model
        model.resume()
        window.settle()
        assertEquals(emptyList(), user.asked, "nothing is asked before the user wants the place")
        assertNull(phone.onFix)

        window.click("locate")
        window.settle()
        assertEquals(listOf(true), user.asked.map { it.ask })
        assertEquals(MapsModel.PERMISSIONS, user.asked.single().permissions)
        assertEquals(PermissionState.Granted, model.location, "the rough place is enough")
        assertTrue(model.locating && model.following)
        assertNull(model.fix)

        // The first word from the phone brings the map there.
        model.zoomBy(-3f)
        val here = SampleTown.point(400.0, 300.0)
        phone.onFix!!(MapFix(here, 40f))
        window.loaded()
        assertEquals(here, model.fix?.point)
        near(here.latitude, model.camera.center.latitude, 1e-9)
        assertEquals(MapsModel.FIX_ZOOM, model.camera.zoom)

        // The map follows while it is left alone; a drag ends that, the button takes it up again.
        val moved = SampleTown.point(450.0, 300.0)
        phone.onFix!!(MapFix(moved, 12f))
        window.advance(MapsModel.MAX_GLIDE)
        near(moved.longitude, model.camera.center.longitude, 1e-9)
        model.panBy(80f, 0f)
        assertFalse(model.following)
        phone.onFix!!(MapFix(here, 12f))
        window.advance(MapsModel.MAX_GLIDE)
        assertTrue(abs(model.camera.offsetX(here)) > 10f, "the map stays where the user put it")
        window.click("locate")
        window.loaded()
        assertTrue(model.following)
        near(here.longitude, model.camera.center.longitude, 1e-9)
        assertEquals(1, user.asked.size, "it is not asked twice")

        // Off the screen the phone is left alone, and back on it the place shows without asking.
        model.pause()
        assertEquals(1, phone.closed)
        assertNull(phone.onFix)
        assertFalse(model.locating)
        model.resume()
        window.settle()
        assertEquals(listOf(true, false), user.asked.map { it.ask })
        assertNotNull(phone.onFix)
        assertEquals("true", opened.settings["locating"])
    }

    @Test
    @OptIn(InternalKpuiApi::class)
    fun theDotGlidesFromPlaceToPlace() {
        val phone = Phone()
        val opened = open(phone = phone, user = User(PermissionState.Granted))
        val (window, model) = opened.window to opened.model
        window.click("locate")
        window.settle()
        val from = SampleTown.point(400.0, 300.0)
        val to = SampleTown.point(420.0, 300.0)
        phone.onFix!!(MapFix(from, 40f))
        window.loaded()

        // Two seconds later the phone is 20 metres on. The dot goes there at an even pace, and
        // the map with it, while everything that reckons with the phone's place knows at once.
        now += 2_000
        phone.onFix!!(MapFix(to, 20f))
        window.advance(0)
        assertEquals(to, model.fix?.point)
        assertEquals(from, model.here?.point)
        val way = model.camera.screenX(to) - model.camera.screenX(from)
        assertTrue(way > 5f, "$way pixels")
        val steps = HashSet<GeoPoint>()
        repeat(100) {
            window.advance(10)
            steps.add(model.here!!.point)
        }
        val half = model.here!!
        near((from.longitude + to.longitude) / 2, half.point.longitude, abs(to.longitude - from.longitude) / 20)
        assertEquals(30f, half.accuracy, 1f)
        assertTrue(abs(model.camera.screenX(half.point)) < 0.01f, "the map goes with the dot")
        // No more steps than there are half pixels to go.
        assertTrue(steps.size in 5..way.toInt() + 2, "${steps.size} steps for half of $way pixels")
        window.advance(1_000)
        assertEquals(to, model.here?.point)
        near(to.longitude, model.camera.center.longitude, 1e-9)

        // A map the user moved away stays, and only the dot is drawn anew on it.
        model.panBy(80f, 0f)
        window.settle()
        val centre = model.camera.center
        val rendered = ArrayList<Int>()
        // The check renders the views that are reused, too, to compare them.
        val check = Kpui.staleReadCheck
        Kpui.staleReadCheck = null
        window.window.onFrameStats = { rendered.add(it.viewsRendered) }
        now += 2_000
        phone.onFix!!(MapFix(from, 20f))
        repeat(10) {
            window.advance(100)
            window.renderFrame()
        }
        // The first frame's other view reckons with where the phone is, once for each of its words.
        assertTrue(rendered.sum() > 5 && rendered.drop(1).all { it <= 1 }, "$rendered")
        assertEquals(centre, model.camera.center)
        // The crosshair pressed meanwhile brings the map to the dot, and it goes on with it.
        window.click("locate")
        window.settle()
        assertTrue(abs(model.camera.screenX(model.here!!.point)) < 0.01f)
        window.advance(1_500)
        assertEquals(from, model.here?.point)
        near(from.longitude, model.camera.center.longitude, 1e-9)
        // While the map goes with the dot, neither the search nor the buttons over it render.
        now += 2_000
        phone.onFix!!(MapFix(to, 20f))
        window.renderFrame()
        rendered.clear()
        repeat(20) {
            window.advance(100)
            window.renderFrame()
        }
        assertTrue(rendered.max() == 2, "$rendered")
        now += 2_000
        phone.onFix!!(MapFix(from, 20f))
        window.advance(MapsModel.MAX_GLIDE)
        window.window.onFrameStats = null
        Kpui.staleReadCheck = check

        // A new word on the way: on from where the dot is, without a step back.
        now += 2_000
        phone.onFix!!(MapFix(to, 20f))
        window.advance(1_000)
        val between = model.here!!.point.longitude
        now += 1_000
        phone.onFix!!(MapFix(SampleTown.point(440.0, 300.0), 20f))
        window.advance(MapsModel.FRAME_MILLIS)
        assertTrue(model.here!!.point.longitude >= between)
        window.advance(MapsModel.MAX_GLIDE)

        // What lies outside the map is no way to glide, nor is any after a while away.
        val far = SampleTown.point(4_000.0, 300.0)
        now += 2_000
        phone.onFix!!(MapFix(far, 20f))
        assertEquals(far, model.here?.point)
        model.pause()
        model.resume()
        window.settle()
        phone.onFix!!(MapFix(SampleTown.point(4_020.0, 300.0), 20f))
        assertEquals(SampleTown.point(4_020.0, 300.0), model.here?.point)
    }

    @Test
    fun whoAskedForLessMotionSeesNoGlide() {
        val phone = Phone()
        val opened = open(phone = phone, user = User(PermissionState.Granted))
        val (window, model) = opened.window to opened.model
        SystemAppearance.motion = MotionPreference.Reduced
        try {
            window.click("locate")
            window.settle()
            phone.onFix!!(MapFix(SampleTown.point(400.0, 300.0), 40f))
            window.loaded()
            now += 2_000
            phone.onFix!!(MapFix(SampleTown.point(420.0, 300.0), 40f))
            assertEquals(SampleTown.point(420.0, 300.0), model.here?.point)
        } finally {
            SystemAppearance.motion = MotionPreference.Full
        }
    }

    @Test
    fun aRefusalForGoodLeadsToTheSettings() {
        val phone = Phone()
        val user = User(PermissionState.DeniedForGood)
        val opened = open(phone = phone, user = user)
        val (window, model) = opened.window to opened.model
        window.click("locate")
        window.settle()
        assertEquals(PermissionState.DeniedForGood, model.location)
        assertNull(phone.onFix)
        assertEquals(0, user.settingsOpened)
        window.click("locate")
        window.settle()
        assertEquals(1, user.settingsOpened)
        assertEquals(PermissionState.Granted, model.location)
        assertNotNull(phone.onFix)

        // Without a platform that knows where it is, there is no such button.
        host?.dispose()
        val desktop = open()
        assertFalse(desktop.model.canLocate)
        assertEquals(emptyList(), desktop.window.find { it.key == "locate" })
    }

    @Test
    fun theServersAreSettings() {
        val opened = open()
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        window.click("settings")
        window.slide()
        assertTrue(window.shows("Map settings"))
        assertTrue(window.shows("About the map"))
        assertEquals(MapDefaults.TILES, model.tileServer)
        assertEquals(MapDefaults.SEARCH, model.searchServer)
        assertFalse(model.usableTiles("https://tiles.example/{z}/{x}.png"))
        assertFalse(model.usableTiles("tiles.example/{z}/{x}/{y}.png"))
        assertTrue(model.usableTiles(" https://tiles.example/{z}/{x}/{y}.png "))

        // Both switched off: no tile and no search is asked for.
        model.setServers("", " ")
        assertTrue(model.back())
        window.slide()
        window.loaded()
        val asked = server.asked.size
        assertNull(model.tiles)
        assertTrue(window.shows("No tile server set"))
        model.panBy(300f, 300f)
        model.type("harbour")
        model.submit()
        window.loaded()
        assertTrue(window.shows("The search is switched off in the settings."))
        assertEquals(asked, server.asked.size)
        assertEquals("", opened.settings["tiles"])

        // Other servers: asked from now on, and named beside the credit.
        model.clearSearch()
        model.closeSearch()
        model.setServers("https://tiles.example/osm/{z}/{x}/{y}.png", "https://geocoder.example")
        window.loaded()
        assertTrue(server.asked.drop(asked).all { it.startsWith("https://tiles.example/osm/15/") })
        assertTrue(server.asked.size > asked)
        assertTrue(window.shows("© OpenStreetMap contributors, tiles by tiles.example"))
        model.type("harbour")
        model.submit()
        window.settle()
        assertTrue(server.asked.last().startsWith("https://geocoder.example/search?"))

        // And they are the ones a new start uses.
        host?.dispose()
        val again = open(server = SampleMapServer { pixel }, settings = opened.settings)
        assertEquals("https://tiles.example/osm/{z}/{x}/{y}.png", again.model.tileServer)
        again.model.resetServers()
        assertEquals(MapDefaults.TILES, again.model.tileServer)
        assertEquals(MapDefaults.SEARCH, again.settings["search"])
        again.window.loaded()
    }

    @Test
    fun theFirstStartShowsTheWorldAndTheNextOneWhereTheMapWasLeft() {
        val settings = SettingsStore.inMemory()
        val first = open(settings = settings)
        assertEquals(2f, first.model.camera.zoom)
        assertTrue(first.server.tilesAsked.all { "/2/" in it })
        first.model.show(SampleTown.places.first())
        first.window.loaded()
        val left = first.model.camera
        host?.dispose()
        val second = open(settings = settings)
        assertEquals(left, second.model.camera)
        assertNull(second.model.place, "the card is not kept")
    }

    @Test
    fun tilesThatFailedGetAnotherTry() {
        val server = SampleMapServer { pixel }
        server.offline = true
        val opened = open(server = server)
        val (window, model) = opened.window to opened.model
        val inView = model.camera.tiles(390f, 800f, 19).size
        assertEquals(inView, server.tilesAsked.size)
        // On one line, clear of the scale and of the buttons.
        val trouble = window.find { it.text == "No connection to the map server" }.single().bounds
        assertTrue(trouble.y + trouble.height <= window.boundsOf("credit").y, "above the credit")
        assertTrue(trouble.y >= window.boundsOf("zoom-out").let { it.y + it.height }, "$trouble below the buttons")
        // Rendering alone does not hammer a server that is not there.
        window.loaded()
        assertEquals(inView, server.tilesAsked.size)

        server.offline = false
        model.resume()
        window.loaded()
        assertEquals(inView * 2, server.tilesAsked.size)
        assertFalse(window.shows("No connection to the map server"))

        // While the map is moved, failed tiles are tried again at most every five seconds.
        server.offline = true
        model.panBy(0f, 600f)
        window.loaded()
        val failed = server.tilesAsked.size
        model.settle()
        window.loaded()
        assertEquals(failed, server.tilesAsked.size, "the last try was a moment ago")
        now += MapsModel.RETRY_MILLIS
        model.settle()
        window.loaded()
        val retried = server.tilesAsked.size
        assertTrue(retried > failed)
        model.settle()
        window.loaded()
        assertEquals(retried, server.tilesAsked.size)
        now += MapsModel.RETRY_MILLIS
        model.settle()
        window.loaded()
        assertTrue(server.tilesAsked.size > retried)
    }
}
