package dev.kpui.examples.apps.weather

import dev.kpui.*
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.maps.LabelKind
import dev.kpui.examples.apps.maps.MapCamera
import dev.kpui.examples.apps.maps.MapPalette
import dev.kpui.examples.apps.maps.MapTiles
import dev.kpui.examples.apps.maps.Mercator
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt

/** What the radar's page is called, on it and on the way to it. */
internal const val RADAR_TITLE = "Rain radar"

/** Rings around a point, with a drop in the middle: the radar. */
internal const val RADAR_ICON = "M12 7.5c1.9 2.3 3 3.9 3 5.4a3 3 0 0 1-6 0c0-1.5 1.1-3.1 3-5.4zM6 6a8.5 8.5 0 0 0 0 12M18 6a8.5 8.5 0 0 1 0 12"

private const val PLAY = "M8 5.5v13l10.5-6.5z"
private const val PAUSE = "M8.5 5.5v13M15.5 5.5v13"

/** The rain's colours, from a trace of it to a cloudburst: light blue over blue to violet, on the light map and the dark one. */
private val bandColors = listOf(rgb(0xA6D3F2), rgb(0x68B0E8), rgb(0x3585D6), rgb(0x2B57B8), rgb(0x6A3DB5), rgb(0xB0329B))

/** How strongly the rain covers the map: streets and names stay readable through it. */
private const val COVER = 0.7f
// The line around all rain: how wide, and in which band's colour.
private const val EDGE = 1.5f
private const val EDGE_BAND = 2

/**
 * The radar's page, the map up to the screen's top edge under the page's bar, which the weather's
 * view draws over it: the map with the rain at one moment, and below it (beside it in
 * a low window) what it means for the place, the moments to go through, and the colours. A view of
 * its own, so that a drag of the map renders this and nothing else.
 */
