package dev.kpui.examples.apps.maps

import dev.kpui.*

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

    /**
     * Makes this element the part of a sheet that a finger drags it by: its handle and its
     * header. [onLetGo] gets where the finger left it ([pull]) and how fast it moved, in pixels
     * a second, down positive.
     */
    fun dragZone(zone: Div, onLetGo: (pull: Float, velocity: Float) -> Unit) {
        // How far the finger was when the press became a drag: the sheet starts from there, without a jump.
        var slop = 0f
        zone.onDrag(DragAxis.Vertical) { drag ->
            when (drag.phase) {
                GesturePhase.Start -> {
                    dragging = true
                    slop = 0f
                }
                GesturePhase.Move -> {
                    if (slop == 0f) slop = drag.movedY.coerceIn(-SLOP, SLOP)
                    pull = drag.movedY - slop
                }
                GesturePhase.End -> {
                    dragging = false
                    speed = drag.velocityY
                    pull = 0f
                    if (!drag.cancelled) onLetGo(drag.movedY - slop, drag.velocityY)
                }
            }
        }
    }

    companion object {
        /** How much of the way that made a press a drag the sheet leaves out. */
        private const val SLOP = 8f

        /** How fast a finger has to be moving, in pixels a second, for a flick to count. */
        const val FLING = 800f
    }
}
