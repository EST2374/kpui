package dev.kpui.examples.apps.isle

import dev.kpui.*
import dev.kpui.examples.apps.launcher.LauncherApp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * The sky over the island: the apps as stars, in constellations. The one in the middle shows its
 * icons and names; the others are points of light until one goes to them.
 *
 * The canvas draws the stars where the [StarField] has them and then moves it on for the next
 * frame, while the icons, elements above it, read the same places as they are laid out. So the
 * two always show the same moment, and `render` runs only when what is shown changes.
 */
internal class IsleSkyView(private val model: IsleModel, private val stage: IsleStage) : View() {
    val field = StarField()

    private var arranged: List<LauncherApp>? = null
    private var tall = true
    private var last = 0L
    // How far up one looks, as the canvas last knew it; the stage moves it.
    private var rise = 0f
    private var shown = false

    // The middle of what is free between the header and the bar, and the room there.
    private var middleX = 0f
    private var middleY = 0f
    private var room = 0f

    private var down = false
    private var dragging = false
    private var from = Point(0f, 0f)
    private var at = Point(0f, 0f)
    private var pressed = -1
    private var pinched = 1f

    override fun render(): Element = div {
        id("sky"); absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px); overflowHidden()
        val here = model.page == IslePage.Sky
        val size = windowSize()
        val safe = SystemAppearance.safeArea
        val head = safe.top + HEAD
        val foot = IsleView.BAR + safe.bottom
        middleX = size.width / 2f
        room = size.height - foot - head - RIM
        middleY = head + room / 2f
        arrange(size.height > size.width)
        val glides = SystemAppearance.motion == MotionPreference.Full
        if (here && !shown) {
            field.jumpTo(model.constellation, null)
            if (glides) field.scatterAll() else field.restAll()
            last = 0L
        }
        shown = here
        val index = model.constellation
        val whole = if (model.wholeSky) field.wholeScale(size.width, room) else null
        val opened = model.opened

