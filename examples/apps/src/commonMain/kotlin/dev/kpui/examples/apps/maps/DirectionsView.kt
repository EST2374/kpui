package dev.kpui.examples.apps.maps

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The directions' icons, outlines on the 24 unit grid of [AppIcons]. */
internal object RouteIcons {
    const val Directions = "M12 2.8 21.2 12 12 21.2 2.8 12zM9 14.5v-3.5h6M13 8.5l2.5 2.5-2.5 2.5"
    const val Swap = "M8 4v16M4.5 7.5 8 4l3.5 3.5M16 20V4M12.5 16.5 16 20l3.5-3.5"
    const val Transit = "M7 3.5h10a2 2 0 0 1 2 2V15a3 3 0 0 1-3 3H8a3 3 0 0 1-3-3V5.5a2 2 0 0 1 2-2zM5 10.5h14M8.5 21l2-3M15.5 21l-2-3M8.5 14.5h.01M15.5 14.5h.01"
    const val Underground = "M3.5 20.5V11.5a8.5 8.5 0 0 1 17 0v9M9.5 8.5h5a1.5 1.5 0 0 1 1.5 1.5v7H8v-7a1.5 1.5 0 0 1 1.5-1.5zM8 13h8M9 20.5l.8-3.5M15 20.5l-.8-3.5"
    const val Tram = "M8 7h8a2 2 0 0 1 2 2v7a2.5 2.5 0 0 1-2.5 2.5h-7A2.5 2.5 0 0 1 6 16V9a2 2 0 0 1 2-2zM8 3h8M12 3v4M6 12.5h12M12 15.5h.01M8 21.5l1.5-3M16 21.5l-1.5-3"
    const val Bus = "M6.5 4h11a2 2 0 0 1 2 2v11.5h-15V6a2 2 0 0 1 2-2zM4.5 11.5h15M7.5 17.5v2.5M16.5 17.5v2.5M8 14.5h.01M16 14.5h.01"
    const val Ferry = "M3.5 13.5h17l-3 6.5h-11zM6.5 13.5V9h11v4.5M12 9V4.5h2.5"
    const val Walk = "M13 3.2a1.6 1.6 0 1 1 0 3.2 1.6 1.6 0 0 1 0-3.2zM12 8.5l-2.5 5 3 2.5-1 5M12 8.5l2.5 3.5 3 1M12 8.5 8.5 10l-1 3M9.5 13.5 7 20.5"
    const val Bike = "M5.5 13.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7zM18.5 13.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7zM5.5 17l4-7.5h6l3 7.5M9.5 9.5 8 6.5H5.5M15.5 9.5 14 5.5h2.5M12 17l3.5-7.5"
    const val Car = "M4.5 16.5v-4l2-5.5h11l2 5.5v4zM4.5 16.5V19M19.5 16.5V19M4.5 12.5h15M7.5 14.5h.01M16.5 14.5h.01"
    const val Warning = "M12 4 21 19.5H3zM12 10v4.5M12 17h.01"
    const val Start = "M12 7a5 5 0 1 1 0 10 5 5 0 0 1 0-10z"
    const val Save = "M12 4v11M7.5 10.5 12 15l4.5-4.5M5 20h14"
    const val Saved = "M4.5 12.5l5 5L19.5 7"
    const val Refresh = "M19.5 12a7.5 7.5 0 1 1-2.2-5.3M19.5 3.5v4.2h-4.2"
    const val Go = "M12 3.5 19 20l-7-3.8L5 20z"
}

/** The icon for a way of travelling. */
internal fun TravelMode.icon(): String = when (this) {
    TravelMode.Transit -> RouteIcons.Transit
    TravelMode.Walk -> RouteIcons.Walk
    TravelMode.Bike -> RouteIcons.Bike
    TravelMode.Car -> RouteIcons.Car
}

/** The icon for a leg. */
internal fun LegMode.icon(): String = when (this) {
    LegMode.Walk -> RouteIcons.Walk
    LegMode.Bike -> RouteIcons.Bike
    LegMode.Car -> RouteIcons.Car
    LegMode.Subway -> RouteIcons.Underground
    LegMode.Tram -> RouteIcons.Tram
    LegMode.Bus, LegMode.Coach -> RouteIcons.Bus
    LegMode.Ferry -> RouteIcons.Ferry
    else -> RouteIcons.Transit
}

/** A line's badge: its kind's icon and its short name, in its own colours; [large] for a journey's card. */
internal fun Div.lineBadge(leg: RouteLeg, large: Boolean = false, widest: Float = if (large) LARGE_BADGE else BADGE) =
    lineBadge(leg.mode, leg.line, leg.color, leg.textColor, large, widest)

/**
 * The badge of [line], of the kind [mode], in [color] with type in [ink]. Some lines are called
 * "Hammersmith & City" or "IC 17106/7 Lubuszanin": a badge ends such a name in dots at
 * [widest] rather than take the room of the destination beside it.
 */
internal fun Div.lineBadge(
    mode: LegMode,
    line: String?,
    color: Color,
    ink: Color,
    large: Boolean = false,
    widest: Float = if (large) LARGE_BADGE else BADGE,
) = div {
    row(); itemsCenter(); flexNone(); gap(if (large) 5.px else 3.px); rounded(if (large) 8.px else 5.px); bg(color)
    maxW(widest.px); readAs(spokenLine(mode, line))
    if (large) {
        px(9.px); py(5.px)
    } else {
        px(6.px); py(2.px)
    }
    icon(mode.icon()) { size((if (large) 18 else 13).px); stroke(2f); flexNone(); color(ink) }
    text(line ?: mode.label) { size((if (large) 16 else 12).px); weight(FontWeight.Medium); minW(0.px); ellipsis(); color(ink) }
}

/** How tall the row of a saved route is, its "Undo" included: nothing below it moves. */
private const val SAVED_ROW = 68f

/** How many saved routes are offered at first while an end is typed. */
private const val FEW_SAVED = 3

/** The same for saved places: the saved routes and the last places stay in reach. */
private const val FEW_PLACES = 5

/** The widest a line's badge gets: on a phone's row the destination keeps as much again. */
private const val BADGE = 132f

/** The same for the badge beside a journey's headline. */
private const val LARGE_BADGE = 150f

/** In a route's details, the one place that says a line's name in full if it can. */
private const val DETAIL_BADGE = 168f

// -------------------------------------------------------------------------------------------------
// The route on the map
// -------------------------------------------------------------------------------------------------

/**
 * Draws [route] over the map's tiles, placed from the box's middle as everything on the map is:
 * a line per leg in the line's colour on a white casing, walks as dots, the stops where one
 * changes as rings, the start as a ring and the end as a filled dot. The view puts the place's
 * marker over the end anyway when there is one.
 */
