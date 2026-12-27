package dev.kpui.examples.apps.maps

import dev.kpui.*
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.Moving
import dev.kpui.examples.apps.WhatsNew
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.whatsNew
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sin

/** The maps app's accent: the green of a park on a printed map. */
private val mapsAccent = rgb(0x1F7A4D)

/** The blue of the dot that says "you are here". */
internal val hereBlue = rgb(0x2F6FED)

/** What shows where no tile has come yet: the grey of OpenStreetMap's land. */
private val ground = rgb(0xE6E4DF)

/** What shows where no tile has come yet in a dark theme: that grey as the dark map has it. */
private val darkGround = DarkMap.color(ground)

/**
 * The maps app's light and dark theme, starting in [mode]. In the dark one the map goes dark
 * too: its tiles through [DarkMap] where the platform can, else dimmed.
 */
fun mapsThemes(mode: ThemeMode = ThemeMode.System): Themes = AppThemes(
    light = Theme.light().withAccent(mapsAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0xF4F3EF), surface = Color.White, text = rgb(0x14181A)))
    },
    dark = Theme.dark().withAccent(rgb(0x58C48D), onAccent = rgb(0x04210F)).let {
        it.copy(palette = it.palette.copy(window = rgb(0x101213), surface = rgb(0x1E2123)))
    },
    mode = mode,
)

/**
 * The map's box: the window less the system's bars and the keyboard, which the app's surface
 * keeps clear. [windowSize] is all of the window, bars and all; on a phone that drawn edge to
 * edge it is taller than the map by both bars, and what is laid out by it slides under them.
 */
internal fun mapBox(): Size = contentSize()

/** The maps app's own icons, outlines on the 24 unit grid of [AppIcons]. */
internal object MapsIcons {
    const val Locate = "M12 8a4 4 0 1 0 0 8a4 4 0 0 0 0-8zM12 2v4M12 18v4M2 12h4M18 12h4"
    const val Facing = "M12 3l7 17l-7-4l-7 4z"
    const val Minus = "M5 12h14"
    const val Settings = "M4 7h10M18 7h2M4 17h2M10 17h10M16 4.5v5M8 14.5v5"
    const val Pin = "M12 21s-6.5-6.2-6.5-11.2a6.5 6.5 0 0 1 13 0C18.5 14.8 12 21 12 21zM12 7.5a2.3 2.3 0 1 0 0 4.6a2.3 2.3 0 0 0 0-4.6z"
    const val Work = "M4 8.5h16v11H4zM9 8.5V5h6v3.5M4 13h16M12 12v2"
    const val Recent = "M12 7v5l3 2M3.5 12a8.5 8.5 0 1 0 2.6-6.1M3.5 4.5v3.5h3.5"
    const val Outside = "M14 4h6v6M20 4l-9 9M10 6H5.5A1.5 1.5 0 0 0 4 7.5v11A1.5 1.5 0 0 0 5.5 20h11a1.5 1.5 0 0 0 1.5-1.5V14"
}

/**
 * The compass over a turned map: its needle shows where north is, and a tap turns the map back
 * to it ([MapsModel.north]). A view of its own, as [MapSurface] is: the needle turns with the
 * camera, which the buttons around it do not need to be rendered for.
 */
internal class MapCompass(val model: MapsModel) : View() {
    override fun render(): Element = div {
        val palette = theme.palette
        val bearing = model.camera.bearing
        id("map-north"); size(46.px); row(); center(); cursorPointer()
        drop(14f); bg(palette.surface); shadowMd()
        role(Role.Button); label("North up")
        active { bg(palette.surfacePressed) }
        onClick { model.north() }
        val needle = Div()
        needle.apply { size(26.px); rotate(-bearing) }
        add(needle)
        val north = rgb(0xD64533)
        val south = palette.textMuted
        needle.canvas({ size(26.px) }) {
            // A needle of two halves, the red one to the north.
            path(Path().moveTo(13f, 2f).lineTo(18f, 13f).lineTo(8f, 13f).close(), fill = north)
            path(Path().moveTo(13f, 24f).lineTo(18f, 13f).lineTo(8f, 13f).close(), fill = south)
        }
    }
}

/**
 * The wedge on the phone's dot that shows which way it points ([MapsModel.facing]). A view of
 * its own, so that a phone turned in the hand draws this and not the map anew.
 */
internal class HereWedge(val model: MapsModel) : View() {
    override fun render(): Element = div {
        size((REACH * 2).px)
        val facing = model.facing ?: return@div
        id("here-heading")
        val turn = facing * PI.toFloat() / 180f
        canvas({ size((REACH * 2).px) }) {
            // Clockwise from north, with y growing downwards.
            fun at(angle: Float, radius: Float) = (REACH + sin(angle) * radius) to (REACH - cos(angle) * radius)
            val (tipX, tipY) = at(turn, REACH - 1f)
            val (leftX, leftY) = at(turn - 0.7f, DOT + 1f)
            val (rightX, rightY) = at(turn + 0.7f, DOT + 1f)
            path(Path().moveTo(leftX, leftY).lineTo(tipX, tipY).lineTo(rightX, rightY).close(), fill = hereBlue.withAlpha(0.8f))
        }
    }

    companion object {
        /** The dot's radius. */
        const val DOT = 9f

        /** How far from the dot's middle the wedge reaches. */
        const val REACH = 22f
    }
}

/**
 * The phone's dot with its wedge, and around it how sure the phone is of its place. A view of
 * its own, so that the dot gliding over a map that stays where it is ([MapsModel.here]) draws
 * this and not the map anew. It stands on the map's middle, where the camera looks.
 */
internal class HereDot(val model: MapsModel) : View() {
    private val wedge = HereWedge(model)

