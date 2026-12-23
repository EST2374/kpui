package dev.kpui.native

import dev.kpui.Element
import dev.kpui.InternalKpuiApi
import dev.kpui.Kpui
import dev.kpui.Rect
import dev.kpui.View
import dev.kpui.bg
import dev.kpui.div
import dev.kpui.mtAuto
import dev.kpui.native.sdl.*
import dev.kpui.percent
import dev.kpui.px
import dev.kpui.rgb
import dev.kpui.size
import kotlinx.cinterop.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.posix.memset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The SDL host with SDL's offscreen video driver, so it runs without a screen (in CI too):
 * SDL events go in as SDL would deliver them, and what the view saw and the window showed is
 * checked.
 */
class SdlWindowTest {
    private class Probe : View() {
        val log = ArrayList<String>()

        override fun render(): Element = div {
            size(200.px)
            div {
                size(100.px)
                bg(rgb(0xD63B30))
                onClick { log.add("click") }
                onTextInput { log.add("text $it") }
                onComposition { log.add("compose ${it.text} ${it.cursor}" + if (it.isCommit) " commit" else "") }
                caretBounds { Rect(10f, 20f, 1f, 16f) }
                onKeyDown { log.add("key ${it.key}" + if (it.modifiers.control) " ctrl" else "") }
                onScrollWheel { log.add("scroll ${it.deltaX} ${it.deltaY}") }
                onBack { log.add("back") }
                onFileDrop { log.add("drop ${it.paths} ${it.localPosition.x} ${it.localPosition.y}") }
                onFilesOver { log.add("files $it") }
            }
        }
    }

    /**
     * A view that fills the window and keeps a box on its bottom edge, as a phone's layout sits
     * on the keyboard's edge. The box takes text, and its caret is 20 down inside it.
     */
    private class Filling : View() {
        override fun render(): Element = div {
            size(100.percent)
            div {
                size(100.px)
                mtAuto()
                bg(rgb(0x2563EB))
                onTextInput { }
                caretBounds { Rect(10f, 20f, 1f, 16f) }
            }
        }
    }

    private lateinit var loop: EventLoop
    private lateinit var probe: Probe
    private lateinit var host: SdlWindow

    @BeforeTest
    fun open() {
        loop = EventLoop.start(videoDriver = "offscreen")
        probe = Probe()
        host = ApplicationScope(loop).window(title = "test", width = 200, height = 200) { probe }
        loop.step(0)
    }

    @AfterTest
    fun close() = host.close()

    /** Pushes an event for a window, as SDL would deliver it, and lets the loop handle it. */
    private fun send(type: UInt, id: UInt = host.id, fill: SDL_Event.() -> Unit) = memScoped {
        val event = alloc<SDL_Event>()
        memset(event.ptr, 0, sizeOf<SDL_Event>().convert())
        event.type = type
        event.window.windowID = id
        event.fill()
        check(SDL_PushEvent(event.ptr)) { sdlError() }
        loop.step(0)
    }

    private fun click(x: Float, y: Float, which: Int = SDL_BUTTON_LEFT, id: UInt = host.id) {
        for (type in listOf(SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP)) send(type, id) {
            button.button = which.toUByte()
            button.down = type == SDL_EVENT_MOUSE_BUTTON_DOWN
            button.clicks = 1u
            button.x = x
            button.y = y
        }
    }

    @Test
    fun theFrameReachesTheWindow() {
        // SDL's offscreen driver has no surface for WebGPU: the frames are drawn on the CPU.
        assertFalse(host.drawsWithGpu)
        // Inside the red box, and outside it on the window's white.
        assertEquals(0xFFD63B30.toInt(), host.shownPixel(50, 50))
        assertEquals(0xFFFFFFFF.toInt(), host.shownPixel(150, 150))
    }

