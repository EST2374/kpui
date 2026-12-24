package dev.kpui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * A spring that takes a value to its target, for what a finger lets go of: a sheet, a page, a
 * drawer. Unlike a glide of a fixed length ([Easing]) it starts at the speed the value has, so
 * nothing jerks as the finger lifts, and a target that changes on the way turns the value round
 * from where it is and from how fast it is:
 *
 * ```
 * div {
 *     animate(if (dragging) pull else rest, Spring(), held = dragging, velocity = liftSpeed) { y ->
 *         translate(0.px, y.px)
 *     }
 * }
 * ```
 *
 * It never swings past its target (`docs/LOOK.md`: no bounce): it is damped just enough not to,
 * and becomes stiffer for a finger so fast that it would shoot over all the same.
 *
 * From rest it has arrived after [durationMillis], the last third of which only makes up the last
 * hundredth of the way: to the eye it is as quick as an [Easing.EaseOut] of three quarters of that
 * time. Let go of at speed it is there sooner, and a little later when the finger was moving
 * away from the target.
 */
class Spring(val durationMillis: Int = 320) {
    init {
        require(durationMillis > 0) { "A spring takes some time to get anywhere, but its duration is $durationMillis ms" }
    }

    /** How fast it closes in, per second: what is left shrinks by about this part of itself in a second. */
    internal val pace: Float get() = SETTLED_AT * 1000f / durationMillis

    override fun equals(other: Any?): Boolean = other is Spring && other.durationMillis == durationMillis

    override fun hashCode(): Int = durationMillis

    override fun toString(): String = "Spring($durationMillis ms)"

    private companion object {
        // Where (1 + x) * e^-x, what a critically damped spring has left of its way from rest,
        // falls to SpringGlide.NEAR.
        const val SETTLED_AT = 9.2334f
    }
}

/**
 * A value on a [Spring], stepped once a frame. Every step is worked out exactly from the time
 * that passed, so that the way is the same at 60 and at 120 frames a second.
 */
internal class SpringGlide(var value: Float) {
    var target = value
        private set

    /** Units of the value a second. */
    var speed = 0f
        private set

    /** Whether the value is on its way to [target]. */
    var moving = false
        private set

    // How fast this way closes in (see Spring.pace), and how long it is, which says when the
    // value is near enough: a value can count pixels or the parts of one.
    private var pace = 1f
    private var span = 0f

    /** The time [value] stands for. */
    var nanos = Long.MIN_VALUE
        private set

    /** Puts the value at [at], where it stays, as of [now]. */
    fun rest(at: Float, now: Long) {
        value = at
        target = at
        speed = 0f
        moving = false
        nanos = now
    }

    /** Sends the value from where it is to [to], starting at [velocity] at the time [since]. */
    fun go(to: Float, spring: Spring, velocity: Float, since: Long) {
        val off = value - to
        // Already there: a speed would only take it away and bring it back.
        if (off == 0f) return rest(to, since)
        target = to
        speed = velocity
        // Damped critically, it still passes the target when it comes in faster than
        // pace * distance. With this pace it comes in evenly slowing, and does not.
        val towards = if (off > 0f) -velocity else velocity
        pace = max(spring.pace, towards / abs(off))
        // A finger that was moving away takes it further before it turns.
        span = abs(off) + max(0f, -towards) / pace
        nanos = since
        moving = true
    }

    /** Moves the value on to where it is at [now]. */
    fun step(now: Long) {
        if (!moving) {
            nanos = now
            return
        }
        if (now <= nanos) return
        val dt = (now - nanos) / 1_000_000_000f
        nanos = now
        val off = value - target
        val left = exp(-pace * dt)
        val turn = speed + pace * off
        val rest = (off + turn * dt) * left
        speed = (speed - pace * turn * dt) * left
        val near = NEAR * span
        // Past the target it can only be by rounding, at the end of a way that slows evenly.
        if ((abs(rest) <= near && abs(speed) <= near * pace) || rest * off <= 0f) {
            rest(target, now)
        } else {
            value = target + rest
        }
    }

    private companion object {
        /** The part of its way that a value may still have before it and count as arrived. */
        const val NEAR = 0.001f
    }
}
