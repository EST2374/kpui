package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.SampleCamera
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.messages.MessagePermissions
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.settings.AppRole
import dev.kpui.examples.apps.settings.AppSwitch
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.PhoneState
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsView
import dev.kpui.examples.apps.settings.describe
import dev.kpui.examples.apps.settings.settingsThemes
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W9 of APPS-ROADMAP.md: the settings app shows the phone's settings with the state an app may
 * read, opens the system's page for the one tapped, and is the one list for the kpui apps'
 * roles and their own switches. The phone is a made-up one whose state the test sets.
 */
class PhoneSettingsTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    private val rolesHeld = HashSet<String>()

    /** Whether the user says yes in the system's dialog for a role. */
    private var userGrants = true
    private val asked = ArrayList<String>()

    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
            is RoleRequest -> {
                if (request.ask) {
                    asked.add(request.role)
                    if (userGrants) rolesHeld.add(request.role)
                }
                (request.role in rolesHeld) as A
            }
            else -> request.fallback
        }

        override suspend fun openSettings() {}
    }

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(
        phone: SamplePhoneSettings = SamplePhoneSettings(),
        stores: (String) -> SettingsStore = SettingsModel.memoryStores(),
    ): Pair<HeadlessWindow, SettingsModel> {
        val model = SettingsModel(phone, asker, stores)
        // Tall enough for every row: what is scrolled out of sight cannot be tapped.
        val window = HeadlessWindow(390, 2400, clock = VirtualClock()) { SettingsView(model, settingsThemes(ThemeMode.Light)) }
        host = window
        model.resume()
        window.advance(0)
        window.renderFrame()
        return window to model
    }

    private fun HeadlessWindow.settle() {
        advance(0)
        renderFrame()
    }

    @Test
    fun everySettingShowsWithTheStateThePhoneGives() {
        val (window, _) = open()
        for (setting in PhoneSetting.entries) assertTrue(window.shows(setting.title), setting.title)
        assertTrue(window.shows("On"), "the Wi-Fi is on")
        assertTrue(window.shows("Off"), "Bluetooth is off")
        assertTrue(window.shows("Ring 60 %"))
        assertTrue(window.shows("Vibrates"))
        assertTrue(window.shows("Adapts to the light"))
        assertTrue(window.shows("82 % · charging"))
        assertTrue(window.shows("41.3 GB free of 128 GB"))
        assertTrue(window.shows("English (United Kingdom)"))
        assertTrue(window.shows("Europe/Vienna"))
        assertTrue(window.shows("samsung SM-S921B · Android 16"))
    }

    @Test
    fun whatCannotBeReadShowsNoState() {
        val (window, _) = open(SamplePhoneSettings(PhoneState()))
        assertTrue(window.shows("Wi-Fi"))
        assertTrue(window.shows("Battery"))
        assertFalse(window.shows("On"))
        assertFalse(window.shows("Off"))
        assertNull(PhoneState().describe(PhoneSetting.Storage))
        assertNull(PhoneState(storageFree = 5).describe(PhoneSetting.Storage), "half a state is none")
        assertEquals("30 % · power saving", PhoneState(battery = 30, charging = false, powerSaving = true).describe(PhoneSetting.Battery))
    }

    @Test
    fun aTapOpensTheSystemsPage() {
        val phone = SamplePhoneSettings()
        val (window, _) = open(phone)
        window.click("setting-Wifi")
        window.click("setting-DarkMode")
        window.clickText("All settings")
        assertEquals(listOf(PhoneSetting.Wifi, PhoneSetting.DarkMode, PhoneSetting.Everything), phone.opened)
        assertFalse(window.shows("This phone has no page for Wi-Fi."))
    }

    @Test
    fun theStateIsReadAgainWhenTheAppComesBack() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        assertTrue(window.shows("82 % · charging"))
        // The user turned things over in the system's page and came back.
        phone.now = phone.now.copy(charging = false, battery = 81, ringer = dev.kpui.examples.apps.settings.RingerMode.Silent)
        model.resume()
        window.settle()
        assertTrue(window.shows("81 %"))
        assertFalse(window.shows("82 % · charging"))
        assertTrue(window.shows("Silent"))
    }

    @Test
    fun aPageThePhoneLacksIsSaidAndAllSettingsOffered() {
        val phone = SamplePhoneSettings(missing = setOf(PhoneSetting.Nfc))
        val (window, model) = open(phone)
        window.click("setting-Nfc")
        window.settle()
        assertTrue(window.shows("This phone has no page for NFC."))
        window.click("missing-all")
        window.settle()
        assertEquals(listOf(PhoneSetting.Everything), phone.opened)
        assertNull(model.missing, "the note goes with the next page that opens")
        assertFalse(window.shows("This phone has no page for NFC."))
    }

    @Test
    fun theSearchFindsByWhatElseASettingIsCalled() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        model.query = "wlan"
        window.settle()
        assertTrue(window.shows("Wi-Fi"))
        assertFalse(window.shows("Bluetooth"))
        assertFalse(window.shows("Connections"), "results are one list without headings")

        // Every word has to match: the apps' own switches and the roles are found too.
        model.query = "calculator degrees"
        window.settle()
        assertTrue(window.shows("Angles in degrees"))
        assertFalse(window.shows("Scientific keys upright"))
        model.query = "sms"
        window.settle()
        assertTrue(window.shows("Messages"))
        assertTrue(window.shows("Default apps"))
        assertFalse(window.shows("Home screen"))

        // A word has to start with what is typed: "de" is the degrees and the defaults, not
        // every "mode".
        model.query = "de"
        window.settle()
        assertTrue(window.shows("Default apps"))
        assertTrue(window.shows("Angles in degrees"))
        assertFalse(window.shows("Dark mode"))
        model.query = "Wi-Fi"
        window.settle()
        assertTrue(window.shows("Wi-Fi"))
        assertFalse(window.shows("Location"))

        model.query = "zzz"
        window.settle()
        assertTrue(window.shows("Nothing here is called like that."))
        window.click("search-system")
        assertEquals(listOf(PhoneSetting.Everything), phone.opened)

        model.query = "  "
        window.settle()
        assertTrue(window.shows("Connections"), "blanks are no search")
    }

    @Test
    fun aSwitchWritesWhatItsAppReads() {
        val stores = SettingsModel.memoryStores()
        val (window, model) = open(stores = stores)
        assertFalse(model.isOn(switch("calculator", "degrees")))
        assertTrue(model.isOn(switch("camera", "sound")), "the camera sounds until told otherwise")

        window.click("toggle-calculator-degrees")
        window.click("switch-calculator-scientific") // the row itself switches too
        window.click("toggle-camera-sound")
        window.click("toggle-camera-grid")
        window.click("toggle-camera-scan")
        window.click("toggle-files-hidden")
        window.click("toggle-notes-reading")
        window.settle()
        assertTrue(model.isOn(switch("calculator", "degrees")))

        // The apps themselves, started on the same stores, find what was chosen here. A key
        // that an app renamed would fail these lines.
        val calculator = CalculatorModel(stores("calculator"))
        assertTrue(calculator.degrees)
        assertTrue(calculator.scientific)
        val camera = CameraModel(SampleCamera(), stores("camera"))
        assertFalse(camera.sound)
        assertTrue(camera.grid)
        assertFalse(camera.scanning)
        val root = Files.createTempDirectory("kpui-settings").toFile()
        try {
            assertTrue(FilesModel(DiskFiles(root, io = Dispatchers.Unconfined), stores("files")).showHidden)
        } finally {
            root.deleteRecursively()
        }
        assertTrue(NotesModel(MemoryNoteStore(), stores("notes")).reading)

        window.click("toggle-calculator-degrees")
        assertEquals("false", stores("calculator")["degrees"])
    }

    @Test
    fun openAppsTakeASwitchOverAtOnce() {
        val stores = SettingsModel.memoryStores()
        // The apps are open, as on a phone where they stay in the back, and show their values.
        val calculator = CalculatorModel(stores("calculator"))
        val camera = CameraModel(SampleCamera(), stores("camera"))
        val root = Files.createTempDirectory("kpui-settings").toFile()
        try {
            val files = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined), stores("files"))
            val notes = NotesModel(MemoryNoteStore(), stores("notes"))
            assertFalse(calculator.degrees)
            assertTrue(camera.sound)
            assertFalse(camera.grid)
            assertTrue(camera.scanning)
            assertFalse(files.showHidden)
            assertFalse(notes.reading)

            val (window, model) = open(stores = stores)
            window.click("toggle-calculator-degrees")
            window.click("toggle-camera-sound")
            window.click("toggle-camera-grid")
            window.click("toggle-camera-scan")
            window.click("toggle-files-hidden")
            window.click("toggle-notes-reading")
            window.settle()
            assertTrue(calculator.degrees, "no restart needed")
            assertFalse(camera.sound)
            assertTrue(camera.grid)
            assertFalse(camera.scanning)
            assertTrue(files.showHidden)
            assertTrue(notes.reading)

            // And the other way: the camera's own button shows here without coming back.
            camera.toggleGrid()
            window.settle()
            assertFalse(model.isOn(switch("camera", "grid")))
            camera.toggleScanning()
            assertTrue(model.isOn(switch("camera", "scan")))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun switchesShowWhatTheAppsChoseMeanwhile() {
        val stores = SettingsModel.memoryStores()
        val (window, model) = open(stores = stores)
        assertFalse(model.isOn(switch("camera", "grid")))
        // The camera's own button, while the settings were in the back.
        stores("camera")["grid"] = true
        stores("camera")["sound"] = false
        model.resume()
        window.settle()
        assertTrue(model.isOn(switch("camera", "grid")))
        assertFalse(model.isOn(switch("camera", "sound")))
    }

    @Test
    fun rolesShowWhoHoldsThemAndATapAsksOrShowsTheDefaults() {
        rolesHeld.add(AppRole.HOME)
        val phone = SamplePhoneSettings()
        val (window, _) = open(phone)
        assertTrue(window.shows("kpui Launcher"))
        assertTrue(window.shows("Another app. Tap to use kpui Messages"))
        assertTrue(window.shows("Another app. Tap to use kpui Phone"))

        // The system's dialog, refused: nothing changes and nothing breaks.
        userGrants = false
        window.click("role-DIALER")
        window.settle()
        assertEquals(listOf(AppRole.DIALER), asked)
        assertTrue(window.shows("Another app. Tap to use kpui Phone"))

        userGrants = true
        window.click("role-SMS")
        window.settle()
        assertEquals(listOf(AppRole.DIALER, MessagePermissions.SmsRole), asked)
        assertTrue(window.shows("kpui Messages"))
        assertFalse(window.shows("Another app. Tap to use kpui Messages"))

        // A role kpui holds can only be given back in the system's list of default apps.
        window.click("role-HOME")
        assertEquals(listOf(PhoneSetting.DefaultApps), phone.opened)
        assertEquals(2, asked.size)
    }

    @Test
    fun aRoleLostElsewhereShowsOnComingBack() {
        rolesHeld.add(MessagePermissions.SmsRole)
        val (window, model) = open()
        assertFalse(window.shows("Another app. Tap to use kpui Messages"))
        rolesHeld.clear()
        model.resume()
        window.settle()
        assertTrue(window.shows("Another app. Tap to use kpui Messages"))
    }

    private fun switch(store: String, key: String): AppSwitch = AppSwitch.all.first { it.store == store && it.key == key }
}