    override fun render(): Element = div {
        absolute(); left(0.px); top(0.px); size(0.px)
        val fix = model.here ?: return@div
        val camera = model.camera
        val x = camera.offsetX(fix.point)
        val y = camera.offsetY(fix.point)
        val radius = (fix.accuracy / Mercator.metresPerPixel(fix.point.latitude, camera.zoom)).toFloat()
        // How sure the phone is, when that is more than the dot itself covers.
        if (radius > HereWedge.DOT) {
            div {
                id("here-accuracy"); absolute(); left((x - radius).px); top((y - radius).px); size((radius * 2).px)
                roundedFull(); bg(hereBlue.withAlpha(0.14f)); border(1.px, hereBlue.withAlpha(0.35f))
            }
        }
        // Which way it points: a wedge in front of the dot.
        div {
            absolute(); left((x - HereWedge.REACH).px); top((y - HereWedge.REACH).px); size((HereWedge.REACH * 2).px)
            child(wedge)
        }
        div {
            id("here"); absolute(); left((x - HereWedge.DOT).px); top((y - HereWedge.DOT).px); size((HereWedge.DOT * 2).px)
            roundedFull(); bg(hereBlue); border(3.px, Color.White); shadowMd()
            role(Role.Image); label("Your place")
        }
    }
}

/**
 * The map itself: the tiles under the camera, the phone's place and the marker of the place
 * shown. A view of its own, so that a drag, which moves the camera many times a second,
 * renders this and not the search and the buttons over it.
 */
internal class MapSurface(val model: MapsModel) : View() {
    // Where the pointer was at the last event of a drag, and whether it moved at all: a press
    // that never moved is a click, one that did must not become one.

    // Whether the drag turns the map instead of moving it.
    private var turns = false

    // Whether fingers move the map just now. The stops a screen reader finds on it wait until
    // it rests: whoever drags it sees it, and they are elements made anew for every frame.
    private var moving by state(false)

    private val dot = HereDot(model)

    override fun render(): Element = div {
        val accent = theme.palette.accent
        // The box is never larger than the window, and the tiles that the window's size asks
        // for beyond the box are the ones next to it.
        val size = mapBox()
        model.viewport(size.width, size.height)
        val camera = model.camera
        val tiles = model.tiles
        // Read so that tiles given another try are asked for again.
        model.retries
        val dark = theme.isDark
        // A map drawn here has its own colours, and its land is what shows before a tile comes.
        val palette = tiles?.palette(dark)
        id("map"); flex1(); relative(); overflowHidden(); bg(palette?.land ?: if (dark) darkGround else ground)
        // A group: what stands on it is read, the stops, the phone's place and the pin.
        role(Role.None); label("Map")
        gestures()
        // A turned map shows more of itself in the box's corners than the box is wide or high.
        val wide = camera.coveredWidth(size.width, size.height)
        val high = camera.coveredHeight(size.width, size.height)
        // Everything on the map is placed from the box's middle, where the camera looks. What
        // belongs to the ground is drawn with north up and turned as a whole around that
        // middle; fingers are not asked to turn with it (the camera does that sum), so the
        // layer takes no input of its own.
        div {
            id("map-ground"); absolute(); left(50.percent); top(50.percent); size(0.px)
            if (camera.bearing != 0f) rotate(-camera.bearing)
            if (tiles != null) {
                val placed = camera.tiles(wide, high, tiles.maxLevel)
                // After zooming in, the level left stays underneath, stretched, until the
                // closer tiles have come over it.
                val under = model.backdrop
                if (under != null && placed.isNotEmpty() && under < placed[0].tile.level) {
                    for (tile in camera.tiles(wide, high, tiles.maxLevel, of = under)) {
                        img(tiles.picture(tile.tile, dark, tile.width)) {
                            id("under-${tile.key}"); absolute(); left(tile.left.px); top(tile.top.px)
                            size(tile.width.px, tile.height.px); fit(ObjectFit.Fill)
                        }
                    }
                }
                // A turned map's tiles come without their streets' names, which are written
                // over them upright; the tiles of before lie under them until they are drawn.
                val bare = camera.bearing != 0f
                if (model.changing) {
                    for (tile in placed) {
                        img(tiles.picture(tile.tile, dark, tile.width, !bare)) {
                            id("was-${tile.key}"); absolute(); left(tile.left.px); top(tile.top.px)
                            size(tile.width.px, tile.height.px); fit(ObjectFit.Fill)
                        }
                    }
                }
                for (tile in placed) {
                    img(tiles.picture(tile.tile, dark, tile.width, bare)) {
                        id(if (bare) "tile-${tile.key}-bare" else "tile-${tile.key}"); absolute(); left(tile.left.px); top(tile.top.px)
                        size(tile.width.px, tile.height.px); fit(ObjectFit.Fill)
                    }
                }
                // Light tiles the platform cannot darken are dimmed, so that a dark theme is
                // not a bright map in a dark frame.
                if (dark && !tiles.darkens) {
                    div {
                        id("map-dim"); absolute(); left((-wide / 2).px); top((-high / 2).px)
                        size(wide.px, high.px); bg(Color.Black.withAlpha(DIM))
                    }
                }
            }
            (model.journey.route ?: model.directions.shown)?.let { routeOnMap(camera, wide, high, it) }
            model.departures.way?.let { wayOnMap(camera, wide, high, it) }
            // The wedge on the phone's dot points the way it points on the ground: up, on a map
            // that turns with it.
            child(dot)
        }
        // What is read and what stands on the ground stays upright on a turned map.
        div {
            absolute(); left(50.percent); top(50.percent); size(0.px)
            // The names a drawn map writes over its tiles; read so that new ones are written.
            model.names
            if (tiles != null && palette != null) {
                val names = tiles.names(camera, wide, high)
                val streets = if (camera.bearing != 0f) tiles.streetNames(camera, wide, high) else emptyList()
                if (names.isNotEmpty() || streets.isNotEmpty()) namesOnMap(camera, size.width, size.height, names, streets, palette)
            }
            if (tiles != null && !moving && model.canOpenStops) stopsOnMap(model, camera, size.width, size.height, tiles.names(camera, wide, high))
            savedOnMap(model, camera, size.width, size.height)
            model.place?.let { marker(camera, it, accent) }
        }
        // The scale moves out from under the directions' column or sheet, or the journey's.
        val journeying = model.journey.active
        val routing = model.directions.open
        val desk = DirectionsPanels.beside(size.width, size.height)
        scale(
            camera,
            left = if ((routing || journeying || model.place != null) && desk) DirectionsPanels.column(size.width) + 24f else 12f,
            bottom = when {
                desk -> 10f
                journeying -> JourneyPanels.shownSheet(size.height, model.journey.sheetOpen) + 10f
                routing && model.directions.editing == null -> DirectionsPanels.shownSheet(size.height, model.directions.collapsed) + 10f
                else -> 10f
            },
        )
    }

