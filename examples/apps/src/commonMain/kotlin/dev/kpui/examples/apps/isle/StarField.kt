package dev.kpui.examples.apps.isle

import dev.kpui.examples.apps.launcher.LauncherApp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Some apps that belong together, with the name their constellation gets. */
internal class AppGroup(val name: String, val apps: List<LauncherApp>)

/**
 * [apps] (from A to Z) in groups of [StarField.MOST] at most: by the kind [kinds] knows, and the
 * others, with the kinds that have next to nobody, by their first letters. The order is always
 * the same, so that a constellation stays where one has learnt it to be.
 */
internal fun groupsOf(apps: List<LauncherApp>, kinds: AppKinds): List<AppGroup> {
    val byKind = apps.groupBy { kinds.of(it) }
    val known = byKind.filter { (kind, members) -> kind != null && members.size >= StarField.FEWEST }
    val rest = apps.filter { kinds.of(it) !in known }

    fun parts(members: List<LauncherApp>): List<List<LauncherApp>> {
        if (members.isEmpty()) return emptyList()
        val count = ceil(members.size / StarField.MOST.toFloat()).toInt()
        return List(count) { i -> members.subList(members.size * i / count, members.size * (i + 1) / count) }
    }

    fun letters(members: List<LauncherApp>): String {
        val a = members.first().label.take(1).uppercase()
        val b = members.last().label.take(1).uppercase()
        return if (a == b) a else "$a – $b"
    }

    val groups = ArrayList<AppGroup>()
    for (kind in known.keys.filterNotNull().sorted()) {
        val parts = parts(known.getValue(kind))
        for (part in parts) groups += AppGroup(if (parts.size == 1) kind else "$kind ${letters(part)}", part)
    }
    for (part in parts(rest)) groups += AppGroup(letters(part), part)
    return groups
}

/** One app in the sky. Its place is in the sky's own pixels; [sx] and [sy] are what to draw. */
internal class Star(val app: LauncherApp, val group: Int, val homeX: Float, val homeY: Float, private val seed: Int) {
    var x = homeX
    var y = homeY
    var speedX = 0f
    var speedY = 0f
    // Where it was a step ago: what is drawn lies between the two, at the time of the frame.
    var wasX = homeX
    var wasY = homeY
    var sx = homeX
    var sy = homeY

    /** Its colour, once its icon was looked at. */
    var argb = 0

    /**
     * Its place among what a search found, 0 for the best, or -1: a found star leaves its
     * constellation for ([awayX], [awayY]) from the middle of the window.
     */
    var found = -1
    var awayX = 0f
    var awayY = 0f

    /** How bright it is, 0 to 1: during a search only what was found shines. */
    var light = 1f

    /** How firmly it is held, and how far it stays behind when the sky is moved: each its own. */
    val spring = 58f + 34f * scatter(seed)
    val lag = 0.05f + 0.2f * scatter(seed + 1)

    fun rest() {
        x = homeX; y = homeY; wasX = homeX; wasY = homeY; sx = homeX; sy = homeY
        speedX = 0f; speedY = 0f
    }

    fun throwOut() {
        val angle = 2f * PI.toFloat() * scatter(seed + 2)
        val far = 160f + 420f * scatter(seed + 3)
        x = homeX + far * cos(angle)
        y = homeY + far * sin(angle)
        wasX = x; wasY = y; sx = x; sy = y
        speedX = 0f; speedY = 0f
    }
}

/** The stars [first] until [end] with the lines between them, two star indices for each. */
internal class Constellation(val name: String, val x: Float, val y: Float, val first: Int, val end: Int, val links: IntArray)

/**
 * The apps as stars on springs, in constellations, and the window through which one looks at
 * them. Only numbers: nothing here knows how a star is drawn.
 *
 * Time goes in steps of a fixed length, and what is drawn lies between the last two, so a
 * screen with 60 frames a second shows the same motion as one with 120. A star at rest is
 * exactly at home, and [advance] says so: then nobody needs to draw another frame.
 */