    @Test
    fun mouseKeysTextAndWheelReachTheView() {
        click(50f, 50f)
        // The click focused the box, which takes text: SDL sends what is typed.
        memScoped {
            val typed = "é".cstr.ptr
            send(SDL_EVENT_TEXT_INPUT) { text.text = typed }
        }
        send(SDL_EVENT_KEY_DOWN) { key.key = 'a'.code.toUInt(); key.mod = SDL_KMOD_LCTRL.toUShort(); key.down = true }
        send(SDL_EVENT_KEY_DOWN) { key.key = SDLK_LEFT; key.down = true }
        send(SDL_EVENT_KEY_DOWN) { key.key = SDLK_LSHIFT; key.down = true } // a modifier alone is no key
        send(SDL_EVENT_MOUSE_WHEEL) { wheel.y = -1f; wheel.mouse_x = 50f; wheel.mouse_y = 50f }
        // Outside the box: nobody's click, and the box loses focus.
        click(150f, 150f)
        assertEquals(listOf("click", "text é", "key a ctrl", "key left", "scroll 0.0 48.0"), probe.log)
    }

    @Test
    fun theMouseBackButtonGoesBackAndClicksNothing() {
        click(50f, 50f, SDL_BUTTON_X1)
        click(50f, 50f, SDL_BUTTON_X2)
        assertEquals(listOf("back"), probe.log)
    }

    @Test
    fun filesLetGoOverTheWindowArriveTogether() {
        memScoped {
            fun drop(vararg paths: String, x: Float) {
                send(SDL_EVENT_DROP_BEGIN) { }
                for (path in paths) {
                    val sent = path.cstr.ptr
                    send(SDL_EVENT_DROP_FILE) { drop.x = x; drop.y = 50f; drop.data = sent }
                }
                send(SDL_EVENT_DROP_COMPLETE) { drop.x = x; drop.y = 50f }
            }
            drop("/tmp/a file.txt", "/tmp/ordner", x = 40f)
            // Beside the box nobody takes them, and the next drop does not bring them along.
            drop("/tmp/lost.txt", x = 150f)
            drop("/tmp/ä.kt", x = 60f)
        }
        assertEquals(listOf("drop [/tmp/a file.txt, /tmp/ordner] 40.0 50.0", "drop [/tmp/ä.kt] 60.0 50.0"), probe.log)
    }

    @Test
    fun filesDraggedOverTheWindowAreShownUntilTheyLeave() {
        send(SDL_EVENT_DROP_BEGIN) { }
        send(SDL_EVENT_DROP_POSITION) { drop.x = 40f; drop.y = 50f }
        send(SDL_EVENT_DROP_POSITION) { drop.x = 45f; drop.y = 50f }
        send(SDL_EVENT_DROP_POSITION) { drop.x = 150f; drop.y = 50f }
        send(SDL_EVENT_DROP_POSITION) { drop.x = 40f; drop.y = 50f }
        // Out of the window again, nothing was let go.
        send(SDL_EVENT_DROP_COMPLETE) { drop.x = 40f; drop.y = 50f }
        assertEquals(listOf("files true", "files false", "files true", "files false"), probe.log)
    }

    @Test
    fun whatAnInputMethodComposesReachesTheFocusedElement() {
        click(50f, 50f)
        memScoped {
            fun compose(composed: String, start: Int) = send(SDL_EVENT_TEXT_EDITING) {
                edit.text = composed.cstr.ptr
                edit.start = start
                edit.length = 0
            }
            compose("にほ", 1)
            // SDL counts the caret in characters; an emoji is two of Kotlin's.
            compose("a😀b", 2)
            compose("日本語", -1)
            val committed = "日本語".cstr.ptr
            send(SDL_EVENT_TEXT_INPUT) { text.text = committed }
        }
        assertEquals(
            listOf("click", "compose にほ 1", "compose a😀b 3", "compose 日本語 3", "compose 日本語 3 commit"),
            probe.log,
        )
        // After a frame SDL knows where the caret is, for the candidate window.
        loop.step(0)
        assertEquals(listOf(10, 20, 1, 16), host.sdlInputArea())
        assertEquals(3, utf16Offset("a😀b", 2))
        assertEquals(4, utf16Offset("a😀b", 9))
    }

