package dev.kpui.examples.apps

import dev.kpui.Color
import dev.kpui.Div
import dev.kpui.FontWeight
import dev.kpui.ParentElement
import dev.kpui.Px
import dev.kpui.bg
import dev.kpui.center
import dev.kpui.div
import dev.kpui.flexNone
import dev.kpui.hsla
import dev.kpui.linearGradient
import dev.kpui.px
import dev.kpui.rounded
import dev.kpui.roundedFull
import dev.kpui.row
import dev.kpui.size
import dev.kpui.text

/**
 * The glyphs both apps use, as SVG path data on a 24×24 grid. Drawn for these examples; the
 * ones meant to be filled say so, the rest are outlines for `icon(...) { stroke() }`.
 */
object AppIcons {
    /** Filled. */
    const val Play = "M7 4.5v15l13-7.5z"

    /** Filled. */
    const val Pause = "M6 4h4v16H6zM14 4h4v16h-4z"

    /** Filled. */
    const val Next = "M5 5v14l10-7zM17 5h2v14h-2z"

    /** Filled. */
    const val Previous = "M19 5v14L9 12zM5 5h2v14H5z"

    /** Filled. */
    const val Send = "M3 20.5 21 12 3 3.5 5.5 11 14 12l-8.5 1z"

    /** Filled: three dots in a row. */
    const val More = "M5 10.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3zM12 10.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3zM19 10.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3z"

    /** Filled: the same dots standing. */
    const val MoreVertical = "M12 3.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3zM12 10.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3zM12 17.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3z"

    const val Shuffle = "M3 7h4l10 10h4M3 17h4l3-3M14 10l3-3h4M18 4l3 3-3 3M18 14l3 3-3 3"
    const val Repeat = "M4 11V9a3 3 0 0 1 3-3h13M17 3l3 3-3 3M20 13v2a3 3 0 0 1-3 3H4M7 21l-3-3 3-3"
    const val Search = "M10.5 4a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM20 20l-4.8-4.8"
    const val Check = "M4.5 12.5 9 17 19.5 6.5"
    const val DoubleCheck = "M2 12.5 6.5 17 17 6.5M11.5 16l1 1L23 6.5"
    const val Back = "M15 5l-7 7 7 7"
    const val Home = "M3 11 12 3.5 21 11M5.5 9v11h13V9"
    const val Library = "M5 4v16M10 4v16M14.5 4.5l5 15"
    const val Volume = "M4 9h4l5-4.5v15L8 15H4zM16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12"
    const val Heart = "M12 20s-7.5-4.6-7.5-10A4.3 4.3 0 0 1 12 7.4 4.3 4.3 0 0 1 19.5 10c0 5.4-7.5 10-7.5 10z"
    const val Clock = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 7v5l3 2"
    const val Smile = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM8.5 14.5a4.5 4.5 0 0 0 7 0M9 9.5v1M15 9.5v1"
    const val Attach = "M12 5v14M5 12h14"
    const val Chat = "M4 5h16v11H9l-5 4z"
}

/** A round picture made of initials on a colour picked by [hue], for people without a photo. */
fun avatar(name: String, hue: Float, diameter: Px): Div = div {
    size(diameter); roundedFull(); flexNone(); row(); center()
    bg(hsla(hue, 0.45f, 0.52f))
    text(initials(name)) {
        size(Px(diameter.value * 0.38f)); weight(FontWeight.SemiBold); color(Color.White)
    }
}

/** Adds an [avatar] to this element. */
fun ParentElement.avatar(name: String, hue: Float, diameter: Px): Div =
    add(dev.kpui.examples.apps.avatar(name, hue, diameter))

/**
 * A stand-in for album art: a diagonal blend of two hues with the title's initials. The apps
 * ship no images, so every cover is drawn.
 */
fun cover(title: String, hueA: Float, hueB: Float, side: Px, radius: Px = 4.px): Div = div {
    size(side); flexNone(); rounded(radius); row(); center()
    bg(linearGradient(45f, hsla(hueA, 0.62f, 0.46f), hsla(hueB, 0.70f, 0.30f)))
    if (side.value >= 40f) {
        text(initials(title)) {
            size(Px(side.value * 0.32f)); weight(FontWeight.Bold); color(Color.White.withAlpha(0.92f))
        }
    }
}

/** Adds a [cover] to this element. */
fun ParentElement.cover(title: String, hueA: Float, hueB: Float, side: Px, radius: Px = 4.px): Div =
    add(dev.kpui.examples.apps.cover(title, hueA, hueB, side, radius))

/** The first letters of the first two words. */
internal fun initials(name: String): String =
    name.split(' ').filter { it.isNotBlank() && it[0].isLetterOrDigit() }.take(2)
        .joinToString("") { it.take(1).uppercase() }

/** Minutes and seconds, as players show them: `3:07`. */
internal fun formatDuration(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}
