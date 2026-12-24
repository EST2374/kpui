package dev.kpui.examples.apps.maps

import dev.kpui.Color
import dev.kpui.rgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The colours of the map kpui Maps draws itself from vector tiles: a light map that stays in
 * the background (pale land, white streets, soft water and green, names in grey) and its dark
 * twin. One palette, so that the tiles, the names over them and the box around them agree.
 */
class MapPalette(
    val land: Color,
    val water: Color,
    val wood: Color,
    val grass: Color,
    val sand: Color,
    val ice: Color,
    val built: Color,
    val building: Color,
    val buildingEdge: Color,
    /** A street: its fill, its edge, and what it is drawn with while it is too thin for both. */
    val road: Color,
    val roadEdge: Color,
    val roadFar: Color,
    /** The same for motorways and trunk roads. */
    val highway: Color,
    val highwayEdge: Color,
    val highwayFar: Color,
    val path: Color,
    val rail: Color,
    val transit: Color,
    val border: Color,
    val runway: Color,
    /** Names: towns, smaller places, streets, water, stations and parks. */
    val text: Color,
    val textMuted: Color,
    val streetText: Color,
    val waterText: Color,
    val stationText: Color,
    val parkText: Color,
) {
    companion object {
        val Light = MapPalette(
            land = rgb(0xF4F3EF), water = rgb(0xC6DDF0), wood = rgb(0xD8E8CE), grass = rgb(0xE1EDD6), sand = rgb(0xF3EDD8),
            ice = rgb(0xFBFCFD), built = rgb(0xEDEBE6), building = rgb(0xE7E4DD), buildingEdge = rgb(0xD9D5CC),
            road = rgb(0xFFFFFF), roadEdge = rgb(0xD8D4CB), roadFar = rgb(0xD6D2C9),
            highway = rgb(0xFCE9BD), highwayEdge = rgb(0xE6C583), highwayFar = rgb(0xE9BC6B),
            path = rgb(0xD3CEC4), rail = rgb(0xBDB9B1), transit = rgb(0xCFCAD8), border = rgb(0xA9A2B8), runway = rgb(0xDEDBD3),
            text = rgb(0x30363B), textMuted = rgb(0x676D73), streetText = rgb(0x70757A), waterText = rgb(0x4F7EA6),
            stationText = rgb(0x4A5878), parkText = rgb(0x4E7E4A),
        )

        val Dark = MapPalette(
            land = rgb(0x1D2022), water = rgb(0x12293A), wood = rgb(0x1C2A21), grass = rgb(0x1F2B22), sand = rgb(0x2A281F),
            ice = rgb(0x2C3236), built = rgb(0x222527), building = rgb(0x272A2D), buildingEdge = rgb(0x303437),
            road = rgb(0x3A3F43), roadEdge = rgb(0x17191B), roadFar = rgb(0x3F4448),
            highway = rgb(0x6A5630), highwayEdge = rgb(0x17191B), highwayFar = rgb(0x7A6233),
            path = rgb(0x43484C), rail = rgb(0x50555A), transit = rgb(0x4B4760), border = rgb(0x6C6680), runway = rgb(0x2F3336),
            text = rgb(0xD6DADD), textMuted = rgb(0x9AA0A6), streetText = rgb(0x8E949A), waterText = rgb(0x6F9DC4),
            stationText = rgb(0x9FB0D6), parkText = rgb(0x7FB07A),
        )
    }
}

/**
 * Filled or stroked outlines of one colour, in a tile picture's pixels. [coords] holds x and y
 * in turn; [ends] says after how many points each outline ends. Outlines of a [closed] shape
 * are rings, filled by the non-zero rule, so that a ring turning the other way is a hole.
 */
class TileShape(
    val fill: Color?,
    val stroke: Color?,
    val width: Float,
    /** The length of a dash and of the gap after it; 0 for a solid line. */
    val dash: Float,
    val closed: Boolean,
    val coords: FloatArray,
    val ends: IntArray,
)

/** A street's name in a tile picture: [text] with its middle at [x], [y], turned by [angle] degrees clockwise. */
class TileText(val text: String, val x: Float, val y: Float, val angle: Float, val size: Float, val color: Color, val halo: Color)

/**
 * What a platform draws to make one tile's picture ([MapsPlatform.drawTiles]): a square of
 * [pixels] filled with [background], then [shapes] in their order, then [texts]. Everything
 * about what the map looks like is decided before; a platform only draws.
 */
class TilePicture(val pixels: Int, val background: Color, val shapes: List<TileShape>, val texts: List<TileText>) {
    /**
     * The same picture without its names, for a turned map: there the names are written over
     * the tiles, each along its street but never on its head ([streetNames]).
     */
    fun withoutNames(): TilePicture = TilePicture(pixels, background, shapes, emptyList())

    /**
     * The names of this picture of [tile] as the map writes them itself when it is turned:
     * each at its point in [Mercator]'s square, with its angle on a map with north up and
     * its size in points.
     */
    fun streetNames(tile: TileId): List<MapStreetName> {
        val count = (1 shl tile.level).toDouble()
        val points = Mercator.TILE.toFloat() / pixels
        return texts.map { MapStreetName(it.text, (tile.x + it.x.toDouble() / pixels) / count, (tile.y + it.y.toDouble() / pixels) / count, it.angle, it.size * points) }
    }
}

/**
 * A street's name on a turned map: [text] with its middle on [x], [y] of [Mercator]'s square,
 * written at [angle] degrees (clockwise from left to right) on a map with north up, [size]
 * points high.
 */
class MapStreetName(val text: String, val x: Double, val y: Double, val angle: Float, val size: Float)

/** What a name on the map names; it decides how the name is written. */
enum class LabelKind { Country, City, Town, Village, Suburb, Water, Station, Stop, Park }

/**
 * A name that stands over the map's tiles: [text] at the point [x], [y] of [Mercator]'s
 * square. Among names that would touch, the one with the smaller [order] stays. It shows from
 * the level [from] up to [to]. A station's or a stop's says with [transit] what stops there,
 * with [others] what else does under the same name close by, and is not [named] where only its
 * marks find room.
 */
