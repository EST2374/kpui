package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** U2 of APPS-ROADMAP.md: settings that survive the app. The apps' own cases are in their tests. */
class SettingsTest {
    private val folder: File = Files.createTempDirectory("kpui-settings").toFile()
    private var host: HeadlessWindow? = null

    @AfterTest
    fun cleanUp() {
        host?.dispose()
        folder.deleteRecursively()
    }

    @Test
    fun aFileKeepsTheValuesForTheNextStart() {
        val file = File(folder, "app/settings.properties")
        val settings = FileSettings(file)
        assertNull(settings["columns"])
        settings["columns"] = "5"
        // Line breaks, tabs and characters beyond ASCII come back as they were written.
        settings.setLines("history", listOf("1+2\t3", "√9×π\t9,42"))
        settings["gone"] = "soon"
        settings["gone"] = null
        assertTrue(file.isFile, "the folder is made on the first write")
        assertFalse(File(file.path + ".new").exists(), "the file is moved into place")

        val again = FileSettings(file)
        assertEquals("5", again["columns"])
        assertEquals(listOf("1+2\t3", "√9×π\t9,42"), again.lines("history"))
        assertNull(again["gone"])
        again.setLines("history", emptyList())
        assertNull(FileSettings(file)["history"], "no lines remove the key")
    }

    @Test
    fun aFileThatCannotBeReadIsEmpty() {
        val file = File(folder, "broken.properties")
        file.writeBytes(byteArrayOf(0x5c, 0x75, 0x31)) // "\u1": an escape cut short
        val settings = FileSettings(file)
        assertNull(settings["columns"])
        settings["columns"] = "4"
        assertEquals("4", FileSettings(file)["columns"])
    }

    @Test
    fun thePhoneOpensOnThePageShownLast() {
        val settings = MemorySettings()
        val (window, model) = phone(settings)
        assertEquals(PhoneTab.Keypad, model.tab, "the first start shows the keypad")
        window.click("tab-recents")
        assertEquals("Recents", settings["tab"])
        window.dispose()
        host = null

        val (_, again) = phone(settings)
        assertEquals(PhoneTab.Recents, again.tab)
        // A page this version does not know falls back to the keypad.
        assertEquals(PhoneTab.Keypad, PhoneModel(DenyAll, settings = MemorySettings(mapOf("tab" to "Favourites"))).tab)
    }

    private fun phone(settings: SettingsStore): Pair<HeadlessWindow, PhoneModel> {
        val model = PhoneModel(DenyAll, settings = settings)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { PhoneView(model) }
        host = window
        window.advance(0)
        return window to model
    }

    private object DenyAll : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }
}