    // A pin: a round head on a short stem that stands on the place.
    private fun Div.marker(camera: MapCamera, place: MapPlace, accent: Color) {
        val x = camera.screenX(place.point)
        val y = camera.screenY(place.point)
        div { absolute(); left((x - 1.5f).px); top((y - STEM).px); size(3.px, STEM.px); bg(accent) }
        div {
            id("marker"); absolute(); left((x - HEAD / 2).px); top((y - STEM - HEAD + 2f).px); size(HEAD.px)
            roundedFull(); bg(accent); border(2.px, Color.White); shadowMd(); row(); center()
            role(Role.Image); label(place.name)
            div { size(8.px); roundedFull(); bg(Color.White) }
        }
    }

    // Places' names over the tiles, each with its middle on its point, or beside its mark. They
    // keep their size while two fingers zoom, and no tile's edge cuts them.
    // On a turned map the streets' names are written here as well, each along its street as it
    // now lies, and the way round that reads from the left.
    private fun Div.namesOnMap(
        camera: MapCamera,
        width: Float,
        height: Float,
        names: List<MapLabel>,
        streets: List<MapStreetName>,
        palette: MapPalette,
    ) {
        val box = Div()
        box.apply { id("map-names"); absolute(); left((-width / 2f).px); top((-height / 2f).px); size(width.px, height.px) }
        add(box)
        box.canvas({ size(width.px, height.px) }) {
            val world = Mercator.worldSize(camera.zoom)
            // The land's colour around the letters keeps a street's line from running through them.
            val halo = TextShadow(palette.land, blur = 2f)
            for (street in streets) {
                var dx = street.x - camera.x
                if (dx > 0.5) dx -= 1.0 else if (dx < -0.5) dx += 1.0
                val east = (dx * world).toFloat()
                val south = ((street.y - camera.y) * world).toFloat()
                val x = width / 2f + camera.screenX(east, south)
                val y = height / 2f + camera.screenY(east, south)
                if (x < -NAME_REACH || y < -NAME_REACH || x > width + NAME_REACH || y > height + NAME_REACH) continue
                // Between a quarter turn to the left and one to the right, never on its head.
                var angle = (street.angle - camera.bearing) % 360f
                if (angle > 180f) angle -= 360f else if (angle <= -180f) angle += 360f
                if (angle > 90f) angle -= 180f else if (angle <= -90f) angle += 180f
                val style = textStyle.copy(color = palette.streetText, fontSize = street.size, shadow = halo, lineHeight = null)
                val laid = layout(street.text, style)
                rotate(angle, Point(x, y)) { text(street.text, x - laid.width / 2f, y - laid.height / 2f, style) }
            }
            for (name in names) {
                var dx = name.x - camera.x
                if (dx > 0.5) dx -= 1.0 else if (dx < -0.5) dx += 1.0
                val east = (dx * world).toFloat()
                val south = ((name.y - camera.y) * world).toFloat()
                val x = width / 2f + camera.screenX(east, south)
                val y = height / 2f + camera.screenY(east, south)
                if (x < -NAME_REACH || y < -20f || x > width + NAME_REACH || y > height + 20f) continue
                val ink = when (name.kind) {
                    LabelKind.Water -> palette.waterText
                    LabelKind.Station, LabelKind.Stop -> palette.stationText
                    LabelKind.Park -> palette.parkText
                    LabelKind.Suburb, LabelKind.Village -> palette.textMuted
                    else -> palette.text
                }
                val weight = if (name.kind == LabelKind.City || name.kind == LabelKind.Country) FontWeight.Medium else FontWeight.Normal
                val style = textStyle.copy(color = ink, fontSize = name.size, fontWeight = weight, shadow = halo, lineHeight = null)
                val transit = name.transit
                if (transit != null) {
                    stopMark(transit, x, y, name.mark, palette.land)
                    for (index in name.others.indices) stopMark(name.others[index], x + (index + 1) * name.step, y, name.mark, palette.land)
                }
                if (!name.named) continue
                val laid = layout(name.text, style)
                if (transit != null) {
                    text(name.text, x + name.beside, y - laid.height / 2f, style)
                } else {
                    text(name.text, x - laid.width / 2f, y - laid.height / 2f, style)
                }
            }
        }
    }

    private fun Div.scale(camera: MapCamera, left: Float, bottom: Float) {
        val bar = ScaleBar.fitting(camera.center.latitude, camera.zoom)
        // Ink of the map's names, light on the dark map.
        val ink = if (theme.isDark) rgb(0xC9CDD0) else rgb(0x30363A)
        div {
            id("scale"); absolute(); left(left.px); bottom(bottom.px); col(); gap(2.px)
            text(bar.label) { size(11.px); color(ink) }
            div { h(4.px); w(bar.pixels.px); borderB(2.px); borderL(2.px); borderR(2.px); borderColor(ink) }
        }
    }

