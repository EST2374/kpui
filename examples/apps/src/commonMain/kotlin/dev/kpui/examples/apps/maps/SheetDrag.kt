package dev.kpui.examples.apps.maps

import dev.kpui.*
import kotlin.math.abs

/**
 * A finger on a sheet that lies over the map, as Google Maps has them: dragged down it follows
 * the finger, and where it is let go decides what becomes of it (the caller's [dragZone]
 * handler). An entity of its own, so that the views that read [pull] are the ones that render
 * again while it moves.
 *
 * kpui's own `sheet` is a modal popover with a scrim; these sheets leave the map usable, so
 * they follow the finger themselves (FEEDBACK.md, 196).
 */
internal class SheetDrag : Entity() {
    /** How far the finger has the sheet from where it rests, down positive; 0 while nothing pulls. */
    var pull: Float by state(0f)
        private set

    /** Whether a finger has the sheet now: it follows at once instead of gliding. */
    var dragging: Boolean by state(false)
        private set

    /** How fast the finger that let go of the sheet was, in pixels a second, down positive. */
    var speed: Float by state(0f)
        private set

    /** Lets the sheet go from where it is as if the finger had rested. */
    fun stand() {
        speed = 0f
    }

    // Whether the last press became a drag. Its release still clicks what lies under the finger
    // (an app cannot take a press's click away), so the sheet's buttons ask [wasDrag] first.
    private var dragged = false
    private var pressed = false
    private var downY = 0f

    /** Whether the press that ended was a drag of the sheet, not a tap on what it started on. */
    val wasDrag: Boolean get() = dragged

    /**
     * Makes this element the part of a sheet that a finger drags it by: its handle and its
     * header. [onLetGo] gets where the finger left it ([pull]) and how fast it moved, in pixels
     * a second, down positive.
     */
    fun dragZone(zone: Div, onLetGo: (pull: Float, velocity: Float) -> Unit) {
        zone.onMouseDown { event ->
            pressed = true
            dragged = false
            downY = event.position.y
        }
        zone.onMouseMove { event ->
            if (!pressed || !event.isDragging) return@onMouseMove event.propagate()
            val moved = event.position.y - downY
            if (!dragged) {
                if (abs(moved) < SLOP) return@onMouseMove
                // From here on the press is the sheet's; nothing under it scrolls.
                dragged = true
                dragging = true
                downY += if (moved > 0f) SLOP else -SLOP
                event.window.holdPress()
            }
            pull = event.position.y - downY
        }
        zone.onMouseUp { event ->
            val was = dragging
            val at = pull
            pressed = false
            dragging = false
            if (was) speed = event.velocityY
            pull = 0f
            if (was) onLetGo(at, event.velocityY) else event.propagate()
        }
        zone.onPressCancel {
            pressed = false
            dragging = false
            speed = 0f
            pull = 0f
        }
    }

    companion object {
        /** How far a finger moves before a press is a drag. */
        const val SLOP = 8f

        /** How fast a finger has to be moving, in pixels a second, for a flick to count. */
        const val FLING = 800f
    }
}
