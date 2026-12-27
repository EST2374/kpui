package dev.kpui.web

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Whether a phone's keyboard is open, told from the height it takes from the page: a browser
 * says nothing when the user closes it with the back button or the keyboard's own arrow, and
 * leaves the focus where it was. A keyboard that floats over the page takes nothing and is
 * not noticed.
 */
internal class SoftKeyboard {
    private var width = 0.0
    private var tallest = 0.0
    private var lowest = 0.0

    /** Whether it is open, as far as the page can tell. */
    var isOpen = false
        private set

    /** The part of the page that can be seen is [width] by [height] now; returns whether the keyboard closed with that. */
    fun resized(width: Double, height: Double): Boolean {
        if (abs(width - this.width) > 1.0) {
            // The phone was turned, or this is the first size: heights are compared anew.
            this.width = width
            tallest = height
            lowest = height
            return false
        }
        tallest = max(tallest, height)
        lowest = min(lowest, height)
        if (height - lowest > KEYBOARD) {
            lowest = height
            isOpen = false
            return true
        }
        if (tallest - height > KEYBOARD) isOpen = true
        return false
    }

    private companion object {
        /** More than the browser's own bars take as they come and go, less than any keyboard, in CSS pixels. */
        const val KEYBOARD = 120.0
    }
}