internal class StarField {
    var stars: List<Star> = emptyList()
        private set
    var constellations: List<Constellation> = emptyList()
        private set

    // The window: which place of the sky is in its middle, and how large the sky is in it.
    private val viewX = Glide(0f)
    private val viewY = Glide(0f)
    private val zoom = Glide(1f)
    val x: Float get() = viewX.value
    val y: Float get() = viewY.value
    val scale: Float get() = zoom.value

    private var held = false
    private var rested = true
    private val search = Glide(0f)
    private var searching = false

    /** How much of a search is to be seen, 0 to 1: what was found has gathered at 1. */
    val gathered: Float get() = search.value

    /** The stars a search found, the best first; those that [gather] gave a place. */
    var hits: List<Star> = emptyList()
        private set
    private var left = 0f
    private var top = 0f
    private var right = 0f
    private var bottom = 0f

    /** Whether the sky was pulled down past its upper end by more than a finger's width. */
    val pulledOut: Boolean get() = y < top - PULL

    /** Sets up the sky for [groups], higher than wide when [tall]. Every star is at home. */
    fun arrange(groups: List<AppGroup>, tall: Boolean) {
        val columns = max(1, ceil(sqrt(groups.size * if (tall) 0.62f else 1.7f)).toInt())
        val made = ArrayList<Star>()
        constellations = groups.mapIndexed { g, group ->
            val column = g % columns
            val cx = column * CELL_W
            // Every other column hangs lower: a sky is no table.
            val cy = (g / columns) * CELL_H + if (column % 2 == 1) CELL_H * 0.22f else 0f
            val first = made.size
            val places = shape(group.apps.size, g)
            group.apps.forEachIndexed { i, app ->
                made += Star(app, g, cx + places[2 * i], cy + places[2 * i + 1], app.id.hashCode() and 0xFFFFF)
            }
            Constellation(group.name, cx, cy, first, made.size, links(made, first))
        }
        stars = made
        hits = emptyList()
        searching = false
        search.jump(0f)
        left = constellations.minOfOrNull { it.x } ?: 0f
        right = constellations.maxOfOrNull { it.x } ?: 0f
        top = constellations.minOfOrNull { it.y } ?: 0f
        bottom = constellations.maxOfOrNull { it.y } ?: 0f
        rested = true
    }

    /** The scale at which all of the sky fits into [width] × [height]. */
    fun wholeScale(width: Float, height: Float): Float =
        min(1f, min(width / (right - left + CELL_W), height / (bottom - top + CELL_H + 70f)))

    /** Looks at constellation [index] at once, or at the whole sky. */
    fun jumpTo(index: Int, whole: Float?) {
        val c = constellations.getOrNull(index) ?: return
        viewX.jump(if (whole != null) (left + right) / 2f else c.x)
        viewY.jump(if (whole != null) (top + bottom) / 2f else c.y)
        zoom.jump(whole ?: 1f)
    }

    /** Throws every star out of its place, for its spring to bring it home. */
    fun scatterAll() {
        for (star in stars) star.throwOut()
        rested = false
    }

    /** Every star is where it belongs at once: at home, or where a search put it. */
    fun restAll() {
        search.jump(if (searching) 1f else 0f)
        for (star in stars) star.light = if (searching && star.found < 0) DIM else 1f
        settle()
    }

    fun hold() { held = true }

