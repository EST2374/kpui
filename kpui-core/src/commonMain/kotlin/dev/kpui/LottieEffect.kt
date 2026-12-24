package dev.kpui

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

        private inline fun pack(part: (Int) -> Float): Int = (channel(part(0)) shl 16) or (channel(part(1)) shl 8) or channel(part(2))

        private fun channel(value: Float): Int = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    }
}
