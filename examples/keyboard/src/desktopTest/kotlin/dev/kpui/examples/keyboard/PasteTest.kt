package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: what was just copied is offered above the keys and pasted with a tap. */
class PasteTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    /** A field of a phone on which [clip] was copied. */
    private class Phone(var clip: Copied?, val field: FakeField = FakeField()) : TextTarget by field {
        var asked = 0

        override fun copied(): Copied? {
            asked++
            return clip
        }
    }

    private val model = KeyboardModel(background = clock)
    private val address = Copied("Hauptstra\u00dfe 5\n1010 Wien", id = 1, ageMillis = 20_000)

    private fun tap(id: String) = model.tap(model.rows.flatten().first { it.id == id }, 0)

    @Test
    fun whatWasCopiedIsPastedOnce() {
        val phone = Phone(address)
        model.start(KeyboardField(), phone)
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        assertTrue(host.find { it.text == "Hauptstra\u00dfe 5 1010 Wien" }.isNotEmpty(), "on one line")
        host.click("paste")
        assertEquals("Hauptstra\u00dfe 5\n1010 Wien", phone.field.value, "and written as it was")
        host.renderFrame()
        assertTrue(host.find { it.key == "paste" }.isEmpty())
        model.start(KeyboardField(), phone)
        assertNull(model.copied, "done with it, in the next field too")
        phone.clip = Copied(address.text, id = 2, ageMillis = 0)
        model.copiedChanged()
        assertNotNull(model.copied, "copied again")
        host.dispose()
    }

    @Test
    fun itGoesWithTheFirstLetterAndComesBackInTheNextField() {
        val phone = Phone(address)
        model.start(KeyboardField(capitals = Capitals.None), phone)
        tap("key-backspace")
        assertNotNull(model.copied, "a field may be emptied first")
        tap("key-a")
        assertNull(model.copied)
        assertEquals("a", phone.field.value)
        model.start(KeyboardField(), phone)
        assertNotNull(model.copied)
        model.finish()
        assertNull(model.copied, "nothing is kept while the keyboard is away")
    }

    @Test
    fun besideTheWordsForAWordTheCaretIsAtItTakesTheLastPlace() {
        val phone = Phone(null)
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("haus" to 150, "hausen" to 90, "hauses" to 80, "maus" to 100)))
        model.start(KeyboardField(capitals = Capitals.None), phone)
        for (c in "haus") tap("key-$c")
        // Copied from another window, or from the field itself.
        phone.clip = address
        model.copiedChanged()
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.advance(50)
        host.renderFrame()
        val chip = host.find { it.key == "paste" }.single().bounds
        assertTrue(chip.x > 250f && chip.width < 140f, "$chip")
        assertEquals(2, host.find { it.key.toString().startsWith("suggestion-") }.size)
        host.screenshot(File("build/keyboard", "paste-beside.png"))
        host.click("paste")
        assertEquals("haus" + address.text, phone.field.value)
        host.dispose()
    }

    @Test
    fun itIsOfferedForSomeMinutesOnly() {
        val phone = Phone(address)
        model.start(KeyboardField(), phone)
        clock.advance(Copied.OFFERED_MILLIS - address.ageMillis - 1)
        assertNotNull(model.copied)
        clock.advance(2)
        assertNull(model.copied)
        phone.clip = Copied("old", id = 3, ageMillis = Copied.OFFERED_MILLIS)
        model.start(KeyboardField(), phone)
        assertNull(model.copied)
    }

    @Test
    fun aFieldForDigitsGetsARowForItThatStays() {
        val phone = Phone(null)
        model.start(KeyboardField(FieldKind.Number), phone)
        assertTrue(!model.hasStrip)
        phone.clip = Copied("482913", id = 4, ageMillis = 0)
        model.start(KeyboardField(FieldKind.Number), phone)
        assertTrue(model.hasStrip)
        model.paste()
        assertEquals("482913", phone.field.value)
        assertTrue(model.hasStrip, "the keys do not jump under the fingers")
        model.start(KeyboardField(FieldKind.Number), phone)
        assertTrue(!model.hasStrip)
    }

    @Test
    fun aPasswordIsPastedButNotShown() {
        for ((clip, kind) in listOf(Copied("hunter2", 5, 0, secret = true) to FieldKind.Text, Copied("hunter2", 6, 0) to FieldKind.Password)) {
            val phone = Phone(clip)
            model.start(KeyboardField(kind, learns = kind != FieldKind.Password), phone)
            val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
            host.renderFrame()
            assertTrue(host.find { "hunter2" in it.text.orEmpty() }.isEmpty())
            host.click("paste")
            assertEquals("hunter2", phone.field.value)
            host.dispose()
        }
    }

    @Test
    fun turnedOffOrInCodeItIsNotLookedAt() {
        val phone = Phone(address)
        model.start(KeyboardField(FieldKind.Code), phone)
        model.offersCopied = false
        model.start(KeyboardField(), phone)
        model.copiedChanged()
        assertEquals(0, phone.asked)
        assertNull(model.copied)
    }

    @Test
    fun pictures() {
        val out = File("build/keyboard")
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for ((name, clip, kind) in listOf(
            Triple("text", address, FieldKind.Text),
            Triple("long", Copied("The quick brown fox jumps over the lazy dog and on into the woods behind the house", 7, 0), FieldKind.Text),
            Triple("password", Copied("hunter2", 8, 0, secret = true), FieldKind.Password),
            Triple("digits", Copied("482913", 9, 0), FieldKind.Number),
        )) {
            model.start(KeyboardField(kind), Phone(clip))
            val host = HeadlessWindow(390, 388, scale = 2f, background = if (mode == ThemeMode.Dark) rgb(0x2A2A2A) else rgb(0xDADADA), clock = clock) {
                KeyboardView(model, keyboardThemes(mode))
            }
            host.renderFrame()
            host.screenshot(File(out, "paste-$name-${mode.name.lowercase()}.png"))
            host.dispose()
        }
    }
}