    /**
     * A search found [apps], the best first: the first of them that fit into [width] × [height]
     * fly to the middle of the window, or [down] below it, the best into the very middle and the
     * others about it, and every other star grows dim. `null` ends the search, and all go home.
     */
    fun gather(apps: List<LauncherApp>?, width: Float, height: Float, down: Float = 0f) {
        for (star in stars) star.found = -1
        searching = apps != null
        if (apps == null) {
            hits = emptyList()
            rested = false
            return
        }
        val byId = HashMap<String, Star>(stars.size * 2)
        for (star in stars) byId[star.app.id] = star
        // About the best one, on an oval; where the window is too low for one, in a row beside it.
        val wide = ((width - BOX_W) / 2f - 6f).coerceAtMost(132f)
        val high = ((height - BOX_H) / 2f - 4f).coerceAtMost(136f)
        val around = high >= 108f && wide >= 100f
        val most = when {
            !around -> 1 + 2 * (((width - BOX_W) / 2f - BEST_STEP) / ROW_STEP).toInt().coerceIn(0, 4)
            high >= 130f -> 1 + AROUND
            // Lower than that, eight would stand on each other's names.
            else -> 1 + AROUND - 2
        }
        val found = ArrayList<Star>(most)
        for (app in apps) {
            if (found.size == most) break
            found += byId[app.id] ?: continue
        }
        val others = found.size - 1
        val step = 2f * PI.toFloat() / max(others, 4)
        for ((k, star) in found.withIndex()) {
            star.found = k
            if (k == 0) {
                star.awayX = 0f
                star.awayY = down + if (around) BEST_UP else 0f
                continue
            }
            // In turns to the right and to the left of the best: the better, the nearer the top.
            val j = k - 1
            val right = if (others % 2 == 1) j % 2 == 1 else j % 2 == 0
            val sign = if (right) 1f else -1f
            if (around) {
                val steps = if (others % 2 == 1) ((j + 1) / 2).toFloat() else j / 2 + 0.5f
                star.awayX = wide * sin(sign * steps * step)
                star.awayY = down - high * cos(steps * step)
            } else {
                star.awayX = sign * (BEST_STEP + (j / 2 + 1) * ROW_STEP)
                star.awayY = down
            }
        }
        hits = found
        rested = false
    }

    /** A finger moved the sky by ([dx], [dy]) pixels of the window. */
    fun drag(dx: Float, dy: Float) {
        look(x - dx / scale, y - dy / scale)
    }

    /** The finger let go, [speedX] and [speedY] pixels a second fast: the constellation this leads to. */
    fun release(speedX: Float, speedY: Float): Int {
        held = false
        return nearest(
            x - (speedX * 0.2f).coerceIn(-CELL_W, CELL_W) / scale,
            y - (speedY * 0.2f).coerceIn(-CELL_H, CELL_H) / scale,
        )
    }

    /** The constellation whose middle is nearest to a place in the sky. */
    fun nearest(x: Float, y: Float): Int =
        constellations.indices.minByOrNull { i -> constellations[i].let { square(it.x - x) + square(it.y - y) } } ?: 0

    /** The star within [reach] of a place in the sky, or -1. */
    fun starAt(x: Float, y: Float, reach: Float): Int {
        var best = -1
        var least = reach * reach
        for (i in stars.indices) {
            val d = square(stars[i].sx - x) + square(stars[i].sy - y)
            if (d < least) { least = d; best = i }
        }
        return best
    }

    /** A tap into the empty sky at a place in it: the stars about it start back. */
    fun poke(x: Float, y: Float) {
        for (star in stars) {
            val dx = star.x - x
            val dy = star.y - y
            val d = sqrt(dx * dx + dy * dy)
            if (d > POKE || d < 0.01f) continue
            val push = 620f * (1f - d / POKE)
            star.speedX += dx / d * push
            star.speedY += dy / d * push
            rested = false
        }
    }