internal fun Div.routeOnMap(camera: MapCamera, width: Float, height: Float, route: Itinerary) {
    val box = Div()
    box.apply { id("route"); absolute(); left((-width / 2f).px); top((-height / 2f).px); size(width.px, height.px); role(Role.Image); label("Route") }
    add(box)
    box.canvas({ size(width.px, height.px) }) {
        val world = Mercator.worldSize(camera.zoom)
        val middleX = width / 2f
        val middleY = height / 2f
        // Casings first, so that a leg's white edge never covers the leg before it.
        for (pass in 0..1) {
            for (leg in route.legs) {
                if (leg.mode == LegMode.Walk) continue
                val line = linePath(leg.mercatorX, leg.mercatorY, camera, world, middleX, middleY) ?: continue
                if (pass == 0) path(line, stroke = Color.White, strokeWidth = 9f) else path(line, stroke = leg.color, strokeWidth = 5.5f)
            }
        }
        for (leg in route.legs) {
            if (leg.mode == LegMode.Walk) walkDots(this, leg, camera, world, middleX, middleY)
        }
        // Where a ride starts and ends: rings in the line's colour.
        for (leg in route.legs) {
            if (!leg.mode.transit) continue
            for (stop in listOf(leg.from, leg.to)) {
                val x = middleX + camera.offsetX(stop.point)
                val y = middleY + camera.offsetY(stop.point)
                quad(Rect(x - 6f, y - 6f, 12f, 12f), Color.White, radius = 6f, borderWidth = 3f, borderColor = leg.color)
            }
        }
        val first = route.legs.first().from.point
        val last = route.legs.last().to.point
        val sx = middleX + camera.offsetX(first)
        val sy = middleY + camera.offsetY(first)
        quad(Rect(sx - 8f, sy - 8f, 16f, 16f), Color.White, radius = 8f, borderWidth = 4f, borderColor = rgb(0x30363A))
        val ex = middleX + camera.offsetX(last)
        val ey = middleY + camera.offsetY(last)
        quad(Rect(ex - 8f, ey - 8f, 16f, 16f), rgb(0x30363A), radius = 8f, borderWidth = 3f, borderColor = Color.White)
    }
}

/**
 * The line through [xs] and [ys], points of the projection's square, in the canvas's pixels.
 * Points closer than a pixel to the last one are left out, so a train's thousands of points
 * cost little when the map is far out.
 */
internal fun linePath(xs: DoubleArray, ys: DoubleArray, camera: MapCamera, world: Double, middleX: Float, middleY: Float): Path? {
    if (xs.size < 2) return null
    val path = Path()
    var lastX = 0f
    var lastY = 0f
    for (i in xs.indices) {
        var dx = xs[i] - camera.x
        if (dx > 0.5) dx -= 1.0 else if (dx < -0.5) dx += 1.0
        val x = middleX + (dx * world).toFloat()
        val y = middleY + ((ys[i] - camera.y) * world).toFloat()
        if (i == 0) {
            path.moveTo(x, y)
        } else if (i == xs.size - 1 || hypot(x - lastX, y - lastY) >= 1.2f) {
            path.lineTo(x, y)
        } else {
            continue
        }
        lastX = x
        lastY = y
    }
    return path
}

// A walk as a row of dots, one every few pixels along its way. Only the dots inside the canvas
// are made: close in, a walk is many thousands of pixels long, and one with an end far outside
// the map (a route's server and a kept route can say anything) had so many that the app ran out
// of memory before the frame was drawn.
private fun walkDots(scope: PaintScope, leg: RouteLeg, camera: MapCamera, world: Double, middleX: Float, middleY: Float) {
    val xs = leg.mercatorX
    val ys = leg.mercatorY
    if (xs.isEmpty()) return
    val ink = LegMode.Walk.color
    // The canvas with room for a dot whose middle is just outside.
    val right = middleX * 2f + DOT * 2f
    val bottom = middleY * 2f + DOT * 2f
    var carry = 0f
    var px = middleX + ((xs[0] - camera.x) * world).toFloat()
    var py = middleY + ((ys[0] - camera.y) * world).toFloat()
    if (px >= -DOT * 2f && px <= right && py >= -DOT * 2f && py <= bottom) {
        scope.quad(Rect(px - DOT, py - DOT, DOT * 2f, DOT * 2f), ink, radius = DOT, borderWidth = 1f, borderColor = Color.White)
    }
    for (i in 1 until xs.size) {
        val x = middleX + ((xs[i] - camera.x) * world).toFloat()
        val y = middleY + ((ys[i] - camera.y) * world).toFloat()
        val dx = x.toDouble() - px
        val dy = y.toDouble() - py
        val length = hypot(dx, dy)
        // A point that is nowhere has no way to it; the dots begin again after it.
        if (!length.isFinite()) {
            carry = 0f
            px = x
            py = y
            continue
        }
        // The part of this piece inside the canvas, from 0 at its start to 1 at its end.
        var from = 0.0
        var to = 1.0
        if (dx == 0.0) {
            if (px < -DOT * 2f || px > right) to = -1.0
        } else {
            val a = (-DOT * 2f - px) / dx
            val b = (right - px) / dx
            from = max(from, min(a, b))
            to = min(to, max(a, b))
        }
        if (dy == 0.0) {
            if (py < -DOT * 2f || py > bottom) to = -1.0
        } else {
            val a = (-DOT * 2f - py) / dy
            val b = (bottom - py) / dy
            from = max(from, min(a, b))
            to = min(to, max(a, b))
        }
        if (from <= to) {
            // The dots before the canvas are counted, not made. From there on in doubles: a piece
            // that began a world away has its dots millions of pixels along, where a float is
            // several pixels coarse.
            val first = (DOT_GAP - carry).toDouble()
            var along = first + floor(max(0.0, (from * length - first) / DOT_GAP)) * DOT_GAP
            var dots = ((to * length - along) / DOT_GAP).toInt() + 2
            while (along <= length && dots-- > 0) {
                val t = along / length
                val dotX = (px + dx * t).toFloat()
                val dotY = (py + dy * t).toFloat()
                scope.quad(Rect(dotX - DOT, dotY - DOT, DOT * 2f, DOT * 2f), ink, radius = DOT, borderWidth = 1f, borderColor = Color.White)
                along += DOT_GAP
            }
        }
        carry = ((carry + length) % DOT_GAP).toFloat()
        px = x
        py = y
    }
}

private const val DOT = 3f
private const val DOT_GAP = 10f

// -------------------------------------------------------------------------------------------------
// The panels
// -------------------------------------------------------------------------------------------------

/**
 * The directions over the map: a card with the two ends, how and when at the top, the ways
 * found in a sheet along the bottom (on a phone), or both in one column on the left (in a
 * window wider than [WIDE]). Tells the model what they cover, so that a route is fitted into
 * the rest of the map.
 */
internal class DirectionsPanels(val model: MapsModel) : Entity() {
    private val directions get() = model.directions

    // The sheet along the bottom on a phone, a view of its own: while a finger drags it, it
    // renders again and the rest of the directions does not.
    private val drag = SheetDrag()
    private val sheet = RoutesSheet()

    /** How tall the card with the ends is: about, until it was laid out. */
    var cardHeight by state(TOP_CARD)
        private set

    // Whether every saved route is listed under an empty field, not only the newest.
    private var allSaved by state(false)

    // And whether every saved place is.
    private var allPlaces by state(false)

    private val fromFocus = FocusHandle()
    private val toFocus = FocusHandle()

    /** Ends the typing in the two ends' fields: what a keyboard still composes there arrives now, before what comes next. */
    fun leaveFields() {
        fromFocus.blur()
        toFocus.blur()
    }

