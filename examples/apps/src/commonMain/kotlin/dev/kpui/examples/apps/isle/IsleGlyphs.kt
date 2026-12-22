package dev.kpui.examples.apps.isle

import dev.kpui.*
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.launcher.LauncherApp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A sign for an app that brings no icon, as filled shapes on a 24-unit grid: [shape] in white,
 * [cut] over it in the tile's colour, [inner] on that in white again. Layers instead of holes,
 * because [Mesh.extrude] fills a shape inside another rather than cutting it out.
 */
internal class IsleGlyph(val shape: String, val cut: String? = null, val inner: String? = null)

private fun disc(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"
private fun box(x: Float, y: Float, w: Float, h: Float) = "M$x ${y}h${w}v${h}h${-w}z"

/** A wheel of [teeth] teeth, or a sun of as many rays when they are [sharp]. */
private fun wheel(teeth: Int, outer: Float, inner: Float, sharp: Boolean): String = buildString {
    val step = 2f * PI.toFloat() / teeth
    for (i in 0 until teeth) {
        val corners = if (sharp) listOf(0f to outer, 0.5f to inner) else listOf(0f to inner, 0.12f to outer, 0.42f to outer, 0.54f to inner)
        for ((part, r) in corners) {
            val angle = (i + part) * step
            append(if (isEmpty()) "M" else "L").append(12f + r * sin(angle)).append(' ').append(12f - r * cos(angle))
        }
    }
    append('z')
}

private val glyphs: Map<String, IsleGlyph> = mapOf(
    "Phone" to IsleGlyph("M6.6 3.5h3l1.5 4-2.1 1.6a11.5 11.5 0 0 0 5.9 5.9l1.6-2.1 4 1.5v3a2 2 0 0 1-2 2A16.5 16.5 0 0 1 4.6 5.5a2 2 0 0 1 2-2z"),
    "Messages" to IsleGlyph("M4 4h16v12H10l-5 4.5V16H4z", disc(8f, 10f, 1.2f) + disc(12f, 10f, 1.2f) + disc(16f, 10f, 1.2f)),
    "Camera" to IsleGlyph("M3 7h4.5l1.8-2.8h5.4L16.500 7H21v12.500H3z", disc(12f, 13f, 4.2f), disc(12f, 13f, 2.4f)),
    "Browser" to IsleGlyph(disc(12f, 12f, 9f), "M17 7l-3.200 6.800L7 17l3.200-6.800z", disc(12f, 12f, 1.1f)),
    "Mail" to IsleGlyph(box(3f, 5f, 18f, 14f), "M4 7l1.200-1.200L12 11.500l6.800-5.700L20 7l-8 7z"),
    "Calendar" to IsleGlyph(
        box(4f, 4.5f, 16f, 15.5f),
        box(4f, 8.5f, 16f, 1.4f) + box(7f, 12f, 2.4f, 2.2f) + box(10.8f, 12f, 2.4f, 2.2f) + box(14.6f, 12f, 2.4f, 2.2f) + box(7f, 15.6f, 2.4f, 2.2f) + box(10.8f, 15.6f, 2.4f, 2.2f),
    ),
    "Clock" to IsleGlyph(disc(12f, 12f, 9f), "M11.200 6h1.700v5.700l4 2.400-.900 1.400-4.800-2.900z"),
    "Calculator" to IsleGlyph(
        box(5f, 3f, 14f, 18f),
        box(7.5f, 5.5f, 9f, 3.6f) + disc(8.8f, 12.4f, 1.1f) + disc(12f, 12.4f, 1.1f) + disc(15.2f, 12.4f, 1.1f) + disc(8.8f, 16.8f, 1.1f) + disc(12f, 16.8f, 1.1f) + disc(15.2f, 16.8f, 1.1f),
    ),
    "Contacts" to IsleGlyph(disc(12f, 8f, 4f) + "M4.500 20a7.500 7 0 0 1 15 0z"),
    "Files" to IsleGlyph("M3 5h6.500l2 2.500H21V19H3z", box(3f, 9.5f, 18f, 1.1f)),
    "Gallery" to IsleGlyph(box(3f, 4.5f, 18f, 15f), "M5 17l4.500-5.500 3.500 4 2.500-2.500L19 17z" + disc(15.8f, 8.5f, 1.5f)),
    "Maps" to IsleGlyph("M12 2.500a7 7 0 0 1 7 7C19 14.500 12 21.500 12 21.500S5 14.500 5 9.500a7 7 0 0 1 7-7z", disc(12f, 9.5f, 2.8f)),
    "Music" to IsleGlyph("M9 5.500l11-2.300v3.600L11 8.700V17H9z" + "M18 6h2v9h-2z" + disc(8f, 17.4f, 3f) + disc(17f, 15.4f, 3f)),
    "Notes" to IsleGlyph("M5 3h10l4 4v14H5z", box(8f, 9f, 8f, 1.3f) + box(8f, 12.4f, 8f, 1.3f) + box(8f, 15.8f, 5f, 1.3f)),
    "Podcasts" to IsleGlyph(disc(12f, 12f, 9f), disc(12f, 12f, 6.6f), disc(12f, 10.6f, 2.6f) + "M10.300 14h3.400l-.700 6h-2z"),
    "Recorder" to IsleGlyph(disc(12f, 12f, 9f), disc(12f, 12f, 6.8f), disc(12f, 12f, 4.6f)),
    "Settings" to IsleGlyph(wheel(8, 9.6f, 7.2f, sharp = false), disc(12f, 12f, 3.2f)),
    "Store" to IsleGlyph("M5 8h14l1.200 12.500H3.800z" + "M8 8V6.500a4 4 0 0 1 8 0V8h-1.700V6.500a2.300 2.300 0 0 0-4.600 0V8z", "M10 11.500v6l5-3z"),
    "Weather" to IsleGlyph(wheel(10, 10f, 7f, sharp = true), disc(12f, 12f, 5.4f), disc(12f, 12f, 4.4f)),
    "Wallet" to IsleGlyph("M3 6h16v2.500h2V19H3z", box(13.5f, 11.8f, 7.5f, 4f), disc(16f, 13.8f, 1f)),
    "Translate" to IsleGlyph("M3 4h11v9H9l-3 3v-3H3z" + "M15.500 9H21v9h-2v3l-3-3h-5v-3h4.500z"),
    "Fitness" to IsleGlyph(box(7f, 10.7f, 10f, 2.6f) + box(4.6f, 7f, 2.6f, 10f) + box(16.8f, 7f, 2.6f, 10f) + box(2.4f, 9.4f, 1.9f, 5.2f) + box(19.7f, 9.4f, 1.9f, 5.2f)),
    "News" to IsleGlyph(box(3f, 5f, 18f, 14f), box(5.2f, 7.4f, 6f, 5f) + box(13f, 7.4f, 5.8f, 1.3f) + box(13f, 10.8f, 5.8f, 1.3f) + box(5.2f, 14.6f, 13.6f, 1.3f)),
    "Terminal" to IsleGlyph(box(3f, 4.5f, 18f, 15f), "M6 8.200l1.200-1.200L11.200 11 7.200 15 6 13.800 8.800 11z" + box(12f, 14f, 5.5f, 1.5f)),
)

private val spareGlyphs = listOf(
    IsleGlyph(wheel(5, 10f, 4.4f, sharp = true)),
    IsleGlyph("M12 20.500s-8-5-8-10.800A4.500 4.500 0 0 1 12 7a4.500 4.500 0 0 1 8 2.700c0 5.800-8 10.800-8 10.800z"),
    IsleGlyph("M12 3l8 9-8 9-8-9z", "M12 8l3.500 4-3.500 4-3.500-4z"),
    IsleGlyph(disc(12f, 12f, 9f), disc(12f, 12f, 5f)),
)

/** The sign for [app]: its own when it is a well-known one, else one of a few, always the same. */
internal fun glyphOf(app: LauncherApp): IsleGlyph =
    glyphs[app.label] ?: spareGlyphs[abs(app.id.hashCode() % spareGlyphs.size)]

/** The colour of [app]'s tile when its icon does not give one. */
internal fun tintOf(app: LauncherApp): Color = hsla(app.hue, 0.46f, 0.45f)

/** [app]'s icon, or its sign on a drop, [side] wide: the flat twin of its 3D tile. */
internal fun ParentElement.isleIcon(app: LauncherApp, side: Px): Div = div {
    size(side); flexNone(); relative()
    val picture = app.icon
    if (picture != null) {
        img(picture) { size(side) }
    } else {
        val tint = tintOf(app)
        val glyph = glyphOf(app)
        val inset = Px(side.value * 0.19f)
        val inner = Px(side.value * 0.62f)
        drop(tint, side.value * 0.3f)
        fun layer(path: String?, color: Color) {
            if (path != null) icon(path) { absolute(); left(inset); top(inset); size(inner); color(color) }
        }
        layer(glyph.shape, Color.White)
        layer(glyph.cut, tint)
        layer(glyph.inner, Color.White)
    }
}