class MapLabel(
    val text: String,
    val x: Double,
    val y: Double,
    val kind: LabelKind,
    val order: Int,
    val from: Int,
    val to: Int,
    val transit: LegMode? = null,
    val named: Boolean = true,
    val others: List<LegMode> = emptyList(),
) {
    /** This station or stop by its mark alone; [text] still says which it is to who taps it. */
    internal fun unnamed(): MapLabel = MapLabel(text, x, y, kind, order, from, to, transit, named = false, others)

    /** This station where [mode] stops too. */
    internal fun with(mode: LegMode): MapLabel = MapLabel(text, x, y, kind, order, from, to, transit, named, others + mode)

    /** The size its text is written in, in points. */
    val size: Float
        get() = when (kind) {
            LabelKind.Country -> 14f
            LabelKind.City -> 16f
            LabelKind.Town -> 13.5f
            LabelKind.Village -> 12.5f
            LabelKind.Suburb, LabelKind.Water -> 12f
            LabelKind.Station, LabelKind.Park -> 11.5f
            LabelKind.Stop -> 10.5f
        }

    /**
     * How wide the mark on the point itself is, with the name to its right; 0 for a name whose
     * middle is the point.
     */
    val mark: Float
        get() = when (kind) {
            LabelKind.Station -> 16f
            LabelKind.Stop -> 13f
            else -> 0f
        }

    /** From the middle of one mark to that of the next, where there are [others]. */
    val step: Float get() = mark + 3f

    /** How far to the right of the point the last mark ends; the point is the first one's middle. */
    val marksEnd: Float get() = mark / 2f + others.size * step

    /** How far to the right of the point the name begins, for one beside a mark. */
    val beside: Float get() = marksEnd + 4f

    /** What a station or a stop is called beside its name, among the last places and in a search. */
    val what: String
        get() = when (kind) {
            LabelKind.Station -> when (transit) {
                LegMode.Subway -> "Underground station"
                LegMode.Bus -> "Bus station"
                else -> "Station"
            }
            LabelKind.Stop -> when (transit) {
                LegMode.Tram -> "Tram stop"
                LegMode.Ferry -> "Ferry pier"
                else -> "Bus stop"
            }
            else -> ""
        }
}

/**
 * The look of the vector map: what of a tile is drawn, in which order, how wide and in which
 * colour of a [MapPalette], for tiles in the
 * [OpenMapTiles schema](https://openmaptiles.org/schema/) (OpenFreeMap's, among others).
 *
 * Levels here are the map's own, of tiles 256 points wide ([MapCamera.tiles]); the servers cut
 * their vector tiles for 512 points, so the tile of their level z is drawn at the map's z + 1
 * and deeper ([sourceOf]).
 *
 * The map is meant to be calm: no farmland, no shop and no house number, few kinds of ground,
 * streets white on pale land, and names only for places, water, stations and streets.
 */
object MapStyle {
    /** The layers [picture] and [labels] read; the others of a tile are skipped unread. */
    val LAYERS: Set<String> = setOf(
        "water", "waterway", "landcover", "landuse", "park", "aeroway", "boundary", "building",
        "transportation", "transportation_name", "place", "water_name", "poi",
    )

    /**
     * The vector tile that holds the map's tile [tile] when the server's deepest level is
     * [maxZoom]: one level up, where its tiles are cut for the size the map draws them at, and
     * further up beyond the server's last level.
     */
    fun sourceOf(tile: TileId, maxZoom: Int): TileId {
        val level = (tile.level - 1).coerceIn(0, maxZoom)
        val shift = tile.level - level
        return TileId(level, tile.x shr shift, tile.y shr shift)
    }

    // ---------------------------------------------------------------------------------------------
    // A tile's picture
    // ---------------------------------------------------------------------------------------------

    /**
     * The picture of the map's tile [tile], [pixels] wide, from [source], the vector tile
     * [sourceId] that holds it. Names are written in [language] where the tile has them so.
     * Streets are not named where one of [over], the names that stand over the map
     * ([labels], the vector tile's own when not given), would be written across them.
     */
    fun picture(
        source: VectorTile,
        sourceId: TileId,
        tile: TileId,
        pixels: Int,
        palette: MapPalette,
        language: String = "",
        over: List<MapLabel>? = null,
    ): TilePicture {
        val shift = tile.level - sourceId.level
        val frame = Frame(
            pixels = pixels,
            parts = 1 shl shift,
            subX = tile.x - (sourceId.x shl shift),
            subY = tile.y - (sourceId.y shl shift),
            level = tile.level,
            // How many pixels a point is: widths and sizes are given in points.
            density = pixels / Mercator.TILE.toFloat(),
        )
        val shapes = ArrayList<TileShape>()
        ground(source, frame, palette, shapes)
        water(source, frame, palette, shapes)
        aeroways(source, frame, palette, shapes)
        buildings(source, frame, palette, shapes)
        roads(source, frame, palette, shapes)
        borders(source, frame, palette, shapes)
        val texts = if (tile.level < STREET_NAMES) {
            emptyList()
        } else {
            streetNames(source, frame, palette, language, taken(over ?: labels(source, sourceId, language), tile, pixels))
        }
        return TilePicture(pixels, palette.land, shapes, texts)
    }

    // Where a tile's coordinates go in the picture: the picture is one of [parts] × [parts]
    // squares of the vector tile.
    private class Frame(val pixels: Int, val parts: Int, val subX: Int, val subY: Int, val level: Int, val density: Float) {
        fun scale(layer: VectorLayer): Float = pixels.toFloat() * parts / layer.extent

        val left: Float get() = -(subX * pixels).toFloat()
        val top: Float get() = -(subY * pixels).toFloat()
    }

    // The outlines of one colour while a tile is read: points kept in one array, an outline
    // that lies outside the picture or has shrunk to nothing taken back.
    private class Outlines {
        var coords = FloatArray(256)
        var size = 0
        var ends = IntArray(16)
        var count = 0
        private var start = 0
        private var minX = 0f
        private var minY = 0f
        private var maxX = 0f
        private var maxY = 0f

