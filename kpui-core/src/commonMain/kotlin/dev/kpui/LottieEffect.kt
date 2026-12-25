package dev.kpui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * An effect of a Lottie's layer that gives its colours others, one by one: what After Effects
 * calls Fill, Tint and Tritone. [colors] are the colours that dark, middling and bright ones
 * become, or the one that all do; [amount] says how much of the change shows.
 */
internal class LottieEffect(private val kind: Kind, private val colors: List<LottieProp>, private val amount: LottieProp?) {
    enum class Kind { Fill, Tint, Tritone }

    /** The effect as it is at [frame]. */
    fun at(frame: Float): Tone {
        val now = FloatArray(3 * colors.size)
        for ((i, color) in colors.withIndex()) {
            val value = color.at(frame)
            for (c in 0..2) now[3 * i + c] = value.getOrElse(c) { 0f }.coerceIn(0f, 1f)
        }
        val said = amount?.at(frame)?.get(0)
        val share = when (kind) {
            Kind.Fill -> said ?: 1f
            Kind.Tint -> (said ?: 100f) / 100f
            // Here it says how much stays as it was.
            Kind.Tritone -> 1f - (said ?: 0f) / 100f
        }
        return Tone(kind, now, share.coerceIn(0f, 1f))
    }

    class Tone(private val kind: Kind, private val colors: FloatArray, private val share: Float) {
        /** Whether it gives everything the same colour. */
        val isFill: Boolean get() = kind == Kind.Fill

        /** Whether a mixture of two colours becomes the mixture of what those become. */
        val mixes: Boolean get() = kind != Kind.Tritone

        /** What [color] becomes. */
        fun of(color: Color): Color {
            val argb = color.argb
            // A fill's opacity is that of what it fills; the others go over what was there.
            if (kind == Kind.Fill) return Color((channel((argb ushr 24) / 255f * share) shl 24) or pack { colors[it] })
            fun own(c: Int) = ((argb ushr (16 - 8 * c)) and 0xFF) / 255f
            val bright = 0.2126f * own(0) + 0.7152f * own(1) + 0.0722f * own(2)
            val steps = colors.size / 3 - 1
            val at = (bright * steps).toInt().coerceIn(0, steps - 1)
            val into = bright * steps - at
            return Color(
                (argb and 0xFF000000.toInt()) or pack { c ->
                    val to = colors[3 * at + c] + (colors[3 * at + 3 + c] - colors[3 * at + c]) * into
                    own(c) + (to - own(c)) * share
                },
            )
        }

        override fun equals(other: Any?): Boolean =
            other is Tone && kind == other.kind && share == other.share && colors.contentEquals(other.colors)

        override fun hashCode(): Int = 31 * (31 * kind.hashCode() + colors.contentHashCode()) + share.hashCode()

        private inline fun pack(part: (Int) -> Float): Int = (channel(part(0)) shl 16) or (channel(part(1)) shl 8) or channel(part(2))

        private fun channel(value: Float): Int = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    }
}

/** After Effects' Gaussian Blur: how much of it, and in which directions (1 is both, 2 level, 3 upright). */
internal class LottieBlur(private val amount: LottieProp, private val directions: LottieProp?) {
    /** The blur's sigma at [frame]. */
    fun at(frame: Float): Float = max(0f, amount.at(frame)[0]) * SIGMA

    /** Whether it blurs in one direction only at [frame], a [Smear]. */
    fun isSmear(frame: Float): Boolean = directions != null && directions.at(frame)[0] >= 1.5f

    fun isUpright(frame: Float): Boolean = directions != null && directions.at(frame)[0] >= 2.5f
}

/** After Effects' Drop Shadow. */
internal class LottieShadow(
    private val color: LottieProp,
    private val opacity: LottieProp,
    private val direction: LottieProp,
    private val distance: LottieProp,
    private val softness: LottieProp,
    private val only: LottieProp,
) {
    fun at(frame: Float): Now {
        val c = color.at(frame)
        // Clockwise from straight up.
        val angle = direction.at(frame)[0] * PI.toFloat() / 180f
        val far = distance.at(frame)[0]
        return Now(
            FloatArray(3) { c.getOrElse(it) { 0f }.coerceIn(0f, 1f) },
            (opacity.at(frame)[0] / 255f).coerceIn(0f, 1f),
            far * sin(angle), -far * cos(angle),
            max(0f, softness.at(frame)[0]) * SIGMA,
            only.at(frame)[0] >= 0.5f,
        )
    }

    /** The shadow at one frame, moved by ([x], [y]); with [only], what throws it is not drawn. */
    class Now(val color: FloatArray, val opacity: Float, val x: Float, val y: Float, val sigma: Float, val only: Boolean)
}

/** The sigma of a blur for 1 of an effect's softness or blurriness. */
internal const val SIGMA = 0.3f