    /**
     * Moves on by [dt] seconds, towards constellation [index], or to the [whole] sky at that
     * scale. True while anything is still on its way.
     */
    fun advance(dt: Float, index: Int, whole: Float?): Boolean {
        var busy = held
        val c = constellations.getOrNull(index)
        if (c != null) {
            if (zoom.step(whole ?: 1f, dt, 7f)) busy = true
            if (!held) {
                val beforeX = x
                val beforeY = y
                val goesX = viewX.step(if (whole != null) (left + right) / 2f else c.x, dt, 6.5f)
                val goesY = viewY.step(if (whole != null) (top + bottom) / 2f else c.y, dt, 6.5f)
                if (goesX || goesY) busy = true
                trail(x - beforeX, y - beforeY)
            }
        }
        if (search.step(if (searching) 1f else 0f, dt, 9f)) busy = true
        if (rested) return busy
        time += dt
        while (time >= STEP) {
            time -= STEP
            step()
        }
        val part = time / STEP
        var still = true
        val fade = 1f - exp(-10f * dt)
        for (star in stars) {
            star.sx = star.wasX + (star.x - star.wasX) * part
            star.sy = star.wasY + (star.y - star.wasY) * part
            val goalX = if (star.found >= 0) x + star.awayX else star.homeX
            val goalY = if (star.found >= 0) y + star.awayY else star.homeY
            if (abs(star.x - goalX) + abs(star.y - goalY) > 0.1f || abs(star.speedX) + abs(star.speedY) > 1.5f) still = false
            val light = if (searching && star.found < 0) DIM else 1f
            if (abs(star.light - light) < 0.004f) star.light = light else { star.light += (light - star.light) * fade; still = false }
        }
        if (still && !busy) settle()
        return busy || !rested
    }

    private var time = 0f

    /** Everything is where it belongs: nothing moves until something asks. */
    private fun settle() {
        for (star in stars) {
            val goalX = if (star.found >= 0) x + star.awayX else star.homeX
            val goalY = if (star.found >= 0) y + star.awayY else star.homeY
            star.x = goalX; star.y = goalY; star.wasX = goalX; star.wasY = goalY; star.sx = goalX; star.sy = goalY
            star.speedX = 0f; star.speedY = 0f
        }
        rested = true
    }

    private fun look(toX: Float, toY: Float) {
        val dx = toX - x
        val dy = toY - y
        viewX.jump(toX)
        viewY.jump(toY)
        trail(dx, dy)
    }

    /** The window moved: the stars come along a little late, each in its own time. */
    private fun trail(dx: Float, dy: Float) {
        if (abs(dx) + abs(dy) < 0.01f) return
        for (star in stars) {
            // Both the place and where it was, or the shift would be drawn as speed.
            star.x += dx * star.lag; star.wasX += dx * star.lag
            star.y += dy * star.lag; star.wasY += dy * star.lag
        }
        rested = false
    }

    private fun step() {
        for (c in constellations) {
            for (i in c.first until c.end) {
                val a = stars[i]
                a.wasX = a.x
                a.wasY = a.y
                // A little less than what would stop it dead: it swings past its place once.
                val drag = 2f * 0.6f * sqrt(a.spring)
                val goalX = if (a.found >= 0) x + a.awayX else a.homeX
                val goalY = if (a.found >= 0) y + a.awayY else a.homeY
                a.speedX += ((goalX - a.x) * a.spring - a.speedX * drag) * STEP
                a.speedY += ((goalY - a.y) * a.spring - a.speedY * drag) * STEP
                // What was found has a place of its own: nothing pushes it about on its way.
                if (a.found >= 0) continue
                for (j in i + 1 until c.end) {
                    val b = stars[j]
                    if (b.found >= 0) continue
                    val dx = a.x - b.x
                    val dy = a.y - b.y
                    val d2 = dx * dx + dy * dy
                    if (d2 >= NEAR * NEAR || d2 < 0.0001f) continue
                    val d = sqrt(d2)
                    val push = 1900f * (1f - d / NEAR) * STEP / d
                    a.speedX += dx * push; a.speedY += dy * push
                    b.speedX -= dx * push; b.speedY -= dy * push
                }
            }
        }
        for (star in stars) {
            star.x += star.speedX * STEP
            star.y += star.speedY * STEP
        }
    }