        fun begin() {
            start = size
        }

        /** Empties it for the next feature. */
        fun clear() {
            size = 0
            count = 0
            start = 0
        }

        fun add(x: Float, y: Float) {
            if (size > start) {
                // A point on top of the last one draws nothing new.
                if (abs(x - coords[size - 2]) < THIN && abs(y - coords[size - 1]) < THIN) return
                if (x < minX) minX = x else if (x > maxX) maxX = x
                if (y < minY) minY = y else if (y > maxY) maxY = y
            } else {
                minX = x
                maxX = x
                minY = y
                maxY = y
            }
            if (size + 2 > coords.size) coords = coords.copyOf(coords.size * 2)
            coords[size++] = x
            coords[size++] = y
        }

        /** Ends the outline; it stays when it has [least] points and touches the picture, [pad] pixels around it included. */
        fun end(least: Int, pixels: Int, pad: Float) {
            if (size == start) return
            if ((size - start) / 2 < least || maxX < -pad || maxY < -pad || minX > pixels + pad || minY > pixels + pad) {
                size = start
                return
            }
            if (count == ends.size) ends = ends.copyOf(ends.size * 2)
            ends[count++] = size / 2
            start = size
        }

        val isEmpty: Boolean get() = count == 0

        fun filled(color: Color, edge: Color? = null, edgeWidth: Float = 0f) =
            TileShape(color, edge, edgeWidth, 0f, true, coords.copyOf(size), ends.copyOf(count))

        fun stroked(color: Color, width: Float, dash: Float = 0f) =
            TileShape(null, color, width, dash, false, coords.copyOf(size), ends.copyOf(count))

        private companion object {
            const val THIN = 0.35f
        }
    }

    // Reads [feature]'s geometry into [into]: rings for an area, lines otherwise.
    private fun trace(feature: VectorFeature, into: Outlines, frame: Frame, scale: Float, pad: Float) {
        val left = frame.left
        val top = frame.top
        val pixels = frame.pixels
        if (feature.type == VectorFeature.POLYGON) {
            feature.walk(
                move = { x, y ->
                    into.end(3, pixels, pad)
                    into.begin()
                    into.add(x * scale + left, y * scale + top)
                },
                line = { x, y -> into.add(x * scale + left, y * scale + top) },
                close = { into.end(3, pixels, pad) },
            )
            into.end(3, pixels, pad)
        } else {
            feature.walk(
                move = { x, y ->
                    into.end(2, pixels, pad)
                    into.begin()
                    into.add(x * scale + left, y * scale + top)
                },
                line = { x, y -> into.add(x * scale + left, y * scale + top) },
                close = { },
            )
            into.end(2, pixels, pad)
        }
    }

    private fun ground(tile: VectorTile, frame: Frame, palette: MapPalette, out: MutableList<TileShape>) {
        val built = Outlines()
        val sand = Outlines()
        val grass = Outlines()
        val wood = Outlines()
        val ice = Outlines()
        tile.layers["landuse"]?.let { layer ->
            val scale = frame.scale(layer)
            val kind = layer.key("class")
            for (feature in layer.features) {
                if (feature.type != VectorFeature.POLYGON) continue
                val into = when (feature.value(kind)) {
                    // A town's extent, while its streets are too small to show it.
                    "residential", "suburb", "neighbourhood" -> if (frame.level <= 13) built else null
                    "industrial", "commercial", "retail", "railway" -> built
                    "cemetery", "pitch", "playground", "stadium", "track" -> grass
                    else -> null
                } ?: continue
                trace(feature, into, frame, scale, 1f)
            }
        }
        tile.layers["landcover"]?.let { layer ->
            val scale = frame.scale(layer)
            val kind = layer.key("class")
            for (feature in layer.features) {
                if (feature.type != VectorFeature.POLYGON) continue
                val into = when (feature.value(kind)) {
                    "wood" -> wood
                    "grass", "wetland" -> grass
                    "sand" -> sand
                    "ice" -> ice
                    else -> continue
                }
                trace(feature, into, frame, scale, 1f)
            }
        }
        tile.layers["park"]?.let { layer ->
            val scale = frame.scale(layer)
            for (feature in layer.features) {
                if (feature.type == VectorFeature.POLYGON) trace(feature, grass, frame, scale, 1f)
            }
        }
        if (!built.isEmpty) out.add(built.filled(palette.built))
        if (!sand.isEmpty) out.add(sand.filled(palette.sand))
        if (!grass.isEmpty) out.add(grass.filled(palette.grass))
        if (!wood.isEmpty) out.add(wood.filled(palette.wood))
        if (!ice.isEmpty) out.add(ice.filled(palette.ice))
    }

    private fun water(tile: VectorTile, frame: Frame, palette: MapPalette, out: MutableList<TileShape>) {
        tile.layers["water"]?.let { layer ->
            val scale = frame.scale(layer)
            val areas = Outlines()
            val brunnel = layer.key("brunnel")
            for (feature in layer.features) {
                if (feature.type != VectorFeature.POLYGON || feature.value(brunnel) == "tunnel") continue
                trace(feature, areas, frame, scale, 1f)
            }
            if (!areas.isEmpty) out.add(areas.filled(palette.water))
        }
        tile.layers["waterway"]?.let { layer ->
            val scale = frame.scale(layer)
            val rivers = Outlines()
            val streams = Outlines()
            val kind = layer.key("class")
            val brunnel = layer.key("brunnel")
            for (feature in layer.features) {
                if (feature.type != VectorFeature.LINE || feature.value(brunnel) == "tunnel") continue
                when (feature.value(kind)) {
                    "river", "canal" -> trace(feature, rivers, frame, scale, 8f)
                    else -> if (frame.level >= 15) trace(feature, streams, frame, scale, 4f)
                }
            }
            val d = frame.density
            if (!streams.isEmpty) out.add(streams.stroked(palette.water, stops(frame.level, STREAM) * d))
            if (!rivers.isEmpty) out.add(rivers.stroked(palette.water, stops(frame.level, RIVER) * d))
        }
    }

