package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: the keyboard leaves room for the app on a phone held sideways. */
class SidewaysTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher
    private val safe = SystemAppearance.safeArea

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
        SystemAppearance.safeArea = safe
    }

    private val model = KeyboardModel()

    private fun ids(): List<String> = model.rows.flatten().map { it.id }

    private fun tap(id: String) = model.tap(model.rows.flatten().first { it.id == id }, 0)

    /** How tall the keyboard is without the room above it that the app shows through. */
    private fun height(host: HeadlessWindow, width: Float): Float {
        host.renderFrame()
        return host.window.contentHeight(width) - KeyboardView.PREVIEW
    }

    @Test
    fun aLowScreenKeepsRoomForTheApp() {
        val host = HeadlessWindow(780, 360, clock = clock) { KeyboardView(model) }
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        val upright = height(host, 780f)
        assertTrue(upright > 300f, "as an upright phone's: $upright of 360")
        model.screen(780f, 360f)
        val sideways = height(host, 780f)
        assertTrue(sideways <= 360f * 0.6f + 1f, "$sideways of 360")
        assertFalse("key-1" in ids(), "no row of digits")
        assertEquals("1", model.rows[0][0].alternates.last(), "they are a long press on the first row")

        // Every layer is as tall, so nothing jumps.
        for (layer in listOf("key-layer-symbols", "key-layer-moresymbols")) {
            tap(layer)
            assertEquals(sideways, height(host, 780f), 1f, layer)
        }
        assertTrue("key-~" in ids() && "key-£" in ids(), "no sign is missing")
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        tap("key-layer-emoji")
        assertEquals(sideways, height(host, 780f), 1f, "the emoji")
        model.start(KeyboardField(FieldKind.Code, capitals = Capitals.None), FakeField())
        assertEquals(sideways, height(host, 780f), 1f, "the row of code keys")

        // The system's bar below the keys and at a side of them.
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        SystemAppearance.safeArea = Edges(top = 0f, right = 48f, bottom = 24f, left = 30f)
        assertTrue(height(host, 780f) <= 360f * 0.6f + 1f)
        val left = host.boundsOf("key-q")
        val right = host.boundsOf("key-ü")
        assertTrue(minOf(left.x, 780f - right.x - right.width) >= 30f && maxOf(left.x, 780f - right.x - right.width) >= 48f, "$left $right")
        host.dispose()
    }

    @Test
    fun anUprightPhoneIsAsItWas() {
        val host = HeadlessWindow(390, 780, clock = clock) { KeyboardView(model) }
        model.start(KeyboardField(capitals = Capitals.None), FakeField())
        for (row in listOf(50f, 64f)) {
            model.screen(0f, 0f)
            model.rowHeight = row
            val before = height(host, 390f)
            model.screen(390f, 780f)
            assertFalse(model.low)
            assertEquals(before, height(host, 390f), 0.5f, "keys $row tall")
        }
        assertTrue("key-1" in ids())
        // A short phone has the tallest keys a little lower.
        model.screen(360f, 640f)
        assertTrue(height(host, 390f) <= 640f * 0.6f + 1f)
        host.dispose()
    }
}
