package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.HttpAnswer
import dev.kpui.examples.apps.maps.Itinerary
import dev.kpui.examples.apps.maps.LabelKind
import dev.kpui.examples.apps.maps.LegMode
import dev.kpui.examples.apps.maps.MapCamera
import dev.kpui.examples.apps.maps.MapDefaults
import dev.kpui.examples.apps.maps.MapFix
import dev.kpui.examples.apps.maps.MapHttp
import dev.kpui.examples.apps.maps.MapLabel
import dev.kpui.examples.apps.maps.MapPalette
import dev.kpui.examples.apps.maps.MapStyle
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsPlatform
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.Mercator
import dev.kpui.examples.apps.maps.OfflineMap
import dev.kpui.examples.apps.maps.OfflineState
import dev.kpui.examples.apps.maps.RouteEnd
import dev.kpui.examples.apps.maps.RouteLeg
import dev.kpui.examples.apps.maps.RouteStop
import dev.kpui.examples.apps.maps.RouteTiles
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.SavedRoutes
import dev.kpui.examples.apps.maps.StoredTile
import dev.kpui.examples.apps.maps.TileId
import dev.kpui.examples.apps.maps.TilePicture
import dev.kpui.examples.apps.maps.TileShape
import dev.kpui.examples.apps.maps.TileStore
import dev.kpui.examples.apps.maps.Transitous
import dev.kpui.examples.apps.maps.VectorFeature
import dev.kpui.examples.apps.maps.VectorTile
import dev.kpui.examples.apps.maps.VectorTileWriter
import dev.kpui.examples.apps.maps.VectorTiles
import dev.kpui.examples.apps.maps.mapsThemes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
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
 * The map the app draws itself (APPS-ROADMAP.md, W8): vector tiles are read as servers send
 * them, [MapStyle] makes a calm picture of each, names stand over the tiles where none touches
 * another, a vector tile is fetched once for the many tiles it holds, and the settings of a
 * map from before move over. The server is [SampleMapServer], which sends its island as
 * OpenFreeMap sends the world; nothing here asks a real one.
 */
class VectorMapTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val folders = ArrayList<File>()
    private var now = 1_000_000L

    private val pixel = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==",
    )

    @BeforeTest
    fun start() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        Kpui.images.clear()
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        folders.forEach { it.deleteRecursively() }
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun folder(): File = Files.createTempDirectory("kpui-vector-test").toFile().also { folders.add(it) }

    // The map's tile at the island's middle, and the vector tile that holds it.
    private val middle = TileId(15, 16384, 16384)
    private val source = TileId(14, 8192, 8192)

    private fun sample(id: TileId): VectorTile =
        VectorTile.decode(runBlocking { SampleMapServer().get("https://tiles.example/sample/${id.level}/${id.x}/${id.y}.pbf", emptyMap()) }.body)

    // -----------------------------------------------------------------------------------------
    // The format
    // -----------------------------------------------------------------------------------------

    @Test
    fun aTileIsReadAsItWasWritten() {
        val writer = VectorTileWriter()
        writer.layer("roads") {
            line(intArrayOf(0, 0, 100, 0, 100, -50), mapOf("class" to "minor", "name" to "Scène Straße", "lanes" to 2, "oneway" to true, "width" to 3.5))
            point(7, 9, mapOf("class" to "stop"))
        }
        writer.layer("water", extent = 512) {
            // Counter-clockwise on the screen, as the format does not want it, and a hole the wrong way too.
            polygon(intArrayOf(0, 0, 0, 500, 500, 500, 500, 0), mapOf("class" to "lake"), holes = listOf(intArrayOf(100, 100, 200, 100, 200, 200, 100, 200)))
        }
        val bytes = writer.toByteArray()
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
        for (sent in listOf(bytes, packed)) {
            val tile = VectorTile.decode(sent)
            assertEquals(listOf("roads", "water"), tile.layers.keys.toList())
            val roads = tile.layers.getValue("roads")
            assertEquals(4096, roads.extent)
            val street = roads.features[0]
            assertEquals(VectorFeature.LINE, street.type)
            assertEquals("minor", street.text("class"))
            assertEquals("Scène Straße", street.text("name"))
            assertEquals(2.0, street.number("lanes"))
            assertEquals(3.5, street.number("width"))
            assertEquals(true, street.value(roads.key("oneway")))
            assertNull(street.text("surface"))
            assertEquals(listOf("M0,0", "L100,0", "L100,-50"), street.steps())
            assertEquals(listOf("M7,9"), roads.features[1].steps())

            val water = tile.layers.getValue("water")
            assertEquals(512, water.extent)
            // The outline clockwise, the hole the other way round.
            assertEquals(
                listOf("M500,0", "L500,500", "L0,500", "L0,0", "Z", "M100,200", "L200,200", "L200,100", "L100,100", "Z"),
                water.features.single().steps(),
            )
        }
        // Only what the map draws is read.
        assertEquals(listOf("water"), VectorTile.decode(bytes, setOf("water", "place")).layers.keys.toList())
    }

    private fun VectorFeature.steps(): List<String> {
        val steps = ArrayList<String>()
        walk(move = { x, y -> steps.add("M$x,$y") }, line = { x, y -> steps.add("L$x,$y") }, close = { steps.add("Z") })
        return steps
    }

    @Test
    fun whatIsNoTileIsRefused() {
        assertFailsWith<IllegalArgumentException> { VectorTile.decode(pixel) }
        val cut = VectorTileWriter().also { it.layer("water") { point(1, 1, mapOf("class" to "lake")) } }.toByteArray()
        assertFailsWith<IllegalArgumentException> { VectorTile.decode(cut.copyOf(cut.size - 3)) }
        assertFailsWith<IllegalArgumentException> { VectorTile.decode(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 1, 2, 3)) }
        assertEquals(0, VectorTile.decode(ByteArray(0)).layers.size, "an empty tile is open sea")
    }

    // -----------------------------------------------------------------------------------------
    // The style
    // -----------------------------------------------------------------------------------------

    @Test
    fun aVectorTileHoldsTheMapsTilesBelowIt() {
        // Vector tiles are cut for 512 points: the map's level 15 is drawn from their level 14.
        assertEquals(source, MapStyle.sourceOf(middle, 14))
        assertEquals(TileId(14, 8191, 8192), MapStyle.sourceOf(TileId(15, 16383, 16385), 14))
        assertEquals(TileId(14, 8192, 8192), MapStyle.sourceOf(TileId(20, 524288 + 63, 524288), 14), "beyond the server's last level the same tile is drawn larger")
        assertEquals(TileId(2, 1, 1), MapStyle.sourceOf(TileId(3, 3, 2), 14))
        assertEquals(TileId(0, 0, 0), MapStyle.sourceOf(TileId(0, 0, 0), 14))
        assertEquals(TileId(0, 0, 0), MapStyle.sourceOf(TileId(1, 1, 1), 14))
        assertEquals(TileId(10, 512, 512), MapStyle.sourceOf(middle, 10))
    }

    @Test
    fun aTilesPictureIsCalm() {
        val tile = sample(source)
        val light = MapPalette.Light
        val picture = MapStyle.picture(tile, source, middle, 512, light)
        assertEquals(512, picture.pixels)
        assertEquals(light.land, picture.background)
        val fills = picture.shapes.mapNotNull { it.fill }
        val strokes = picture.shapes.mapNotNull { it.stroke }
        assertTrue(light.building in fills, "houses from level 15 on")
        assertTrue(light.road in strokes, "streets are white")
        assertTrue(light.roadEdge in strokes, "with an edge")
        assertTrue(light.water in strokes, "the river")
        assertFalse(light.path in strokes, "footpaths wait for a closer look")
        // The ground comes first, streets over it, and no shape is of a colour the palette does not have.
        assertTrue(picture.shapes.indexOfFirst { it.fill == light.building } < picture.shapes.indexOfFirst { it.stroke == light.road })
        // Widths are in points: twice the pixels make twice the width.
        val small = MapStyle.picture(tile, source, middle, 256, light)
        val wide = picture.shapes.first { it.stroke == light.road }.width
        assertEquals(wide / 2f, small.shapes.first { it.stroke == light.road }.width, 0.001f)

        // Further out the houses go and the streets thin out to single lines.
        val far = MapStyle.picture(sample(TileId(11, 1024, 1024)), TileId(11, 1024, 1024), TileId(12, 2048, 2048), 256, light)
        assertFalse(light.building in far.shapes.mapNotNull { it.fill })
        assertTrue(far.texts.isEmpty(), "and no street is named")
        assertTrue(light.built in far.shapes.mapNotNull { it.fill }, "the town is an area of its own colour")

        // The dark map is the same shapes in other colours.
        val dark = MapStyle.picture(tile, source, middle, 512, MapPalette.Dark)
        assertEquals(picture.shapes.size, dark.shapes.size)
        assertEquals(MapPalette.Dark.land, dark.background)
        assertTrue(light(dark.background) < 60 && light(picture.background) > 230)
    }

    private fun light(color: Color): Int = (color.red + color.green + color.blue) / 3

    @Test
    fun streetsAreNamedAlongThemInsideTheTile() {
        val picture = MapStyle.picture(sample(source), source, middle, 512, MapPalette.Light)
        val names = picture.texts.map { it.text }
        assertEquals("Harbour Road", names.first(), "the larger street's name first: $names")
        assertTrue("State Street" in names && "Shaper Row" in names, "$names")
        assertEquals(names.size, names.toSet().size, "no name twice so close")
        for (text in picture.texts) {
            // A grid's streets run along the tile's sides; Harbour Road runs down to the south-east.
            val straight = abs(text.angle) < 1f || abs(abs(text.angle) - 90f) < 1f
            assertTrue(straight || text.text == "Harbour Road", "${text.text} at ${text.angle}")
            // The whole name lies in this tile: half its length from the middle stays inside.
            val half = text.text.length * text.size * 0.28f
            val turn = Math.toRadians(text.angle.toDouble())
            val reachX = abs(Math.cos(turn)).toFloat() * half
            val reachY = abs(Math.sin(turn)).toFloat() * half
            assertTrue(text.x - reachX >= 0f && text.x + reachX <= 512f && text.y - reachY >= 0f && text.y + reachY <= 512f, "${text.text} is cut")
            assertEquals(MapPalette.Light.streetText, text.color)
        }
        val harbour = picture.texts.first { it.text == "Harbour Road" }
        // For a turned map the picture comes without its names, and the names apart: each
        // with its place in the world, its angle with north up and its size in points.
        val bare = picture.withoutNames()
        assertTrue(bare.texts.isEmpty())
        assertEquals(picture.shapes, bare.shapes)
        val tile = middle
        val apart = picture.streetNames(tile)
        assertEquals(picture.texts.map { it.text }, apart.map { it.text })
        assertEquals(picture.texts.map { it.angle }, apart.map { it.angle })
        val count = (1 shl tile.level).toDouble()
        for ((written, name) in picture.texts.zip(apart)) {
            assertEquals(tile.x + written.x / picture.pixels.toDouble(), name.x * count, 1e-6)
            assertEquals(tile.y + written.y / picture.pixels.toDouble(), name.y * count, 1e-6)
            assertEquals(written.size * 256f / picture.pixels, name.size, 0.001f)
        }
        assertTrue(harbour.angle in 30f..50f, "down to the right, and never upside down: ${harbour.angle}")
        // No street's name under a place's: Glyph Lane passes the Central Station, whose name stands over the map.
        val north = TileId(14, 8191, 8191)
        val west = TileId(15, 16383, 16383)
        val station = MapStyle.labels(sample(north), north).first { it.text == "Central Station" }
        val under = MapStyle.picture(sample(north), north, west, 512, MapPalette.Light)
        val at = ((station.x * 32768 - west.x) * 512).toFloat()
        val down = ((station.y * 32768 - west.y) * 512).toFloat()
        assertTrue(under.texts.none { it.y in down - 20f..down + 20f && it.x in at..at + 250f }, "${under.texts.map { "${it.text} ${it.x} ${it.y}" }}")
        val free = MapStyle.picture(sample(north), north, west, 512, MapPalette.Light, over = emptyList())
        assertTrue(free.texts.any { it.y in down - 20f..down + 20f && it.x in at..at + 250f }, "without the name the street's has its place")
        // Small streets wait until the map is close.
        assertFalse("Glyph Lane" in MapStyle.picture(sample(TileId(13, 4096, 4096)), TileId(13, 4096, 4096), TileId(14, 8192, 8192), 512, MapPalette.Light).texts.map { it.text })
    }

    // How often the outlines of [shape] wind around a point: 0 outside, and in a hole.
    private fun winding(shape: TileShape, x: Float, y: Float): Int {
        var winding = 0
        var from = 0
        for (end in shape.ends) {
            for (i in from until end) {
                val j = if (i + 1 == end) from else i + 1
                val x1 = shape.coords[i * 2]
                val y1 = shape.coords[i * 2 + 1]
                val x2 = shape.coords[j * 2]
                val y2 = shape.coords[j * 2 + 1]
                if ((y1 <= y) != (y2 <= y)) {
                    val at = x1 + (y - y1) / (y2 - y1) * (x2 - x1)
                    if (at > x) winding += if (y2 > y1) 1 else -1
                }
            }
            from = end
        }
        return winding
    }

    @Test
    fun theIslandIsAHoleInTheSea() {
        // Level 12: the island fills the middle of the four tiles around its centre.
        val from = TileId(11, 1024, 1024)
        val picture = MapStyle.picture(sample(from), from, TileId(12, 2048, 2048), 256, MapPalette.Light)
        val sea = picture.shapes.first { it.fill == MapPalette.Light.water }
        assertTrue(sea.closed)
        assertEquals(0, winding(sea, 4f, 4f), "the island's middle is land")
        assertTrue(winding(sea, 250f, 250f) != 0, "far out is water")
        // Far from the island a tile is water all over; from very far the island is a dot that stays.
        val open = MapStyle.picture(sample(TileId(11, 1000, 1000)), TileId(11, 1000, 1000), TileId(12, 2000, 2000), 256, MapPalette.Light)
        assertTrue(winding(open.shapes.single { it.fill == MapPalette.Light.water }, 128f, 128f) != 0)
        val world = MapStyle.picture(sample(TileId(3, 4, 4)), TileId(3, 4, 4), TileId(4, 8, 8), 256, MapPalette.Light)
        val ocean = world.shapes.single { it.fill == MapPalette.Light.water }
        assertEquals(2, ocean.ends.size, "the sea and the dot")
        assertEquals(0, winding(ocean, 0.5f, 0.5f))
    }

    @Test
    fun namesStandOverTheMapWithoutTouching() {
        // The four vector tiles that meet at the island's middle.
        val labels = ArrayList<MapLabel>()
        for (x in 8191..8192) for (y in 8191..8192) labels.addAll(MapStyle.labels(sample(TileId(14, x, y)), TileId(14, x, y)))
        val island = labels.single { it.text == "Null Island" }
        assertEquals(LabelKind.City, island.kind)
        assertEquals(0.5, island.x, 1e-9)
        assertEquals(0.5, island.y, 1e-9)
        assertEquals(listOf(LabelKind.Station, LabelKind.Station), labels.filter { it.text == "Central Station" }.map { it.kind }, "its trains and its underground")
        assertEquals(LabelKind.Park, labels.single { it.text == "Entity Park" }.kind)
        assertEquals(LabelKind.Water, labels.single { it.text == "Lake Cache" }.kind)
        assertTrue(MapStyle.labels(sample(source), source).none { it.text == "Lake Cache" }, "a name belongs to the tile its point lies in")

        // What stops at a station or a stop, which its mark shows.
        fun what(name: String) = labels.first { it.text == name }.let { it.transit to it.what }
        assertEquals(LegMode.RegionalRail to "Station", what("Central Station"))
        assertEquals(LegMode.Subway to "Underground station", what("Canvas Museum"))
        assertEquals(LegMode.Tram to "Tram stop", what("Element Avenue 1"))
        assertEquals(LegMode.Bus to "Bus stop", what("Flexbox Market"))
        assertEquals(LegMode.Ferry to "Ferry pier", what("Harbour Pier"))
        assertTrue(labels.all { (it.transit != null) == (it.mark > 0f) }, "a mark for what stops, and for nothing else")

        // By the level: the town's name from afar, its stops only close in.
        fun shown(level: Int) = MapStyle.arrange(labels, level).map { it.text }
        assertEquals(listOf("Null Island"), shown(10))
        assertTrue("Null Island" in shown(13) && "Old Town" !in shown(13), "what would touch the town's name waits")
        assertTrue("Central Station" in shown(15) && "Old Town" in shown(15))
        assertFalse("Null Island" in shown(16), "close in the town is all there is")
        assertTrue(shown(15).none { it.startsWith("Element Avenue") })
        assertTrue(shown(17).any { it.startsWith("Element Avenue") }, "tram stops")

        // Of two names on one spot the more important stays; a name two tiles hold shows once.
        fun label(text: String, x: Double, order: Int) = MapLabel(text, x, 0.5, LabelKind.Town, order, 0, 20)
        val a = label("Alpha", 0.5, 2)
        val b = label("Beta", 0.5 + 1e-7, 1)
        val c = label("Gamma", 0.7, 3)
        assertEquals(listOf("Beta", "Gamma"), MapStyle.arrange(listOf(a, b, c, label("Gamma", 0.7, 3)), 12).map { it.text })
        // Deep enough the two have room beside each other.
        val apart = label("Alpha", 0.5 + 5e-5, 2)
        assertEquals(listOf("Beta"), MapStyle.arrange(listOf(apart, b), 12).map { it.text })
        assertEquals(listOf("Beta", "Alpha"), MapStyle.arrange(listOf(apart, b), 20).map { it.text })
        assertEquals(1, MapStyle.arrange(listOf(a, b, c), 12, most = 1).size)
        // On a map with east at the top, names that stood side by side stand one above the
        // other: both have their room.
        val beside = label("Alpha", 0.5 + 60.0 / (256.0 * (1 shl 12)), 2)
        assertEquals(listOf("Beta"), MapStyle.arrange(listOf(beside, b), 12).map { it.text })
        assertEquals(listOf("Beta", "Alpha"), MapStyle.arrange(listOf(beside, b), 12, bearing = 90f).map { it.text })
        // A stop's mark takes room to the left of its point too: a name that ends there waits.
        val stop = MapLabel("Stop", 0.5, 0.5, LabelKind.Stop, 1, 0, 20, LegMode.Tram)
        fun town(points: Double) = label("Oslo", 0.5 - points / (256.0 * (1 shl 12)), 2)
        assertEquals(listOf("Stop"), MapStyle.arrange(listOf(stop, town(35.0)), 12).map { it.text })
        assertEquals(listOf("Stop", "Oslo"), MapStyle.arrange(listOf(stop, town(45.0)), 12).map { it.text })
    }

    @Test
    fun aStopWithoutRoomForItsNameShowsItsMark() {
        val points = 1.0 / (256.0 * (1 shl 12))
        fun stop(text: String, x: Double, order: Int) = MapLabel(text, 0.5 + x * points, 0.5, LabelKind.Stop, order, 0, 20, LegMode.Tram)
        fun town(text: String, x: Double, order: Int) = MapLabel(text, 0.5 + x * points, 0.5, LabelKind.Town, order, 0, 20)
        fun shown(vararg labels: MapLabel, most: Int = 48) = MapStyle.arrange(labels.toList(), 12, most).map { it.text to it.named }

        // To the left of a name there is room for a mark, and none for the name to its right.
        val first = stop("First", 0.0, 1)
        assertEquals(listOf("First" to true, "Second" to false), shown(first, stop("Second", -30.0, 2)))
        // Closer than that there is none for the mark either.
        assertEquals(listOf("First" to true), shown(first, stop("Second", -15.0, 2)))
        // What is no stop has nothing to show without its name.
        assertEquals(listOf("First" to true), shown(first, town("Oslo", -30.0, 2)))
        // A mark waits for all the names: here it would take Oslo's room, which counts for less.
        assertEquals(listOf("First" to true, "Oslo" to true), shown(first, stop("Second", -30.0, 2), town("Oslo", -45.0, 3)))
        // The same stop on the other side of the street is one stop.
        assertEquals(listOf("First" to true), shown(first, stop("First", -30.0, 2)))
        assertEquals(1, shown(first, stop("Second", -30.0, 2), most = 1).size)
    }

    @Test
    fun trainsAndAnUndergroundOfOneNameShareIt() {
        val points = 1.0 / (256.0 * (1 shl 12))
        fun stop(mode: LegMode, x: Double, order: Int, text: String = "Alexanderplatz") =
            MapLabel(text, 0.5 + x * points, 0.5, LabelKind.Station, order, 0, 20, mode)
        val trains = stop(LegMode.RegionalRail, 0.0, 1)
        val underground = stop(LegMode.Subway, 40.0, 2)
        val both = MapStyle.arrange(listOf(underground, trains), 12).single()
        assertEquals(LegMode.RegionalRail to listOf(LegMode.Subway), both.transit to both.others)
        assertEquals("Station", both.what)
        assertTrue(both.beside > trains.beside + trains.mark, "the name begins after the second mark")
        // Two exits of the underground are one, and so is what two tiles hold.
        assertEquals(listOf(LegMode.Subway), MapStyle.arrange(listOf(trains, underground, stop(LegMode.Subway, 60.0, 3), trains), 12).single().others)
        assertEquals(emptyList(), MapStyle.arrange(listOf(underground, stop(LegMode.Subway, 60.0, 3)), 12).single().others)
        // Close in, each stands where it is.
        assertEquals(2, MapStyle.arrange(listOf(trains, underground), 16).size)

        // The second mark takes room from what comes later, and none from what is there.
        val end = trains.beside + trains.text.length * trains.size * 0.6
        fun next(gap: Double, order: Int) = MapLabel("Oslo", 0.5 + (end + gap) * points * 1.42, 0.5, LabelKind.Town, order, 0, 20)
        fun marks(vararg labels: MapLabel) = MapStyle.arrange(labels.toList(), 12).associate { it.text to it.others.size }
        assertEquals(mapOf("Alexanderplatz" to 0, "Oslo" to 0), marks(trains, next(30.0, 2), stop(LegMode.Subway, 40.0, 3)))
        assertEquals(mapOf("Alexanderplatz" to 1), marks(trains, underground, next(30.0, 3)))
        // Without its name the station still shows both.
        val before = stop(LegMode.RegionalRail, -60.0, 2)
        val alone = MapStyle.arrange(listOf(stop(LegMode.Tram, 0.0, 1, "First"), before, stop(LegMode.Subway, -58.0, 3)), 12).last()
        assertEquals(false to listOf(LegMode.Subway), alone.named to alone.others)
    }

    // -----------------------------------------------------------------------------------------
    // The tiles
    // -----------------------------------------------------------------------------------------

    private class Drawn {
        val pictures = ArrayList<TilePicture>()
        private val made = decodeImage(
            Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="),
        )

        fun draw(picture: TilePicture): Image? {
            synchronized(pictures) { pictures.add(picture) }
            return made
        }
    }

    @Test
    fun aVectorTileIsFetchedOnceForAllItsTiles() = runBlocking {
        val server = SampleMapServer()
        val drawn = Drawn()
        var named = 0
        val tiles = VectorTiles(MapDefaults.VECTOR_TILES, server, TileStore(folder()), drawn::draw, clock = { now }, onNames = { named++ })
        assertEquals(MapCamera.MAX_ZOOM.toInt(), tiles.maxLevel, "a drawn map has no last level")
        assertEquals(MapPalette.Dark, tiles.palette(true))
        assertNull(tiles.credit)

        // The four tiles of one vector tile, twice as many pixels as points.
        assertTrue(tiles.names(MapCamera.at(0.5, 0.5, 15f), 390f, 800f).isEmpty())
        for (dx in 0..1) for (dy in 0..1) assertNotNull(tiles.picture(TileId(15, 16384 + dx, 16384 + dy), dark = false, shown = 256f).load(512, 512))
        assertEquals(listOf(MapDefaults.VECTOR_TILES), server.describesAsked, "where the tiles are is asked once")
        assertEquals(listOf("${MapDefaults.VECTOR_TILES}/sample/14/8192/8192.pbf"), server.tilesAsked)
        assertEquals(2, tiles.requests)
        assertEquals(4, drawn.pictures.size)
        assertTrue(drawn.pictures.all { it.pixels == 512 })
        assertEquals("gzip", server.sent.last()["Accept-Encoding"], "the tiles come packed only when asked so")
        assertEquals("Sample map", tiles.credit, "the credit in the server's own words")
        assertEquals(1, named, "names came with the vector tile, once")
        assertNull(tiles.trouble)

        // For a turned map the same tiles are other pictures, without their streets' names;
        // the names come apart, with a word that they are there, and nothing is fetched.
        val view = MapCamera.at(0.5, 0.5, 15f)
        assertTrue(tiles.streetNames(view, 390f, 800f).isEmpty())
        val written = drawn.pictures.flatMap { picture -> picture.texts.map { it.text } }.sorted()
        assertTrue(written.isNotEmpty())
        val fetched = tiles.requests
        val told = named
        for (dx in 0..1) for (dy in 0..1) {
            val turned = tiles.picture(TileId(15, 16384 + dx, 16384 + dy), dark = false, shown = 256f, turned = true)
            assertFalse(turned.key == tiles.picture(TileId(15, 16384 + dx, 16384 + dy), dark = false, shown = 256f).key)
            assertNotNull(turned.load(512, 512))
            assertTrue(drawn.pictures.last().texts.isEmpty() && drawn.pictures.last().shapes.isNotEmpty())
        }
        assertEquals(written, tiles.streetNames(view, 1000f, 1000f).map { it.text }.sorted())
        assertTrue(named > told, "the map hears of them")
        assertEquals(fetched, tiles.requests)
        drawn.pictures.subList(4, drawn.pictures.size).clear()

        // Deeper than the server's tiles go, the same vector tile is drawn larger; the dark map is another picture of it.
        assertNotNull(tiles.picture(TileId(18, 131072, 131072), dark = true, shown = 256f).load(768, 768))
        assertEquals(1, server.tilesAsked.size)
        assertEquals(512, drawn.pictures.last().pixels, "never more than two pixels a point: a phone's memory")
        assertEquals(MapPalette.Dark.land, drawn.pictures.last().background)
        assertTrue(tiles.picture(middle, false, 256f).key != tiles.picture(middle, true, 256f).key)

        // The names of what is in view.
        assertFalse("Central Station" in tiles.names(MapCamera.at(0.5, 0.5, 15f), 390f, 800f).map { it.text }, "its tile has not come")
        tiles.picture(TileId(15, 16383, 16383), dark = false, shown = 256f).load(256, 256)
        val names = tiles.names(MapCamera.at(0.5, 0.5, 15f), 390f, 800f).map { it.text }
        assertTrue("Central Station" in names && "Old Town" in names, "$names")

        // Another start: what the disk keeps is not asked for again, and shows without a connection.
        server.offline = true
        val again = VectorTiles(MapDefaults.VECTOR_TILES, server, TileStore(folders.last()), drawn::draw, clock = { now })
        assertNotNull(again.picture(middle, dark = false, shown = 256f).load(256, 256))
        assertEquals(0, again.requests)
        assertNull(again.picture(TileId(15, 16300, 16300), dark = false, shown = 256f).load(256, 256), "a tile never seen cannot show")
        assertEquals("No connection to the map server", again.trouble)
    }

    @Test
    fun withoutAnAnswerTheMapAsksAgainLater() = runBlocking {
        val server = SampleMapServer()
        val drawn = Drawn()
        val heard = ArrayList<String?>()
        val tiles = VectorTiles(MapDefaults.VECTOR_TILES, server, null, drawn::draw, clock = { now }, onTrouble = { heard.add(it) })
        server.offline = true
        assertNull(tiles.picture(middle, false, 256f).load(256, 256))
        assertNull(tiles.picture(TileId(15, 16385, 16384), false, 256f).load(256, 256))
        assertEquals(1, server.asked.size, "not for every tile that waits")
        assertEquals(listOf<String?>("No connection to the map server"), heard)
        server.offline = false
        now += VectorTiles.RETRY_MILLIS
        assertNotNull(tiles.picture(middle, false, 256f).load(256, 256))
        assertEquals(listOf("No connection to the map server", null), heard)

        // A week later the tiles have moved, as OpenFreeMap's do: the description is asked for again.
        now += VectorTiles.REFRESH_MILLIS
        assertNotNull(tiles.picture(TileId(15, 16384, 16386), false, 256f).load(256, 256))
        assertEquals(3, server.describesAsked.size, "the one that failed, the one that came, and this one")

        // The tiles' own address works as well, without a description.
        val direct = VectorTiles("https://tiles.example/v/{z}/{x}/{y}.pbf", server, null, drawn::draw, clock = { now })
        assertNotNull(direct.picture(middle, false, 256f).load(256, 256))
        assertEquals(3, server.describesAsked.size)
        assertEquals("https://tiles.example/v/14/8192/8192.pbf", server.asked.last())
    }

    @Test
    fun theFirstPictureCalledOffLeavesTheVectorTileToTheOthers() = runBlocking {
        val server = SampleMapServer()
        val sent = CompletableDeferred<Unit>()
        val slow = CompletableDeferred<Unit>()
        val http = object : MapHttp {
            override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer {
                if (url.endsWith(".pbf")) {
                    sent.complete(Unit)
                    slow.await()
                }
                return server.get(url, headers)
            }
        }
        val tiles = VectorTiles(MapDefaults.VECTOR_TILES, http, null, Drawn()::draw, clock = { now })
        // Two tiles drawn from the same vector tile; the one that asked for it leaves the screen.
        val first = async { tiles.picture(TileId(15, 16384, 16384), false, 256f).load(256, 256) }
        sent.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { tiles.picture(TileId(15, 16385, 16384), false, 256f).load(256, 256) }
        first.cancelAndJoin()
        slow.complete(Unit)
        assertNotNull(second.await(), "the other one is drawn")
        assertEquals(1, server.tilesAsked.size, "from the one request")
    }

    @Test
    fun aKeptTileIsNotAskedForAgainForTwoWeeks() = runBlocking {
        val server = SampleMapServer().also { it.maxAge = 365L * 24 * 3600 }
        val store = TileStore(folder())
        val drawn = Drawn()
        VectorTiles(MapDefaults.VECTOR_TILES, server, store, drawn::draw, clock = { now }).picture(middle, false, 256f).load(256, 256)
        assertEquals(1, server.tilesAsked.size)
        now += VectorTiles.KEEP_MILLIS - 60_000
        VectorTiles(MapDefaults.VECTOR_TILES, server, store, drawn::draw, clock = { now }).picture(middle, false, 256f).load(256, 256)
        assertEquals(1, server.tilesAsked.size, "the map changes slowly")
        now += 120_000
        VectorTiles(MapDefaults.VECTOR_TILES, server, store, drawn::draw, clock = { now }).picture(middle, false, 256f).load(256, 256)
        assertEquals(2, server.tilesAsked.size, "but a year is not what the app believes")
        assertEquals("\"1-14-8192-8192\"", server.sent.last()["If-None-Match"], "and then only whether it changed")
    }

    // -----------------------------------------------------------------------------------------
    // The app
    // -----------------------------------------------------------------------------------------

    private class Phone(val drawn: Drawn?) : MapsPlatform {
        override fun follow(onFix: (MapFix) -> Unit): AutoCloseable = AutoCloseable { }

        override fun open(link: String): Boolean = true

        override val drawTiles: ((TilePicture) -> Image?)? get() = drawn?.let { it::draw }
    }

    private class Opened(val window: HeadlessWindow, val model: MapsModel, val server: SampleMapServer, val settings: SettingsStore)

    private fun open(
        settings: SettingsStore = SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0")),
        phone: Phone? = Phone(Drawn()),
        mode: ThemeMode = ThemeMode.Light,
        server: SampleMapServer = SampleMapServer { pixel },
        store: TileStore? = null,
    ): Opened {
        host?.dispose()
        Kpui.images.clear()
        val model = MapsModel(server, store, settings, phone, null, clock = { now }, language = "en")
        val view = MapsView(model, mapsThemes(mode))
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { view }
        host = window
        window.loaded()
        return Opened(window, model, server, settings)
    }

    private fun HeadlessWindow.loaded() {
        repeat(600) {
            advance(0)
            renderFrame()
            if (Kpui.images.pendingCount == 0) {
                advance(0)
                renderFrame()
                return
            }
            Thread.sleep(5)
        }
        error("tiles are still loading")
    }

    @Test
    fun theAppDrawsItsMapWhereThePlatformCan() {
        val drawn = Drawn()
        val opened = open(phone = Phone(drawn))
        assertEquals(MapDefaults.VECTOR_TILES, opened.model.tileServer)
        assertEquals(1, opened.server.describesAsked.size)
        assertTrue(opened.server.tilesAsked.isNotEmpty() && opened.server.tilesAsked.all { it.endsWith(".pbf") })
        assertTrue(drawn.pictures.isNotEmpty() && drawn.pictures.all { it.background == MapPalette.Light.land })
        // Names stand over the tiles, and the credit is the server's.
        assertTrue(opened.window.shows("Central Station"))
        assertTrue(opened.window.shows("Sample map"))

        // The dark theme draws the dark map: other pictures, nothing asked for again.
        val asked = opened.server.asked.size
        val dark = open(settings = opened.settings, phone = Phone(drawn), mode = ThemeMode.Dark, server = opened.server)
        assertTrue(drawn.pictures.last().background == MapPalette.Dark.land)
        assertTrue(dark.window.shows("Central Station"))
        assertTrue(opened.server.asked.size > asked, "a new start has nothing in memory, and these tests no disk")

        // A platform that cannot draw shows OpenStreetMap's pictures, as before.
        val plain = open(phone = Phone(null))
        assertEquals(MapDefaults.TILES, plain.model.tileServer)
        assertTrue(plain.server.tilesAsked.all { it.endsWith(".png") })
        assertTrue(plain.window.shows("© OpenStreetMap contributors"))
        assertFalse(plain.window.shows("Central Station"), "names are in those pictures")
    }

    @Test
    fun settingsFromBeforeMoveToTheDrawnMapOnce() {
        // Whoever changed a server before had OpenStreetMap's tile address saved with it.
        val before = SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0", "tiles" to MapDefaults.TILES))
        val moved = open(settings = before)
        assertEquals(MapDefaults.VECTOR_TILES, moved.model.tileServer)
        assertNull(before["tiles"])

        // Who then asks for OpenStreetMap's pictures keeps them.
        moved.model.setServers(MapDefaults.TILES, MapDefaults.SEARCH, MapDefaults.ROUTES)
        assertEquals(MapDefaults.TILES, open(settings = before).model.tileServer)

        // A server of one's own stays; "Use the defaults" brings the drawn map back.
        val own = SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0", "tiles" to "https://tiles.example/{z}/{x}/{y}.png"))
        val kept = open(settings = own)
        assertEquals("https://tiles.example/{z}/{x}/{y}.png", kept.model.tileServer)
        kept.model.resetServers()
        assertEquals(MapDefaults.VECTOR_TILES, kept.model.tileServer)

        // What the settings take for an address: tiles, or a description of vector tiles.
        assertTrue(kept.model.usableTiles("https://tiles.example/planet"))
        assertTrue(kept.model.usableTiles("https://tiles.example/{z}/{x}/{y}.pbf"))
        assertFalse(kept.model.usableTiles("https://tiles.example/{z}/{x}"))
        assertFalse(kept.model.usableTiles("tiles.example/planet"))
        assertFalse(open(phone = Phone(null)).model.usableTiles("https://tiles.example/planet"), "pictures need their three numbers")
    }

    @Test
    fun theSettingsSayWhoseMapItIs() {
        val opened = open()
        opened.window.click("settings")
        opened.window.advance(Nav.SLIDE_MILLIS.toLong())
        opened.window.renderFrame()
        assertTrue(opened.window.find { it.key == "about-tiles" }.isNotEmpty(), "OpenFreeMap's page is a tap away")
    }

    // -----------------------------------------------------------------------------------------
    // Saved for offline
    // -----------------------------------------------------------------------------------------

    private fun walk(vararg points: GeoPoint) = leg(LegMode.Walk, *points)

    private fun leg(mode: LegMode, vararg points: GeoPoint) =
        RouteLeg(mode, RouteStop("A", points.first()), RouteStop("B", points.last()), 0L, 60_000L, 0L, 60_000L, path = points.toList())

    private fun tile(point: GeoPoint, level: Int) =
        TileId(level, (Mercator.x(point.longitude) * (1 shl level)).toInt(), (Mercator.y(point.latitude) * (1 shl level)).toInt())

    @Test
    fun aRoutesMapIsItsWayOnTheDeepestLevelAndAllOfItAbove() {
        val start = GeoPoint(48.2085, 16.3730)
        val stop = GeoPoint(48.2060, 16.3650)
        val far = GeoPoint(48.1520, 16.3820)
        val route = Itinerary(listOf(walk(start, stop), leg(LegMode.Tram, stop, far)), 0L, 120_000L, 0)
        val tiles = RouteTiles.along(route, 14)
        assertEquals(tiles.size, tiles.toSet().size)
        assertEquals(tiles.map { it.level }.sorted(), tiles.map { it.level }, "the levels above come first")
        assertEquals((11..14).toList(), tiles.map { it.level }.distinct(), "from all of it on a screen down")
        assertTrue(tiles.size < 60, "${tiles.size} tiles for six kilometres")
        // Every place on the way is in it, on each level, though the ride is one straight line.
        for (step in 0..50) {
            val at = GeoPoint(stop.latitude + (far.latitude - stop.latitude) * step / 50, stop.longitude + (far.longitude - stop.longitude) * step / 50)
            for (level in 11..14) assertTrue(tile(at, level) in tiles, "$level at $step")
        }
        // A server that ends earlier has no deeper ones.
        assertEquals(12, RouteTiles.along(route, 12).maxOf { it.level })

        // Across a continent there is an end to it: the stops' surroundings go before the ride.
        val rome = GeoPoint(41.9010, 12.5010)
        val night = Itinerary(listOf(walk(start, stop), leg(LegMode.NightRail, stop, rome), walk(rome, GeoPoint(41.9030, 12.4960))), 0L, 120_000L, 0)
        val most = RouteTiles.along(night, 14)
        assertEquals(RouteTiles.MOST, most.size)
        val alone = RouteTiles.along(night, 14, most = 100_000)
        assertEquals(alone.take(RouteTiles.MOST), most)
        val between = GeoPoint(Mercator.latitude((Mercator.y(stop.latitude) + Mercator.y(rome.latitude)) / 2), (stop.longitude + rome.longitude) / 2)
        assertTrue(alone.indexOf(tile(rome, 14)) in 0 until alone.indexOf(tile(between, 14)))
        // The date line is no edge, the pole is.
        assertTrue(RouteTiles.along(Itinerary(listOf(walk(GeoPoint(0.0, 179.9999), GeoPoint(0.0, 179.9999))), 0L, 1L, 0), 14).any { it.x == 0 })
        assertTrue(RouteTiles.along(Itinerary(listOf(walk(GeoPoint(85.05, 0.0), GeoPoint(85.05, 0.0))), 0L, 1L, 0), 14).all { it.y >= 0 })
    }

    @Test
    fun aKeptRouteHasTheMapItWasSavedWith() {
        // 200 kilometres of railway with a point every hundred metres, none quite in line with the
        // others: the kept way has a few of them, and nearly every tile's edge is somewhere on it.
        val way = List(2_000) { GeoPoint(micro(48.2 - it * 0.0002 + it % 3 * 0.000005), micro(16.37 - it * 0.0013 + it % 7 * 0.000004)) }
        val route = Itinerary(listOf(walk(GeoPoint(48.21, 16.371), way.first()), leg(LegMode.HighSpeedRail, *way.toTypedArray())), 0L, 120_000L, 0)
        val kept = Transitous.itinerary(Transitous.write(route, SavedRoutes.THIN))!!
        assertTrue(kept.legs[1].path.size < 200, "${kept.legs[1].path.size} points")
        assertEquals(RouteTiles.along(route, 14), RouteTiles.along(kept, 14))
    }

    // As exact as the server's ways are.
    private fun micro(degrees: Double) = Math.round(degrees * 1e6) / 1e6

    private fun HeadlessWindow.until(what: String, done: () -> Boolean) {
        repeat(600) {
            advance(100)
            renderFrame()
            if (done()) return
            Thread.sleep(2)
        }
        error("$what did not happen; the window shows ${find { it.isVisible && it.text != null }.joinToString(" | ") { it.text!! }}")
    }

    private fun Opened.chooseRoute() {
        model.directionsTo(SampleTown.places.first { it.name == "Harbour" })
        model.directions.pick(RouteEnd.From, SampleTown.places.first { it.name == "Central Station" })
        window.until("a route") { model.directions.options.isNotEmpty() }
        model.directions.choose(0)
        window.loaded()
        // The sheet with its details has come up from the foot.
        window.advance(600)
        window.renderFrame()
    }

    @Test
    fun theMapAlongARouteIsSavedAndShowsWithoutAConnection() {
        val folder = folder()
        val opened = open(store = TileStore(folder))
        opened.chooseRoute()
        val (window, model, server) = Triple(opened.window, opened.model, opened.server)
        window.until("a look at the disk") { model.offline.state == OfflineState.Missing }
        window.renderFrame()
        val before = server.tilesAsked.toSet()

        // The connection goes while it is saved: what came stays, and the words say so.
        server.offline = true
        window.click("route-save")
        window.until("the failure") { model.offline.trouble != null }
        window.renderFrame()
        assertTrue(window.shows("No connection to the map server"))
        server.offline = false
        window.click("route-offline-again")
        window.until("the save") { model.offline.state == OfflineState.Kept }
        window.renderFrame()
        assertTrue(window.shows("Route and map saved · ${OfflineMap.size(model.offline.bytes)}"))
        assertTrue(server.tilesAsked.size > before.size)
        for (url in before) assertEquals(1, server.tilesAsked.count { it == url }, "what is fresh on the disk is not fetched again: $url")

        // Another start on the way, without a connection: the route's map is known to be there,
        // and shows wherever the route goes.
        val route = model.directions.options[0]
        val size = model.offline.bytes
        val again = open(store = TileStore(folder), settings = opened.settings, server = server)
        again.model.offline.look(route)
        again.window.until("a look at the disk") { again.model.offline.state == OfflineState.Kept }
        assertEquals(size, again.model.offline.bytes, "as large as it was said to be")
        server.offline = true
        val asked = server.asked.size
        val tiles = again.model.tiles!!
        for (leg in route.legs) for (point in leg.path) {
            assertNotNull(runBlocking { tiles.picture(tile(point, 17), dark = false, shown = 256f).load(256, 256) }, "$point")
        }
        assertEquals(asked, server.asked.size, "nobody is asked for it")
        // A file gone, and it says so.
        folder.walkTopDown().first { it.isFile && it.parentFile.parentFile.name == "14" && !it.name.endsWith(".about") }.delete()
        again.model.offline.look(Itinerary(route.legs, route.start, route.end, route.transfers))
        again.window.until("another look") { again.model.offline.state == OfflineState.Missing }
    }

    @Test
    fun picturesFromAServerAreNotSaved() {
        val opened = open(phone = Phone(null), store = TileStore(folder()))
        opened.chooseRoute()
        assertFalse(opened.model.offline.available, "OpenStreetMap's server forbids it")
        // The route itself is, and the words do not promise more.
        opened.window.click("route-save")
        opened.window.renderFrame()
        assertTrue(opened.window.shows("Route saved, its map needs a connection"))
        assertTrue(opened.model.directions.isSaved)
        val nowhere = open()
        nowhere.chooseRoute()
        assertFalse(nowhere.model.offline.available, "no disk to save it on")
    }

    @Test
    fun aSavedMapIsTheLastToMakeRoom() = runBlocking {
        val folder = folder()
        val store = TileStore(folder, maxBytes = 4_000)
        fun file(x: Int) = "a/14/$x/0"
        for (x in 0 until 6) store.write(file(x), StoredTile(ByteArray(1_000), 5L, null, null))
        folder.walkTopDown().filter { it.isFile }.forEach { it.setLastModified(1_000_000L + it.parentFile.name.toInt() * 1_000L) }
        assertEquals(1_000L, store.size(file(0)))
        assertEquals(5L, store.freshUntil(file(0)))
        store.touch(file(0))
        store.trim()
        assertEquals(1_000L, store.size(file(0)))
        assertNull(store.size(file(1)))
        assertEquals(0L, store.freshUntil(file(1)))
    }
}