    private fun aeroways(tile: VectorTile, frame: Frame, palette: MapPalette, out: MutableList<TileShape>) {
        val layer = tile.layers["aeroway"] ?: return
        val scale = frame.scale(layer)
        val areas = Outlines()
        val runways = Outlines()
        val taxiways = Outlines()
        val kind = layer.key("class")
        for (feature in layer.features) {
            when {
                feature.type == VectorFeature.POLYGON -> trace(feature, areas, frame, scale, 1f)
                feature.type != VectorFeature.LINE -> {}
                feature.value(kind) == "runway" -> trace(feature, runways, frame, scale, 40f)
                else -> trace(feature, taxiways, frame, scale, 12f)
            }
        }
        val d = frame.density
        if (!areas.isEmpty) out.add(areas.filled(palette.runway))
        if (!taxiways.isEmpty) out.add(taxiways.stroked(palette.runway, stops(frame.level, TAXIWAY) * d))
        if (!runways.isEmpty) out.add(runways.stroked(palette.runway, stops(frame.level, RUNWAY) * d))
    }

    private fun buildings(tile: VectorTile, frame: Frame, palette: MapPalette, out: MutableList<TileShape>) {
        if (frame.level < 15) return
        val layer = tile.layers["building"] ?: return
        val scale = frame.scale(layer)
        val houses = Outlines()
        for (feature in layer.features) {
            if (feature.type == VectorFeature.POLYGON) trace(feature, houses, frame, scale, 1f)
        }
        if (houses.isEmpty) return
        // Close in a house has an edge; further out the edges would be all there is to see.
        out.add(if (frame.level >= 17) houses.filled(palette.building, palette.buildingEdge, 0.8f * frame.density) else houses.filled(palette.building))
    }

    // A street's place in the order streets are drawn in, the widest last; -1 for what is no street here.
    private fun roadClass(kind: Any?, subclass: Any?): Int = when (kind) {
        "motorway" -> MOTORWAY
        "trunk" -> TRUNK
        "primary" -> PRIMARY
        "secondary" -> SECONDARY
        "tertiary" -> TERTIARY
        "minor", "busway" -> MINOR
        "service", "track", "raceway" -> SERVICE
        // A street for walking is a street; a footpath is a line beside one.
        "path" -> if (subclass == "pedestrian") SERVICE else PATH
        "rail" -> RAIL
        "transit" -> TRANSIT
        else -> -1
    }

    private fun roads(tile: VectorTile, frame: Frame, palette: MapPalette, out: MutableList<TileShape>) {
        val layer = tile.layers["transportation"] ?: return
        val scale = frame.scale(layer)
        val level = frame.level
        val kind = layer.key("class")
        val subclass = layer.key("subclass")
        val brunnel = layer.key("brunnel")
        val ramp = layer.key("ramp")
        val service = layer.key("service")
        // By stage (in a tunnel, on the ground, on a bridge) and class; ramps are streets of half the width.
        val lines = arrayOfNulls<Outlines>(STAGES * CLASSES * 2)
        val squares = Outlines()
        val pad = (stops(level, WIDTHS[MOTORWAY]) * frame.density + 4f)
        for (feature in layer.features) {
            val named = feature.value(kind)
            val under = feature.value(subclass)
            if (feature.type == VectorFeature.POLYGON) {
                // A square or a street for walking, mapped as the area it is.
                if (named == "path" && level >= 15 && feature.value(brunnel) != "tunnel") trace(feature, squares, frame, scale, 1f)
                continue
            }
            if (feature.type != VectorFeature.LINE) continue
            val road = roadClass(named, under)
            if (road < 0) continue
            val least = when (road) {
                // Footpaths come last: a park's or a hill's would be all its picture shows.
                PATH -> 17
                SERVICE -> 15
                MINOR -> 13
                TRANSIT -> 14
                // Sidings and yards are a station's inside.
                RAIL -> if (feature.value(service) != null) 15 else 0
                else -> 0
            }
            if (level < least) continue
            val stage = when (feature.value(brunnel)) {
                "tunnel" -> 0
                "bridge" -> 2
                else -> 1
            }
            // Trains under the ground are left out until the map is close: a town's tunnels
            // would cross all of it.
            if (stage == 0 && (road == RAIL || road == TRANSIT) && level < 15) continue
            val narrow = if (feature.value(ramp) != null && road >= TERTIARY) 1 else 0
            val slot = (stage * CLASSES + road) * 2 + narrow
            val into = lines[slot] ?: Outlines().also { lines[slot] = it }
            trace(feature, into, frame, scale, pad)
        }
        if (!squares.isEmpty) out.add(squares.filled(palette.road))
        val d = frame.density
        for (stage in 0 until STAGES) {
            val tunnel = stage == 0
            // Edges first, so that where two streets meet neither's edge crosses the other.
            for (pass in 0..1) {
                for (road in 0 until CLASSES) {
                    for (narrow in 0..1) {
                        val outlines = lines[(stage * CLASSES + road) * 2 + narrow] ?: continue
                        if (outlines.isEmpty) continue
                        if (road == RAIL || road == TRANSIT) {
                            if (pass == 0) continue
                            val width = stops(level, if (road == RAIL) RAIL_WIDTH else TRANSIT_WIDTH) * d
                            val color = if (road == RAIL) palette.rail else palette.transit
                            out.add(outlines.stroked(if (tunnel) mix(color, palette.land, 0.45f) else color, width, if (tunnel) 4f * d else 0f))
                            continue
                        }
                        if (road == PATH) {
                            if (pass == 1) out.add(outlines.stroked(if (tunnel) mix(palette.path, palette.land, 0.5f) else palette.path, stops(level, WIDTHS[PATH]) * d, 3f * d))
                            continue
                        }
                        val wide = stops(level, WIDTHS[road]) * (if (narrow == 1) 0.6f else 1f)
                        val high = road >= TRUNK
                        var fill = if (high) palette.highway else palette.road
                        var edge = if (high) palette.highwayEdge else palette.roadEdge
                        var far = if (high) palette.highwayFar else palette.roadFar
                        if (tunnel) {
                            fill = mix(fill, palette.land, 0.5f)
                            edge = mix(edge, palette.land, 0.5f)
                            far = mix(far, palette.land, 0.5f)
                        }
                        if (wide < CASED) {
                            // Too thin for an edge and a fill: one line that shows on the land.
                            if (pass == 1) out.add(outlines.stroked(far, max(wide, 0.5f) * d))
                        } else if (pass == 0) {
                            out.add(outlines.stroked(edge, (wide + (if (level >= 16) 2f else 1.5f)) * d))
                        } else {
                            out.add(outlines.stroked(fill, wide * d))
                        }
                    }
                }
            }
        }
    }

