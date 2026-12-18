package dev.kpui.native

import dev.kpui.Element
import dev.kpui.View
import dev.kpui.div
import dev.kpui.native.sdl.*
import dev.kpui.px
import dev.kpui.size
import kotlinx.cinterop.*
import platform.posix.memset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Touch in the SDL host (roadmap M11 part 3): SDL's finger events reach the window's common
 * gestures, and the mouse events SDL makes of a finger do not count twice.
 */
class SdlTouchTest {
    private class Probe : View() {
        val log = ArrayList<String>()

        override fun render(): Element = div {
            size(200.px)
            onClick { log.add("click ${it.pointer}") }
            onMouseDown { log.add("down ${it.pointer} ${it.position.x.toInt()},${it.position.y.toInt()}") }
            onMouseUp { log.add("up ${it.pointer}") }
            onPinch { log.add("pinch ${it.phase}") }
        }
    }

    private lateinit var loop: EventLoop
    private lateinit var probe: Probe
    private lateinit var host: SdlWindow

    @BeforeTest
    fun open() {
        loop = EventLoop.start(videoDriver = "offscreen")
        probe = Probe()
        host = ApplicationScope(loop).window(title = "touch", width = 200, height = 200) { probe }
        loop.step(0)
    }

    @AfterTest
    fun close() = host.close()

    private fun send(type: UInt, fill: SDL_Event.() -> Unit) = memScoped {
        val event = alloc<SDL_Event>()
        memset(event.ptr, 0, sizeOf<SDL_Event>().convert())
        event.type = type
        event.fill()
        check(SDL_PushEvent(event.ptr)) { sdlError() }
        loop.step(0)
    }

    /** Finger [finger] at ([x], [y]) in the window's pixels, at [millis] on SDL's clock. */
    private fun finger(type: UInt, finger: ULong, x: Float, y: Float, millis: Long, window: UInt = host.id) = send(type) {
        tfinger.touchID = 7uL
        tfinger.fingerID = finger
        tfinger.x = x / 200f
        tfinger.y = y / 200f
        tfinger.timestamp = (millis * 1_000_000L).toULong()
        tfinger.windowID = window
    }

    /** The mouse events SDL makes of a finger, which the host leaves out. */
    private fun touchMouse(type: UInt, x: Float, y: Float) = send(type) {
        button.windowID = host.id
        button.which = UInt.MAX_VALUE
        button.button = SDL_BUTTON_LEFT.toUByte()
        button.down = type == SDL_EVENT_MOUSE_BUTTON_DOWN
        button.clicks = 1u
        button.x = x
        button.y = y
    }

    @Test
    fun aTapIsATouchClickAndSdlsMouseCopyIsLeftOut() {
        finger(SDL_EVENT_FINGER_DOWN, 42uL, 50f, 60f, 1000)
        touchMouse(SDL_EVENT_MOUSE_BUTTON_DOWN, 50f, 60f)
        finger(SDL_EVENT_FINGER_UP, 42uL, 50f, 60f, 1050)
        touchMouse(SDL_EVENT_MOUSE_BUTTON_UP, 50f, 60f)
        assertEquals(listOf("down Touch 50,60", "up Touch", "click Touch"), probe.log)
    }

    @Test
    fun aFingerWithoutAWindowGoesToTheOnlyOne() {
        finger(SDL_EVENT_FINGER_DOWN, 1uL, 20f, 30f, 1000, window = 0u)
        finger(SDL_EVENT_FINGER_UP, 1uL, 20f, 30f, 1040, window = 0u)
        assertEquals(listOf("down Touch 20,30", "up Touch", "click Touch"), probe.log)
    }

    @Test
    fun twoFingersPinchAndACancelEndsTheTouchWithoutAClick() {
        // SDL's finger ids are large; kpui's pointer ids stay apart all the same.
        finger(SDL_EVENT_FINGER_DOWN, 0x1_0000_0001uL, 50f, 50f, 1000)
        finger(SDL_EVENT_FINGER_DOWN, 0x2_0000_0001uL, 150f, 150f, 1010)
        finger(SDL_EVENT_FINGER_MOTION, 0x2_0000_0001uL, 170f, 170f, 1030)
        finger(SDL_EVENT_FINGER_UP, 0x2_0000_0001uL, 170f, 170f, 1050)
        finger(SDL_EVENT_FINGER_UP, 0x1_0000_0001uL, 50f, 50f, 1060)
        assertEquals("pinch Start", probe.log.first { it.startsWith("pinch") })
        assertEquals("pinch End", probe.log.last { it.startsWith("pinch") })
        probe.log.clear()

        finger(SDL_EVENT_FINGER_DOWN, 3uL, 50f, 50f, 2000)
        send(SDL_EVENT_FINGER_CANCELED) {
            tfinger.touchID = 7uL
            tfinger.fingerID = 3uL
            tfinger.windowID = host.id
        }
        finger(SDL_EVENT_FINGER_UP, 3uL, 50f, 50f, 2040)
        assertEquals(false, probe.log.any { it.startsWith("click") }, probe.log.toString())
    }
}