    /** How far the map's buttons move up, out of the sheet's way. */
    fun lift(width: Float, height: Float): Float =
        if (beside(width, height) || directions.editing != null) 0f else shownSheet(height, directions.collapsed)

    fun Div.panels(width: Float, height: Float) {
        if (beside(width, height)) {
            val low = low(width, height)
            val split = directions.editing != null && split(width, height)
            if (!split) model.cover(column(width) + 24f, 0f, 0f, BUTTONS)
            div {
                id("directions"); absolute(); left(12.px); top((if (split) 8f else 12f).px)
                animate(1f, PANEL_IN, from = 0f) { t -> opacity(t); translate(((t - 1f) * 16f).px, 0.px) }
                // Side by side under a keyboard: the field being typed in, and what it finds.
                if (split) { row(); itemsStart(); right(12.px); bottom(0.px); gap(12.px) } else { col(); bottom(12.px); w(column(width).px); gap(10.px) }
                // On a low map a route's steps have the whole column: its header leads back.
                if (!low || directions.editing != null || directions.chosen == null) endsCard(low, split)
                div {
                    col(); minH(0.px); drop(16f); bg(theme.palette.surface); shadowLg(); overflowHidden()
                    if (split) { w(half(width).px); maxH(100.percent) } else flex1()
                    if (directions.editing != null) suggestions(hint = !split) else routes(low)
                }
            }
        } else {
            // The credit's plate lies on the sheet's edge, the buttons along the right.
            model.cover(0f, cardHeight + 12f, shownSheet(height, directions.collapsed) + CREDIT, BUTTONS)
            div {
                id("directions"); absolute(); left(12.px); right(12.px); top(12.px); col(); gap(8.px)
                animate(1f, PANEL_IN, from = 0f) { t -> opacity(t); translate(0.px, ((t - 1f) * 12f).px) }
                endsCard()
                if (directions.editing != null) {
                    div {
                        col(); maxH((height - cardHeight - 40f).coerceAtLeast(120f).px); drop(16f); bg(theme.palette.surface); shadowLg(); overflowHidden()
                        suggestions()
                    }
                }
            }
            if (directions.editing == null) child(sheet)
        }
        timeDialog()
    }

    // ---- the two ends, how and when ----

    // On a [low] map how and when are asked for in the list below; when it is [split], only the
    // field being typed in is there. The others keep their place, so that this one keeps the focus.
    private fun Div.endsCard(low: Boolean = false, split: Boolean = false) = div {
        val palette = theme.palette
        id("route-ends"); col(); gap(8.px); p(10.px); if (split) w(half(mapBox().width).px); drop(16f); bg(palette.surface); shadowMd(); flexNone()
        onSizeChange { cardHeight = it.height }
        div {
            row(); itemsCenter(); gap(4.px)
            iconTap("directions-close", AppIcons.Back, "Close the directions") { directions.close() }
            div {
                col(); flex1(); minW(0.px); if (!split) gap(6.px)
                endField(RouteEnd.From, shown = !split || directions.editing == RouteEnd.From)
                endField(RouteEnd.To, shown = !split || directions.editing == RouteEnd.To)
            }
            if (!split) iconTap("route-swap", RouteIcons.Swap, "Swap start and destination") { directions.swap() }
        }
        if (!low) howAndWhen(low = false)
    }

    // The way of travelling and the time.
    private fun Div.howAndWhen(low: Boolean) {
        div {
            row(); itemsCenter()
            if (low) { wrap(); gap(5.px) } else gap(6.px)
            for (mode in TravelMode.entries) {
                chip(mode.label, selected = mode == directions.travel, icon = mode.icon()) {
                    id("travel-${mode.name.lowercase()}"); onClick { directions.chooseTravel(mode) }
                }
            }
        }
        div {
            row(); itemsCenter(); gap(8.px)
            button(directions.timeLabel, ButtonVariant.Ghost) {
                id("route-time"); onClick { directions.openTime() }
            }
        }
    }

    private fun Div.endField(end: RouteEnd, shown: Boolean) {
        val palette = theme.palette
        val start = end == RouteEnd.From
        val empty = directions.unnamed(end)?.name ?: if (start) "Choose start" else "Choose destination"
        div {
            row(); itemsCenter(); gap(8.px)
            if (!shown) { h(0.px); overflowHidden() }
            // A ring for the start, a dot for the end, as on the map.
            div {
                size(12.px); flexNone(); roundedFull()
                if (start) border(3.px, palette.textMuted) else bg(palette.text)
            }
            textField(directions.words(end), placeholder = empty, style = {
                id(if (start) "route-from" else "route-to"); trackFocus(if (start) fromFocus else toFocus); includeComposition(); flex1(); minW(0.px); h(42.px); px(12.px)
                onSubmit { directions.submit(end) }
                onFocusChange { focused -> if (focused) directions.edit(end) }
            }) { directions.type(end, it) }
        }
    }

    // ---- suggestions for the field being typed in ----

    private fun Div.suggestions(hint: Boolean = true) = div {
        val palette = theme.palette
        val end = directions.editing ?: return@div
        // As tall as what it offers, up to the box it is in: on a phone that box is as tall as its content.
        id("route-suggestions"); col(); minH(0.px); overflowYScroll(); py(4.px)
        if (model.canLocate) {
            suggestion("suggest-here", "Your location", { directions.useHere(end) }) {
                icon(MapsIcons.Locate) { size(20.px); stroke(1.7f); color(palette.textMuted); flexNone() }
                rowWords("Your location", "Where the phone is")
            }
        }
        // As in the map's search: what fits the words, the places chosen before first.
        val typed = directions.typed(end)
        val places = model.choiceFor(typed, directions.results.orEmpty())
        val results = places.results
        val note = directions.searchNote
        val here = model.fix?.point
        val few = if (typed.isEmpty() && !allPlaces) places.saved.take(FEW_PLACES) else places.saved
        for (saved in few) {
            suggestion("suggest-saved-${saved.place.key}", saved.spoken(here), { directions.pick(end, saved.place) }) { savedPlaceRow(saved, here) }
        }
        if (few.size < places.saved.size) {
            button("Show all ${places.saved.size} places", ButtonVariant.Ghost) { id("places-all"); selfStart(); ml(8.px); flexNone(); onClick { allPlaces = true } }
        }
        if (typed.isEmpty()) savedRoutes(if (allSaved) SavedRoutes.MOST else FEW_SAVED)
        if (typed.isEmpty() && hint) {
            text("Type a place, or press and hold the map.") { px(16.px); py(8.px); size(12.px); color(palette.textMuted) }
        }
        for (place in places.recents) {
            suggestion("suggest-recent-${place.key}", place.spoken(here), { directions.pick(end, place) }) { placeRow(place, here, recent = true) }
        }
        for (place in results) {
            suggestion("suggest-${place.key}", place.spoken(here), { directions.pick(end, place) }) { placeRow(place, here, recent = false) }
        }
        if (note != null) {
            text(note) { p(16.px); size(14.px); color(palette.textMuted) }
        } else if (directions.searching && results.isEmpty()) {
            text("Searching...") { p(16.px); size(14.px); color(palette.textMuted) }
        }
        if (results.isNotEmpty()) {
            directions.searchCredit?.let { credit ->
                text(credit) { px(16.px); py(8.px); size(11.px); color(palette.textMuted); borderT(1.px); borderColor(palette.border) }
            }
        }
    }

