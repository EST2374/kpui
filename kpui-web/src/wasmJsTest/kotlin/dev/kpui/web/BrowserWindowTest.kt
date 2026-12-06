package dev.kpui.web

import dev.kpui.ThemeManager
import dev.kpui.ThemeMode
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.find
import dev.kpui.shows
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The browser host with the events a page gets: the gallery in a canvas of the test page, driven
 * by pointer, wheel, key, input, composition and paste events dispatched to the canvas and its
 * textarea, as a browser dispatches them.
 */
class BrowserWindowTest {
    @Test
    fun theGalleryTakesInputInAPage() = runTest(timeout = 5.minutes) {
        ThemeManager.mode = ThemeMode.Light
        makeCanvas("kpui-test", 1100, 760)
        val host = BrowserWindow.open("kpui-test", machineFonts()) { GalleryView() }
        try {
            assertTrue(host.drawsWithGpu, "Chrome draws with WebGPU (--enable-unsafe-webgpu)")
            nextFrame()
            val canvas = element("kpui-test")
            assertEquals((1100 * pixelRatio()).toInt(), canvasWidth(canvas), "the canvas has the device's pixels")
            val window = host.window

            // A click on the field focuses it, and the textarea takes the keys.
            val field = window.find { it.text == "Your name" }.single().bounds
            pointer(canvas, "pointerdown", field.x + 20, field.y + 5, "mouse")
            pointer(canvas, "pointerup", field.x + 20, field.y + 5, "mouse")
            nextFrame()
            val area = activeElement()
            assertEquals("TEXTAREA", tagName(area))

            // Typing: the textarea's input event carries the text.
            type(area, "abc")
            nextFrame()
            assertTrue(window.shows("Hello, abc"), "typed text")

            // An input method composes in place and commits.
            composition(area, "compositionstart", "")
            composition(area, "compositionupdate", "にほ")
            nextFrame()
            assertEquals("にほ", window.composition)
            composition(area, "compositionend", "日本")
            nextFrame()
            assertNull(window.composition)
            assertTrue(window.shows("Hello, abc日本"), "committed text")

            // A key kpui handles is not the browser's.
            assertTrue(key(area, "keydown", "Backspace", "Backspace"), "backspace was handled")
            nextFrame()
            assertTrue(window.shows("Hello, abc日"), "backspace")
            // A letter is left to the browser, which turns it into input.
            assertFalse(key(area, "keydown", "KeyX", "x"), "a letter is typed by the browser")

            // Pasting from the keyboard: the key waits for the paste event and its text.
            key(area, "keydown", "KeyV", "v", ctrl = true)
            paste(area, "!")
            nextFrame()
            assertTrue(window.shows("Hello, abc日!"), "pasted text")

            // A tap clicks: the counter's plus button counts.
            val plus = window.find { it.text == "+" }.first().bounds
            pointer(canvas, "pointerdown", plus.x + plus.width / 2, plus.y + plus.height / 2, "touch")
            pointer(canvas, "pointerup", plus.x + plus.width / 2, plus.y + plus.height / 2, "touch")
            nextFrame()
            assertTrue(window.find { it.text == "1" }.isNotEmpty(), "the tap clicked")

            // The wheel scrolls what is under the pointer, and the page does not scroll.
            val before = window.find { it.text == "To-dos" }.single().bounds.y
            assertTrue(wheel(canvas, 400f, 500f, 120.0), "the wheel was taken")
            nextFrame()
            val after = window.find { it.text == "To-dos" }.single().bounds.y
            assertTrue(kotlin.math.abs(before - 120f - after) < 0.5f, "wheel: $before to $after")

            // A finger dragged upwards scrolls by as much, and clicks nothing. It starts at the
            // page's right edge, not on the virtual list, which would scroll itself.
            pointer(canvas, "pointerdown", 1095f, 500f, "touch")
            for (step in 1..10) pointer(canvas, "pointermove", 1095f, 500f - 10f * step, "touch")
            // It rested before lifting, so it does not fling on.
            restFinger()
            pointer(canvas, "pointerup", 1095f, 400f, "touch")
            nextFrame()
            val dragged = window.find { it.text == "To-dos" }.single().bounds.y
            assertTrue(kotlin.math.abs(after - 100f - dragged) < 0.5f, "drag: $after to $dragged")
        } finally {
            host.close()
            removeElement("kpui-test")
            ThemeManager.mode = ThemeMode.System
        }
    }