    private fun borders(tile: VectorTile, frame: Frame, palette: MapPalette, out: MutableList<TileShape>) {
        val layer = tile.layers["boundary"] ?: return
        val scale = frame.scale(layer)
        val countries = Outlines()
        val states = Outlines()
        val admin = layer.key("admin_level")
        val maritime = layer.key("maritime")
        for (feature in layer.features) {
            if (feature.type != VectorFeature.LINE || feature.value(maritime) == 1.0) continue
            when (feature.value(admin)) {
                2.0 -> trace(feature, countries, frame, scale, 4f)
                4.0 -> if (frame.level in 6..12) trace(feature, states, frame, scale, 4f)
            }
        }
        val d = frame.density
        if (!states.isEmpty) out.add(states.stroked(mix(palette.border, palette.land, 0.45f), 0.8f * d, 3f * d))
        if (!countries.isEmpty) out.add(countries.stroked(palette.border, (if (frame.level >= 6) 1.3f else 0.9f) * d))
    }

    // ---------------------------------------------------------------------------------------------
    // Street names
    // ---------------------------------------------------------------------------------------------

    // Streets' names are part of the tile's picture, written along the street. Each is a
    // straight piece of text on a part of the street that lies wholly in this picture, so that
    // no name is cut at a tile's edge; a street that crosses several tiles is named in several.
    private fun streetNames(tile: VectorTile, frame: Frame, palette: MapPalette, language: String, taken: List<Candidate>): List<TileText> {
        val level = frame.level
        val layer = tile.layers["transportation_name"] ?: return emptyList()
        val scale = frame.scale(layer)
        val d = frame.density
        val kind = layer.key("class")
        val subclass = layer.key("subclass")
        val names = Names(layer, language)
        val size = (if (level >= 18) 12f else 11f) * d
        val inset = size
        val candidates = ArrayList<Candidate>()
        val line = Outlines()
        for (feature in layer.features) {
            if (feature.type != VectorFeature.LINE) continue
            val road = roadClass(feature.value(kind), feature.value(subclass))
            val least = when {
                road < 0 || road == RAIL || road == TRANSIT -> continue
                road >= SECONDARY -> 14
                road >= MINOR -> 15
                road == SERVICE -> 17
                else -> 18
            }
            if (level < least) continue
            val name = names.of(feature) ?: continue
            if (name.length > 40) continue
            line.clear()
            trace(feature, line, frame, scale, 0f)
            val wide = name.length * size * LETTER + size
            var from = 0
            for (i in 0 until line.count) {
                val to = line.ends[i]
                place(name, road, line.coords, from, to, wide, size, inset, frame.pixels)?.let(candidates::add)
                from = to
            }
        }
        // The larger street's name first, then the longer piece of street.
        candidates.sortWith(compareByDescending<Candidate> { it.road }.thenByDescending { it.room }.thenBy { it.name })
        val placed = ArrayList<Candidate>()
        for (candidate in candidates) {
            val again = SAME_NAME * d
            if (placed.any { it.touches(candidate) || (it.name == candidate.name && hypot(it.x - candidate.x, it.y - candidate.y) < again) }) continue
            if (taken.any { it.touches(candidate) }) continue
            placed.add(candidate)
            if (placed.size == MAX_STREET_NAMES) break
        }
        return placed.map { TileText(it.name, it.x, it.y, it.angle, size, palette.streetText, palette.land) }
    }

    // The room the names over the map take in the picture of [tile]: a place's name is written
    // over the tiles at one size while the map zooms, so its room here is the widest it gets.
    private fun taken(over: List<MapLabel>, tile: TileId, pixels: Int): List<Candidate> {
        if (over.isEmpty()) return emptyList()
        val count = (1 shl tile.level).toDouble()
        val density = pixels / Mercator.TILE.toFloat()
        val boxes = ArrayList<Candidate>()
        for (label in arrange(over, tile.level)) {
            val halfWidth = halfWidth(label) * SPREAD.toFloat() * density
            // More than the letters' height: a street's name is turned, and its corners reach out.
            val halfHeight = label.size * 1.2f * SPREAD.toFloat() * density
            val x = ((label.x * count - tile.x) * pixels).toFloat() + middle(label) * SPREAD.toFloat() * density
            val y = ((label.y * count - tile.y) * pixels).toFloat()
            if (x + halfWidth < 0f || y + halfHeight < 0f || x - halfWidth > pixels || y - halfHeight > pixels) continue
            boxes.add(Candidate(label.text, 0, x, y, 0f, 0f, halfWidth, halfHeight))
        }
        return boxes
    }

    private class Candidate(val name: String, val road: Int, val x: Float, val y: Float, val angle: Float, val room: Float, val halfWidth: Float, val halfHeight: Float) {
        // The box around the turned text, generous: names keep their distance.
        private val reachX: Float
        private val reachY: Float

        init {
            val turn = Math.toRadians(angle.toDouble())
            val c = abs(kotlin.math.cos(turn)).toFloat()
            val s = abs(kotlin.math.sin(turn)).toFloat()
            reachX = halfWidth * c + halfHeight * s
            reachY = halfWidth * s + halfHeight * c
        }

