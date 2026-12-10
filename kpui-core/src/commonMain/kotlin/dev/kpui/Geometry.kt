package dev.kpui

import kotlin.jvm.JvmInline
import kotlin.math.max
import kotlin.math.min

/**
 * The size of one column or row of a grid (`gridCols`, `gridRows`): a length ([Px], or a
 * [Fraction] of the grid's content box), [Auto] (as wide as the content, stretched into space
 * left over), a share of the free space ([Fr], written `1.fr`), or [MinMax] of two of them.
 */
sealed interface GridTrack

/** A length used for sizes and insets: absolute ([Px]), relative to the parent ([Fraction]) or [Auto]. */
sealed interface Length : GridTrack

/**
 * A share of a grid's free space, as CSS's `fr`: tracks of `1.fr` and `2.fr` divide what the
 * other tracks leave in the ratio 1 : 2. Like CSS, such a track is never narrower than the
 * narrowest its content can be; `minmax(0.px, 1.fr)` lets it be.
 */
data class Fr(val value: Float) : GridTrack

/**
 * A track at least [min] and at most [max] large, as CSS's `minmax()`. [min] is a length or
 * [Auto] (the content's smallest size); [max] is a length, [Auto] (the content's largest size)
 * or an [Fr] share.
 */
data class MinMax(val min: Length, val max: GridTrack) : GridTrack {
    init {
        require(max !is MinMax) { "minmax() takes a length, auto or fr as its maximum, not another minmax()" }
    }
}

/** A track between [min] and [max], see [MinMax]: `minmax(0.px, 1.fr)`, `minmax(120.px, auto)`. */
fun minmax(min: Length, max: GridTrack): MinMax = MinMax(min, max)

/** A share of a grid's free space, see [Fr]. */
val Int.fr: Fr get() = Fr(toFloat())

/** A share of a grid's free space, see [Fr]. */
val Float.fr: Fr get() = Fr(this)

/** Logical pixels. One logical pixel is one density-independent pixel on every platform. */
@JvmInline
value class Px(val value: Float) : Length {
    operator fun plus(other: Px) = Px(value + other.value)
    operator fun minus(other: Px) = Px(value - other.value)
    operator fun times(factor: Float) = Px(value * factor)
    operator fun times(factor: Int) = Px(value * factor)
    operator fun div(divisor: Float) = Px(value / divisor)
    operator fun unaryMinus() = Px(-value)
    override fun toString() = "${value}px"

    companion object {
        val Zero = Px(0f)
    }
}

/** A fraction of the parent's size along the same axis, `1f` being 100 %. */
data class Fraction(val value: Float) : Length

/** Let the layout decide. */
data object Auto : Length

val Int.px: Px get() = Px(toFloat())
val Float.px: Px get() = Px(this)
val Double.px: Px get() = Px(toFloat())

val Int.percent: Fraction get() = Fraction(this / 100f)
val Float.percent: Fraction get() = Fraction(this / 100f)

/** 100 % of the parent. */
val full: Fraction = Fraction(1f)
val auto: Auto = Auto

/**
 * The length in pixels, or NaN if it is [Auto] or a fraction of a [parent] size that is itself
 * unknown (NaN). Layout uses NaN where an API would use `null`, so that no number is boxed.
 */
internal fun Length.resolve(parent: Float): Float = when (this) {
    is Px -> value
    is Fraction -> parent * value
    // Not `Auto ->`, which compares with the object: on Kotlin/Native that is a call to its
    // equals and a check that the object exists, five times per child in every layout (M9).
    else -> Float.NaN
}

data class Point(val x: Float, val y: Float) {
    operator fun plus(other: Point) = Point(x + other.x, y + other.y)
    operator fun minus(other: Point) = Point(x - other.x, y - other.y)

    companion object {
        val Zero = Point(0f, 0f)
    }
}

data class Size(val width: Float, val height: Float) {
    companion object {
        val Zero = Size(0f, 0f)
    }
}

data class Rect(val x: Float, val y: Float, val width: Float, val height: Float) {
    val left: Float get() = x
    val top: Float get() = y
    val right: Float get() = x + width
    val bottom: Float get() = y + height
    val origin: Point get() = Point(x, y)
    val size: Size get() = Size(width, height)
    val center: Point get() = Point(x + width / 2f, y + height / 2f)
    val isEmpty: Boolean get() = width <= 0f || height <= 0f

    fun contains(p: Point): Boolean = p.x >= x && p.x < right && p.y >= y && p.y < bottom

    fun intersect(other: Rect): Rect {
        val l = max(left, other.left)
        val t = max(top, other.top)
        val r = min(right, other.right)
        val b = min(bottom, other.bottom)
        return Rect(l, t, max(0f, r - l), max(0f, b - t))
    }

    /** Shrinks the rect by [edges] (grows it for negative values). */
    fun inset(edges: Edges): Rect = Rect(
        x + edges.left,
        y + edges.top,
        max(0f, width - edges.left - edges.right),
        max(0f, height - edges.top - edges.bottom),
    )

    fun inset(all: Float): Rect = inset(Edges.all(all))

    fun offset(dx: Float, dy: Float): Rect = Rect(x + dx, y + dy, width, height)

    companion object {
        val Zero = Rect(0f, 0f, 0f, 0f)
        fun ltrb(left: Float, top: Float, right: Float, bottom: Float) = Rect(left, top, right - left, bottom - top)
    }
}

data class Edges(val top: Float, val right: Float, val bottom: Float, val left: Float) {
    val horizontal: Float get() = left + right
    val vertical: Float get() = top + bottom
    val isZero: Boolean get() = top == 0f && right == 0f && bottom == 0f && left == 0f
    val isUniform: Boolean get() = top == right && right == bottom && bottom == left

    operator fun plus(other: Edges) =
        Edges(top + other.top, right + other.right, bottom + other.bottom, left + other.left)

    companion object {
        val Zero = Edges(0f, 0f, 0f, 0f)
        fun all(value: Float) = Edges(value, value, value, value)
    }
}

data class Corners(val topLeft: Float, val topRight: Float, val bottomRight: Float, val bottomLeft: Float) {
    val isZero: Boolean get() = topLeft == 0f && topRight == 0f && bottomRight == 0f && bottomLeft == 0f

    /** Radii clamped so that neighbouring corners never overlap inside a box of the given size. */
    fun clampTo(width: Float, height: Float): Corners {
        val limit = min(width, height) / 2f
        if (topLeft <= limit && topRight <= limit && bottomRight <= limit && bottomLeft <= limit) return this
        return Corners(min(topLeft, limit), min(topRight, limit), min(bottomRight, limit), min(bottomLeft, limit))
    }

    /** Radii of a shape inset by [edges], as used for the inner edge of a border. */
    fun shrink(edges: Edges): Corners = Corners(
        max(0f, topLeft - max(edges.top, edges.left)),
        max(0f, topRight - max(edges.top, edges.right)),
        max(0f, bottomRight - max(edges.bottom, edges.right)),
        max(0f, bottomLeft - max(edges.bottom, edges.left)),
    )

    companion object {
        val Zero = Corners(0f, 0f, 0f, 0f)
        fun all(value: Float) = Corners(value, value, value, value)
    }
}