internal class RadarView(
    val model: RadarModel,
    /** The place's forecast, whose clock the times are on. */
    private val forecast: () -> Forecast?,
) : View() {
    private var lastX = 0f
    private var lastY = 0f
    private var pressed = false

    // The outlines of the moment shown, at the zoom they are drawn at: a drag only moves them.
    private var drawn: List<Path> = emptyList()
    private var drawnFor: Any? = null

    override fun render(): Element = div {
        val size = contentSize()
        val beside = size.height < LOW && size.width > size.height
        if (beside) row() else col()
        flex1(); minH(0.px); minW(0.px)
        val wide = if (beside) size.width - PANEL_WIDTH else size.width
        val high = if (beside) size.height - BAR else size.height - BAR - PANEL
        // What of the map lies under the bar and the status bar.
        val room = SystemAppearance.safeArea.top + BAR
        map(wide.coerceAtLeast(1f), high.coerceAtLeast(1f), room)
        panel(beside, room)
    }

    // The place is in the middle of what is free of the map, [below] the bar; above that the map
    // goes on for the [room] of the bar.
    private fun Div.map(wide: Float, below: Float, room: Float) {
        // As much below the middle as above it: what is too much there is cut off.
        val high = below + 2 * room
        val dark = theme.isDark
        val tiles = model.tiles
        val ground = tiles?.palette(dark) ?: if (dark) MapPalette.Dark else MapPalette.Light
        val camera = model.camera
        val rain = model.rain
        div {
            id("radar-map"); flex1(); minW(0.px); minH(0.px); relative(); overflowHidden(); bg(ground.land)
            role(Role.Image); label("Map of the rain")
            gestures(room)
            div {
                absolute(); left(50.percent); top((room + below / 2).px); size(0.px)
                if (tiles != null) ground(tiles, camera, wide, high, dark)
                if (rain != null) rain(rain, camera, wide, high, ground)
                // Read so that names that came are written.
                model.news
                if (tiles != null) towns(tiles, camera, wide, high, ground)
                model.point?.let { point ->
                    div {
                        id("radar-place"); absolute(); left((camera.screenX(point) - DOT / 2).px); top((camera.screenY(point) - DOT / 2).px)
                        size(DOT.px); roundedFull(); bg(theme.palette.accent); border(2.px, Color.White); shadowMd()
                    }
                }
            }
            if (model.moved) {
                div {
                    id("radar-center"); absolute(); right(12.px); top((room + 12f).px); size(44.px); row(); center(); cursorPointer()
                    drop(theme.palette.surface, 14f); shadowMd(); role(Role.Button); label("Back to ${model.place?.name}")
                    active { bg(theme.palette.surfacePressed) }
                    onClick { model.center() }
                    icon(WeatherIcons.Pin) { size(22.px); stroke(1.8f); color(theme.palette.text) }
                }
            }
            // Whose map and whose rain it is, always in view.
            div {
                absolute(); left(6.px); bottom(6.px); right(6.px); col(); itemsStart()
                val credits = listOfNotNull(model.service?.credit, model.mapCredit)
                div {
                    id("radar-credit"); col(); px(6.px); py(2.px); rounded(6.px); bg(ground.land.withAlpha(0.9f))
                    for (credit in credits) text(credit) { size(10.px); color(ground.textMuted) }
                }
            }
        }
    }

    private fun Div.ground(tiles: MapTiles, camera: MapCamera, wide: Float, high: Float, dark: Boolean) {
        for (tile in camera.tiles(wide, high, tiles.maxLevel)) {
            img(tiles.picture(tile.tile, dark, tile.width)) {
                id("tile-${tile.key}"); absolute(); left(tile.left.px); top(tile.top.px)
                size(tile.width.px, tile.height.px); fit(ObjectFit.Fill)
            }
        }
        if (dark && !tiles.darkens) {
            div { absolute(); left((-wide / 2).px); top((-high / 2).px); size(wide.px, high.px); bg(Color.Black.withAlpha(0.55f)) }
        }
    }

    private fun Div.rain(rain: RadarMap, camera: MapCamera, wide: Float, high: Float, ground: MapPalette) {
        val world = Mercator.worldSize(camera.zoom)
        val left = ((rain.left - camera.x) * world).toFloat()
        val top = ((rain.top - camera.y) * world).toFloat()
        val scale = (rain.cell * world).toFloat()
        val paths = paths(rain.steps[model.step.coerceIn(rain.steps.indices)], scale)
        val w = rain.columns * scale
        val h = rain.rows * scale
        // The bands lie on top of each other, each on the lighter one around it, and cover the map as one.
        div {
            absolute(); left(left.px); top(top.px); size(w.px, h.px); overflowHidden(); opacity(COVER)
            canvas({ size(w.px, h.px) }) {
                for (band in paths.indices) path(paths[band], fill = bandColors[band])
                // Without an edge the lightest rain looks like one of the map's lakes.
                if (paths.isNotEmpty()) path(paths[0], stroke = bandColors[EDGE_BAND], strokeWidth = EDGE)
            }
        }
        // Past the radar's map the ground is dimmed: no rain there means nobody knows.
        val shade = ground.text.withAlpha(0.14f)
        canvas({ absolute(); left((-wide / 2).px); top((-high / 2).px); size(wide.px, high.px) }) {
            val x0 = (wide / 2 + left).coerceIn(0f, wide)
            val y0 = (high / 2 + top).coerceIn(0f, high)
            val x1 = (wide / 2 + left + w).coerceIn(0f, wide)
            val y1 = (high / 2 + top + h).coerceIn(0f, high)
            if (y0 > 0f) quad(Rect(0f, 0f, wide, y0), shade)
            if (y1 < high) quad(Rect(0f, y1, wide, high - y1), shade)
            if (x0 > 0f) quad(Rect(0f, y0, x0, y1 - y0), shade)
            if (x1 < wide) quad(Rect(x1, y0, wide - x1, y1 - y0), shade)
        }
    }

    // A path for each band, its outlines rounded: curves from the middle of one side to the
    // middle of the next, with the corners pulling at them.
    private fun paths(step: RadarStep, scale: Float): List<Path> {
        val key = step to scale
        if (key == drawnFor) return drawn
        drawn = step.bands.map { outlines ->
            val path = Path()
            for (line in outlines) {
                val count = line.size / 2
                fun x(i: Int) = line[i % count * 2] * scale
                fun y(i: Int) = line[i % count * 2 + 1] * scale
                path.moveTo((x(count - 1) + x(0)) / 2, (y(count - 1) + y(0)) / 2)
                for (i in 0 until count) path.quadTo(x(i), y(i), (x(i) + x(i + 1)) / 2, (y(i) + y(i + 1)) / 2)
                path.close()
            }
            path
        }
        drawnFor = key
        return drawn
    }

    // The towns' names over the rain, so that one sees where it falls; streets and stops are of no use here.
    private fun Div.towns(tiles: MapTiles, camera: MapCamera, wide: Float, high: Float, ground: MapPalette) {
        val names = tiles.names(camera, wide, high).filter { it.kind == LabelKind.City || it.kind == LabelKind.Town }
        if (names.isEmpty()) return
        canvas({ absolute(); left((-wide / 2).px); top((-high / 2).px); size(wide.px, high.px) }) {
            val world = Mercator.worldSize(camera.zoom)
            val halo = TextShadow(ground.land, blur = 2f)
            val point = model.point
            val dotX = wide / 2 + (point?.let(camera::screenX) ?: 0f)
            val dotY = high / 2 + (point?.let(camera::screenY) ?: 0f)
            for (name in names) {
                val x = wide / 2 + ((name.x - camera.x) * world).toFloat()
                val y = high / 2 + ((name.y - camera.y) * world).toFloat()
                if (x < -NAME_REACH || y < -20f || x > wide + NAME_REACH || y > high + 20f) continue
                val weight = if (name.kind == LabelKind.City) FontWeight.Medium else FontWeight.Normal
                val style = textStyle.copy(color = ground.text, fontSize = name.size, fontWeight = weight, shadow = halo, lineHeight = null)
                val laid = layout(name.text, style)
                // The town's own name makes room for the place's dot, which lies on its middle.
                val hidden = abs(x - dotX) < (laid.width + DOT) / 2 && abs(y - dotY) < (laid.height + DOT) / 2
                text(name.text, x - laid.width / 2, if (hidden) dotY + DOT / 2 + 2f else y - laid.height / 2, style)
            }
        }
    }

    private fun Div.panel(beside: Boolean, room: Float) {
        val palette = theme.palette
        val rain = model.rain
        val forecast = forecast()
        div {
            id("radar-panel"); col(); justifyCenter(); gap(12.px); px(20.px); py(12.px); flexNone(); bg(palette.window)
            if (beside) { w(PANEL_WIDTH.px); pt((room + 12f).px) } else h(PANEL.px)
            if (rain == null || forecast == null) {
                div {
                    col(); itemsCenter(); gap(12.px)
                    val what = if (model.failed) "The radar could not be loaded." else "Loading the radar..."
                    text(what) { color(palette.textMuted); textCenter() }
                    if (model.failed) button("Try again") { id("radar-retry"); onClick { model.retry() } }
                }
                return@div
            }
            model.line(forecast)?.let { text(it) { size(18.px); weight(FontWeight.Light) } }
            val step = model.step.coerceIn(rain.times.indices)
            div {
                row(); itemsCenter(); gap(14.px)
                div {
                    id("radar-play"); size(44.px); row(); center(); roundedFull(); flexNone(); cursorPointer(); bg(palette.accent)
                    role(Role.Button); label(if (model.playing) "Stop" else "Play")
                    active { opacity(0.85f) }
                    onClick { if (model.playing) model.stop() else model.play() }
                    icon(if (model.playing) PAUSE else PLAY) { size(22.px); stroke(2.2f); color(palette.onAccent) }
                }
                div {
                    col(); flex1(); minW(0.px); gap(4.px)
                    div {
                        row(); itemsBaseline(); gap(8.px)
                        text(forecast.clock(rain.times[step])) { weight(FontWeight.Medium) }
                        if (!rain.steps[step].wet) text("No rain on the map") { size(13.px); color(palette.textMuted) }
                    }
                    slider(step.toFloat(), 0f..(rain.times.size - 1).coerceAtLeast(1).toFloat(), step = 1f, style = {
                        id("radar-slider"); label("Time"); wFull()
                    }) { model.show(it.roundToInt()) }
                }
            }
            div {
                id("radar-colors"); row(); itemsCenter(); gap(10.px)
                text("Light") { size(12.px); color(palette.textMuted) }
                div {
                    // As they look on the map: over its land.
                    flex1(); h(8.px); roundedFull(); overflowHidden(); bg((if (theme.isDark) MapPalette.Dark else MapPalette.Light).land)
                    div {
                        row(); size(100.percent, 100.percent); opacity(COVER)
                        for (color in bandColors) div { flex1(); bg(color) }
                    }
                }
                text("Heavy") { size(12.px); color(palette.textMuted) }
            }
        }
    }

    private fun Div.gestures(room: Float) {
        onMouseDown { event ->
            lastX = event.position.x
            lastY = event.position.y
            pressed = true
        }
        onMouseMove { event ->
            if (pressed && event.isDragging) {
                model.panBy(event.position.x - lastX, event.position.y - lastY)
                lastX = event.position.x
                lastY = event.position.y
            }
        }
        onMouseUp { pressed = false }
        onPressCancel { pressed = false }
        onPinch { event ->
            if (event.phase == GesturePhase.Move) {
                model.panBy(event.panX, event.panY)
                if (event.scale > 0f) model.zoomBy(log2(event.scale), focusX(event.position, event.bounds), focusY(event.position, event.bounds, room))
            }
        }
        onScrollWheel(fingers = false) { event ->
            model.zoomBy(-event.deltaY / WHEEL_LEVEL, focusX(event.position, event.bounds), focusY(event.position, event.bounds, room))
        }
    }

    private fun focusX(position: Point, bounds: Rect): Float = position.x - bounds.x - bounds.width / 2f

    private fun focusY(position: Point, bounds: Rect, room: Float): Float = position.y - bounds.y - (bounds.height + room) / 2f

    private companion object {
        /** The page's top bar, which the weather's view draws over the map. */
        const val BAR = 56f

        /** How high the panel under the map is, and how wide the one beside it. */
        const val PANEL = 176f
        const val PANEL_WIDTH = 320f

        /** A window lower than this has the panel beside the map. */
        const val LOW = 480f

        const val DOT = 16f
        const val NAME_REACH = 160f
        const val WHEEL_LEVEL = 200f
    }
}

/** The way to the radar: a row of glass among the page's cards. */
internal fun Div.radarRow(open: () -> Unit) {
    val palette = theme.palette
    div {
        id("open-radar"); row(); itemsCenter(); gap(14.px); mx(12.px); mb(12.px); px(16.px); h(64.px); flexNone(); cursorPointer(); glass()
        role(Role.Button); label(RADAR_TITLE)
        active { bg(palette.surfacePressed) }
        onClick { open() }
        icon(RADAR_ICON) { size(24.px); flexNone(); stroke(1.6f); color(palette.text) }
        div {
            col(); flex1(); minW(0.px); gap(1.px)
            text(RADAR_TITLE) { size(16.px) }
            text("Where it rains in the next three hours") { size(13.px); color(palette.textMuted) }
        }
    }
}