        fun touches(other: Candidate): Boolean =
            abs(x - other.x) < reachX + other.reachX && abs(y - other.y) < reachY + other.reachY
    }

    // Where [name] goes on the line from point [from] to point [to] of [coords]: the middle of
    // its longest stretch inside the picture, when that is long and straight enough. The line
    // is cut at the picture's edges first: a long straight street has its corners far outside.
    private fun place(name: String, road: Int, coords: FloatArray, from: Int, to: Int, wide: Float, size: Float, inset: Float, pixels: Int): Candidate? {
        val low = inset
        val high = pixels - inset
        var best: FloatArray? = null
        var bestCount = 0
        var bestLength = 0f
        var run = FloatArray(16)
        var count = 0
        var length = 0f
        // Whether the run can go on: the last piece ended at its own end, inside the picture.
        var open = false
        for (i in from until to - 1) {
            val x1 = coords[i * 2]
            val y1 = coords[i * 2 + 1]
            val dx = coords[i * 2 + 2] - x1
            val dy = coords[i * 2 + 3] - y1
            // The part of the piece inside the picture, from t0 to t1 of its length (Liang and Barsky's way).
            var t0 = 0f
            var t1 = 1f
            var inside = true
            for (side in 0 until 4) {
                val p = when (side) {
                    0 -> -dx
                    1 -> dx
                    2 -> -dy
                    else -> dy
                }
                val q = when (side) {
                    0 -> x1 - low
                    1 -> high - x1
                    2 -> y1 - low
                    else -> high - y1
                }
                if (p == 0f) {
                    if (q < 0f) inside = false
                } else {
                    val t = q / p
                    if (p < 0f) {
                        if (t > t0) t0 = t
                    } else if (t < t1) {
                        t1 = t
                    }
                }
            }
            if (!inside || t0 >= t1) {
                open = false
                continue
            }
            if (!open || t0 > 0f) {
                count = 0
                length = 0f
                run[count++] = x1 + dx * t0
                run[count++] = y1 + dy * t0
            }
            if (count + 2 > run.size) run = run.copyOf(run.size * 2)
            run[count++] = x1 + dx * t1
            run[count++] = y1 + dy * t1
            length += hypot(dx, dy) * (t1 - t0)
            open = t1 >= 1f
            if (length > bestLength) {
                bestLength = length
                bestCount = count
                // The run is written on while it grows; the best one is kept as it stood.
                best = run.copyOf(count)
            }
        }
        val line = best
        if (line == null || bestLength < wide) return null
        // The points half the name's width before and after the stretch's middle.
        val last = bestCount / 2 - 1
        val start = pointAlong(line, 0, last, (bestLength - wide) / 2f)
        val end = pointAlong(line, 0, last, (bestLength + wide) / 2f)
        val dx = end.first - start.first
        val dy = end.second - start.second
        val chord = hypot(dx, dy)
        // A bend between the two: the street leaves a straight name.
        if (chord < wide * 0.94f) return null
        var angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
        // Never upside down.
        if (angle > 90f) angle -= 180f else if (angle < -90f) angle += 180f
        return Candidate(name, road, (start.first + end.first) / 2f, (start.second + end.second) / 2f, angle, bestLength, wide / 2f, size * 0.9f)
    }

    private fun pointAlong(coords: FloatArray, from: Int, to: Int, distance: Float): Pair<Float, Float> {
        var left = distance
        for (i in from until to) {
            val x1 = coords[i * 2]
            val y1 = coords[i * 2 + 1]
            val x2 = coords[i * 2 + 2]
            val y2 = coords[i * 2 + 3]
            val step = hypot(x2 - x1, y2 - y1)
            if (left <= step && step > 0f) {
                val t = left / step
                return Pair(x1 + (x2 - x1) * t, y1 + (y2 - y1) * t)
            }
            left -= step
        }
        return Pair(coords[to * 2], coords[to * 2 + 1])
    }

    // A feature's name in the app's language, in Latin letters, or as it is written there.
    private class Names(layer: VectorLayer, language: String) {
        private val own = if (language.isEmpty()) -1 else layer.key("name:$language")
        private val latin = layer.key("name:latin")
        private val plain = layer.key("name")