    private fun Div.gestures() {
        onMouseDown { model.press() }
        onDrag { drag ->
            when (drag.phase) {
                GesturePhase.Start -> {
                    // A mouse has no second finger to turn the map with: Ctrl makes its drag a
                    // turn, as on the maps of a browser.
                    turns = drag.modifiers.control && drag.pointer == PointerKind.Mouse
                    moving = true
                }
                GesturePhase.Move -> {
                    // A finger goes some way before its press is a drag. The first step leaves that
                    // out, or the map would hop by it.
                    val far = hypot(drag.movedX, drag.movedY)
                    val first = drag.pointer == PointerKind.Touch && drag.deltaX == drag.movedX && drag.deltaY == drag.movedY
                    val share = if (first && far > 0f) (1f - drag.window.touchSettings.slop / far).coerceAtLeast(0f) else 1f
                    if (turns) model.turnBy(drag.deltaX * share * TURN_PER_PIXEL) else model.panBy(drag.deltaX * share, drag.deltaY * share)
                }
                GesturePhase.End -> {
                    // Two fingers may have taken over, or the system: the pinch or nothing carries on.
                    if (turns) model.turnEnded() else if (!drag.cancelled) model.fling(drag.velocityX, drag.velocityY)
                    moving = false
                }
            }
        }
        onPinch { event ->
            when (event.phase) {
                GesturePhase.Start -> {
                    model.press()
                    moving = true
                }
                GesturePhase.Move -> {
                    val levels = if (event.scale > 0f) log2(event.scale) else 0f
                    model.pinchBy(event.panX, event.panY, levels, focusX(event.position, event.bounds), focusY(event.position, event.bounds), event.turn)
                }
                GesturePhase.End -> {
                    model.pinchEnded()
                    moving = false
                }
            }
        }
        // Only for wheels: as a scroll handler for fingers too, it made every swipe of one finger a
        // scroll, which zoomed the map instead of moving it. Fingers zoom with two of them.
        onScrollWheel(fingers = false) { event ->
            model.press()
            model.zoomBy(-event.deltaY / WHEEL_LEVEL, focusX(event.position, event.bounds), focusY(event.position, event.bounds))
            model.rest()
        }
        onDoubleTap { event -> closer(event) }
        onClick { event ->
            if (event.clickCount == 2 && event.pointer == PointerKind.Mouse) {
                closer(event)
            } else {
                // A tap on the map ends the search for now: its panel and the keyboard go. The
                // routes' sheet goes down to its header, so that the map shows past it.
                event.window.blur()
                val searched = model.searchOpen
                model.closeSearch()
                model.directions.collapse()
                if (model.journey.active) model.journey.lower()
                // On a saved place it opens that, on a stop it asks what leaves there, unless it was to put the search away.
                if (!searched) {
                    val x = focusX(event.position, event.bounds)
                    val y = focusY(event.position, event.bounds)
                    model.tapSaved(x, y) || model.tapStop(x, y)
                }
            }
        }
        onLongPress(::pin)
        onContextMenu(::pin)
    }

    // A point pressed on the map is an answer, so the typing ends first. A tap takes the focus
    // out of a field by itself, a finger that is held does not: a word the keyboard still has in
    // hand would arrive after the point, take it out of the field again and leave the suggestions
    // over the route.
    private fun pin(event: MouseEvent) {
        event.window.blur()
        model.dropPin(focusX(event.position, event.bounds), focusY(event.position, event.bounds))
    }

    private fun closer(event: MouseEvent) {
        model.zoomTo(model.camera.zoom.roundToInt() + 1f, focusX(event.position, event.bounds), focusY(event.position, event.bounds))
    }

    // Where a pointer is from the box's middle: the box comes with the event, since the view
    // may have moved since it was painted.
    private fun focusX(position: Point, bounds: Rect): Float = position.x - bounds.x - bounds.width / 2f

    private fun focusY(position: Point, bounds: Rect): Float = position.y - bounds.y - bounds.height / 2f

    private companion object {
        const val HEAD = 26f
        const val STEM = 12f

        // How dark light tiles are made in a dark theme where the platform cannot darken them.
        const val DIM = 0.55f

        // How much wheel makes one zoom level.
        const val WHEEL_LEVEL = 200f

        // How far a mouse that turns the map turns it, in degrees: a quarter for 225 pixels.
        const val TURN_PER_PIXEL = 0.4f

        // How far beside the box a name's point may lie for its letters to reach into it.
        const val NAME_REACH = 160f
    }
}

/**
 * The maps app (APPS-ROADMAP.md, W8): the map with a search field over it, buttons for the
 * phone's place and the zoom, a card for the place shown, and the line that says whose map it
 * is, which no card or panel ever covers.
 */
