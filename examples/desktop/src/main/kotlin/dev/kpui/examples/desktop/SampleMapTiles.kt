package dev.kpui.examples.desktop

import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.Mercator
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.TileId
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.Surface
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.pow

/**
 * The desktop's stand-in for a tile server (APPS-ROADMAP.md, W8): the tile [tile] of
 * [SampleTown] as a PNG, drawn with Skia in the colours of OpenStreetMap's own map. The sample
 * and the screenshots show it, so that neither asks a real server for anything.
 */
internal fun sampleMapTile(tile: TileId): ByteArray? {
    val surface = Surface.makeRasterN32Premul(Mercator.TILE, Mercator.TILE)
    val canvas = surface.canvas
    canvas.clear(SEA)
    val view = TileView(tile)
    if (tile.level < 11) {
        graticule(canvas, view)
        island(canvas, view, tile.level)
    } else {
        areas(canvas, view)
        roads(canvas, view, tile.level)
        if (tile.level >= 15) labels(canvas, view, tile.level)
    }
    return surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)?.bytes
}

/** Where a point of the earth lies in a tile, in the tile's pixels. */
private class TileView(private val tile: TileId) {
    private val count = (1 shl tile.level).toDouble()

    fun x(point: GeoPoint): Float = ((Mercator.x(point.longitude) * count - tile.x) * Mercator.TILE).toFloat()

    fun y(point: GeoPoint): Float = ((Mercator.y(point.latitude) * count - tile.y) * Mercator.TILE).toFloat()
}

private const val SEA = 0xFFAAD3DF.toInt()
private const val LAND = 0xFFF2EFE9.toInt()
private const val PARK = 0xFFC8FACC.toInt()
private const val SQUARE = 0xFFDDDDE8.toInt()
private const val CASING = 0xFFC2BDB3.toInt()
private const val MAIN_ROAD = 0xFFFCD6A4.toInt()
private const val STREET = 0xFFFFFFFF.toInt()
private const val INK = 0xFF3A3A3A.toInt()
private const val HALO = 0xE6FFFFFF.toInt()
private const val GRID = 0xFF95C3D1.toInt()

private val typeface by lazy {
    FontMgr.default.matchFamilyStyle("Inter", FontStyle.NORMAL) ?: FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL)
}

// Far out there is only water: lines every ten degrees give the eye something to hold on to.
private fun graticule(canvas: Canvas, view: TileView) {
    val line = Paint().apply { color = GRID; mode = PaintMode.STROKE; strokeWidth = 1f; isAntiAlias = true }
    for (degrees in -180..180 step 10) {
        val x = view.x(GeoPoint(0.0, degrees.toDouble()))
        if (x in -1f..257f) canvas.drawLine(x, 0f, x, 256f, line)
    }
    for (degrees in -80..80 step 10) {
        val y = view.y(GeoPoint(degrees.toDouble(), 0.0))
        if (y in -1f..257f) canvas.drawLine(0f, y, 256f, y, line)
    }
}

// From far away the island is a dot with its name.
private fun island(canvas: Canvas, view: TileView, level: Int) {
    val at = SampleTown.point(0.0, 0.0)
    val x = view.x(at)
    val y = view.y(at)
    val radius = max(2.5f, (3000.0 / Mercator.metresPerPixel(0.0, level.toFloat())).toFloat())
    canvas.drawCircle(x, y, radius, Paint().apply { color = LAND; isAntiAlias = true })
    canvas.drawCircle(x, y, radius, Paint().apply { color = CASING; mode = PaintMode.STROKE; strokeWidth = 1f; isAntiAlias = true })
    if (level >= 4) label(canvas, SampleTown.NAME, x + radius + 4f, y + 4f, 11f)
}

