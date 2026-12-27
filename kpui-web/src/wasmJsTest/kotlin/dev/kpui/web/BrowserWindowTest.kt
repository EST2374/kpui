package dev.kpui.web

import dev.kpui.*
import dev.kpui.examples.gallery.GalleryView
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
            assertEquals(BrowserRenderer.WebGpu, host.renderer, "Chrome draws with WebGPU (--enable-unsafe-webgpu)")
            assertTrue(host.drawsWithGpu)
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

            // The textarea is described to keyboards as a line of text: corrected, with
            // suggestions (no autocomplete="off"), no capitals at sentence starts.
            assertEquals("on", attribute(area, "autocorrect"))
            assertEquals("off", attribute(area, "autocapitalize"))
            assertNull(attribute(area, "autocomplete"))
            assertEquals("done", attribute(area, "enterkeyhint"))

            // Typing: the browser puts the text in the textarea and says `input`. The textarea
            // keeps it, as the field does: a keyboard reads the words before the caret there.
            type(area, "abc")
            nextFrame()
            assertTrue(window.shows("Hello, abc!"), "typed text")
            assertEquals("abc", value(area), "the textarea mirrors the field")

            // An input method composes in place and commits.
            compose(area, "にほ")
            nextFrame()
            assertEquals("にほ", window.composition)
            assertEquals("abcにほ", value(area))
            commit(area, "日本")
            nextFrame()
            assertNull(window.composition)
            assertTrue(window.shows("Hello, abc日本!"), "committed text")

            // A key kpui handles is not the browser's, and what it did is in the textarea.
            assertTrue(key(area, "keydown", "Backspace", "Backspace"), "backspace was handled")
            assertEquals("abc日", value(area), "the key's deletion reached the textarea at once")
            nextFrame()
            assertTrue(window.shows("Hello, abc日!"), "backspace")
            // A letter is left to the browser, which turns it into input.
            assertFalse(key(area, "keydown", "KeyX", "x"), "a letter is typed by the browser")

            // A phone's keyboard deletes in the textarea, which no key event says.
            deleteBackward(area, 1)
            nextFrame()
            assertTrue(window.shows("Hello, abc!"), "the keyboard's backspace")
            // It takes the word up again to offer others, goes on with it, and corrects it.
            composeRegion(area, 0, 3)
            nextFrame()
            assertEquals("abc", window.composition, "the word that was there is composed again")
            compose(area, "abcd")
            nextFrame()
            assertEquals(ImeText("abcd", 4, 4, 0, 4), window.imeText)
            commit(area, "abed ")
            nextFrame()
            assertNull(window.composition)
            assertTrue(window.shows("Hello, abed!"), "the correction")
            assertEquals("abed ", value(area))
            // It moves the caret, which the browser says with `selectionchange`.
            select(area, 2, 2)
            nextFrame()
            assertEquals(ImeText("abed ", 2, 2), window.imeText, "the keyboard's caret")
            // And a key moves it in the field, which the textarea follows.
            key(area, "keydown", "End", "End")
            assertEquals(5, selectionStart(area))
            key(area, "keydown", "Backspace", "Backspace")
            nextFrame()
            assertEquals(ImeText("abed", 4, 4), window.imeText, "the space is gone")

            // Pasting from the keyboard: the key waits for the paste event and its text.
            key(area, "keydown", "KeyV", "v", ctrl = true)
            paste(area, "!")
            nextFrame()
            assertTrue(window.shows("Hello, abed!!"), "pasted text")
            assertEquals("abed!", value(area))

            // The text area is prose: sentences start with a capital and Enter breaks the line.
            val notes = window.find { it.text == "Notes, as many lines as you like" }.single().bounds
            pointer(canvas, "pointerdown", notes.x + 20, notes.y + 5, "mouse")
            pointer(canvas, "pointerup", notes.x + 20, notes.y + 5, "mouse")
            nextFrame()
            assertEquals("sentences", attribute(area, "autocapitalize"))
            assertEquals("enter", attribute(area, "enterkeyhint"))
            assertEquals("", value(area), "the other field's text, which is empty")
            type(area, "One")
            type(area, "\n")
            type(area, "two")
            nextFrame()
            assertEquals(ImeText("One\ntwo", 7, 7), window.imeText)
            assertEquals("One\ntwo", value(area))

            // A tap clicks: the counter's plus button counts.
            val plus = window.find { it.text == "+" }.first().bounds
            pointer(canvas, "pointerdown", plus.x + plus.width / 2, plus.y + plus.height / 2, "touch")
            pointer(canvas, "pointerup", plus.x + plus.width / 2, plus.y + plus.height / 2, "touch")
            nextFrame()
            assertTrue(window.find { it.text == "1" }.isNotEmpty(), "the tap clicked")
            // The button has the focus now: the textarea holds nothing of the field any more.
            assertEquals("CANVAS", tagName(activeElement()))
            assertEquals("", value(area))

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

    /**
     * With [BrowserWindow.backButton] the browser's back button closes what is open in the
     * window instead of leaving the page: the window keeps an entry in the page's history
     * while it has somewhere to go back to, and takes it out when the app closes that itself.
     */
    @Test
    fun aPhonesKeyboardStaysClosedUntilAFieldIsTappedAgain() = runTest(timeout = 5.minutes) {
        // Reported from a phone: after a text field was used once, every tap on the page opened
        // the keyboard. The textarea kept the page's focus, and a browser opens the keyboard
        // for each tap while a text field has it.
        ThemeManager.mode = ThemeMode.Light
        makeCanvas("kpui-keyboard", 400, 760)
        val host = BrowserWindow.open("kpui-keyboard", machineFonts(), renderer = BrowserRenderer.Cpu) {
            object : View() {
                var name by state("")
                var sent by state(0)
                var taps by state(0)
                override fun render(): Element = surface {
                    col(); gap(20.px); p(20.px)
                    textField(name, style = { id("name"); onSubmit { sent++ } }) { name = it }
                    div { id("free"); h(200.px); onClick { taps++ }; text("$sent sent, $taps taps") }
                }
            }
        }
        try {
            nextFrame()
            val canvas = element("kpui-keyboard")
            val window = host.window
            suspend fun tap(id: String) {
                val at = window.boundsOf(id).center
                pointer(canvas, "pointerdown", at.x, at.y, "touch")
                pointer(canvas, "pointerup", at.x, at.y, "touch")
                nextFrame()
            }
            host.viewport(400.0, 760.0)
            tap("name")
            val area = activeElement()
            assertEquals("TEXTAREA", tagName(area))
            host.viewport(400.0, 460.0)
            type(area, "Mila")

            // Done: the field has what was typed and is left.
            key(area, "keydown", "Enter", "Enter")
            nextFrame()
            assertTrue(window.shows("1 sent, 0 taps"))
            assertNull(window.focused, "Done leaves the field")
            assertEquals("CANVAS", tagName(activeElement()))
            host.viewport(400.0, 760.0)
            tap("free")
            assertTrue(window.shows("1 sent, 1 taps"))
            assertEquals("CANVAS", tagName(activeElement()), "a tap elsewhere opens nothing")

            // The back button closes the keyboard, which only the page's height says.
            tap("name")
            assertEquals("TEXTAREA", tagName(activeElement()))
            host.viewport(400.0, 460.0)
            host.viewport(400.0, 760.0)
            nextFrame()
            assertNull(window.focused, "so does closing the keyboard")
            assertEquals("CANVAS", tagName(activeElement()))

            // A computer's Enter leaves the field as it is, for the next line of a list.
            tap("name")
            key(area, "keydown", "Enter", "Enter")
            nextFrame()
            assertTrue(window.shows("2 sent, 1 taps"))
            assertEquals("TEXTAREA", tagName(activeElement()))

            // A finger beside a focused field whose keyboard never opened takes the page's focus
            // away before the browser sees the tap; a key brings it back.
            sleep(1100).await<JsAny?>()
            val at = window.boundsOf("free").center
            pointer(canvas, "pointerdown", at.x, at.y, "touch")
            assertEquals("CANVAS", tagName(activeElement()))
            pointer(canvas, "pointercancel", at.x, at.y, "touch")
            assertTrue(window.focused != null)
            key(canvas, "keydown", "KeyX", "x")
            assertEquals("TEXTAREA", tagName(activeElement()))
        } finally {
            host.close()
        }
    }

    @Test
    fun theBrowsersBackButtonIsTheWindowsBack() = runTest(timeout = 5.minutes) {
        makeCanvas("kpui-back", 300, 200)
        val view = Pages()
        val host = BrowserWindow.open("kpui-back", machineFonts()) { view }
        try {
            nextFrame()
            val before = historyLength()
            view.open = true
            nextFrame()
            assertEquals(before, historyLength(), "nothing in the history unless the page asks for it")

            host.backButton = true
            assertEquals(before + 1, historyLength(), "an entry for the open page")
            assertTrue(historyIsOurs())

            // The user goes back: the page closes, and the browser stays where it is.
            historyBack()
            sleep(100).await<JsAny?>()
            nextFrame()
            assertFalse(view.open, "back closed the page")
            assertFalse(historyIsOurs())

            // The app closes the page itself: the entry goes, and the step is not taken for the user's.
            view.open = true
            nextFrame()
            assertTrue(historyIsOurs())
            view.open = false
            nextFrame()
            sleep(100).await<JsAny?>()
            assertFalse(historyIsOurs(), "the entry left with the page")
            view.open = true
            nextFrame()
            assertTrue(view.open && historyIsOurs(), "the window's own step back closed nothing")

            // Back twice while there is still somewhere to go: the entry is put in again.
            historyBack()
            sleep(100).await<JsAny?>()
            nextFrame()
            assertFalse(view.open)
        } finally {
            host.close()
            sleep(100).await<JsAny?>()
        }
    }

    /** Settings a page keeps with [BrowserStorage] are there again for the next page. */
    @OptIn(ExperimentalKpuiApi::class)
    @Test
    fun settingsStayInTheBrowsersStorage() {
        clearStored("kpui-test/")
        val first = LocalStorageSettingsHost("kpui-test")
        assertEquals(emptyMap(), first.read("notes"))
        first.write("notes", "sort", "newest")
        first.write("notes", "columns", "3")
        first.write("other", "sort", "oldest")
        first.write("notes", "columns", null)
        assertEquals(mapOf("sort" to "newest"), LocalStorageSettingsHost("kpui-test").read("notes"))
        assertEquals(mapOf("sort" to "oldest"), LocalStorageSettingsHost("kpui-test").read("other"))
        assertEquals(emptyMap(), LocalStorageSettingsHost("kpui").read("notes"), "another program's settings are its own")
        clearStored("kpui-test/")
    }

    /**
     * Touches go to the window's gestures, as on Android: a finger that stays is a long press,
     * two quick taps a double tap, two fingers a pinch, and a fast drag over a list flings it on.
     */
    @Test
    fun touchesMakeTheWindowsGestures() = runTest(timeout = 5.minutes) {
        makeCanvas("kpui-touch", 400, 600)
        val log = ArrayList<String>()
        val handle = ScrollHandle()
        val view = Gestures(log, handle)
        val host = BrowserWindow.open("kpui-touch", machineFonts()) { view }
        try {
            nextFrame()
            val canvas = element("kpui-touch")

            // Held past the long press's time: the long press, and no click when it lifts.
            pointer(canvas, "pointerdown", 50f, 50f, "touch")
            sleep(450).await<JsAny?>()
            nextFrame()
            assertEquals(listOf("long"), log, "the page's own timer fired the long press")
            pointer(canvas, "pointerup", 50f, 50f, "touch")
            nextFrame()
            assertEquals(listOf("long"), log, "no click after a long press")

            // Two quick taps.
            log.clear()
            for (tap in 0 until 2) {
                pointer(canvas, "pointerdown", 50f, 50f, "touch")
                pointer(canvas, "pointerup", 50f, 50f, "touch")
            }
            nextFrame()
            assertEquals(listOf("click 1", "click 2", "double"), log)

            // Two fingers, each with its own pointer id, spread from 100 to 200 apart.
            log.clear()
            pointer(canvas, "pointerdown", 150f, 200f, "touch", pointerId = 7)
            pointer(canvas, "pointerdown", 250f, 200f, "touch", pointerId = 9)
            for (step in 1..5) {
                pointer(canvas, "pointermove", 150f - 10f * step, 200f, "touch", pointerId = 7)
                pointer(canvas, "pointermove", 250f + 10f * step, 200f, "touch", pointerId = 9)
            }
            pointer(canvas, "pointerup", 300f, 200f, "touch", pointerId = 9)
            pointer(canvas, "pointerup", 100f, 200f, "touch", pointerId = 7)
            nextFrame()
            assertEquals("pinch Start", log.first())
            assertEquals("pinch End", log.last())
            assertEquals(2f, view.zoom, 0.01f, "the span doubled")
            assertFalse(log.any { it.startsWith("click") }, "a pinch is no click: $log")

            // A quick flick up over the list, lifted while still moving: the list goes on.
            pointer(canvas, "pointerdown", 50f, 480f, "touch")
            for (step in 1..6) {
                frameLater()
                pointer(canvas, "pointermove", 50f, 480f - 15f * step, "touch")
            }
            pointer(canvas, "pointerup", 50f, 390f, "touch")
            val lifted = handle.scrollY
            assertTrue(lifted in 80f..91f, "the drag scrolled with the finger: $lifted")
            repeat(20) { nextFrame() }
            assertTrue(handle.scrollY > lifted + 50f, "the fling went on: $lifted to ${handle.scrollY}")
        } finally {
            host.close()
            removeElement("kpui-touch")
        }
    }

    /**
     * A page whose browser has no WebGPU: the canvas shows, drawn with WebGL 2, what the CPU
     * reference draws of the same window, the right way up; and when the browser takes the
     * context away and gives it back, the window goes on and draws the same again.
     */
    @Test
    fun withoutWebGpuAPageDrawsWithWebGl() = runTest(timeout = 5.minutes) {
        ThemeManager.mode = ThemeMode.Light
        makeCanvas("kpui-webgl", 1100, 760)
        val host = BrowserWindow.open("kpui-webgl", machineFonts(), renderer = BrowserRenderer.WebGl) { GalleryView() }
        try {
            assertEquals(BrowserRenderer.WebGl, host.renderer)
            assertTrue(host.drawsWithGpu)
            nextFrame()
            val canvas = element("kpui-webgl")
            val gl = webGlOf(canvas)
            val width = canvasWidth(canvas)
            val height = canvasHeight(canvas)

            val reference = HeadlessWindow(machineFonts(), 1100, 760, scale = pixelRatio().toFloat()) { GalleryView() }
            val expected = try {
                reference.render().copyOf()
            } finally {
                reference.dispose()
            }
            assertEquals(expected.size, width * height)
            // A canvas keeps its pixels only until the browser has shown them: read at once.
            host.drawFrame()
            val drawn = canvasPixels(gl, width, height)
            assertEquals(0, glError(gl), "WebGL error")
            keepPicture("page-webgl", width, height, drawn)
            assertTrue(far(expected, drawn) <= drawn.size / 100, "WebGL in the page against the CPU: ${far(expected, drawn)} pixels differ")

            // The browser takes the context away: the window still takes input, and draws nothing.
            val lose = loseContextExtension(gl)
            loseContext(lose)
            sleep(50).await<JsAny?>()
            assertTrue(isContextLost(gl))
            val plus = host.window.find { it.text == "+" }.first().bounds
            pointer(canvas, "pointerdown", plus.x + plus.width / 2, plus.y + plus.height / 2, "mouse")
            pointer(canvas, "pointerup", plus.x + plus.width / 2, plus.y + plus.height / 2, "mouse")
            pointer(canvas, "pointerleave", 0f, 0f, "mouse")
            nextFrame()
            assertTrue(host.window.find { it.text == "1" }.isNotEmpty(), "the click counted while the context was lost")

            // It is back, with none of its textures and programs: the next frame has them again.
            restoreContext(lose)
            sleep(50).await<JsAny?>()
            assertFalse(isContextLost(gl))
            nextFrame()
            host.drawFrame()
            val restored = canvasPixels(gl, width, height)
            assertEquals(0, glError(gl), "WebGL error")
            keepPicture("page-webgl-restored", width, height, restored)
            // The same picture but for the counter, which reads 1 now.
            assertTrue(far(drawn, restored) <= drawn.size / 100, "after the context came back: ${far(drawn, restored)} pixels differ")
            assertTrue(far(drawn, restored) > 0, "the counter changed")
        } finally {
            host.close()
            removeElement("kpui-webgl")
            ThemeManager.mode = ThemeMode.System
        }
    }

    /**
     * Screen readers in a page (M8): until one presses the hidden button, the page holds only
     * that; then the window's semantics are ARIA elements over the canvas, where each element is
     * drawn, kept up to date, and what a screen reader does to them reaches the window.
     */
    @Test
    fun screenReadersFindTheWindowsElements() = runTest(timeout = 5.minutes) {
        ThemeManager.mode = ThemeMode.Light
        makeCanvas("kpui-a11y", 1100, 760)
        val host = BrowserWindow.open("kpui-a11y", machineFonts()) { GalleryView() }
        try {
            nextFrame()
            val canvas = element("kpui-a11y")
            val window = host.window
            assertFalse(host.screenReader)
            assertEquals(0, semanticElements("[data-kpui-node]"), "nothing built without a screen reader")
            val enable = semanticElement("button[data-kpui-enable]")!!
            assertEquals("Turn on screen reader support", textOf(enable))

            // A screen reader presses the button: the elements are there at once.
            click(enable)
            assertTrue(host.screenReader)
            assertNull(semanticElement("button[data-kpui-enable]:not([hidden])"), "the button is out of the way")
            val plus = semanticElement("[role=button][aria-label='+']")!!
            val heading = semanticElement("[role=heading][aria-label='Counter']")!!
            assertEquals("2", attribute(heading, "aria-level"))
            val agree = semanticElement("[role=checkbox][aria-label='I agree to the terms']")!!
            assertEquals("false", attribute(agree, "aria-checked"))
            val volume = semanticElement("[role=slider][aria-label='Volume']")!!
            assertEquals("40 %", attribute(volume, "aria-valuetext"))
            assertTrue(semanticElements("[role=textbox][aria-label='Your name']") == 1)

            // Each element lies where its element is drawn, so touch exploration finds it.
            val drawn = window.find { it.text == "+" }.first().bounds
            val box = boxOf(plus, canvas)
            assertTrue(kotlin.math.abs(box[0] - drawn.x) < 24 && kotlin.math.abs(box[1] - drawn.y) < 24, "+ at ${box.toList()}, drawn at $drawn")
            assertTrue(box[0] <= drawn.x + 0.5f && box[1] <= drawn.y + 0.5f && box[0] + box[2] >= drawn.right - 0.5f && box[1] + box[3] >= drawn.bottom - 0.5f, "+'s element covers its text")
            assertEquals("none", style(semanticElement("[data-kpui-semantics]")!!, "pointerEvents"), "the mouse still reaches the canvas")

            // A screen reader's press is the window's click; the elements follow.
            click(plus)
            nextFrame()
            assertTrue(window.find { it.text == "1" }.isNotEmpty(), "the press counted")
            click(agree)
            nextFrame()
            assertEquals("true", attribute(agree, "aria-checked"))

            // The screen reader moves the page's focus onto the slider: the window focuses it,
            // and the arrow keys it then sends step it.
            focus(volume)
            nextFrame()
            assertTrue(key(volume, "keydown", "ArrowRight", "ArrowRight"), "the slider took the key")
            nextFrame()
            assertEquals("45 %", attribute(volume, "aria-valuetext"), "one step")
            assertTrue(same(volume, activeElement()), "the slider keeps the focus")

            // Tab in the window moves the page's focus with it, so the screen reader reads it.
            assertTrue(key(volume, "keydown", "Tab", "Tab"))
            nextFrame()
            val next = activeElement()
            assertTrue(!same(next, volume) && semanticElementContains(next), "focus went on to ${attribute(next, "aria-label")}")

            // A text field focused by the screen reader hands it the textarea, named as the field.
            click(semanticElement("[role=textbox][aria-label='Your name']")!!)
            nextFrame()
            val area = activeElement()
            assertEquals("TEXTAREA", tagName(area))
            assertEquals("Your name", attribute(area, "aria-label"))
            assertNull(attribute(area, "aria-hidden"))

            // Turned off, the elements go and the button is back.
            host.screenReader = false
            assertEquals(0, semanticElements("[data-kpui-node]"))
            assertTrue(semanticElement("button[data-kpui-enable]:not([hidden])") != null)
            assertEquals("true", attribute(area, "aria-hidden"))
        } finally {
            host.close()
            removeElement("kpui-a11y")
            ThemeManager.mode = ThemeMode.System
        }
        assertNull(semanticElement("[data-kpui-semantics]"), "closing takes the layer out of the page")
    }

    /**
     * A page's element for a platform view lies behind the canvas where the view is, and the
     * canvas lets it show there, with every renderer, but for what kpui paints over it.
     */
    @Test
    fun aPagesElementShowsWhereItsPlatformViewIs() = runTest(timeout = 5.minutes) {
        for (renderer in listOf(BrowserRenderer.Cpu, BrowserRenderer.WebGl, BrowserRenderer.WebGpu)) {
            // What a canvas drawn with WebGPU holds cannot be read in a headless Chrome: that the
            // renderer cuts holes as the others do is RenderersTest's.
            val readable = renderer != BrowserRenderer.WebGpu
            fun check(argb: Long, canvas: JsAny, x: Int, y: Int, what: String) {
                if (readable) assertEquals(argb.toInt(), pixelOf(canvas, x, y), "$renderer: $what")
            }
            makeCanvas("kpui-behind", 200, 160)
            val scroll = ScrollHandle()
            var hidden = false
            var clicks = 0
            val host = BrowserWindow.open("kpui-behind", machineFonts(), background = rgb(0x336699), renderer = renderer) {
                object : View() {
                    override fun render(): Element = div {
                        sizeFull(); overflowYScroll(); scrollbars(false); trackScroll(scroll)
                        div {
                            h(400.px); wFull(); flexNone(); bg(rgb(0x204060)); relative()
                            if (!hidden) platformView("video") {
                                absolute(); left(20.px); top(30.px); w(100.px); h(80.px); bg(rgb(0xFF8800))
                                onClick { clicks++ }
                            }
                            div { absolute(); left(40.px); top(50.px); w(20.px); h(20.px); bg(rgb(0xFFFFFF)) }
                        }
                    }
                }
            }
            try {
                assertEquals(renderer, host.renderer)
                nextFrame()
                val canvas = element("kpui-behind")
                host.drawFrame()
                check(0xFFFF8800, canvas, 100, 80, "without one, what the view paints itself")

                val video = newBox()
                host.addPlatformView("video", video)
                assertEquals(video, host.platformView("video"))
                nextFrame()
                host.drawFrame()
                assertEquals("20,30,100,80", boxIn(video, canvas), "$renderer")
                assertEquals("visible", visibilityOf(video))
                assertTrue(isBefore(video, canvas), "$renderer: it is behind the canvas")
                check(0, canvas, 100, 80, "a hole")
                check(0xFFFFFFFF, canvas, 50, 60, "what lies over it")
                check(0xFF204060, canvas, 10, 10, "beside it")
                pointer(canvas, "pointerdown", 100f, 80f, "mouse")
                pointer(canvas, "pointerup", 100f, 80f, "mouse")
                assertEquals(1, clicks, "$renderer: presses are kpui's")

                // Scrolled half out of the window it is cut there.
                scroll.scrollTo(0f, 70f)
                nextFrame()
                assertEquals("20,-40,100,80", boxIn(video, canvas))
                assertEquals("inset(40px 0px 0px)", clipOf(video))
                scroll.scrollTo(0f, 200f)
                nextFrame()
                assertEquals("hidden", visibilityOf(video), "$renderer: out of sight")
                scroll.scrollTo(0f, 0f)
                nextFrame()
                assertEquals("visible", visibilityOf(video))

                hidden = true
                host.window.refresh()
                nextFrame()
                host.drawFrame()
                assertEquals("hidden", visibilityOf(video), "$renderer: its view is gone")
                check(0xFF204060, canvas, 100, 80, "no hole any more")
                host.removePlatformView("video")
                assertFalse(isInPage(video))
                assertNull(host.platformView("video"))
                val other = newBox()
                host.addPlatformView("other", other)
                assertTrue(isInPage(other))
                host.close()
                assertFalse(isInPage(other), "$renderer: a closed window takes them along")
            } finally {
                host.close()
                removeElement("kpui-behind")
            }
        }
    }

    /** A page that asks for the CPU gets it, as `?cpu` in its address does. */
    @Test
    fun aPageCanAskForTheCpu() = runTest(timeout = 5.minutes) {
        makeCanvas("kpui-cpu", 320, 240)
        val host = BrowserWindow.open("kpui-cpu", machineFonts(), renderer = BrowserRenderer.Cpu) { GalleryView() }
        try {
            assertEquals(BrowserRenderer.Cpu, host.renderer)
            assertFalse(host.drawsWithGpu)
            nextFrame()
        } finally {
            host.close()
            removeElement("kpui-cpu")
        }
    }

    /** How many pixels of [a] and [b] differ by more than 8 in a colour channel. */
    private fun far(a: IntArray, b: IntArray): Int {
        var count = 0
        for (i in a.indices) {
            var d = 0
            for (shift in 0 until 24 step 8) {
                d = maxOf(d, kotlin.math.abs(((a[i] ushr shift) and 0xFF) - ((b[i] ushr shift) and 0xFF)))
            }
            if (d > 8) count++
        }
        return count
    }

    /** What [gl]'s canvas holds, as ARGB, row after row from the top. */
    private fun canvasPixels(gl: JsAny, width: Int, height: Int): IntArray {
        val rgba = readInts(jsGlRead(gl, null, width, height), width * height)
        for (i in rgba.indices) {
            val p = rgba[i]
            rgba[i] = (p and 0xFF00FF00.toInt()) or ((p and 0xFF) shl 16) or ((p ushr 16) and 0xFF)
        }
        return rgba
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

    @Test
    fun aKeyTypesWhatItsEventSays() {
        assertEquals("!", typedBy("!", Modifiers(shift = true)))
        assertEquals("A", typedBy("A", Modifiers(shift = true)))
        assertEquals(" ", typedBy(" ", Modifiers.None))
        assertEquals("\uD83D\uDE00", typedBy("\uD83D\uDE00", Modifiers.None))
        assertEquals(null, typedBy("Enter", Modifiers.None))
        assertEquals(null, typedBy("Dead", Modifiers.None))
        assertEquals(null, typedBy("c", Modifiers(control = true)))
        assertEquals(null, typedBy("c", Modifiers(meta = true)))
        // AltGr+Q on a German Windows.
        assertEquals("@", typedBy("@", Modifiers(control = true, alt = true)))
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

private fun newBox(): JsAny = js("document.createElement('div')")

private fun isInPage(element: JsAny): Boolean = js("element.isConnected")

private fun visibilityOf(element: JsAny): String = js("getComputedStyle(element).visibility")

private fun clipOf(element: JsAny): String = js("getComputedStyle(element).clipPath")

private fun isBefore(element: JsAny, canvas: JsAny): Boolean =
    js("Boolean(element.compareDocumentPosition(canvas) & Node.DOCUMENT_POSITION_FOLLOWING) && getComputedStyle(canvas).position !== 'static'")

/** Where [element] is on [canvas], in the page's pixels. */
private fun boxIn(element: JsAny, canvas: JsAny): String = js(
    """(() => {
        const a = element.getBoundingClientRect(), b = canvas.getBoundingClientRect();
        return [a.x - b.x, a.y - b.y, a.width, a.height].map(Math.round).join();
    })()""",
)

/** What [canvas] holds at a point of the page's, as ARGB: read in the frame that drew it. */
private fun pixelOf(canvas: JsAny, x: Int, y: Int): Int = js(
    """(() => {
        const context = new OffscreenCanvas(1, 1).getContext('2d');
        const scale = canvas.width / canvas.clientWidth;
        context.drawImage(canvas, Math.floor((x + 0.5) * scale), Math.floor((y + 0.5) * scale), 1, 1, 0, 0, 1, 1);
        const [r, g, b, a] = context.getImageData(0, 0, 1, 1).data;
        return a << 24 | r << 16 | g << 8 | b;
    })()""",
)

private fun removeElement(id: String) { js("document.getElementById(id + '-box').remove()") }

private fun element(id: String): JsAny = js("document.getElementById(id)")

private fun canvasWidth(canvas: JsAny): Int = js("canvas.width")

private fun canvasHeight(canvas: JsAny): Int = js("canvas.height")

/** The WebGL context the canvas already has. */
private fun webGlOf(canvas: JsAny): JsAny = js("canvas.getContext('webgl2')")

private fun glError(gl: JsAny): Int = js("gl.getError()")

private fun isContextLost(gl: JsAny): Boolean = js("gl.isContextLost()")

/** The extension that takes a context away and gives it back, as a browser does on its own. */
private fun loseContextExtension(gl: JsAny): JsAny = js("gl.getExtension('WEBGL_lose_context')")

private fun loseContext(extension: JsAny) { js("extension.loseContext()") }

private fun restoreContext(extension: JsAny) { js("extension.restoreContext()") }

private fun activeElement(): JsAny = js("document.activeElement")

private fun tagName(element: JsAny): String = js("element.tagName")

private fun animationFrame(): Promise<JsAny?> = js("new Promise(resolve => requestAnimationFrame(() => setTimeout(() => resolve(null), 0)))")

/** Waits until the window drew what was asked for. */
private suspend fun nextFrame() {
    animationFrame().await<JsAny?>()
}

private fun pixelRatio(): Double = js("window.devicePixelRatio")

private fun sleep(millis: Int): Promise<JsAny?> = js("new Promise(resolve => setTimeout(() => resolve(null), millis))")

/** A finger moving as a phone reports it, about once a frame. */
private suspend fun frameLater() {
    sleep(16).await<JsAny?>()
}

/** Longer than a finger may rest before lifting and still fling. */
private suspend fun restFinger() {
    sleep(150).await<JsAny?>()
}

private fun pointer(canvas: JsAny, type: String, x: Float, y: Float, pointerType: String, pointerId: Int = 1) {
    js(
        """{
            const r = canvas.getBoundingClientRect();
            canvas.dispatchEvent(new PointerEvent(type, {
                bubbles: true, cancelable: true, pointerId, pointerType, button: 0, buttons: type === 'pointerup' ? 0 : 1,
                clientX: r.left + x, clientY: r.top + y,
            }));
        }""",
    )
}

// What a browser does for a keyboard, in Chrome's order: the textarea changes, then the events
// say so. `setRangeText` and `setSelectionRange` make the browser's own `selectionchange` too.

private fun type(area: JsAny, text: String) {
    js(
        """{
            area.setRangeText(text, area.selectionStart, area.selectionEnd, 'end');
            area.dispatchEvent(new InputEvent('input', { data: text, inputType: 'insertText' }));
        }""",
    )
}

/** A phone keyboard's backspace (Android's `deleteSurroundingText`): no key, only the text. */
private fun deleteBackward(area: JsAny, count: Int) {
    js(
        """{
            area.setRangeText('', area.selectionStart - count, area.selectionEnd, 'end');
            area.dispatchEvent(new InputEvent('input', { inputType: 'deleteContentBackward' }));
        }""",
    )
}

/** One step of an input method: `compositionstart` at the first, `compositionupdate`, the text, `input`. */
private fun compose(area: JsAny, text: String) {
    js(
        """{
            if (area.kpuiComposed === undefined) {
                area.kpuiComposed = [area.selectionStart, area.selectionEnd];
                area.dispatchEvent(new CompositionEvent('compositionstart', { data: area.value.substring(area.selectionStart, area.selectionEnd) }));
            }
            const [from, to] = area.kpuiComposed;
            area.dispatchEvent(new CompositionEvent('compositionupdate', { data: text }));
            area.setRangeText(text, from, to, 'end');
            area.kpuiComposed = [from, from + text.length];
            area.dispatchEvent(new InputEvent('input', { data: text, inputType: 'insertCompositionText', isComposing: true }));
        }""",
    )
}

/** Android's `setComposingRegion`: the text from [from] to [to] is composed from now on, unchanged. */
private fun composeRegion(area: JsAny, from: Int, to: Int) {
    js(
        """{
            const word = area.value.substring(from, to);
            area.kpuiComposed = [from, to];
            area.dispatchEvent(new CompositionEvent('compositionstart', { data: word }));
            area.dispatchEvent(new CompositionEvent('compositionupdate', { data: word }));
        }""",
    )
}

/** The input method commits [text] in place of what it composed. */
private fun commit(area: JsAny, text: String) {
    if (composedText(area) != text) compose(area, text)
    endComposition(area, text)
}

private fun endComposition(area: JsAny, text: String) {
    js("{ delete area.kpuiComposed; area.dispatchEvent(new CompositionEvent('compositionend', { data: text })); }")
}

private fun composedText(area: JsAny): String =
    js("area.kpuiComposed === undefined ? '' : area.value.substring(area.kpuiComposed[0], area.kpuiComposed[1])")

private fun select(area: JsAny, start: Int, end: Int) { js("area.setSelectionRange(start, end)") }

private fun value(area: JsAny): String = js("area.value")

private fun selectionStart(area: JsAny): Int = js("area.selectionStart")

private fun attribute(area: JsAny, name: String): String? = js("area.getAttribute(name)")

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

/** What [BrowserWindowTest.theBrowsersBackButtonIsTheWindowsBack] goes back in: a page that is open or not. */
private class Pages : View() {
    var open by state(false)

    override fun render(): Element = div {
        sizeFull()
        if (open) onBack { open = false }
    }
}

private fun historyLength(): Int = js("history.length")

private fun historyIsOurs(): Boolean = js("!!(history.state && history.state.kpui)")

private fun historyBack() { js("history.back()") }

private fun clearStored(prefix: String) {
    js("{ for (const key of Object.keys(localStorage)) if (key.startsWith(prefix)) localStorage.removeItem(key); }")
}

/** What [BrowserWindowTest.touchesMakeTheWindowsGestures] touches: an area to press, one to pinch, a list. */
private class Gestures(private val log: MutableList<String>, private val handle: ScrollHandle) : View() {
    /** The product of the pinch's steps: how far it zoomed in all. */
    var zoom = 1f

    override fun render(): Element = div {
        div {
            h(100.px)
            onLongPress { log += "long" }
            onClick { log += "click ${it.clickCount}" }
            onDoubleTap { log += "double" }
        }
        div {
            h(200.px)
            onPinch { log += "pinch ${it.phase}"; zoom *= it.scale }
        }
        div {
            h(200.px); overflowYScroll(); trackScroll(handle)
            for (i in 0 until 40) div { h(40.px) }
        }
    }
}

private fun semanticElement(selector: String): JsAny? = js("document.querySelector('[data-kpui-semantics] ' + selector) || document.querySelector(selector)")

private fun semanticElements(selector: String): Int = js("document.querySelectorAll('[data-kpui-semantics] ' + selector).length")

private fun semanticElementContains(element: JsAny): Boolean = js("!!element.closest('[data-kpui-semantics]')")

private fun textOf(element: JsAny): String = js("element.textContent")

private fun click(element: JsAny) { js("element.click()") }

private fun focus(element: JsAny) { js("element.focus()") }

private fun style(element: JsAny, name: String): String = js("element.style[name]")

/** Where [element] lies, relative to [canvas]: x, y, width, height. */
private fun boxOf(element: JsAny, canvas: JsAny): FloatArray {
    val box = FloatArray(4)
    for (i in 0 until 4) box[i] = boxPart(element, canvas, i).toFloat()
    return box
}

private fun boxPart(element: JsAny, canvas: JsAny, part: Int): Double = js(
    """(() => {
        const r = element.getBoundingClientRect();
        const c = canvas.getBoundingClientRect();
        return [r.left - c.left, r.top - c.top, r.width, r.height][part];
    })()""",
)

private fun same(a: JsAny, b: JsAny): Boolean = js("a === b")