    private fun Div.suggestion(key: String, spoken: String, onTap: () -> Unit, content: Div.() -> Unit) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(12.px); px(16.px); py(10.px); flexNone(); cursorPointer()
        role(Role.Button); label(spoken)
        hover { bg(palette.surfacePressed.withAlpha(0.5f)) }
        active { bg(palette.surfacePressed) }
        onClick { event ->
            event.window.blur()
            onTap()
        }
        content()
    }

    // ---- routes saved for where there is no connection ----

    // At most [most] of them: the places chosen before are wanted more often.
    private fun Div.savedRoutes(most: Int = SavedRoutes.MOST) {
        val routes = model.savedRoutes.list
        if (routes.isEmpty()) return
        val palette = theme.palette
        text("Saved routes") { px(16.px); pt(8.px); pb(2.px); size(12.px); weight(FontWeight.Medium); color(palette.textMuted); role(Role.Heading) }
        for (route in routes.take(most)) savedRow(route)
        if (routes.size > most) button("Show all ${routes.size}", ButtonVariant.Ghost) { id("saved-all"); selfStart(); ml(8.px); flexNone(); onClick { allSaved = true } }
    }

    private fun Div.savedRow(route: SavedRoute) {
        val palette = theme.palette
        val origin = "from ${route.origin ?: "where you were"}"
        if (route.id == model.savedRoutes.removed) {
            div {
                id("saved-${route.id}"); row(); itemsCenter(); gap(12.px); pl(16.px); pr(8.px); minH(SAVED_ROW.px); flexNone(); liveRegion()
                text("Removed the route to ${route.destination}") { flex1(); minW(0.px); ellipsis(); size(14.px); color(palette.textMuted) }
                button("Undo", ButtonVariant.Ghost) { id("saved-undo"); flexNone(); onClick { model.savedRoutes.undo() } }
            }
            return
        }
        val time = "${directions.clockTime(route.start)} – ${directions.clockTime(route.end)}"
        val day = directions.dayOf(route.start)
        val detail = if (route.direct) "${route.lines} · ${Directions.duration(route.end - route.start)}" else "$day, $time · ${route.lines}"
        val aloud = if (route.direct) spoken(route.lines, Directions.duration(route.end - route.start)) else {
            spoken("$day from ${directions.clockTime(route.start)} to ${directions.clockTime(route.end)}", route.lines)
        }
        div {
            row(); itemsCenter(); pr(4.px); flexNone()
            div {
                id("saved-${route.id}"); row(); itemsCenter(); gap(12.px); pl(16.px); minH(SAVED_ROW.px); flex1(); minW(0.px); cursorPointer()
                role(Role.Button); label(spoken("Saved route to ${route.destination}", origin, aloud))
                hover { bg(palette.surfacePressed.withAlpha(0.5f)) }
                active { bg(palette.surfacePressed) }
                onClick { event ->
                    event.window.blur()
                    directions.openSaved(route.id)
                }
                icon(RouteIcons.Directions) { size(20.px); stroke(1.7f); color(palette.textMuted); flexNone() }
                div {
                    col(); flex1(); minW(0.px)
                    text(route.destination) { size(15.px); ellipsis() }
                    text(origin) { size(12.px); ellipsis(); color(palette.textMuted) }
                    text(detail) { size(12.px); ellipsis(); color(palette.textMuted) }
                }
            }
            iconTap("saved-remove-${route.id}", AppIcons.Close, "Remove the saved route to ${route.destination}") { model.savedRoutes.remove(route.id) }
        }
    }

    // What the times of a saved route are worth: as old as they are until the server answered.
    private fun Div.savedNote(savedAt: Long) = div {
        val palette = theme.palette
        val note = directions.savedNote
        val over = directions.savedIsOver
        id("route-saved-note"); row(); itemsCenter(); gap(10.px); flexNone(); pl(16.px); pr(8.px); minH(52.px); borderB(1.px); borderColor(palette.border)
        div {
            col(); flex1(); minW(0.px); liveRegion()
            text(note ?: "Asking how it runs now...") { size(13.px); ellipsis(); color(if (note != null && !over) palette.danger else palette.text) }
            text("Times as of ${directions.momentOf(savedAt)}") { size(12.px); ellipsis(); color(palette.textMuted) }
        }
        when {
            over -> button("Look for new ones", ButtonVariant.Ghost) { id("route-look-anew"); flexNone(); onClick { directions.lookAnew() } }
            !directions.checking -> button("Try again", ButtonVariant.Ghost) { id("route-check"); flexNone(); onClick { directions.check() } }
        }
    }

    // ---- the ways found ----

    // On a [low] map the list has no header, which the card above makes up for, and begins with how and when.
    private fun Div.routes(low: Boolean) {
        val chosen = directions.chosen?.let(directions.options::getOrNull)
        div { h(6.px); flexNone() }
        if (chosen != null) {
            detailsHeader(chosen)
            details(chosen)
        } else {
            if (!low) listHeader()
            list(low)
        }
    }

    /**
     * The routes' sheet on a phone, along the bottom: dragged by its handle and header, it goes
     * down to its header ([Directions.collapsed]) and no further, so that a drag never throws a
     * route away: only the cross and back close the directions. Pulled on below its header it
     * gives a little and comes back; a tap on the header or a drag up brings it up again. It
     * moves by translation, so that the list inside keeps its layout while it does.
     */
    private inner class RoutesSheet : View() {
        override fun render(): Element = div {
            val height = mapBox().height
            val full = sheetHeight(height)
            val rest = if (directions.collapsed) full - PEEK else 0f
            val offset = sheetOffset(full, rest + drag.pull)
            absolute(); left(0.px); right(0.px); bottom(0.px); h(full.px); col()
            // Under the finger at once; glides to where it was let go, and slides up when it
            // appears. On a box with nothing of its own to paint: an animated translation moves
            // an element's children but not its own background (FEEDBACK.md, 186).
            animate(offset, SNAP, held = drag.dragging, velocity = drag.speed, from = offset + 24f) { y -> translate(0.px, y.px) }
            animate(1f, PANEL_IN, from = 0f) { t -> opacity(t) }
            div { sheet(full, rest) }
        }

        private fun Div.sheet(full: Float, rest: Float) {
            val palette = theme.palette
            val collapsed = directions.collapsed
            id("routes-sheet"); flex1(); minH(0.px); col()
            rounded(18.px, 18.px, 0.px, 0.px); bg(palette.surface); shadowLg(); overflowHidden()
            val chosen = directions.chosen?.let(directions.options::getOrNull)
            div {
                id("routes-sheet-top"); col(); flexNone()
                val words = if (chosen != null) {
                    spoken("Route from ${directions.clockTime(chosen.start)} to ${directions.clockTime(chosen.end)}", Directions.duration(chosen.duration), if (chosen.direct) null else chosen.spokenChanges())
                } else {
                    listTitle
                }
                role(Role.Button); label(if (collapsed) spoken(words, "show") else words)
                // How many were found is said when they are there: the search takes a while.
                if (chosen == null) liveRegion()
                drag.dragZone(this) { pull, velocity ->
                    // Below its header the sheet gives only a little, whatever the finger's speed.
                    if (rest + pull > full - PEEK) drag.stand()
                    letGo(full, rest + pull, velocity)
                }
                onClick { if (!drag.wasDrag && directions.collapsed) directions.expand() }
                div { w(36.px); h(4.px); roundedFull(); selfCenter(); flexNone(); mt(8.px); mb(2.px); bg(palette.borderStrong) }
                if (chosen != null) detailsHeader(chosen) else listHeader()
            }
            if (chosen != null) details(chosen) else list()
        }

        // Where the finger let the sheet go, [at] pixels below its top: up, or down to its
        // header. A flick goes the way it went; else the nearer of the two. However far down
        // and however fast, the header stays: the route on the map is not a drag's to discard.
        private fun letGo(full: Float, at: Float, velocity: Float) {
            when {
                velocity > SheetDrag.FLING -> directions.collapse()
                velocity < -SheetDrag.FLING -> directions.expand()
                at > (full - PEEK) / 2f -> directions.collapse()
                else -> directions.expand()
            }
        }
    }

    private val listTitle: String
        get() = when (val count = directions.options.size) {
            0 -> "Routes"
            1 -> "1 route"
            else -> "$count routes"
        }

    // The list's header: what it is, and the way out of the directions.
    private fun Div.listHeader() = div {
        val palette = theme.palette
        row(); itemsCenter(); gap(4.px); pl(16.px); pr(6.px); pb(6.px); flexNone(); borderB(1.px); borderColor(palette.border)
        text(listTitle) { flex1(); size(16.px); weight(FontWeight.Medium) }
        closeButton()
    }

    private fun Div.closeButton() {
        iconTap("routes-close", AppIcons.Close, "Close the directions") { if (!drag.wasDrag) directions.close() }
    }

    private fun Div.list(low: Boolean = false) = div {
        val palette = theme.palette
        id("route-list"); col(); flex1(); minH(0.px); overflowYScroll()
        if (low) div { col(); flexNone(); gap(4.px); px(6.px); pt(4.px); howAndWhen(low = true) }
        model.journey.left?.let { leftJourney(it) }
        val note = directions.note
        val kept = directions.keptAt
        when {
            directions.from == null || directions.to == null -> message("Choose where to start and where to go.")
            directions.placeRefused -> placeRefused()
            directions.waiting ->
                message(if (directions.waitingLong) "The phone still does not know where it is. Is its location switched on?" else "Waiting for the phone to say where it is...")
            directions.planning && directions.plan == null -> message("Looking for routes...")
        }
        if (note != null) {
            div {
                id("route-note"); liveRegion(); px(16.px); py(12.px); col(); gap(2.px)
                text(note) { size(14.px); color(if (kept != null || directions.plan == null) palette.danger else palette.textMuted) }
                if (kept != null) text("Showing the routes found at ${directions.momentOf(kept)}.") { size(12.px); color(palette.textMuted) }
            }
        }
        if (directions.planning && directions.plan != null) text("Looking for routes...") { px(16.px); pt(10.px); size(12.px); color(palette.textMuted) }
        // Both in one row above the list, so that a phone's short sheet shows them without scrolling.
        if (directions.canPageEarlier || directions.canPageLater) {
            div {
                row(); justifyBetween(); px(8.px); py(2.px); flexNone(); borderB(1.px); borderColor(palette.border)
                if (directions.canPageEarlier) pageButton("route-earlier", "‹ Earlier", RouteEnd.From) { directions.earlier() } else div {}
                if (directions.canPageLater) pageButton("route-later", "Later ›", RouteEnd.To) { directions.later() }
            }
        }
        for ((index, route) in directions.options.withIndex()) routeRow(index, route)
        // Without an answer, what was saved for just that.
        if (note != null && directions.options.isEmpty()) savedRoutes()
        if (directions.options.isNotEmpty()) credit()
    }

    // The journey back was pressed on, to be gone on with instead of choosing another route.
    private fun Div.leftJourney(left: LeftJourney) = div {
        val palette = theme.palette
        id("journey-left"); row(); itemsCenter(); gap(10.px); pl(16.px); pr(8.px); py(8.px); flexNone()
        bg(palette.accent.withAlpha(0.1f)); borderB(1.px); borderColor(palette.border)
        text("On the way to ${left.destination}") { flex1(); minW(0.px); size(14.px); weight(FontWeight.Medium); ellipsis() }
        button("Go on", ButtonVariant.Primary) { id("journey-go-on"); flexNone(); onClick { model.journey.goOn() } }
    }

    // Earlier or later connections: one request a tap, the button busy while it is on its way.
    private fun Div.pageButton(key: String, label: String, side: RouteEnd, onTap: () -> Unit) {
        val busy = directions.paging == side
        button(if (busy) "Looking..." else label, ButtonVariant.Ghost, enabled = directions.paging == null && !directions.planning) {
            id(key); onClick { onTap() }
        }
    }

    private fun Div.placeRefused() {
        message("Maps may not see where you are. Choose a place to start or go to, or allow your location.")
        button("Allow location", ButtonVariant.Primary) { id("route-allow-place"); selfStart(); ml(16.px); flexNone(); onClick { directions.allowPlace() } }
    }

    private fun Div.message(words: String) = div {
        liveRegion()
        text(words) { p(16.px); size(14.px); color(theme.palette.textMuted) }
    }

    private fun Div.routeRow(index: Int, route: Itinerary) = div {
        val palette = theme.palette
        id("route-$index"); col(); gap(6.px); px(16.px); py(12.px); flexNone(); cursorPointer()
        borderB(1.px); borderColor(palette.border)
        role(Role.Button); label(route.spoken(directions::clockTime))
        hover { bg(palette.surfacePressed.withAlpha(0.5f)) }
        active { bg(palette.surfacePressed) }
        onClick { directions.choose(index) }
        div {
            row(); itemsCenter(); gap(8.px)
            text("${directions.clockTime(route.start)} – ${directions.clockTime(route.end)}") { size(16.px); weight(FontWeight.Medium) }
            val late = route.rides.firstOrNull()?.delayMinutes ?: 0
            if (late > 0) text("+$late") { size(13.px); color(palette.danger); weight(FontWeight.Medium) }
            div { flex1() }
            text(Directions.duration(route.duration)) { size(15.px); weight(FontWeight.Medium) }
        }
        div {
            row(); itemsCenter(); gap(4.px); wrap()
            var first = true
            for (leg in route.legs) {
                val minutes = (leg.duration / 60_000L).toInt()
                // Short walks between two platforms are left out of the summary.
                if (!leg.mode.transit && minutes < 1 && route.legs.size > 1) continue
                if (!first) text("›") { size(14.px); color(palette.textMuted) }
                first = false
                if (leg.mode.transit) {
                    lineBadge(leg)
                } else {
                    div {
                        row(); itemsCenter(); gap(2.px)
                        icon(leg.mode.icon()) { size(16.px); stroke(1.8f); color(palette.textMuted) }
                        text("$minutes") { size(12.px); color(palette.textMuted) }
                    }
                }
            }
        }
        val first = route.rides.firstOrNull()
        val facts = buildList {
            if (route.direct) {
                route.legs.sumOf { it.distance ?: 0.0 }.takeIf { it > 0 }?.let { add(Directions.distance(it)) }
            } else {
                add(if (route.transfers == 0) "No change" else if (route.transfers == 1) "1 change" else "${route.transfers} changes")
                if (route.walkMinutes > 0) add("${route.walkMinutes} min walk")
                if (first != null) add("from ${first.from.name} ${directions.clockTime(first.start)}")
            }
        }
        text(facts.joinToString(" · ")) { size(12.px); color(palette.textMuted); ellipsis() }
        if (route.cancelled) text("A part of this route is cancelled") { size(12.px); color(palette.danger) }
        val said = route.rides.flatMap { it.notices.loud }.distinctBy { it.title }
        if (said.isNotEmpty()) {
            div {
                row(); itemsCenter(); gap(5.px)
                icon(RouteIcons.Warning) { size(14.px); stroke(1.9f); color(warnInk()) }
                text(said[0].title.lineSequence().first()) { size(12.px); minW(0.px); ellipsis(); color(warnInk()) }
                if (said.size > 1) text("+${said.size - 1}") { size(12.px); flexNone(); color(warnInk()) }
            }
        }
    }

    private fun Div.credit() = div {
        val palette = theme.palette
        id("route-credit"); px(16.px); py(10.px); cursorPointer()
        role(Role.Button); label("The timetables' sources")
        onClick { directions.openSources() }
        text("${directions.credit ?: ""} · Sources") { size(11.px); color(palette.textMuted) }
    }

    // ---- one route in detail ----

    // One route's header: back to the list, its times, the way onto it and the way out.
    private fun Div.detailsHeader(route: Itinerary) = div {
        val palette = theme.palette
        row(); itemsCenter(); gap(4.px); px(6.px); pb(6.px); flexNone(); borderB(1.px); borderColor(palette.border)
        iconTap("route-back", AppIcons.Back, "Back to the routes") { if (!drag.wasDrag) directions.unchoose() }
        div {
            col(); flex1(); minW(0.px)
            text("${directions.clockTime(route.start)} – ${directions.clockTime(route.end)}") { size(16.px); weight(FontWeight.Medium) }
            val changes = if (route.direct) "" else if (route.transfers == 0) " · no change" else if (route.transfers == 1) " · 1 change" else " · ${route.transfers} changes"
            text(Directions.duration(route.duration) + changes) { size(12.px); color(palette.textMuted) }
        }
        // It and the map along it, saved for where there is no connection.
        val state = model.offline.state
        val kept = directions.isSaved && state != OfflineState.Missing && state != OfflineState.Saving
        iconTap("route-save", if (kept) RouteIcons.Saved else RouteIcons.Save, if (kept) "Saved for offline" else "Save for offline") {
            if (!drag.wasDrag) directions.save()
        }
        // Travelling it: the map follows the phone along the route, a leg at a time.
        button(variant = ButtonVariant.Primary) {
            id("route-start"); flexNone(); pl(10.px); pr(14.px)
            role(Role.Button); label("Start")
            onClick { if (!drag.wasDrag) directions.startJourney() }
            icon(RouteIcons.Go) { size(17.px); stroke(2f); color(theme.palette.onAccent) }
            text("Start")
        }
        closeButton()
    }

    private fun Div.details(route: Itinerary) = div {
        val palette = theme.palette
        id("route-details"); col(); flex1(); minH(0.px)
        directions.savedAt?.let { savedNote(it) }
        if (directions.told) offlineMap()
        div {
            id("route-legs"); col(); flex1(); minH(0.px); overflowYScroll(); px(12.px); py(10.px)
            // Without a server there is nobody to ask what leaves a stop.
            val onStop: ((RouteStop, Long) -> Unit)? = if (model.routes != null) directions::showStop else null
            for (index in route.legs.indices) step(route, index, onStop = onStop)
            if (route.realTime) text("Times with live data from the operators.") { pt(10.px); size(11.px); color(palette.textMuted) }
            credit()
        }
    }

    /**
     * Leg [index] of [route] with the stops it leads between, and the end after the last one. On
     * a journey's current leg, [at] says how far along it the traveller is, and [here] draws
     * the sign there. A tap on a stop goes to [onStop] with the time the route is there.
     */
    internal fun Div.step(route: Itinerary, index: Int, at: JourneyPlace? = null, onStop: ((RouteStop, Long) -> Unit)? = null, here: Div.() -> Unit = {}) {
        val leg = route.legs[index]
        val name = when (index) {
            0 -> directions.from?.name?.takeIf { directions.from?.kind != PlaceKind.Here } ?: leg.from.name.endName("Start")
            else -> leg.from.name
        }
        if (leg.mode.transit) {
            ride(index, leg, name, at, onStop, here)
        } else {
            // A walk starts where the leg before ended, which is already shown.
            if (index == 0) stopRow(directions.clockTime(leg.start), 0, name, null, LegMode.Walk.color, filled = false)
            way(leg)
            if (at != null) here()
        }
        if (index == route.legs.size - 1) end(leg)
    }

    /** Where the route ends, after its last [leg]. */
    internal fun Div.end(leg: RouteLeg) {
        val name = directions.to?.name?.takeIf { directions.to?.kind != PlaceKind.Here } ?: leg.to.name.endName("Destination")
        stopRow(directions.clockTime(leg.end), leg.arrivalDelayMinutes, name, null, theme.palette.text, filled = true)
    }

    // What becomes of saving the route and the map along it, once the button in the header was pressed.
    private fun Div.offlineMap() = div {
        val palette = theme.palette
        val offline = model.offline
        val saving = offline.state == OfflineState.Saving
        val trouble = offline.trouble
        id("route-offline"); row(); itemsCenter(); gap(10.px); flexNone(); pl(16.px); pr(8.px); minH(44.px); borderB(1.px); borderColor(palette.border)
        animate(1f, PANEL_IN, from = 0f) { t -> opacity(t) }
        val words = when {
            saving -> "Saving the map · ${(offline.share * 100).roundToInt()} % · ${OfflineMap.size(offline.bytes)}"
            trouble != null -> trouble
            !offline.available -> "Route saved, its map needs a connection"
            offline.state != OfflineState.Kept -> "Route saved, its map not all"
            else -> "Route and map saved · ${OfflineMap.size(offline.bytes)}"
        }
        text(words) { size(13.px); flex1(); minW(0.px); ellipsis(); color(if (trouble != null) palette.danger else palette.textMuted) }
        when {
            saving -> button("Stop", ButtonVariant.Ghost) { id("route-offline-stop"); flexNone(); onClick { offline.stop() } }
            trouble != null -> button("Try again", ButtonVariant.Ghost) { id("route-offline-again"); flexNone(); onClick { offline.save() } }
        }
    }

    // MOTIS calls the ends of a route "START" and "END".
    private fun String.endName(instead: String) = if (isEmpty() || this == "START" || this == "END") instead else this

    private fun Div.ride(index: Int, leg: RouteLeg, name: String, at: JourneyPlace?, onStop: ((RouteStop, Long) -> Unit)?, here: Div.() -> Unit) {
        val palette = theme.palette
        // Not left yet: the traveller is before the stop it leaves from.
        if (at != null && !at.aboard) here()
        stopRow(directions.clockTime(leg.start), leg.delayMinutes, name, leg.from, leg.color, filled = false, scheduled = leg.scheduledStart.takeIf { leg.delayMinutes > 0 }, key = "stop-$index-from", onTap = onStop?.takeIf { leg.from.name == leg.from.name.endName("") }?.let { { it(leg.from, leg.start) } })
        div {
            id("leg-$index"); row(); gap(10.px)
            div { w(TIME_WIDTH.px); flexNone() }
            div { w(6.px); flexNone(); bg(leg.color); rounded(3.px); mx(5.px) }
            div {
                col(); flex1(); minW(0.px); gap(4.px); py(8.px)
                div {
                    row(); itemsCenter(); gap(6.px); readAs(spokenLine(leg.mode, leg.line, leg.headsign))
                    lineBadge(leg, widest = DETAIL_BADGE)
                    leg.headsign?.let { text("→ $it") { size(13.px); ellipsis(); flex1(); minW(0.px) } }
                }
                leg.agency?.let { text(it) { size(11.px); color(palette.textMuted); ellipsis() } }
                if (leg.cancelled) text("Cancelled") { size(13.px); color(palette.danger); weight(FontWeight.Medium) }
                notices(index, leg.notices)
                val count = leg.stops.size + 1
                val label = "${if (count == 1) "1 stop" else "$count stops"} · ${Directions.duration(leg.duration)}"
                if (at != null && at.aboard) {
                    // Aboard, every stop still to come is of interest, and the last one passed.
                    if (at.stops == 0) here()
                    for (stop in (at.stops - 1).coerceAtLeast(0) until leg.stops.size) {
                        stopBetween(leg.stops[stop], passed = stop < at.stops)
                        if (stop == at.stops - 1) here()
                    }
                } else if (leg.stops.isEmpty()) {
                    text(label) { size(12.px); color(palette.textMuted) }
                } else {
                    val open = index in directions.expanded
                    div {
                        id("stops-$index"); row(); itemsCenter(); gap(4.px); cursorPointer()
                        role(Role.Button); label(spoken(label, if (open) "hide the stops" else "show the stops"))
                        onClick { directions.toggleStops(index) }
                        text(label) { size(12.px); color(palette.accent) }
                        text(if (open) "▴" else "▾") { size(12.px); color(palette.accent) }
                    }
                    if (open) {
                        for ((number, stop) in leg.stops.withIndex()) stopBetween(stop, key = "stop-$index-$number", onTap = onStop?.let { { it(stop, stop.arrival ?: stop.departure ?: leg.start) } })
                    }
                }
            }
        }
        stopRow(directions.clockTime(leg.end), leg.arrivalDelayMinutes, leg.to.name, leg.to, leg.color, filled = false, scheduled = leg.scheduledEnd.takeIf { leg.arrivalDelayMinutes > 0 }, key = "stop-$index-to", onTap = onStop?.takeIf { leg.to.name == leg.to.name.endName("") }?.let { { it(leg.to, leg.end) } })
    }

    // What the operators say about the ride: what may change it in full view, a line each that
    // opens to the rest; what is only of use to some behind one line for all of it.
    private fun Div.notices(leg: Int, notices: Notices) {
        val palette = theme.palette
        for ((index, alert) in notices.loud.withIndex()) notice("$leg-$index", alert, loud = true)
        if (notices.quiet.isEmpty()) return
        val key = "$leg-stops"
        val open = key in directions.opened
        div {
            id("notices-$key"); row(); itemsCenter(); gap(4.px); cursorPointer()
            val words = if (notices.quiet.size == 1) "1 notice about the stops" else "${notices.quiet.size} notices about the stops"
            role(Role.Button); label(spoken(words, if (open) "hide" else "show"))
            onClick { directions.toggleNotice(key) }
            text(words) { size(12.px); color(palette.textMuted) }
            text(if (open) "▴" else "▾") { size(12.px); color(palette.textMuted) }
        }
        if (open) for ((index, alert) in notices.quiet.withIndex()) notice("$key-$index", alert, loud = false)
    }

    private fun Div.notice(key: String, alert: ServiceAlert, loud: Boolean) =
        noticeBox(key, alert, loud, key in directions.opened, { directions.toggleNotice(key) }) { directions.openNotice(alert) }

    private fun Div.stopBetween(stop: RouteStop, passed: Boolean = false, key: String? = null, onTap: (() -> Unit)? = null) = div {
        row(); gap(8.px); py(2.px); if (passed) opacity(PASSED)
        val at = stop.departure ?: stop.arrival
        val words = spoken(at?.let(directions::clockTime), stop.name, if (stop.cancelled) "not served" else null, if (passed) "passed" else null)
        if (onTap == null) readAs(words) else {
            // A finger needs more room than an eye.
            minH(30.px); itemsCenter()
            tappable(key!!, words, onTap)
        }
        text(at?.let(directions::clockTime) ?: "") { w(40.px); size(12.px); color(theme.palette.textMuted) }
        text(stop.name) { size(12.px); flex1(); minW(0.px); ellipsis(); if (stop.cancelled) lineThrough() }
    }

    private fun Div.way(leg: RouteLeg) = div {
        val palette = theme.palette
        row(); gap(10.px)
        div { w(TIME_WIDTH.px); flexNone() }
        // Dots for a walk, as on the map; a line for a ride or a drive of one's own.
        div {
            w(16.px); flexNone(); col(); itemsCenter(); justifyCenter(); gap(4.px); py(4.px)
            if (leg.mode == LegMode.Walk) repeat(3) { div { size(4.px); roundedFull(); bg(LegMode.Walk.color) } } else div { w(4.px); flex1(); bg(leg.color); rounded(2.px) }
        }
        div {
            row(); itemsCenter(); gap(6.px); py(10.px); flex1()
            icon(leg.mode.icon()) { size(18.px); stroke(1.8f); color(palette.textMuted) }
            val distance = leg.distance?.takeIf { it > 0 }?.let { " · ${Directions.distance(it)}" } ?: ""
            text("${leg.mode.label} ${Directions.duration(leg.duration)}$distance") { size(13.px); color(palette.textMuted) }
        }
    }

    private fun Div.stopRow(time: String, late: Int, name: String, stop: RouteStop?, ring: Color, filled: Boolean, scheduled: Long? = null, key: String? = null, onTap: (() -> Unit)? = null) = div {
        val palette = theme.palette
        row(); itemsCenter(); gap(10.px)
        val words = spoken(time, spokenLate(late), name, stop?.spokenTrack(), if (stop?.cancelled == true) "not served" else null)
        if (onTap == null) readAs(words) else tappable(key!!, words, onTap)
        div {
            col(); w(TIME_WIDTH.px); flexNone()
            text(time) { size(14.px); weight(FontWeight.Medium); color(if (late > 0) palette.danger else palette.text) }
            if (scheduled != null) text(directions.clockTime(scheduled)) { size(11.px); color(palette.textMuted); lineThrough() }
        }
        div {
            size(16.px); flexNone(); roundedFull()
            if (filled) bg(ring) else { bg(palette.surface); border(3.px, ring) }
        }
        div {
            col(); flex1(); minW(0.px)
            text(name) { size(14.px); weight(FontWeight.Medium); ellipsis(); if (stop?.cancelled == true) lineThrough() }
            val track = stop?.track
            if (track != null) {
                val was = if (stop.trackChanged) " (was ${stop.scheduledTrack})" else ""
                text("Platform $track$was") { size(12.px); color(if (stop.trackChanged) palette.danger else palette.textMuted) }
            }
        }
        if (onTap != null) text("›") { size(16.px); flexNone(); color(palette.textMuted) }
    }

    // A stop that shows what leaves it.
    private fun Div.tappable(key: String, words: String, onTap: () -> Unit) {
        id(key); cursorPointer(); rounded(8.px)
        role(Role.Button); label(spoken(words, "show its departures"))
        active { bg(theme.palette.surfacePressed) }
        onClick { onTap() }
    }

    // ---- when ----

    private fun Div.timeDialog() {
        dialog(directions.timeOpen, onClose = { directions.closeTime() }, title = "When") {
            id("route-time-dialog")
            segmentedButton(TimeMode.entries, directions.timeMode, label = { it.label }, style = { id("time-mode") }) { directions.chooseTimeMode(it) }
            if (directions.timeMode != TimeMode.Now) {
                div {
                    row(); gap(6.px); justifyCenter()
                    chip("Today", selected = directions.day == 0) { id("day-today"); onClick { directions.chooseDay(0) } }
                    chip("Tomorrow", selected = directions.day == 1) { id("day-tomorrow"); onClick { directions.chooseDay(1) } }
                }
                timePicker(directions.hour, directions.minute, directions.timePart, onPartChange = { directions.choosePart(it) }, dialSize = 240.px, style = { selfCenter() }) { h, m ->
                    directions.chooseTime(h, m)
                }
            }
            div {
                row(); justifyEnd()
                button("Done", ButtonVariant.Primary) { id("time-done"); onClick { directions.closeTime() } }
            }
        }
    }

    private fun Div.iconTap(key: String, path: String, name: String, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); size(40.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
        role(Role.Button); label(name)
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        icon(path) { size(20.px); stroke(1.9f); color(palette.text) }
    }

    companion object {
        /** From this width on, the directions are a column on the left instead of a card and a sheet. */
        const val WIDE = 720f

        private const val PANEL_WIDTH = 380f

        // A map lower than this has no room for something along its bottom; from LOW_WIDTH on it has room beside it.
        private const val LOW = 480f
        private const val LOW_WIDTH = 480f

        // What a keyboard leaves of a phone's map when it is held sideways: a field and little more.
        private const val TYPING = 200f

        /** Whether what belongs to the map stands in a column on its left: in a wide window, and on a phone held sideways. */
        fun beside(width: Float, height: Float): Boolean = width >= WIDE || low(width, height)

        /** Whether the map is that of a phone held sideways: wide enough for a column, and low. */
        fun low(width: Float, height: Float): Boolean = height < LOW && width > LOW_WIDTH

        /** Whether a keyboard leaves so little of a low map that a field and what it finds stand side by side. */
        fun split(width: Float, height: Float): Boolean = low(width, height) && height < TYPING

        /** How wide the column on the left is; on a phone half of the map stays free. */
        fun column(width: Float): Float = if (width >= WIDE) PANEL_WIDTH else width / 2f - 4f

        /** How wide each of the two is when the map is [split]. */
        fun half(width: Float): Float = (width - 36f) / 2f

        /** How tall the sheet of routes is on a phone [height] pixels tall. */
        fun sheetHeight(height: Float): Float = (height * 0.46f).coerceAtLeast(240f)

        /** How much of the map the sheet of routes covers: all of it, or its header when [collapsed]. */
        fun shownSheet(height: Float, collapsed: Boolean): Float = if (collapsed) PEEK else sheetHeight(height)

        /** How tall the sheet is when it is down to its handle and header. */
        const val PEEK = 72f

        /** How far the sheet gives when it is pulled on below its header, at the most. */
        const val GIVE = 20f

        /**
         * How far below its place a sheet [full] pixels tall is drawn when a finger has it [at]
         * pixels down: with the finger down to its header ([peek] tall), then less and less of the way, and
         * never more than [GIVE] past it, so that its header stays on the map.
         */
        fun sheetOffset(full: Float, at: Float, peek: Float = PEEK): Float {
            val lowest = full - peek
            if (at <= lowest) return at.coerceAtLeast(0f)
            val past = at - lowest
            return lowest + GIVE * past / (past + 3f * GIVE)
        }

        /** About how tall the card with the ends is, before it is laid out the first time. */
        private const val TOP_CARD = 196f

        /** How much of the map's right edge its buttons take. */
        const val BUTTONS = 64f

        /** How tall the credit's plate is, with its room. */
        const val CREDIT = 32f

        /** The colour of what the operators warn of; the theme has one for errors only. */
        internal fun warnInk(): Color = if (theme.isDark) rgb(0xF0B860) else rgb(0x8F5200)

        private const val PANEL_IN = 200
        private val SNAP = Spring(300)
        /** How much of what lies behind the traveller still shows. */
        const val PASSED = 0.5f

        /** How wide the column with the times is. */
        const val TIME_WIDTH = 44f
    }
}

