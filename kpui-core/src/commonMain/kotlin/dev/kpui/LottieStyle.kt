package dev.kpui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * A layer style of a Lottie, what After Effects and Photoshop put around and into all that a
 * layer shows. [size], [distance] and [spread] are 0, and [opacity] is 100, in a file that does
 * not say; [spread] is what After Effects calls so outside a layer and "choke" inside it.
 */
internal class LottieStyle(
    val kind: Kind,
    private val color: LottieProp,
    private val opacity: LottieProp?,
    private val size: LottieProp?,
    private val angle: LottieProp?,
    private val distance: LottieProp?,
    private val spread: LottieProp?,
    private val source: LottieProp?,
) {
    /**
     * In the order they lie on each other, the lowest first; the layer is drawn after [Stroke],
     * in the colours [ColorOverlay] gives it. The numbers are the format's; bevels, satin and
     * gradient overlays, 5, 6 and 8, are not known here.
     */
    enum class Kind(val number: Int) {
        DropShadow(1), OuterGlow(3), Stroke(0), ColorOverlay(7), InnerGlow(4), InnerShadow(2);

        /** Whether it is drawn beneath the layer. */
        val isUnder: Boolean get() = this <= Stroke

        /** Whether it is drawn on the layer, and only there. */
        val isInside: Boolean get() = this >= InnerGlow
    }

    /** The style as it is at [frame]. */
    fun at(frame: Float): Now {
        val c = color.at(frame)
        fun value(prop: LottieProp?, otherwise: Float) = prop?.at(frame)?.get(0) ?: otherwise
        val wide = max(0f, value(size, 0f))
        // Where the light comes from, against the clock from the right: the shadow goes the other way.
        val light = value(angle, 0f) * PI.toFloat() / 180f
        val far = value(distance, 0f)
        // As in Photoshop: this much of the size is the shape grown, and what is left fades out.
        val solid = if (kind == Kind.Stroke) 1f else if (kind.isUnder) (value(spread, 0f) / 100f).coerceIn(0f, 1f) else 0f
        return Now(
            FloatArray(3) { c.getOrElse(it) { 0f }.coerceIn(0f, 1f) },
            (value(opacity, 100f) / 100f).coerceIn(0f, 1f) * c.getOrElse(3) { 1f }.coerceIn(0f, 1f),
            -far * cos(light), far * sin(light),
            wide * solid, wide * (1f - solid) * SIGMA,
            value(source, 1f) >= 1.5f,
        )
    }

    /**
     * The style at one frame: the layer's shape grown by [grows], blurred by [sigma] and moved by
     * ([x], [y]). [fromCenter] is a glow inside that is brightest in the middle and not at the edge.
     */
    class Now(
        val color: FloatArray, val opacity: Float, val x: Float, val y: Float, val grows: Float, val sigma: Float, val fromCenter: Boolean,
    )
}