        fun of(feature: VectorFeature): String? {
            val name = (feature.value(own) ?: feature.value(latin) ?: feature.value(plain)) as? String
            return name?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Names over the map
    // ---------------------------------------------------------------------------------------------

    /**
     * The names of the vector tile [sourceId] that stand over the map instead of in a tile's
     * picture, where a tile's edge would cut them: countries, towns and their parts, water,
     * stations and stops, parks. Each says from which of the map's levels it shows.
     */
    fun labels(source: VectorTile, sourceId: TileId, language: String = ""): List<MapLabel> {
        val labels = ArrayList<MapLabel>()
        val count = (1 shl sourceId.level).toDouble()
        fun worldX(x: Int, layer: VectorLayer) = (sourceId.x + x.toDouble() / layer.extent) / count
        fun worldY(y: Int, layer: VectorLayer) = (sourceId.y + y.toDouble() / layer.extent) / count
        // A tile holds the points a little beyond its edges too; the neighbour has them as its own.
        fun inside(x: Int, y: Int, layer: VectorLayer) = x >= 0 && y >= 0 && x < layer.extent && y < layer.extent

        source.layers["place"]?.let { layer ->
            val kind = layer.key("class")
            val rank = layer.key("rank")
            val names = Names(layer, language)
            for (feature in layer.features) {
                if (feature.type != VectorFeature.POINT) continue
                val name = names.of(feature) ?: continue
                val r = ((feature.value(rank) as? Double) ?: 20.0).toInt().coerceIn(0, 99)
                val label: (Int, Int) -> MapLabel = when (feature.value(kind)) {
                    "country" -> { x, y -> MapLabel(name, worldX(x, layer), worldY(y, layer), LabelKind.Country, r, 2, 7) }
                    "city" -> { x, y -> MapLabel(name, worldX(x, layer), worldY(y, layer), LabelKind.City, 100 + r, 4, 14) }
                    "town" -> { x, y -> MapLabel(name, worldX(x, layer), worldY(y, layer), LabelKind.Town, 200 + r, 9, 15) }
                    "village" -> { x, y -> MapLabel(name, worldX(x, layer), worldY(y, layer), LabelKind.Village, 300 + r, 12, 16) }
                    "suburb" -> { x, y -> MapLabel(name, worldX(x, layer), worldY(y, layer), LabelKind.Suburb, 400 + r, 12, 16) }
                    "hamlet" -> { x, y -> MapLabel(name, worldX(x, layer), worldY(y, layer), LabelKind.Suburb, 450 + r, 14, 17) }
                    "quarter", "neighbourhood" -> { x, y -> MapLabel(name, worldX(x, layer), worldY(y, layer), LabelKind.Suburb, 500 + r, 15, 17) }
                    else -> continue
                }
                feature.walk(move = { x, y -> if (inside(x, y, layer)) labels.add(label(x, y)) }, line = { _, _ -> }, close = { })
            }
        }
        source.layers["water_name"]?.let { layer ->
            val kind = layer.key("class")
            val names = Names(layer, language)
            for (feature in layer.features) {
                if (feature.type != VectorFeature.POINT) continue
                val name = names.of(feature) ?: continue
                val wide = feature.value(kind)
                val from = when (wide) {
                    "ocean" -> 2
                    "sea" -> 4
                    else -> 9
                }
                // Close in, the tiles name every pond and fountain; a lake's name has been read by then.
                val to = if (wide == "ocean" || wide == "sea") 17 else 14
                feature.walk(
                    move = { x, y -> if (inside(x, y, layer)) labels.add(MapLabel(name, worldX(x, layer), worldY(y, layer), LabelKind.Water, 350, from, to)) },
                    line = { _, _ -> },
                    close = { },
                )
            }
        }
        source.layers["poi"]?.let { layer ->
            val kind = layer.key("class")
            val subclass = layer.key("subclass")
            val rank = layer.key("rank")
            val names = Names(layer, language)
            for (feature in layer.features) {
                if (feature.type != VectorFeature.POINT) continue
                val r = ((feature.value(rank) as? Double) ?: 50.0).toInt().coerceIn(0, 99)
                val under = feature.value(subclass)
                val (what, order, from) = when (feature.value(kind)) {
                    "railway" -> when (under) {
                        "station", "halt" -> Triple(LabelKind.Station, 250 + r, 13)
                        "subway" -> Triple(LabelKind.Station, 260 + r, 15)
                        "tram_stop" -> Triple(LabelKind.Stop, 600 + r, 16)
                        else -> continue
                    }
                    "bus" -> if (under == "bus_station") Triple(LabelKind.Station, 280 + r, 15) else Triple(LabelKind.Stop, 700 + r, 17)
                    // Harbours have a class of their own: what the tiles name there are marinas and docks.
                    "ferry_terminal" -> Triple(LabelKind.Stop, 600 + r, 15)
                    // The parks a town knows by name; the tiles also name every playground and dog run.
                    "park" -> if (r <= 8) Triple(LabelKind.Park, 550 + r, 15) else continue
                    else -> continue
                }
                val transit = when {
                    what == LabelKind.Park -> null
                    under == "subway" -> LegMode.Subway
                    under == "tram_stop" -> LegMode.Tram
                    feature.value(kind) == "bus" -> LegMode.Bus
                    feature.value(kind) == "ferry_terminal" -> LegMode.Ferry
                    else -> LegMode.RegionalRail
                }
                val name = names.of(feature) ?: continue
                feature.walk(
                    move = { x, y -> if (inside(x, y, layer)) labels.add(MapLabel(name, worldX(x, layer), worldY(y, layer), what, order, from, 20, transit)) },
                    line = { _, _ -> },
                    close = { },
                )
            }
        }
        return labels
    }

    /**
     * Which of [labels] show on the map at [level], so that none touches another: the more
     * important first. Decided in the pixels of that level, wherever the map then stands, so a
     * name does not come and go while the map is dragged. Widths are taken from the letters'
     * count; a name needs room, not a measure. On a map with [bearing] at its top the names
     * still stand upright, so their points are turned before their room is looked at.
     *
     * A station or a stop whose name finds no room shows its mark where that does, after all
     * names have theirs: a mark never takes a name's place. Trains and an underground of one
     * name share it, each with its mark, where there is room for one more.
     */
    fun arrange(labels: Collection<MapLabel>, level: Int, most: Int = 48, bearing: Float = 0f): List<MapLabel> {
        val world = Mercator.TILE * (1 shl level).toDouble()
        val turn = bearing * PI / 180.0
        val cosine = cos(turn)
        val sine = sin(turn)
        val shown = ArrayList<MapLabel>()
        val boxes = ArrayList<DoubleArray>()
        // Where each name already stands: neighbouring tiles both hold a name near their edge,
        // and a station of two lines is two points of one name.
        val places = HashMap<String, ArrayList<DoubleArray>>()
        // Whether [label] stands now, or the same name does close by.
        fun place(label: MapLabel): Boolean {
            // The map shows a level from 0.71 to 1.41 of its size; names keep clear at the smallest.
            val halfWidth = halfWidth(label) * SPREAD
            val halfHeight = max(label.size * 0.8f, label.mark / 2f + 1f) * SPREAD
            // Around the world's corner, which is as good a point as any: only where the
            // names lie to each other counts.
            val x = label.x * world * cosine + label.y * world * sine + middle(label) * SPREAD
            val y = -label.x * world * sine + label.y * world * cosine
            val same = places.getOrPut(label.text) { ArrayList() }
            val there = same.firstOrNull { abs(it[0] - x) < SAME_PLACE && abs(it[1] - y) < SAME_PLACE }
            if (there != null) {
                val at = boxes.indexOf(there)
                val was = shown[at]
                val mode = label.transit
                if (mode == null || was.transit == null || mode == was.transit || mode in was.others) return true
                val both = was.with(mode)
                val wide = halfWidth(both) * SPREAD
                val middle = there[0] + (middle(both) - middle(was)) * SPREAD
                if (boxes.any { it !== there && abs(it[0] - middle) < it[2] + wide && abs(it[1] - there[1]) < it[3] + there[3] }) return true
                there[0] = middle
                there[2] = wide
                shown[at] = both
                return true
            }
            if (boxes.any { abs(it[0] - x) < it[2] + halfWidth && abs(it[1] - y) < it[3] + halfHeight }) return false
            val box = doubleArrayOf(x, y, halfWidth, halfHeight)
            same.add(box)
            boxes.add(box)
            shown.add(label)
            return true
        }
        val nameless = ArrayList<MapLabel>()
        for (label in labels.sortedWith(compareBy<MapLabel> { it.order }.thenBy { it.text }.thenBy { it.x }.thenBy { it.y })) {
            if (level < label.from || level > label.to) continue
            if (!place(label) && label.transit != null) nameless.add(label.unnamed())
            if (shown.size == most) return shown
        }
        for (mark in nameless) {
            place(mark)
            if (shown.size == most) break
        }
        return shown
    }

    // Half the width of [label] with its mark, in points.
    private fun halfWidth(label: MapLabel): Float {
        if (!label.named) return (label.mark / 2f + label.marksEnd) / 2f + 1f
        val letters = label.text.length * label.size * LETTER + label.size
        return if (label.mark > 0f) (label.mark / 2f + label.beside + letters) / 2f else letters / 2f
    }

    // How far to the right of its point the middle of [label] with its mark lies, in points.
    private fun middle(label: MapLabel): Float = when {
        label.mark == 0f -> 0f
        label.named -> halfWidth(label) - label.mark / 2f
        else -> (label.marksEnd - label.mark / 2f) / 2f
    }

    // ---------------------------------------------------------------------------------------------
    // Numbers
    // ---------------------------------------------------------------------------------------------

    // A width between the stops of [table] (level, points, level, points, ...).
    private fun stops(level: Int, table: FloatArray): Float {
        if (level <= table[0]) return table[1]
        var i = 2
        while (i < table.size) {
            if (level <= table[i]) {
                val t = (level - table[i - 2]) / (table[i] - table[i - 2])
                return table[i - 1] + (table[i + 1] - table[i - 1]) * t
            }
            i += 2
        }
        return table[table.size - 1]
    }

    private fun mix(a: Color, b: Color, t: Float): Color = a.mix(b, t)

    private const val PATH = 0
    private const val SERVICE = 1
    private const val MINOR = 2
    private const val TERTIARY = 3
    private const val SECONDARY = 4
    private const val PRIMARY = 5
    private const val TRUNK = 6
    private const val MOTORWAY = 7
    private const val RAIL = 8
    private const val TRANSIT = 9
    private const val CLASSES = 10
    private const val STAGES = 3

    // From this width on a street has an edge and a fill.
    private const val CASED = 1.8f

    // How wide a letter is for its size, on average and a little more: for room, not for drawing.
    private const val LETTER = 0.56f

    // How much room names over the map keep: a level is shown down to 0.71 of its size.
    private const val SPREAD = 1.42

    // How far apart the same name stands twice over the map, in points.
    private const val SAME_PLACE = 280.0

    // How far apart the same street's name is written twice in one picture, in points.
    private const val SAME_NAME = 220f

    private const val MAX_STREET_NAMES = 14

    // The level from which streets are named at all.
    private const val STREET_NAMES = 14

    // Widths in points by the map's level.
    private val WIDTHS = arrayOf(
        floatArrayOf(17f, 0.9f, 18f, 1.4f, 20f, 3f),
        floatArrayOf(15f, 0.8f, 16f, 1.6f, 17f, 3f, 18f, 5f, 20f, 12f),
        floatArrayOf(13f, 0.6f, 14f, 1f, 15f, 2.2f, 16f, 4f, 17f, 7f, 18f, 11f, 20f, 26f),
        floatArrayOf(11f, 0.6f, 13f, 1.4f, 15f, 3.4f, 16f, 5.5f, 17f, 9f, 18f, 14f, 20f, 30f),
        floatArrayOf(10f, 0.6f, 13f, 1.8f, 15f, 4f, 16f, 6.5f, 17f, 10f, 18f, 16f, 20f, 34f),
        floatArrayOf(8f, 0.6f, 11f, 1.3f, 13f, 2.4f, 15f, 4.8f, 16f, 7.5f, 17f, 11f, 18f, 18f, 20f, 38f),
        floatArrayOf(7f, 0.6f, 11f, 1.5f, 13f, 2.6f, 15f, 5f, 16f, 8f, 17f, 12f, 18f, 19f, 20f, 40f),
        floatArrayOf(6f, 0.7f, 9f, 1.2f, 11f, 1.8f, 13f, 3f, 15f, 5.5f, 16f, 8.5f, 17f, 13f, 18f, 20f, 20f, 42f),
    )
    private val RAIL_WIDTH = floatArrayOf(10f, 0.6f, 13f, 1f, 16f, 1.6f, 19f, 2.4f)
    private val TRANSIT_WIDTH = floatArrayOf(14f, 0.8f, 17f, 1.4f, 19f, 2f)
    private val RIVER = floatArrayOf(9f, 0.8f, 13f, 1.6f, 16f, 4f, 19f, 9f)
    private val STREAM = floatArrayOf(15f, 0.8f, 17f, 1.6f, 19f, 3f)
    private val RUNWAY = floatArrayOf(11f, 1.5f, 14f, 8f, 16f, 28f, 19f, 160f)
    private val TAXIWAY = floatArrayOf(12f, 0.6f, 14f, 2f, 16f, 6f, 19f, 36f)

    init {
        // Kept apart from the declaration only to say it: the tables above go by road class.
        check(WIDTHS.size == RAIL)
        check(min(PATH, SERVICE) == 0)
    }
}
