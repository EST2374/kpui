package dev.kpui.examples.apps.gallery

import dev.kpui.Size
import kotlin.math.max
import kotlin.math.min

/** The most the viewer zooms in, over the size at which the photo fits the screen. */
internal const val MAX_ZOOM = 8f

/** Where a double tap zooms to. */
internal const val DOUBLE_TAP_ZOOM = 2.5f

/**
 * How the viewer shows its photo (G2): [scale] times the size at which it fits the stage, its
 * centre [x], [y] away from the stage's centre. A gesture makes a new one.
 */
internal data class PhotoZoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    /** Whether it is zoomed in at all; a drag then pans instead of turning the pages. */
    val zoomed: Boolean get() = scale > 1.001f

    /**
     * Zoomed to [to] (between 1 and [MAX_ZOOM]) about the point ([px], [py]) away from the
     * stage's centre, which stays where it is on the screen.
     */
    fun about(px: Float, py: Float, to: Float, fit: Size, stage: Size): PhotoZoom {
        val s = to.coerceIn(1f, MAX_ZOOM)
        val f = s / scale
        return PhotoZoom(s, px - (px - x) * f, py - (py - y) * f).clamped(fit, stage)
    }

    /**
     * Moved by [dx], [dy] as far as the photo's edges allow, and how much of [dx] was left over:
     * a drag past the edge goes on to the pages.
     */
    fun panned(dx: Float, dy: Float, fit: Size, stage: Size): Pair<PhotoZoom, Float> {
        val moved = PhotoZoom(scale, x + dx, y + dy)
        val kept = moved.clamped(fit, stage)
        return kept to (moved.x - kept.x)
    }

    /** With the photo's edges no further in than the stage's, and centred where it is smaller. */
    fun clamped(fit: Size, stage: Size): PhotoZoom {
        val hx = max(0f, (fit.width * scale - stage.width) / 2)
        val hy = max(0f, (fit.height * scale - stage.height) / 2)
        return PhotoZoom(scale, x.coerceIn(-hx, hx), y.coerceIn(-hy, hy))
    }
}

/**
 * The size at which a photo of [width] × [height] pixels fits [stage] whole; the stage's own
 * where the photo's size is not known.
 */
internal fun fitted(width: Int, height: Int, stage: Size): Size {
    if (width <= 0 || height <= 0 || stage.width <= 0f || stage.height <= 0f) return stage
    val f = min(stage.width / width, stage.height / height)
    return Size(width * f, height * f)
}