    @Test
    fun keysHaveTheDesktopsNames() {
        assertEquals("enter", keyName("Enter", "Enter"))
        assertEquals("left", keyName("ArrowLeft", "ArrowLeft"))
        assertEquals("space", keyName("Space", " "))
        assertEquals("f5", keyName("F5", "F5"))
        assertEquals("a", keyName("KeyA", "A"))
        // A German layout: the key on the Y key types z, and shortcuts follow the letter.
        assertEquals("z", keyName("KeyY", "z"))
        // Shift+1 is still "1".
        assertEquals("1", keyName("Digit1", "!"))
        assertEquals(null, keyName("ShiftLeft", "Shift"))
        assertEquals(null, keyName("AudioVolumeUp", "AudioVolumeUp"))
    }
}

private fun makeCanvas(id: String, width: Int, height: Int) {
    js(
        """{
            const box = document.createElement('div');
            box.id = id + '-box';
            box.style.cssText = 'position: fixed; left: 0; top: 0; width: ' + width + 'px; height: ' + height + 'px;';
            const canvas = document.createElement('canvas');
            canvas.id = id;
            canvas.style.cssText = 'display: block; width: 100%; height: 100%;';
            box.appendChild(canvas);
            document.body.appendChild(box);
        }""",
    )
}

private fun removeElement(id: String) { js("document.getElementById(id + '-box').remove()") }

private fun element(id: String): JsAny = js("document.getElementById(id)")

private fun canvasWidth(canvas: JsAny): Int = js("canvas.width")

private fun activeElement(): JsAny = js("document.activeElement")

private fun tagName(element: JsAny): String = js("element.tagName")

private fun animationFrame(): Promise<JsAny?> = js("new Promise(resolve => requestAnimationFrame(() => setTimeout(() => resolve(null), 0)))")

/** Waits until the window drew what was asked for. */
private suspend fun nextFrame() {
    animationFrame().await<JsAny?>()
}

private fun pixelRatio(): Double = js("window.devicePixelRatio")

private fun sleep(millis: Int): Promise<JsAny?> = js("new Promise(resolve => setTimeout(() => resolve(null), millis))")

/** Longer than a finger may rest before lifting and still fling. */
private suspend fun restFinger() {
    sleep(100).await<JsAny?>()
}

private fun pointer(canvas: JsAny, type: String, x: Float, y: Float, pointerType: String) {
    js(
        """{
            const r = canvas.getBoundingClientRect();
            canvas.dispatchEvent(new PointerEvent(type, {
                bubbles: true, cancelable: true, pointerId: 1, pointerType, button: 0, buttons: type === 'pointerup' ? 0 : 1,
                clientX: r.left + x, clientY: r.top + y,
            }));
        }""",
    )
}

private fun type(area: JsAny, text: String) {
    js("{ area.value = text; area.dispatchEvent(new InputEvent('input', { data: text, inputType: 'insertText' })); }")
}

private fun composition(area: JsAny, type: String, data: String) {
    js("area.dispatchEvent(new CompositionEvent(type, { data }))")
}

/** Dispatches a key event and returns whether the page kept the browser from acting on it. */
private fun key(area: JsAny, type: String, code: String, key: String, ctrl: Boolean = false): Boolean = js(
    "!area.dispatchEvent(new KeyboardEvent(type, { code, key, ctrlKey: ctrl, bubbles: true, cancelable: true }))",
)

private fun paste(area: JsAny, text: String) {
    js(
        """{
            const data = new DataTransfer();
            data.setData('text/plain', text);
            area.dispatchEvent(new ClipboardEvent('paste', { clipboardData: data, bubbles: true, cancelable: true }));
        }""",
    )
}

/** Dispatches a wheel event of [deltaY] pixels and returns whether the page's scrolling was prevented. */
private fun wheel(canvas: JsAny, x: Float, y: Float, deltaY: Double): Boolean = js(
    """(() => {
        const r = canvas.getBoundingClientRect();
        return !canvas.dispatchEvent(new WheelEvent('wheel', {
            bubbles: true, cancelable: true, clientX: r.left + x, clientY: r.top + y, deltaY, deltaMode: 0,
        }));
    })()""",
)
