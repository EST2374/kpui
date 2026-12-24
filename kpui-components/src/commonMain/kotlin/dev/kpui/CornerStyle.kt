package dev.kpui

/**
 * How a theme cuts the corners of its surfaces: buttons, fields, cards, menus and dialogs
 * ([Metrics.cornerStyle]). The sizes stay the theme's ([Metrics.radius]); this says what becomes
 * of them, so that one assignment gives a whole app another shape:
 *
 * ```
 * val theme = Theme.light().withCorners(CornerStyle.Drop)
 * ```
 *
 * A surface of your own takes part with [corners] instead of `rounded`. What is round for a
 * reason (an avatar, a switch, the ring of a radio button) keeps `roundedFull()`.
 */
enum class CornerStyle {
    /** Every corner the same: what `rounded(radius)` does. */
    Round,

    /** Three round corners and a nearly square one at the top right ([Metrics.dropCorner]). */
    Drop,

    /** Buttons round at both ends, everything else softer than [Round]. */
    Pill,

    /** Hardly rounded at all. */
    Square,

    /** Two round corners opposite each other, the others nearly square ([Metrics.dropCorner]). */
    Leaf,
}

/** A copy of this theme whose surfaces have [style], and with [radius] another size of corner. */
fun Theme.withCorners(style: CornerStyle, radius: Px = metrics.radius): Theme =
    copy(metrics = metrics.copy(cornerStyle = style, radius = radius))

// Past this a softer corner no longer reads as softer, only as a surface losing its corners.
private const val PILL_LIMIT = 28f

/** The radii of a surface whose corner would be [radius] in the [CornerStyle.Round] style. */
internal fun Metrics.radii(radius: Float, cornerStyle: CornerStyle = this.cornerStyle): Corners {
    val sharp = minOf(radius, dropCorner.value)
    return when (cornerStyle) {
        CornerStyle.Round -> Corners.all(radius)
        CornerStyle.Drop -> Corners(radius, sharp, radius, radius)
        CornerStyle.Pill -> Corners.all(maxOf(radius, minOf(radius * 1.6f, PILL_LIMIT)))
        CornerStyle.Square -> Corners.all(minOf(radius * 0.25f, 3f))
        CornerStyle.Leaf -> Corners(radius, sharp, radius, sharp)
    }
}

/**
 * Rounds the corners by [radius] the way the theme cuts them ([Metrics.cornerStyle]). In a theme
 * that says nothing about it this is `rounded(radius)`. With [cornerStyle] it is cut that way
 * whatever the theme says.
 */
fun <S : Styled> S.corners(radius: Px, cornerStyle: CornerStyle = theme.metrics.cornerStyle): S =
    apply { style.radii = theme.metrics.radii(radius.value, cornerStyle) }

/** The corners of a button: [corners], and round at both ends in the [CornerStyle.Pill] style. */
internal fun Div.buttonCorners(metrics: Metrics) {
    if (metrics.cornerStyle == CornerStyle.Pill) roundedFull() else style.radii = metrics.radii(metrics.radius.value)
}

/** The corners of a small control that is a pill by itself (a chip, a search field), unless the theme wants none round. */
internal fun Div.pillCorners(metrics: Metrics) {
    if (metrics.cornerStyle == CornerStyle.Square) style.radii = metrics.radii(metrics.radius.value) else roundedFull()
}