private fun areas(canvas: Canvas, view: TileView) {
    for (area in SampleTown.areas) {
        val path = PathBuilder()
        area.outline.forEachIndexed { index, point ->
            if (index == 0) path.moveTo(view.x(point), view.y(point)) else path.lineTo(view.x(point), view.y(point))
        }
        path.closePath()
        val fill = when (area.ground) {
            SampleTown.Ground.Land -> LAND
            SampleTown.Ground.Park -> PARK
            SampleTown.Ground.Water -> SEA
            SampleTown.Ground.Square -> SQUARE
        }
        canvas.drawPath(path.detach(), Paint().apply { color = fill; isAntiAlias = true })
    }
}

private fun roads(canvas: Canvas, view: TileView, level: Int) {
    // A street's width doubles with every level, as the ground it lies on does.
    val grow = 2.0.pow(level - 16).toFloat()
    fun stroke(tint: Int, width: Float) = Paint().apply {
        color = tint; mode = PaintMode.STROKE; strokeWidth = width; isAntiAlias = true
        strokeCap = PaintStrokeCap.ROUND; strokeJoin = PaintStrokeJoin.ROUND
    }
    fun draw(road: SampleTown.Road, paint: Paint) {
        val path = PathBuilder()
        road.line.forEachIndexed { index, point ->
            if (index == 0) path.moveTo(view.x(point), view.y(point)) else path.lineTo(view.x(point), view.y(point))
        }
        canvas.drawPath(path.detach(), paint)
    }
    val water = SampleTown.roads.filter { it.water }
    val streets = SampleTown.roads.filter { !it.water && !it.main }
    val main = SampleTown.roads.filter { !it.water && it.main }
    for (road in water) draw(road, stroke(SEA, max(2f, 14f * grow)))
    // All casings first, so that where two streets cross neither draws a line over the other.
    if (level >= 14) for (road in streets) draw(road, stroke(CASING, max(1.5f, 6f * grow) + 2f))
    for (road in main) draw(road, stroke(CASING, max(2f, 10f * grow) + 2f))
    if (level >= 14) for (road in streets) draw(road, stroke(STREET, max(1.5f, 6f * grow)))
    for (road in main) draw(road, stroke(MAIN_ROAD, max(2f, 10f * grow)))
}

private fun labels(canvas: Canvas, view: TileView, level: Int) {
    if (level >= 16) {
        for (road in SampleTown.roads) {
            if (road.water) continue
            // Along the stretch in the road's middle.
            val from = road.line[(road.line.size - 1) / 2]
            val to = road.line[(road.line.size - 1) / 2 + 1]
            val x = (view.x(from) + view.x(to)) / 2f
            val y = (view.y(from) + view.y(to)) / 2f
            var angle = Math.toDegrees(atan2((view.y(to) - view.y(from)).toDouble(), (view.x(to) - view.x(from)).toDouble())).toFloat()
            // Never upside down.
            if (abs(angle) > 90f) angle += 180f
            canvas.save()
            canvas.rotate(angle, x, y)
            val font = Font(typeface, 10f)
            label(canvas, road.name, x - font.measureTextWidth(road.name) / 2f, y + 3.5f, 10f)
            canvas.restore()
        }
    }
    for (place in SampleTown.places) {
        if (place.name == SampleTown.NAME) continue
        val x = view.x(place.point)
        val y = view.y(place.point)
        canvas.drawCircle(x, y, 3.5f, Paint().apply { color = INK; isAntiAlias = true })
        label(canvas, place.name, x + 7f, y + 4f, 12f)
    }
}

// Dark letters on a light rim, readable over a street as over a park.
private fun label(canvas: Canvas, text: String, x: Float, y: Float, size: Float) {
    val font = Font(typeface, size)
    canvas.drawString(text, x, y, font, Paint().apply { color = HALO; mode = PaintMode.STROKE; strokeWidth = 3f; isAntiAlias = true; strokeJoin = PaintStrokeJoin.ROUND })
    canvas.drawString(text, x, y, font, Paint().apply { color = INK; isAntiAlias = true })
}