    companion object {
        /** How many stars a constellation has, and how few a kind of app may have to get one. */
        const val MOST = 14
        const val FEWEST = 3

        /** From one constellation to the next. */
        const val CELL_W = 325f
        const val CELL_H = 500f

        /** Stars nearer than this push each other away; at home none are. */
        const val NEAR = 48f

        /** The room an icon with its name below takes; at home no two share any of it. */
        const val BOX_W = 76f
        const val BOX_H = 72f
        private const val HALF_W = 148f

        /** How many stars gather about the best one, and how dim the others are meanwhile. */
        const val AROUND = 8
        const val DIM = 0.22f

        /** From one found star to the next where they stand in a row, and the room the best takes more. */
        private const val ROW_STEP = 84f
        private const val BEST_STEP = 18f

        /** The best one stands a little above the middle: its name below it is large. */
        private const val BEST_UP = -14f

        private const val STEP = 1f / 240f
        private const val POKE = 190f
        private const val PULL = 90f

        private fun square(v: Float) = v * v

        /**
         * [count] places in an oval, x and y in turns, evenly spread as the seeds of a sunflower
         * are, a little off, and sorted from top to bottom: from A to Z.
         */
        private fun shape(count: Int, seed: Int): FloatArray {
            val wide = min(134f, 60f * sqrt(count.toFloat()))
            val high = min(176f, 74f * sqrt(count.toFloat()))
            val places = List(count) { k ->
                val r = if (count == 1) 0f else sqrt((k + 0.5f) / count)
                val angle = k * 2.39996f + seed * 1.1f
                val off = 8f
                Pair(
                    r * wide * cos(angle) + off * (scatter(seed * 31 + k) - 0.5f),
                    r * high * sin(angle) + off * (scatter(seed * 37 + k + 500) - 0.5f),
                )
            }.sortedBy { (x, y) -> y + x * 0.25f }
            val out = FloatArray(2 * count) { i -> if (i % 2 == 0) places[i / 2].first else places[i / 2].second }
            // Apart where two would cover each other's names, the shorter way, until none do.
            for (round in 0 until 400) {
                var clear = true
                for (i in 0 until count) for (j in i + 1 until count) {
                    val dx = out[2 * j] - out[2 * i]
                    val dy = out[2 * j + 1] - out[2 * i + 1]
                    val overX = BOX_W - abs(dx)
                    val overY = BOX_H - abs(dy)
                    if (overX <= 0f || overY <= 0f) continue
                    clear = false
                    // Between the edges there may be no room left at the side: then up and down.
                    if (overX < overY && round < 80) {
                        val push = (overX / 2f + 0.5f) * if (dx < 0f) -1f else 1f
                        out[2 * i] = (out[2 * i] - push).coerceIn(-HALF_W, HALF_W)
                        out[2 * j] = (out[2 * j] + push).coerceIn(-HALF_W, HALF_W)
                    } else {
                        val push = (overY / 2f + 0.5f) * if (dy < 0f) -1f else 1f
                        out[2 * i + 1] -= push
                        out[2 * j + 1] += push
                    }
                }
                if (clear) break
            }
            return out
        }

        /** The shortest lines that join the stars from [first] on: a tree, as drawn ones are. */
        private fun links(stars: List<Star>, first: Int): IntArray {
            val count = stars.size - first
            if (count < 2) return IntArray(0)
            val out = IntArray(2 * (count - 1))
            val near = FloatArray(count) { Float.MAX_VALUE }
            val from = IntArray(count)
            val joined = BooleanArray(count)
            var last = 0
            joined[0] = true
            for (n in 0 until count - 1) {
                var next = -1
                for (i in 0 until count) {
                    if (joined[i]) continue
                    val a = stars[first + i]
                    val b = stars[first + last]
                    val d = square(a.homeX - b.homeX) + square(a.homeY - b.homeY)
                    if (d < near[i]) { near[i] = d; from[i] = last }
                    if (next < 0 || near[i] < near[next]) next = i
                }
                joined[next] = true
                out[2 * n] = first + from[next]
                out[2 * n + 1] = first + next
                last = next
            }
            return out
        }
    }
}