        animate(1f, 0) { if (!here && rise < 0.01f) hidden() }
        canvas({ sizeFull() }) {
            stars(opened)
            if (rise > 0.01f) rim()
            val now = frameTimeNanos
            val dt = if (last == 0L) 0f else min((now - last) / 1_000_000_000f, 0.05f)
            last = now
            val before = rise
            rise = stage.rise
            var busy = abs(rise - before) > 0f || rise != (if (here) 1f else 0f)
            if (glides) {
                if (field.advance(dt, index, whole)) busy = true
            } else {
                field.jumpTo(index, whole)
                field.restAll()
            }
            if (colours()) busy = true
            if (busy) nextFrame() else last = 0L
        }
        for (c in field.constellations) icons(c)
        if (here) fingers()
    }

    /** Sets the stars up again when the apps are others or the window was turned. */
    private fun arrange(tall: Boolean) {
        if (arranged === model.apps && this.tall == tall) return
        arranged = model.apps
        this.tall = tall
        field.arrange(model.groups, tall)
        field.jumpTo(model.constellation, null)
    }

    // --- Where things are -------------------------------------------------------------------

    private fun screenX(x: Float) = middleX + (x - field.x) * field.scale

    /** The sky comes down from above as one looks up. */
    private fun screenY(y: Float) = middleY + (y - field.y) * field.scale - (1f - rise) * (middleY + room)

    private fun skyX(x: Float) = field.x + (x - middleX) / field.scale

    private fun skyY(y: Float) = field.y + (y - middleY) / field.scale

    /** How much of [c]'s icons is to be seen, 0 to 1: all in the middle, nothing from afar. */
    private fun near(c: Constellation): Float {
        // A wide window has room for more than one.
        val spare = max(0f, middleX - StarField.CELL_W / 2f) * 0.9f
        val far = max((abs(c.x - field.x) - spare) / StarField.CELL_W, abs(c.y - field.y) / StarField.CELL_H)
        val close = (1.6f - 2.2f * far).coerceIn(0f, 1f)
        return close * ((field.scale - 0.7f) / 0.25f).coerceIn(0f, 1f) * rise
    }

    // --- Drawing ----------------------------------------------------------------------------

    private fun PaintScope.stars(opened: Map<String, Int>) {
        if (rise < 0.01f) return
        val name = textStyle.copy(color = Color.White.withAlpha(0.85f * rise), fontSize = 12f, fontWeight = FontWeight.Medium)
        val scale = field.scale
        space()
        for ((g, c) in field.constellations.withIndex()) {
            val reachX = StarField.CELL_W * 0.75f * scale
            val reachY = StarField.CELL_H * 0.75f * scale
            val cx = screenX(c.x)
            val cy = screenY(c.y)
            if (cx < -reachX || cx > width + reachX || cy < -reachY || cy > height + reachY) continue
            val near = near(c)
            if (c.links.isNotEmpty()) {
                val lines = Path()
                for (i in 0 until c.links.size step 2) {
                    val a = field.stars[c.links[i]]
                    val b = field.stars[c.links[i + 1]]
                    val ax = screenX(a.sx)
                    val ay = screenY(a.sy)
                    val bx = screenX(b.sx)
                    val by = screenY(b.sy)
                    val long = hypot(bx - ax, by - ay)
                    if (long < 1f) continue
                    // From beside one icon to beside the next, and from below its name.
                    val dx = (bx - ax) / long
                    val dy = (by - ay) / long
                    val out = near * (ICON * 0.62f + 14f * max(0f, dy))
                    val into = near * (ICON * 0.62f + 14f * max(0f, -dy))
                    if (long <= out + into) continue
                    lines.moveTo(ax + dx * out, ay + dy * out).lineTo(bx - dx * into, by - dy * into)
                }
                path(lines, stroke = rgb(0xB9C8F5).withAlpha((0.2f + 0.16f * near) * rise), strokeWidth = 1f)
            }
            for (i in c.first until c.end) {
                val star = field.stars[i]
                val x = screenX(star.sx)
                val y = screenY(star.sy)
                val color = if (star.argb != 0) Color(star.argb) else tintOf(star.app).lighten(0.3f)
                // What is opened often shines brighter.
                val often = min(1f, ln(1f + (opened[star.app.id] ?: 0)) / 3f)
                val r = (2.1f + 2.2f * often) * (0.55f + 0.45f * scale)
                fun disc(radius: Float, fill: Color) = quad(Rect(x - radius, y - radius, 2f * radius, 2f * radius), fill, radius = radius)
                disc(r * (4.2f + 3f * often), color.withAlpha(0.10f * rise))
                disc(r * 2.4f, color.withAlpha(0.24f * rise))
                disc(r, color.lighten(0.45f).withAlpha(rise))
                if (near > 0.01f) {
                    // The light behind an icon.
                    val glow = ICON * (0.62f + 0.16f * often)
                    soft(Rect(x - glow, y - glow, 2f * glow, 2f * glow), color.withAlpha((0.34f + 0.3f * often) * near), ICON * 0.7f)
                }
            }
            if (scale < 0.75f) {
                val laid = layout(c.name, name)
                val y = cy + 225f * scale
                text(c.name, cx - laid.width / 2f, y, name.copy(color = Color.White.withAlpha((if (g == model.constellation) 1f else 0.7f) * rise * ((0.75f - scale) / 0.2f).coerceIn(0f, 1f))))
            }
        }
    }

    /**
     * What lies behind the constellations: two clouds in the colours of the one in the middle,
     * and dust that moves less than they do.
     */
    private fun PaintScope.space() {
        val drop = (1f - rise) * height
        val c = field.constellations.getOrNull(model.constellation)
        if (c != null) {
            val one = Color(field.stars[c.first].argb)
            val two = Color(field.stars[c.end - 1].argb)
            cloudOne = if (cloudOne.argb == 0) one else cloudOne.mix(one, 0.05f)
            cloudTwo = if (cloudTwo.argb == 0) two else cloudTwo.mix(two, 0.05f)
        }
        fun cloud(x: Float, y: Float, r: Float, color: Color) =
            soft(Rect(x - r, y - r, 2f * r, 2f * r), color.withAlpha(0.17f * rise), r * 1.5f)
        val big = min(width, height)
        val awayX = field.x * 0.05f
        val awayY = field.y * 0.05f
        cloud(width * 0.2f - awayX, height * 0.3f - awayY - drop, big * 0.36f, cloudOne)
        cloud(width * 0.82f - awayX, height * 0.56f - awayY - drop, big * 0.42f, cloudTwo)

        for (i in 0 until DUST) {
            val deep = 0.08f + 0.3f * scatter(i + 40)
            val x = (scatter(i * 3 + 300) * width - field.x * deep * field.scale).mod(width)
            val y = (scatter(i * 3 + 301) * height - field.y * deep * field.scale - drop * (0.4f + deep)).mod(height)
            val side = 0.7f + 4f * deep * scatter(i + 90)
            quad(Rect(x, y, side, side), Color.White.withAlpha((0.25f + 0.5f * scatter(i + 7)) * rise), radius = side / 2f)
        }
    }

    /** Below, the rim of the world the island is on, in the light of the hour there. */
    private fun PaintScope.rim() {
        val sky = IsleSky.at(model.minute.toFloat(), 0f)
        val r = max(width, height) * 1.5f
        val top = height - IsleView.BAR - SystemAppearance.safeArea.bottom - RIM + (1f - rise) * height * 0.5f
        val air = sky.horizon.mix(rgb(0x5FA8FF), 0.45f)
        val world = Rect(width / 2f - r, top, 2f * r, 2f * r)
        soft(Rect(world.x - 6f, world.y - 6f, world.width + 12f, world.height + 12f), air.withAlpha(0.55f * rise), 46f)
        quad(world, sky.top.mix(rgb(0x0A1F3D), 0.45f).mix(rgb(0x05081A), 0.25f).withAlpha(rise), radius = r, borderWidth = 1.5f, borderColor = air.lighten(0.3f).withAlpha(0.8f * rise))
    }

    private var cloudOne = Color(0)
    private var cloudTwo = Color(0)

    /** Looks at the icons for the stars' colours, a few in each frame; true while some are left. */
    private fun colours(): Boolean {
        var few = 3
        for (star in field.stars) {
            if (star.argb != 0) continue
            if (few-- == 0) return true
            star.argb = brightOf(model.pixels.of(star.app, 8)) ?: tintOf(star.app).lighten(0.3f).argb
        }
        return false
    }

    private fun Div.icons(c: Constellation) = div {
        absolute(); left(0.px); top(0.px)
        animate(1f, 0) { val near = near(c); if (near < 0.02f) hidden() else opacity(near) }
        for (i in c.first until c.end) {
            val star = field.stars[i]
            div {
                id("star-${star.app.id}"); absolute(); left(0.px); top(0.px); w(NAME.px); col(); itemsCenter(); gap(3.px)
                animate(1f, 0) {
                    translate((screenX(star.sx) - NAME / 2f).px, (screenY(star.sy) - ICON / 2f).px)
                    if (i == pressed) opacity(0.65f)
                }
                role(Role.Button); label(star.app.label)
                isleIcon(star.app, ICON.px)
                text(star.app.label) { wFull(); textCenter(); size(11.px); color(Color.White.withAlpha(0.9f)); ellipsis() }
            }
        }
    }

    // --- Fingers ----------------------------------------------------------------------------

    private fun Div.fingers() {
        onMouseDown { event ->
            if (event.button != MouseButton.Left) { event.propagate(); return@onMouseDown }
            down = true
            dragging = false
            from = event.localPosition
            at = from
            if (!model.wholeSky) pressed = starAt(at)
            notify()
        }
        onMouseMove { event ->
            if (!down || !event.isDragging) return@onMouseMove
            val p = event.localPosition
            if (!dragging && abs(p.x - from.x) < SLOP && abs(p.y - from.y) < SLOP) return@onMouseMove
            if (!dragging && !model.wholeSky) field.hold()
            dragging = true
            pressed = -1
            if (!model.wholeSky) field.drag(p.x - at.x, p.y - at.y)
            at = p
            notify()
        }
        onMouseUp { event ->
            if (!down) return@onMouseUp
            val dragged = dragging
            finish()
            if (dragged) {
                if (model.wholeSky) return@onMouseUp
                val out = field.pulledOut
                go(field.release(event.velocityX, event.velocityY))
                if (out) model.goHome()
            } else if (event.button == MouseButton.Left) tap(event.localPosition)
        }
        onPressCancel { if (down) { finish(); go(field.release(0f, 0f)) } }
        onLongPress { event ->
            if (dragging || model.wholeSky) return@onLongPress
            val star = field.stars.getOrNull(starAt(event.localPosition)) ?: return@onLongPress
            finish()
            performHaptic(Haptic.LongPress)
            model.openMenu(event.position, star.app)
        }
        onContextMenu { event ->
            field.stars.getOrNull(starAt(event.localPosition))?.let { model.openMenu(event.position, it.app) }
        }
        onPinch { event ->
            if (down) { finish(); go(field.release(0f, 0f)) }
            pinched *= event.scale
            if (pinched < 0.85f) { pinched = 1f; model.wholeSky = true }
            if (pinched > 1.18f) { pinched = 1f; model.wholeSky = false }
        }
    }

    private fun finish() {
        down = false
        dragging = false
        pressed = -1
        notify()
    }

    private fun go(index: Int) {
        if (index != model.constellation) performHaptic(Haptic.Tick)
        model.constellation = index
        notify()
    }

    /** The star under a finger, among those that show their icon. */
    private fun starAt(p: Point): Int {
        val i = field.starAt(skyX(p.x), skyY(p.y), 36f)
        return if (i >= 0 && near(field.constellations[field.stars[i].group]) > 0.5f) i else -1
    }

    private fun tap(p: Point) {
        if (model.wholeSky) {
            go(field.nearest(skyX(p.x), skyY(p.y)))
            model.wholeSky = false
            return
        }
        val star = field.stars.getOrNull(starAt(p))
        if (star != null) {
            val half = ICON / 2f
            model.launch(star.app, Rect(screenX(star.sx) - half, screenY(star.sy) - half, ICON, ICON))
            return
        }
        val far = field.starAt(skyX(p.x), skyY(p.y), 70f)
        if (far >= 0 && field.stars[far].group != model.constellation) go(field.stars[far].group) else field.poke(skyX(p.x), skyY(p.y))
        notify()
    }

    private companion object {
        const val SLOP = 8f
        const val ICON = 48f
        const val NAME = 74f
        const val HEAD = 72f
        const val RIM = 52f
        const val DUST = 90
    }
}

/** The colour that stands out in an icon, bright enough for a star; `null` for one without any. */
internal fun brightOf(icon: IntArray?): Int? {
    if (icon == null) return null
    var r = 0f
    var g = 0f
    var b = 0f
    var all = 0f
    for (argb in icon) {
        val c = Color(argb)
        if (c.alpha < 128) continue
        // Strong colours count for more than greys, or most icons would be white stars.
        val strong = (max(c.red, max(c.green, c.blue)) - min(c.red, min(c.green, c.blue))) / 255f
        val weight = 0.02f + strong * strong
        r += c.red * weight; g += c.green * weight; b += c.blue * weight
        all += weight
    }
    if (all == 0f) return null
    val top = max(1f, max(r, max(g, b)) / all)
    fun channel(sum: Float) = (sum / all * 255f / top).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
}