    @Test
    fun aFocusedFieldStartsAndStopsTheTextEntryForTheKeyboard() {
        assertFalse(host.sdlTextInputActive())
        click(50f, 50f)
        // The on-screen keyboard (squeekboard, Maliit) is asked for on SDL's text input.
        assertTrue(host.sdlTextInputActive())
        // Clicking nowhere text can go ends it again.
        click(150f, 150f)
        assertFalse(host.sdlTextInputActive())
    }

    @Test
    fun theKeyboardShrinkingTheWindowLaysOutAndMovesTheCaretArea() {
        val filling = ApplicationScope(loop).window(title = "phone", width = 200, height = 200) { Filling() }
        try {
            loop.step(0)
            // The box sits on the bottom's left edge; above it, the window's white.
            assertEquals(0xFFFFFFFF.toInt(), filling.shownPixel(50, 50))
            assertEquals(0xFF2563EB.toInt(), filling.shownPixel(50, 150))
            // A tap on the box takes text, and the input method is told where the caret is.
            click(50f, 150f, id = filling.id)
            assertTrue(filling.sdlTextInputActive())
            assertEquals(listOf(10, 120, 1, 16), filling.sdlInputArea())
            // The keyboard's exclusive zone shrinks the window: the layout follows the new
            // bottom edge, and the caret area with it, so the candidate window stays above
            // the keyboard. SDL tells the smaller size with its own events.
            filling.sdlResize(200, 100)
            loop.step(0)
            assertEquals(0xFF2563EB.toInt(), filling.shownPixel(50, 50), "the box followed the bottom edge")
            assertEquals(listOf(10, 20, 1, 16), filling.sdlInputArea(), "the caret area followed the layout")
        } finally {
            filling.close()
        }
    }

    @OptIn(InternalKpuiApi::class)
    @Test
    fun aChangeOfThePixelsOrTheDisplayScaleRedraws() {
        var frames = 0
        host.window.onFrameStats = { frames++ }
        loop.step(0)
        assertEquals(0, frames)
        // Rotation arrives as a change of the pixel size, a fractional scale as one of the
        // display's scale. Both ask for a frame; whether the frame then has the right size and
        // scale needs a real display (the offscreen window keeps its 200 by 200).
        send(SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED) { window.data1 = 100; window.data2 = 200 }
        assertEquals(1, frames, "a pixel-size change draws again")
        send(SDL_EVENT_WINDOW_DISPLAY_SCALE_CHANGED) { }
        assertEquals(2, frames, "a display-scale change draws again")
    }

    @Test
    fun theUiDispatcherRunsWorkFromOtherThreadsOnTheLoop() {
        val ran = ArrayList<String>()
        CoroutineScope(Dispatchers.Default).launch {
            withContext(Kpui.uiDispatcher) { ran.add("on the loop") }
        }
        // The dispatch wakes the loop from the other thread; nothing else would.
        var turns = 0
        while (ran.isEmpty() && turns++ < 50) loop.step(100)
        assertEquals(listOf("on the loop"), ran)
    }

    @Test
    fun clipboardRoundTrips() {
        host.clipboardText = "kpui ✓"
        assertEquals("kpui ✓", host.clipboardText)
    }

    @Test
    fun keyNamesAreTheJvmHosts() {
        assertEquals("enter", keyName(SDLK_RETURN))
        assertEquals("f5", keyName(SDLK_F5))
        assertEquals("z", keyName('Z'.code.toUInt()))
        assertEquals("1", keyName('1'.code.toUInt()))
        assertEquals(null, keyName(SDLK_LCTRL))
    }
}
