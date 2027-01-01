package dev.kpui

import kotlin.math.abs
import kotlin.math.min

/**
 * What was last seen behind a system bar: by a host in the pixels where the scene does not tell
 * the colour, and by the window where it does, so that the bar's signs stay as they are when a
 * picture moves in, until the host has looked at it.
 */
internal class SeenGround {
    private var page: Boolean? = null

    /** The colour there on average, `null` while nobody looked or where the window lets others through. */
    var color: Color? = null
        private set

    /** Whether it is dark. On a middling colour it stays as it was, so that the signs do not flicker. */
    var isDark: Boolean? = null
        private set

    /** This, as seen on a page that calls itself [dark]. Another page opened: what was seen before is not on it. */
    fun on(dark: Boolean?): SeenGround {
        if (page != dark) see(null)
        page = dark
        return this
    }

    /** Takes [seen]; whether it differs from the last by more than one notices. */
    fun see(seen: Color?): Boolean {
        val before = color
        if (seen == null) {
            color = null
            isDark = null
            return before != null
        }
        if (before != null && !differs(before, seen)) return false
        color = seen
        val light = seen.luminance()
        isDark = when {
            light < DARK_BELOW -> true
            light > LIGHT_ABOVE -> false
            else -> isDark ?: (light < DARK_OR_LIGHT)
        }
        return true
    }

    private fun differs(a: Color, b: Color): Boolean =
        abs(a.red - b.red) > SAME || abs(a.green - b.green) > SAME || abs(a.blue - b.blue) > SAME

    private companion object {
        const val SAME = 4
    }
}

/**
 * When to look at the pixels behind the system bars. A look makes the graphics chip hand its
 * pixels back, so it is not taken for each frame: soon after the first one, then a few times a
 * second while what is there changes, ever more seldom while frames come and it stays the same
 * (an animation elsewhere on the page), and not at all without frames. The last frame of a
 * movement is always looked at.
 */
internal class BarGlances {
    private var wait = OFTEN
    private var lastFrame = Long.MIN_VALUE
    private var pending = false
    private var frameSince = false

    /**
     * A frame was drawn at [now] with something behind a bar that the scene does not tell: how
     * many milliseconds from now to look, or -1 when that is not to be asked again, as a look
     * is on its way already.
     */
    fun frame(now: Long): Long {
        // After a rest something new begins, a finger on the map for one.
        if (lastFrame == Long.MIN_VALUE || now - lastFrame > REST) wait = OFTEN
        lastFrame = now
        if (pending) {
            frameSince = true
            return -1
        }
        pending = true
        return wait
    }

    /** The look begins: frames from here on are not in it. */
    fun looking() {
        frameSince = false
    }

    /** It is over, and [changed] says whether it saw something new: as [frame], when to look again. */
    fun looked(changed: Boolean): Long {
        wait = if (changed) OFTEN else min(wait * 2, SELDOM)
        pending = frameSince
        return if (pending) wait else -1
    }

    /** Nothing is unknown any more, or the look never came to be. */
    fun stop() {
        pending = false
        frameSince = false
        wait = OFTEN
    }

    private companion object {
        const val OFTEN = 100L
        const val SELDOM = 1600L
        const val REST = 500L
    }
}

/**
 * The colour of [count] pixels on average, or `null` where they are not opaque: the wallpaper or
 * another window shows through there, which the window's own pixels say nothing about.
 */
internal fun averageOfPixels(pixels: IntArray, count: Int): Color? {
    if (count == 0) return null
    var alpha = 0L
    var red = 0L
    var green = 0L
    var blue = 0L
    for (i in 0 until count) {
        val pixel = pixels[i]
        alpha += pixel ushr 24
        red += pixel shr 16 and 0xFF
        green += pixel shr 8 and 0xFF
        blue += pixel and 0xFF
    }
    if (alpha < count * 250L) return null
    return rgb(((red / count).toInt() shl 16) or ((green / count).toInt() shl 8) or (blue / count).toInt())
}