class MapsView(val model: MapsModel, val themes: Themes = mapsThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Maps")
    private val surface = MapSurface(model)
    private val searchFocus = FocusHandle()
    private val compass = MapCompass(model)
    private val panels = DirectionsPanels(model)
    private val travel = JourneyPanels(model, panels)

    // The place the card last showed: it stays on the card while the card fades away.
    private var carded: MapPlace? = null
    private var leaving: Job? = null

    // A finger threw the card away: it leaves downwards.
    private var cardThrown = false

    // A finger on the place's card: dragged down far enough, it takes the card away.
    private val cardDrag = SheetDrag()

    // What the card of a stop shows.
    private val board = DeparturesPanel(model, cardDrag, ::throwCard)

    // And what the search's panel last showed, for the same reason.
    private class Paneled(
        val typed: Boolean,
        val searching: Boolean,
        val note: String?,
        val places: PlaceChoice,
        val credit: String?,
    )

    private var paneled: Paneled? = null

    // What the settings' fields hold until "Use these" takes them.
    private var tileField by state(model.tileServer)
    private var searchField by state(model.searchServer)
    private var routeField by state(model.routeServer)

    // The question before the last places are forgotten.
    private var asking by state<Confirmation?>(null)

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        navHost(model.nav, back = ::back, takesBack = model.nav.canPop || model.closesOnBack) { screen ->
            when (screen) {
                MapsScreen.Map -> map()
                MapsScreen.Settings -> settings()
            }
        }
        confirmDialog(asking, onClose = { asking = null })
    }

    // -----------------------------------------------------------------------------------------
    // The map and what lies over it
    // -----------------------------------------------------------------------------------------

    // The field gives up the focus before what it belongs to closes: a word its keyboard still
    // composes would come in afterwards and open the panel again, and a tap into a field that
    // kept the focus would not.
    private fun back(): Boolean {
        searchFocus.blur()
        panels.leaveFields()
        return model.back()
    }

    private fun Div.map() = div {
        id("map-area"); relative(); flex1(); col(); minH(0.px); overflowHidden()
        child(surface)
        val journeying = model.journey.active
        val routing = model.directions.open && !journeying
        val open = model.place != null && !routing && !journeying
        val size = mapBox()
        val wide = DirectionsPanels.beside(size.width, size.height)
        // The buttons and the credit make room for the card or the routes' sheet instead of
        // lying under it.
        val lift = when {
            journeying -> travel.lift(size.width, size.height)
            routing -> panels.lift(size.width, size.height)
            open && !wide -> cardHeight(model.place, size.height)
            else -> 0f
        }
        // And they stay clear of what hangs from the top: on a short phone the zoom, which two
        // fingers do as well, gives way first.
        val above = when {
            wide && (routing || journeying) -> 0f
            journeying -> JourneyPanels.CARD + 12f
            routing -> panels.cardHeight + 12f
            else -> MapsModel.SEARCH_BAR
        }
        val room = size.height - lift - above
        div {
            absolute(); right(0.px); bottom(0.px); col(); itemsEnd(); gap(10.px); p(12.px)
            animate(lift, if (lift > 0f) CARD_IN else CARD_OUT) { t -> translate(0.px, (-t).px) }
            // The compass, while the map is turned, comes before the zoom on a short phone.
            val compass = if (model.turned) COMPASS_BUTTON else 0f
            buttons(zoom = room >= ALL_BUTTONS + compass, locate = room >= LOCATE_BUTTON)
            credit(narrow = size.width < NARROW)
        }
        if (journeying) {
            // The screen stays on while the journey's panels show (FEEDBACK 192).
            keepScreenOn()
            with(travel) { panels(size.width, size.height) }
        } else if (routing) {
            with(panels) { panels(size.width, size.height) }
        } else {
            model.cover(0f, 0f, 0f)
            placeCard(open, size)
            if (!open && !model.searchOpen) notices(size)
            searchPanel(size)
            searchBar(size)
        }
        savePlaceDialog(model)
    }

    // What a new version brings, and the move from the test build, under the search field.
    private fun Div.notices(map: Size) {
        if (WhatsNew.news == null && Moving.note == null && !Moving.offered) return
        div {
            absolute(); left(12.px); top(MapsModel.SEARCH_BAR.px); col(); gap(8.px)
            when {
                splitSearch(map) -> w(DirectionsPanels.half(map.width).px)
                DirectionsPanels.beside(map.width, map.height) -> w(SEARCH_WIDTH.px)
                else -> right(12.px)
            }
            whatsNew { shadowMd() }
            moving { shadowMd() }
        }
    }

    private fun Div.searchBar(map: Size) = div {
        val split = splitSearch(map)
        absolute(); left(12.px); top((if (split) 8f else 12f).px); row(); itemsCenter(); gap(8.px)
        when {
            split -> w(DirectionsPanels.half(map.width).px)
            DirectionsPanels.beside(map.width, map.height) -> w(SEARCH_WIDTH.px)
            else -> right(12.px)
        }
        textField(model.query, placeholder = "Search places", style = {
            id("search-field"); trackFocus(searchFocus); includeComposition(); flex1(); minW(0.px); h(48.px); px(18.px); roundedFull(); shadowMd()
            onSubmit { model.submit() }
            onFocusChange { focused -> if (focused) model.openSearch() }
        }) { model.type(it) }
        if (model.query.isNotEmpty()) roundButton("search-clear", AppIcons.Close, "Clear the search") { _ -> model.clearSearch() }
        roundButton("search-go", AppIcons.Search, "Search", filled = true, enabled = model.query.isNotBlank()) { event ->
            // The keyboard makes room for what the search finds.
            event.window.blur()
            model.submit()
        }
        if (split) return@div
        roundButton("directions-open", RouteIcons.Directions, "Directions") { event ->
            event.window.blur()
            model.directionsTo(null)
        }
        roundButton("settings", MapsIcons.Settings, "Map settings") { _ -> model.openSettings() }
    }

    // Whether the panel stands beside the field: under a keyboard on a phone held sideways there
    // is no row's room below it. What else is in the bar makes way.
    private fun splitSearch(map: Size): Boolean = model.searchOpen && DirectionsPanels.split(map.width, map.height)

    // The panel under the search field: the places that fit what is typed, those chosen before
    // first, or the last places while nothing is typed. It fades in and out; on its way out it shows what it showed and takes
    // no presses.
    private fun Div.searchPanel(map: Size) {
        val palette = theme.palette
        val typed = model.query.isNotBlank()
        val places = model.choiceFor(model.query, model.results.orEmpty())
        val note = model.searchNote
        val open = model.searchOpen && (model.searching || note != null || places.count > 0)
        if (open) paneled = Paneled(typed, model.searching, note, places, model.searchCredit)
        val shown = paneled ?: return
        val here = model.fix?.point
        val split = DirectionsPanels.split(map.width, map.height)
        // Whose answers these are, as their licence asks: below the places, or after them where every row counts.
        fun Div.credit() {
            if (shown.places.results.isEmpty() || shown.credit == null) return
            text(shown.credit) { px(16.px); py(8.px); size(11.px); color(palette.textMuted); borderT(1.px); borderColor(palette.border) }
        }
        div {
            id("search-panel"); absolute(); right(12.px); col()
            if (split) {
                top(8.px); w(DirectionsPanels.half(map.width).px); maxH((map.height - 8f).px)
            } else {
                left(12.px); top(68.px); maxH(60.percent)
                if (DirectionsPanels.beside(map.width, map.height)) right((map.width - 12f - SEARCH_WIDTH).px)
            }
            drop(16f); bg(palette.surface); shadowLg(); overflowHidden()
            animate(if (open) 1f else 0f, if (open) PANEL_IN else PANEL_OUT, from = 0f) { t -> opacity(t); translate(0.px, ((t - 1f) * 6f).px) }
            // The places come while one types: who does not see them hears how many there are.
            val count = shown.places.count
            if (open && shown.typed && count > 0) {
                div { id("search-count"); absolute(); left(0.px); top(0.px); size(1.px); liveRegion(); readAs(if (count == 1) "1 place" else "$count places") }
            }
            div {
                id("search-places"); col(); minH(0.px)
                if (open) overflowYScroll()
                for (saved in shown.places.saved) {
                    found("saved-place-${saved.place.key}", saved.place, saved.spoken(here), open) { savedPlaceRow(saved, here) }
                }
                if (!shown.typed && shown.places.recents.isNotEmpty()) div {
                    row(); itemsCenter(); justifyBetween(); pl(16.px); pr(8.px); pt(8.px)
                    text("Last places") { size(12.px); color(palette.textMuted) }
                    button("Clear", ButtonVariant.Ghost) {
                        if (open) {
                            id("recents-clear")
                            onClick { asking = Confirmation("Clear the last places?", "The places you looked at last are no longer offered here.", "Clear") { model.clearRecents() } }
                        }
                    }
                }
                // Keyed by the place, not by its row: an answer that comes while a finger is
                // down puts another place under it, which the finger did not mean.
                for (place in shown.places.recents) {
                    found("recent-${place.key}", place, place.spoken(here), open) { placeRow(place, here, recent = true) }
                }
                for (place in shown.places.results) {
                    found("result-${place.key}", place, place.spoken(here), open) { placeRow(place, here, recent = false) }
                }
                // With places to choose from, the next ones just take their place.
                val words = shown.note ?: if (shown.searching && shown.places.results.isEmpty()) "Searching..." else null
                if (words != null) {
                    div {
                        flexNone(); liveRegion()
                        text(words) { p(16.px); size(14.px); color(palette.textMuted) }
                    }
                }
                if (split) credit()
            }
            if (!split) credit()
        }
    }

    private fun Div.found(key: String, place: MapPlace, spoken: String, live: Boolean, content: Div.() -> Unit) = div {
        val palette = theme.palette
        row(); itemsCenter(); gap(12.px); px(16.px); py(10.px); flexNone()
        if (live) {
            id(key); cursorPointer()
            role(Role.Button); label(spoken)
            hover { bg(palette.surfacePressed.withAlpha(0.5f)) }
            active { bg(palette.surfacePressed) }
            onClick { event ->
                // The keyboard goes with the focus: the place's card shows where it was.
                event.window.blur()
                model.choose(place)
            }
        }
        content()
    }

    private fun Div.buttons(zoom: Boolean, locate: Boolean) = div {
        val palette = theme.palette
        col(); gap(10.px); itemsEnd()
        if (model.turned) child(compass)
        if (zoom) {
            div {
                col(); drop(14f); bg(palette.surface); shadowMd(); overflowHidden()
                mapButton("zoom-in", AppIcons.Plus, "Zoom in") { model.zoomStep(1) }
                div { h(1.px); bg(palette.border) }
                mapButton("zoom-out", MapsIcons.Minus, "Zoom out") { model.zoomStep(-1) }
            }
        }
        if (model.canLocate && locate) {
            val refused = model.location == PermissionState.DeniedForGood
            div {
                drop(14f); bg(palette.surface); shadowMd(); overflowHidden()
                val turns = model.following && model.canTurn && !model.journey.active
                mapButton(
                    "locate", if (model.headingUp) MapsIcons.Facing else MapsIcons.Locate,
                    when {
                        refused -> "Allow the location in the settings"
                        model.headingUp -> "North up"
                        turns -> "Turn the map with the phone"
                        else -> "Show my place"
                    },
                    tint = if (model.following) hereBlue else if (model.locating) palette.text else palette.textMuted,
                ) { model.locate() }
            }
        }
    }

    private fun Div.mapButton(key: String, path: String, name: String, tint: Color? = null, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); size(46.px); row(); center(); cursorPointer()
        role(Role.Button); label(name)
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        icon(path) { size(22.px); stroke(1.9f); color(tint ?: palette.text) }
    }

    private fun Div.roundButton(key: String, path: String, name: String, filled: Boolean = false, enabled: Boolean = true, onTap: (ClickEvent) -> Unit) = div {
        val palette = theme.palette
        id(key); size(48.px); flexNone(); row(); center(); roundedFull(); shadowMd()
        bg(if (filled && enabled) palette.accent else palette.surface)
        role(Role.Button); label(name)
        if (enabled) {
            cursorPointer()
            active { opacity(0.8f) }
            onClick { event -> onTap(event) }
        }
        icon(path) {
            size(22.px); stroke(1.9f)
            color(if (filled && enabled) theme.palette.onAccent else if (enabled) palette.text else palette.textMuted)
        }
    }

    // OpenStreetMap's credit, always in view; a tap opens the page on its licence. The tiles'
    // trouble, when there is any, stands beside it.
    // On a phone the line leaves the scale its room: it takes the shorter words there, and the
    // trouble stands above it.
    private fun Div.credit(narrow: Boolean) = div {
        val words = if (narrow) model.shortCredit else model.credit
        // The plates are of the map's own colours, light or dark, like the tiles they lie on.
        val dark = theme.isDark
        val plate = if (dark) DarkMap.color(Color.White).withAlpha(0.85f) else Color.White.withAlpha(0.85f)
        val ink = if (dark) rgb(0xC9CDD0) else rgb(0x30363A)
        val warning = if (dark) rgb(0xF0A08F) else rgb(0x8A1F11)
        if (narrow) { col(); itemsEnd(); gap(2.px) } else { row(); itemsCenter(); gap(6.px) }
        model.trouble?.let { trouble ->
            text(trouble) { size(11.px); color(warning); bg(plate); px(6.px); py(2.px); rounded(6.px) }
        }
        if (model.tiles == null) {
            text("No tile server set") { size(11.px); color(ink); bg(plate); px(6.px); py(2.px); rounded(6.px) }
        }
        div {
            id("credit"); px(6.px); py(2.px); rounded(6.px); bg(plate); cursorPointer()
            role(Role.Button); label(model.credit)
            onClick { model.openLicence() }
            text(words) { size(11.px); color(ink) }
        }
    }

    // The card of the place shown, along the bottom edge. It slides up and fades in, and out
    // again; on its way out it shows what it showed and takes no presses.
    private fun Div.placeCard(open: Boolean, map: Size) {
        val place = model.place ?: carded
        if (model.place != null) carded = model.place
        if (place == null) return
        if (!open && leaving == null) {
            // Once it has faded it goes altogether: a stop's list would still take the finger
            // from the map under it.
            leaving = launch {
                delay(CARD_OUT.toLong())
                leaving = null
                if (model.place == null) {
                    carded = null
                    notify()
                }
            }
        }
        val beside = DirectionsPanels.beside(map.width, map.height)
        val high = if (beside && showsDepartures(place)) MapsModel.stopCardBeside(map.height) else cardHeight(place, map.height)
        // The card slides on a box of its own: an animated translation moves an element's
        // children but not its own background (FEEDBACK.md, 186).
        div {
            absolute(); bottom(0.px); h(high.px); col()
            if (beside) { left(12.px); w(DirectionsPanels.column(map.width).px) } else { left(0.px); right(0.px) }
            animate(if (open) 1f else 0f, if (open) CARD_IN else CARD_OUT, from = 0f) { t -> opacity(t); translate(0.px, ((1f - t) * 24f).px) }
            // Under the finger at once; let go of short it comes back to where it rests, else it
            // goes on down as it fades.
            if (open) cardThrown = false
            val rest = if (cardThrown) high else cardDrag.pull.coerceAtLeast(0f)
            animate(rest, CARD_SPRING, held = cardDrag.dragging, velocity = cardDrag.speed) { y -> bottom((-y).px) }
            if (showsDepartures(place)) with(board) { card(place, open) } else placeCardBody(place, open)
        }
    }

    private fun showsDepartures(place: MapPlace?) = place?.kind == PlaceKind.Stop && model.routes != null

    private fun cardHeight(place: MapPlace?, mapHeight: Float) = if (showsDepartures(place)) MapsModel.stopCard(mapHeight) else CARD_HEIGHT

    private fun throwCard() {
        cardThrown = true
        model.closePlace()
    }

    private fun Div.placeCardBody(place: MapPlace, open: Boolean) {
        val palette = theme.palette
        div {
            id("place-card"); flex1(); col(); gap(4.px)
            p(16.px); pt(8.px); rounded(18.px, 18.px, 0.px, 0.px); bg(palette.surface); shadowLg()
            if (open) {
                cardDrag.dragZone(this) { pull, velocity ->
                    if (pull > CARD_HEIGHT * CARD_AWAY || velocity > SheetDrag.FLING) throwCard()
                }
            }
            // Its handle says that it can be dragged away.
            div { w(36.px); h(4.px); roundedFull(); selfCenter(); flexNone(); mb(4.px); bg(palette.borderStrong) }
            div {
                row(); itemsCenter(); gap(8.px)
                div {
                    flex1(); minW(0.px); liveRegion()
                    text(place.name) { size(18.px); weight(FontWeight.Medium); ellipsis(); role(Role.Heading) }
                }
                if (open) placeStar(model, place)
                if (open) placeClose(model)
            }
            val saved = model.savedPlaces.of(place)?.title?.takeIf { it != place.name }
            val detail = listOfNotNull(saved, place.detail.ifEmpty { null }).joinToString(" · ")
            if (detail.isNotEmpty()) text(detail) { size(13.px); color(palette.textMuted); ellipsis() }
            // A place with a name also says where it is; a pin's detail already does.
            if (place.kind == PlaceKind.Found || place.kind == PlaceKind.Stop) text(place.point.label()) { size(12.px); color(palette.textMuted) }
            div { flex1() }
            if (open) placeButtons(model, place)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Settings
    // -----------------------------------------------------------------------------------------

    private fun Div.settings() = div {
        val palette = theme.palette
        id("map-settings"); col(); flex1(); minH(0.px)
        div {
            row(); itemsCenter(); h(56.px); px(8.px); gap(4.px); flexNone()
            div {
                id("settings-back"); size(44.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
                role(Role.Button); label("Back")
                active { bg(palette.surfacePressed) }
                onClick { model.back() }
                icon(AppIcons.Back) { size(22.px); stroke(1.8f); color(palette.text) }
            }
            text("Map settings") { flex1(); size(20.px); weight(FontWeight.Medium); role(Role.Heading) }
            child(feedback)
        }
        div {
            col(); flex1(); minH(0.px); overflowYScroll(); px(16.px); pb(24.px); gap(18.px)
            val drawn = model.defaultTiles != MapDefaults.TILES
            section(
                "Map tiles",
                if (drawn) {
                    "Where the map comes from. The app draws it itself from vector tiles in the OpenMapTiles schema: the address of their TileJSON, or the tiles' own with {z}, {x} and {y} where the level, column and row go. An address of pictures (.png) shows those instead, with {r} where a server that has sharper ones wants @2x. Empty for no map."
                } else {
                    "The address the map's pictures come from, with {z}, {x} and {y} where the tile's level, column and row go, and {r} where a server that has sharper tiles wants @2x. Empty for no map."
                },
            ) {
                textField(tileField, placeholder = model.defaultTiles, style = { id("tiles-field"); label("Address of the map tiles"); w(100.percent) }) { tileField = it }
                if (tileField.isNotBlank() && !model.usableTiles(tileField)) {
                    text(if (drawn) "An address needs http(s):// and all of {z}, {x} and {y}, or none of them." else "An address needs http(s):// and all of {z}, {x} and {y}.") { size(12.px); color(palette.danger) }
                }
            }
            section("Search", "The address of a Nominatim server. It is asked when you send a search off with Enter. Empty for no search.") {
                textField(searchField, placeholder = MapDefaults.SEARCH, style = { id("search-server-field"); label("Address of the search server"); w(100.percent) }) { searchField = it }
                div {
                    row(); itemsCenter(); gap(12.px)
                    div {
                        col(); flex1(); minW(0.px); gap(2.px)
                        text("Suggest places while typing") { size(15.px) }
                        text("Sends what you type, and roughly where the map is, to the route server below.") { size(13.px); color(theme.palette.textMuted) }
                    }
                    switch(model.suggesting, style = { id("suggest-switch"); label("Suggest places while typing") }) { model.suggest(it) }
                }
            }
            section("Routes", "The address of a MOTIS route server, which finds ways by public transport, on foot, by bike and by car, and places while you type. The directions ask it for ways only when you choose the places, the way or the time. Empty for no directions.") {
                textField(routeField, placeholder = MapDefaults.ROUTES, style = { id("route-server-field"); label("Address of the route server"); w(100.percent) }) { routeField = it }
            }
            div {
                row(); gap(8.px); justifyEnd()
                button("Default servers") {
                    id("servers-reset")
                    onClick {
                        model.resetServers()
                        tileField = model.tileServer
                        searchField = model.searchServer
                        routeField = model.routeServer
                    }
                }
                val changed = tileField.trim() != model.tileServer || searchField.trim() != model.searchServer || routeField.trim() != model.routeServer
                button("Use these", ButtonVariant.Primary, enabled = changed && (tileField.isBlank() || model.usableTiles(tileField))) {
                    id("servers-use"); onClick { model.setServers(tileField, searchField, routeField) }
                }
            }
            section(
                "About the map",
                "The map is made by the people of OpenStreetMap and free to use under the Open Database License. " +
                    (if (model.tileServer == MapDefaults.VECTOR_TILES) "Its tiles come from OpenFreeMap, a free service run on donations, in the OpenMapTiles schema; the app draws them itself. " else "") +
                    "Tiles you have looked at are kept on this device, so that they are not fetched twice.",
            ) {
                div {
                    row(); gap(8.px); wrap()
                    button("Licence") { id("about-licence"); onClick { model.openLicence() } }
                    if (model.tileServer == MapDefaults.VECTOR_TILES) {
                        button("OpenFreeMap") { id("about-tiles"); onClick { model.openPage(MapDefaults.VECTOR_ABOUT) } }
                    }
                    button("Report a mistake on the map") { id("about-report"); onClick { model.reportMapIssue() } }
                }
            }
            section("About the routes", "Transitous, run by volunteers, finds the routes from the timetables that transport operators publish, and from OpenStreetMap for the walks. It is free for apps like this one, which are open source and sell nothing.") {
                div {
                    row(); gap(8.px); wrap()
                    button("Timetables' sources") { id("about-route-sources"); onClick { model.openPage(Transitous.SOURCES) } }
                    button("Donate to Transitous") { id("about-route-donate"); onClick { model.openPage(Transitous.DONATE) } }
                }
            }
        }
    }

    private fun Div.section(title: String, detail: String, content: Div.() -> Unit) = div {
        val palette = theme.palette
        col(); gap(8.px); p(16.px); drop(16f); bg(palette.surface)
        text(title) { size(16.px); weight(FontWeight.Medium); role(Role.Heading) }
        text(detail) { size(13.px); color(palette.textMuted) }
        content()
    }

    private companion object {
        const val CARD_HEIGHT = MapsModel.PLACE_CARD

        // How wide the search bar is where the map has room beside it.
        const val SEARCH_WIDTH = 456f

        // How much of its height the card is dragged down to go.
        const val CARD_AWAY = 0.35f

        // The height the column of buttons and the credit needs: with the zoom, and with the
        // crosshair alone; its padding and room to spare included.
        const val ALL_BUTTONS = 214f
        const val LOCATE_BUTTON = 110f
        const val COMPASS_BUTTON = 56f

        // Below this width the credit and the scale would meet on one line.
        const val NARROW = 480f

        // The card is a small sheet; the panel hangs from its field like a menu (docs/LOOK.md, Motion).
        const val CARD_IN = 200
        const val CARD_OUT = 150

        /** Takes the card back when a finger lets go of it, or on down. */
        val CARD_SPRING = Spring(270)
        const val PANEL_IN = 150
        const val PANEL_OUT = 100
    }
}

/** The button that closes a place's card. */
internal fun Div.placeClose(model: MapsModel) = div {
    val palette = theme.palette
    id("place-close"); size(36.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
    role(Role.Button); label("Close")
    active { bg(palette.surfacePressed) }
    onClick { model.closePlace() }
    icon(AppIcons.Close) { size(18.px); stroke(1.9f); color(palette.textMuted) }
}

/** What can be done with [place], along the bottom of its card. */
internal fun Div.placeButtons(model: MapsModel, place: MapPlace) = div {
    row(); justifyEnd(); gap(8.px); flexNone()
    if (model.canOpenElsewhere) {
        button("Open in another app") {
            id("place-elsewhere"); onClick { model.openElsewhere() }
        }
    }
    if (model.routes != null) {
        button("Directions", ButtonVariant.Primary) {
            id("place-directions"); onClick { model.directionsTo(place) }
        }
    }
}
