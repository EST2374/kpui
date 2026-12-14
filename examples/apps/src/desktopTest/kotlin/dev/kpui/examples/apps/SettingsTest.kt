package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * U2 of APPS-ROADMAP.md: settings that survive the app, kept in kpui's [SettingsStore] (K7; its file
 * and Android hosts are tested in kpui-core). The apps' own cases are in their tests.
 */
class SettingsTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun cleanUp() {
        host?.dispose()
    }

    @Test
    fun thePhoneOpensOnThePageShownLast() {
        val settings = SettingsStore.inMemory()
        val (window, model) = phone(settings)
        assertEquals(PhoneTab.Keypad, model.tab, "the first start shows the keypad")
        window.click("tab-recents")
        assertEquals("Recents", settings["tab"])
        window.dispose()
        host = null

        val (_, again) = phone(settings)
        assertEquals(PhoneTab.Recents, again.tab)
        // A page this version does not know falls back to the keypad.
        assertEquals(PhoneTab.Keypad, PhoneModel(DenyAll, settings = SettingsStore.inMemory(mapOf("tab" to "Favourites"))).tab)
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