/**
 * What an operator says ([alert]) in a box: its title, and [open] the rest of its words and a
 * link to its page. [loud] ones, which may change a ride, are in the colour of a warning.
 */
internal fun Div.noticeBox(key: String, alert: ServiceAlert, loud: Boolean, open: Boolean, onToggle: () -> Unit, onLink: () -> Unit) = div {
    val palette = theme.palette
    val ink = if (loud) DirectionsPanels.warnInk() else palette.textMuted
    val more = alert.text != null || alert.link != null
    id("notice-$key"); row(); gap(6.px); px(8.px); py(6.px); rounded(8.px); bg(ink.withAlpha(0.12f))
    if (more) {
        // Open, the button has the rest of the notice in it, which is what it was opened for.
        cursorPointer(); role(Role.Button); label(listOfNotNull(alert.title, alert.text.takeIf { open }).joinToString(". "))
        onClick { onToggle() }
    }
    icon(RouteIcons.Warning) { size(15.px); stroke(1.9f); flexNone(); mt(1.px); color(ink) }
    div {
        col(); flex1(); minW(0.px); gap(4.px)
        text(alert.title) { size(12.px); weight(FontWeight.Medium); color(ink) }
        if (open) {
            alert.text?.let { text(it) { size(12.px); color(palette.text) } }
            if (alert.link != null) {
                div {
                    id("notice-$key-link"); cursorPointer(); role(Role.Button); label("The operator's page")
                    onClick { onLink() }
                    text("More from the operator") { size(12.px); color(palette.accent) }
                }
            }
        }
    }
    if (more) text(if (open) "▴" else "▾") { size(12.px); flexNone(); color(ink) }
}
