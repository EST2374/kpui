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
import dev.kpui.examples.apps.settings.AppOrder
import dev.kpui.examples.apps.settings.AppSwitch
import dev.kpui.examples.apps.settings.BrightnessCurve
import dev.kpui.examples.apps.settings.Control
import dev.kpui.examples.apps.settings.Grant
import dev.kpui.examples.apps.settings.InstalledApp
import dev.kpui.examples.apps.settings.PermissionGroup
import dev.kpui.examples.apps.settings.Knob
import dev.kpui.examples.apps.settings.LockEditor
import dev.kpui.examples.apps.settings.AccessKind
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.PrivacyCheck
import dev.kpui.examples.apps.settings.PrivacyReading
import dev.kpui.examples.apps.settings.PrivacyVerdict
import dev.kpui.examples.apps.settings.PhoneState
import dev.kpui.examples.apps.settings.Quiet
import dev.kpui.examples.apps.settings.QuietSchedule
import dev.kpui.examples.apps.settings.RingerMode
import dev.kpui.examples.apps.settings.SECURE_SETTINGS_COMMAND
import dev.kpui.examples.apps.settings.SettingsScreen
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsView
import dev.kpui.examples.apps.settings.SideKey
import dev.kpui.examples.apps.settings.SideKeyApp
import dev.kpui.examples.apps.settings.Tone
import dev.kpui.examples.apps.settings.ToneKind
import dev.kpui.examples.apps.settings.Change
import dev.kpui.examples.apps.settings.Charging
import dev.kpui.examples.apps.settings.describe
import dev.kpui.examples.apps.settings.facts
import dev.kpui.examples.apps.settings.value
import dev.kpui.examples.apps.settings.formatUse
import dev.kpui.examples.apps.settings.settingsThemes
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files
import java.io.File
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

    /** Where each runtime permission stands, and what the user answers in the system's dialog. */
    private val permissionStates = HashMap<String, PermissionState>()
    private var userAnswer = PermissionState.Granted
    private val askedFor = ArrayList<List<String>>()

    /** What else changes on the phone once the user allows [permissions]. */
    private var granting: (List<String>) -> Unit = {}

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
            is PermissionRequest -> {
                if (request.ask) {
                    askedFor.add(request.permissions)
                    for (name in request.permissions) {
                        if (permissionStates[name] != PermissionState.Granted) permissionStates[name] = userAnswer
                    }
                    if (userAnswer == PermissionState.Granted) granting(request.permissions)
                }
                PermissionAnswer(request.permissions.associateWith { permissionStates[it] ?: PermissionState.Denied }) as A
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
        val window = HeadlessWindow(390, 3000, clock = VirtualClock()) { SettingsView(model, settingsThemes(ThemeMode.Light)) }
        host = window
        model.resume()
        window.advance(0)
        window.renderFrame()
        return window to model
    }

    // Whether a line starting with [start] shows: for texts that wrap.
    private fun HeadlessWindow.showsStart(start: String): Boolean = find { it.text?.startsWith(start) == true }.isNotEmpty()

    // Past the slide of a screen pushed or popped, so that only the new one shows.
    private fun HeadlessWindow.slideDone() {
        advance(1000)
        renderFrame()
    }

    @Test
    fun everySettingShowsWithTheStateThePhoneGives() {
        val (window, _) = open()
        for (setting in PhoneSetting.entries) assertTrue(window.shows(setting.title), setting.title)
        assertTrue(window.shows("On"), "the Wi-Fi is on")
        assertTrue(window.shows("Off"), "Bluetooth is off")
        assertTrue(window.shows("Ring 60%"))
        assertTrue(window.shows("Vibrates"))
        assertTrue(window.shows("Adapts to the light"))
        assertTrue(window.shows("82% · charging"))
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
        assertEquals("30% · power saving", PhoneState(battery = 30, charging = Charging.No, powerSaving = true).describe(PhoneSetting.Battery))
    }

    @Test
    fun aPhoneOnItsChargerIsNotAlwaysCharging() {
        val held = PhoneState(battery = 80, charging = Charging.Paused)
        assertEquals("80% · plugged in, not charging", held.describe(PhoneSetting.Battery))
        assertEquals("Paused, though plugged in", held.facts(PhoneSetting.Battery).toMap()["Charging"])
        assertEquals("100% · full", PhoneState(battery = 100, charging = Charging.Full).describe(PhoneSetting.Battery))
        val unknown = PhoneState(battery = 80)
        assertEquals("80%", unknown.describe(PhoneSetting.Battery))
        assertEquals(listOf("Charge"), unknown.facts(PhoneSetting.Battery).map { it.first }, "no guess")
    }

    @Test
    fun aTapOpensTheSystemsPage() {
        val phone = SamplePhoneSettings()
        val (window, _) = open(phone)
        window.click("setting-DarkMode")
        window.clickText("All settings")
        assertEquals(listOf(PhoneSetting.DarkMode, PhoneSetting.Everything), phone.opened)
        assertFalse(window.shows("This phone has no page for Wi-Fi."))
    }

    @Test
    fun whatStaysAndroidsIsListedAndFoundAndOpensItsOwnPage() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        assertTrue(window.shows("Security and privacy"))
        // Nothing of these is kpui's to show: each row opens its page in Android's settings.
        val androids = listOf(
            PhoneSetting.Sim, PhoneSetting.Accessibility, PhoneSetting.SoftwareUpdate,
            PhoneSetting.LockScreen, PhoneSetting.Accounts,
        )
        for (setting in androids) {
            assertFalse(model.hasPage(setting), setting.title)
            window.click("setting-${setting.name}")
            window.settle()
        }
        assertEquals(androids, phone.opened)
        // Found by what people call them.
        model.query = "fingerprint"
        window.settle()
        assertTrue(window.shows("Lock screen and biometrics"))
        model.query = "talkback"
        window.settle()
        assertTrue(window.shows("Accessibility"))
        model.query = "esim"
        window.settle()
        assertTrue(window.shows("SIM cards"))
    }

    @Test
    fun theStateIsReadAgainWhenTheAppComesBack() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        assertTrue(window.shows("82% · charging"))
        // The user turned things over in the system's page and came back.
        phone.now = phone.now.copy(charging = Charging.No, battery = 81, ringer = dev.kpui.examples.apps.settings.RingerMode.Silent)
        model.resume()
        window.settle()
        assertTrue(window.shows("81%"))
        assertFalse(window.shows("82% · charging"))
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

        // In German too, which the people who use the apps now type, until the apps speak it.
        model.query = "akku"
        window.settle()
        assertTrue(window.shows("Battery"))
        assertFalse(window.shows("Storage"))
        model.query = "lautstärke"
        window.settle()
        assertTrue(window.shows("Volume"))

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

    @Test
    fun aSettingWithAPageOpensItInKpuiAndItsKnobsChangeThePhone() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        window.click("setting-Volume")
        window.slideDone()
        assertEquals(SettingsScreen.Page(PhoneSetting.Volume), model.nav.top)
        assertTrue(phone.opened.isEmpty(), "nothing opened in the system")
        for (title in listOf("Ring", "Notifications", "Media", "Alarms", "Calls")) assertTrue(window.shows(title), title)
        assertTrue(window.shows("35%"), "the media volume")

        // A slider moved: the screen follows at once, the phone right after.
        model.change(Knob.MediaVolume, 70)
        window.settle()
        assertTrue(window.shows("70%"))
        assertEquals(70, phone.now.mediaVolume)

        // The way out is there and says where it goes.
        window.clickText("More in Android's settings")
        assertEquals(listOf(PhoneSetting.Volume), phone.opened)
        window.click("back")
        window.slideDone()
        assertEquals(SettingsScreen.List, model.nav.top)
        assertTrue(window.shows("Ring 60%"))
    }

    @Test
    fun choicesAreChangedHereAndTheListShowsThem() {
        val phone = SamplePhoneSettings()
        val (window, _) = open(phone)
        window.click("setting-Sound")
        window.slideDone()
        window.click("choice-Ringer-0")
        window.settle()
        assertEquals(RingerMode.Sound, phone.now.ringer)
        window.click("back")
        window.slideDone()
        assertTrue(window.shows("Rings"))
    }

    @Test
    fun aKnobThatNeedsAGrantSaysSoAndLeadsToIt() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        assertEquals(Control.After(Grant.WriteSettings), model.control(Knob.Brightness))
        window.click("setting-Brightness")
        window.slideDone()
        assertTrue(window.shows("Change this here"))
        assertTrue(window.shows("Needs modify system settings, once"))
        // A switch that waits for the grant does nothing.
        window.click("toggle-AdaptiveBrightness")
        window.settle()
        assertEquals(true, phone.now.adaptiveBrightness)

        window.click("needs-WriteSettings")
        window.slideDone()
        assertEquals(SettingsScreen.Unlock(Grant.WriteSettings), model.nav.top)
        window.clickText("Open Android's page")
        assertEquals(listOf(Grant.WriteSettings), phone.unlocked)

        // The user allowed it there and came back.
        phone.granted.add(Grant.WriteSettings)
        model.resume()
        window.settle()
        assertTrue(window.showsStart("Granted."), "the text wraps; its first line is enough")
        window.click("unlock-back")
        window.slideDone()
        assertFalse(window.shows("Change this here"))
        window.click("toggle-AdaptiveBrightness")
        window.settle()
        assertEquals(false, phone.now.adaptiveBrightness)
        window.click("choice-ScreenTimeout-3")
        window.settle()
        assertEquals(120_000L, phone.now.screenTimeout)
        assertTrue(phone.opened.isEmpty())
    }

    @Test
    fun silentWantsDoNotDisturbAccessAndChangesNothingWithout() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        window.click("setting-Sound")
        window.slideDone()
        window.click("choice-Ringer-${RingerMode.Silent.ordinal}")
        window.slideDone()
        assertEquals(SettingsScreen.Unlock(Grant.DoNotDisturb), model.nav.top)
        assertEquals(RingerMode.Vibrate, phone.now.ringer)
        assertEquals(RingerMode.Vibrate, model.phone.ringer, "the screen went back to what the phone has")
    }

    @Test
    fun doNotDisturbHasASwitchInItsRowOnceGranted() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb))
        val (window, _) = open(phone)
        window.click("row-toggle-DoNotDisturb")
        window.settle()
        assertEquals(Quiet.Priority, phone.now.quiet)
        assertTrue(window.shows("Priority only"))
        window.click("row-toggle-DoNotDisturb")
        window.settle()
        assertEquals(Quiet.Off, phone.now.quiet)
    }

    @Test
    fun whatOnlyAComputerUnlocksShowsTheCommand() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        assertTrue(window.find { it.id?.key == "row-toggle-Location" }.isEmpty(), "no switch that cannot switch")
        window.click("setting-Location")
        window.slideDone()
        window.click("needs-SecureSettings")
        window.slideDone()
        assertTrue(window.showsStart("adb shell pm grant"))
        window.clickText("Copy the command")
        assertEquals(SECURE_SETTINGS_COMMAND, window.window.clipboardText)
        assertTrue(phone.unlocked.isEmpty(), "there is no page that gives it")

        phone.granted.add(Grant.SecureSettings)
        model.resume()
        window.settle()
        model.nav.pop()
        window.slideDone()
        window.click("toggle-LocationOn")
        window.settle()
        assertEquals(false, phone.now.location)
        model.nav.pop()
        window.slideDone()
        window.click("row-toggle-Location")
        window.settle()
        assertEquals(true, phone.now.location)
    }

    @Test
    fun withoutShizukuTheShellsSettingsStayAndroids() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        for (setting in listOf(PhoneSetting.AirplaneMode, PhoneSetting.Nfc, PhoneSetting.DarkMode)) {
            assertFalse(model.hasPage(setting), setting.title)
        }
        window.click("setting-Wifi")
        window.slideDone()
        assertFalse(window.shows("Needs Shizuku, running"), "nothing advertises an app that is not there")
        assertTrue(window.find { it.id?.key == "toggle-WifiOn" }.isEmpty())
    }

    @Test
    fun withShizukuTheShellsSettingsAreSwitchedHere() {
        val phone = SamplePhoneSettings(shizuku = true)
        val (window, model) = open(phone)
        // Installed but not running or not allowed: a page that says what it waits for.
        assertTrue(window.find { it.id?.key == "row-toggle-AirplaneMode" }.isEmpty())
        window.click("setting-AirplaneMode")
        window.slideDone()
        assertTrue(phone.opened.isEmpty(), "no jump to Android any more")
        window.click("needs-Shell")
        window.slideDone()
        window.click("unlock-open")
        assertEquals(listOf(Grant.Shell), phone.unlocked)
        // Shizuku answers while kpui shows, without a way to the back and forth again.
        phone.granted.add(Grant.Shell)
        phone.changeElsewhere(phone.now)
        window.advance(1000)
        window.settle()
        assertTrue(Grant.Shell in model.grants)
        model.nav.pop()
        window.slideDone()
        window.click("toggle-AirplaneModeOn")
        window.settle()
        assertEquals(true, phone.now.airplaneMode)
        model.nav.pop()
        window.slideDone()
        window.click("row-toggle-Wifi")
        window.click("row-toggle-MobileData")
        window.click("row-toggle-Nfc")
        window.settle()
        assertEquals(listOf(false, false, false), listOf(phone.now.wifi, phone.now.mobileData, phone.now.nfc))
        // Bluetooth goes off here too.
        window.click("row-toggle-Bluetooth")
        window.settle()
        window.click("row-toggle-Bluetooth")
        window.settle()
        assertEquals(false, phone.now.bluetooth)
        assertTrue(phone.opened.isEmpty())
    }

    @Test
    fun theWayToTheLockScreensShortcutsIsShownAndNotWhatTheyAre() {
        // A phone without an editor that kpui knows: the row is Android's page, as before.
        val without = SamplePhoneSettings()
        val (first, firstModel) = open(without)
        assertFalse(firstModel.hasPage(PhoneSetting.LockScreen))
        first.click("setting-LockScreen")
        assertEquals(listOf(PhoneSetting.LockScreen), without.opened)
        host?.dispose()

        val phone = SamplePhoneSettings(SamplePhoneSettings.sample.copy(lockEditor = LockEditor("Wallpaper and style", on = true), sideKeyStartsKpui = true))
        val (window, _) = open(phone)
        window.click("setting-LockScreen")
        window.slideDone()
        assertTrue(phone.opened.isEmpty(), "a page of kpui's now")
        assertTrue(window.shows("Shortcuts at the bottom") && window.shows("Choose them on Samsung's page"))
        window.click("lock-editor")
        assertEquals(1, phone.lockEditorOpened)
        window.screenshot(File("build/settings/lock-shortcuts.png"))

        // With the editor's app turned off, Samsung's page would lead nowhere.
        phone.changeElsewhere(phone.now.copy(lockEditor = LockEditor("Wallpaper and style", on = false)))
        window.advance(1000)
        window.settle()
        assertFalse(window.shows("Choose them on Samsung's page"))
        assertTrue(window.shows("Samsung's editor is turned off"))
        window.click("lock-editor")
        assertEquals(2, phone.lockEditorOpened)
        window.screenshot(File("build/settings/lock-shortcuts-off.png"))
    }

    @Test
    fun theSideKeyOpensAnAppOfKpuisThroughTheLauncher() {
        val stores = SettingsModel.memoryStores()
        // A Samsung phone whose side key does not start kpui yet; without Shizuku too.
        val phone = SamplePhoneSettings(SamplePhoneSettings.sample.copy(sideKeyStartsKpui = false))
        val (window, model) = open(phone, stores)
        assertTrue(model.hasPage(PhoneSetting.LockScreen), "the side key alone gives the page")
        window.click("setting-LockScreen")
        window.slideDone()
        assertTrue(window.shows("Side key, pressed twice"))
        assertEquals(SideKeyApp.Camera, model.sideKey, "kpui Camera unless chosen otherwise")
        window.click("sidekey-setup")
        assertEquals(1, phone.sideKeyOpened, "Samsung's page, where the key is given to kpui")
        window.click("sidekey-Notes")
        window.settle()
        assertEquals(SideKeyApp.Notes, model.sideKey)
        assertEquals(SideKeyApp.Notes, SideKey.opens(stores(SideKey.STORE)), "where the launcher reads it")
        window.screenshot(File("build/settings/side-key.png"))

        // Once the key starts kpui, the page only says what it opens.
        phone.changeElsewhere(phone.now.copy(sideKeyStartsKpui = true))
        window.advance(1000)
        window.settle()
        assertFalse(window.shows("Let it start kpui"))
        assertTrue(window.shows("kpui Notes"))
    }

    @Test
    fun shizukuUnlocksWhatElseOnlyAComputerDoes() {
        val phone = SamplePhoneSettings(shizuku = true, granted = mutableSetOf(Grant.Shell))
        val (window, model) = open(phone)
        window.click("setting-Location")
        window.slideDone()
        window.click("needs-SecureSettings")
        window.slideDone()
        window.click("unlock-shell")
        window.settle()
        assertTrue(Grant.SecureSettings in model.grants)
        assertTrue(window.showsStart("Granted."))
    }

    @Test
    fun bluetoothTurnsOnHereAndOffInTheSystemsPage() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        window.click("row-toggle-Bluetooth")
        window.settle()
        assertEquals(true, phone.now.bluetooth)
        window.click("row-toggle-Bluetooth")
        window.settle()
        assertEquals(listOf(PhoneSetting.Bluetooth), phone.opened)
        assertEquals(true, model.phone.bluetooth, "the switch does not claim what did not happen")
    }

    @Test
    fun aPhoneThatLetsNothingBeChangedKeepsTheSystemsPages() {
        val phone = SamplePhoneSettings(knobs = emptySet())
        val (window, model) = open(phone)
        assertEquals(Control.Elsewhere, model.control(Knob.RingVolume))
        window.click("setting-Volume")
        window.settle()
        assertEquals(listOf(PhoneSetting.Volume), phone.opened)
        // Facts alone still make a page.
        window.click("setting-Battery")
        window.slideDone()
        assertEquals(SettingsScreen.Page(PhoneSetting.Battery), model.nav.top)
    }

    @Test
    fun pagesShowWhatCanOnlyBeRead() {
        val (window, _) = open()
        window.click("setting-Battery")
        window.slideDone()
        assertTrue(window.shows("31.5 °C"))
        assertTrue(window.shows("4.21 V"))
        assertTrue(window.shows("212"))
        assertTrue(window.shows("Good"))
        window.click("back")
        window.slideDone()
        window.click("setting-About")
        window.slideDone()
        assertTrue(window.shows("One UI 8.0"))
        assertTrue(window.shows("2026-11-01"))
        assertEquals(listOf("Free" to "1.2 GB", "Used" to "800 MB", "In all" to "2 GB"),
            PhoneState(storageFree = 1_200_000_000, storageTotal = 2_000_000_000).facts(PhoneSetting.Storage))
    }

    @Test
    fun changesMadeElsewhereArriveWhileTheAppIsShown() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        assertTrue(phone.watched)
        // The volume keys, held: one read once they rest.
        phone.changeElsewhere(phone.now.copy(volume = 30))
        phone.changeElsewhere(phone.now.copy(volume = 20))
        window.advance(SettingsModel.REFRESH_DELAY_MILLIS + 10)
        window.renderFrame()
        assertTrue(window.shows("Ring 20%"))
        model.pause()
        assertFalse(phone.watched)
        model.resume()
        assertTrue(phone.watched)
    }

    @Test
    fun theBrightnessCurveIsTheSystemSlidersOne() {
        assertEquals(0, BrightnessCurve.toSlider(1))
        assertEquals(100, BrightnessCurve.toSlider(255))
        assertEquals(1, BrightnessCurve.toSetting(0))
        assertEquals(255, BrightnessCurve.toSetting(100))
        // Half way along the slider is far less than half the light.
        assertTrue(BrightnessCurve.toSetting(50) < 40)
        var last = 0
        for (slider in 0..100) {
            val setting = BrightnessCurve.toSetting(slider)
            assertTrue(setting >= last, "never darker further along")
            last = setting
            // At the dark end several places share one setting, the smallest step there is.
            if (slider >= 20) assertTrue(kotlin.math.abs(BrightnessCurve.toSlider(setting) - slider) <= 1, "there and back at $slider")
        }
    }

    private fun switch(store: String, key: String): AppSwitch = AppSwitch.all.first { it.store == store && it.key == key }

    @Test
    fun theWifiPageListsTheNetworksAndJoiningOneOpensAndroidsPanel() {
        val phone = SamplePhoneSettings()
        val (window, _) = open(phone)
        window.click("setting-Wifi")
        window.slideDone()
        assertTrue(window.shows("Networks here"))
        for (name in listOf("Home", "Bakery guests", "FRITZ!Box 7590 KQ", "Linz AG WLAN")) assertTrue(window.shows(name), name)
        assertTrue(window.shows("Connected · Secured"))
        assertTrue(window.shows("Open"))
        window.click("network-Bakery guests")
        window.settle()
        assertEquals(listOf(PhoneSetting.Wifi), phone.opened)
    }

    @Test
    fun theWifiPageSaysWhatStandsBeforeTheNetworks() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.SecureSettings))
        phone.locationAllowed = false
        granting = { if ("android.permission.ACCESS_FINE_LOCATION" in it) phone.locationAllowed = true }
        val (window, _) = open(phone)
        window.click("setting-Wifi")
        window.slideDone()
        assertFalse(window.shows("Home"))
        assertTrue(window.showsStart("Android shows the networks around only"))
        assertTrue(window.shows("Allow location"))
        window.click("wifi-location-action")
        window.settle()
        assertEquals(PermissionGroup.Location.permissions, askedFor.single())
        assertTrue(window.shows("Home"), "allowed, the networks show")

        // Location turned off: with the computer's grant it turns on from the note.
        phone.changeElsewhere(phone.now.copy(location = false))
        window.advance(SettingsModel.REFRESH_DELAY_MILLIS)
        window.settle()
        assertFalse(window.shows("Home"))
        assertTrue(window.shows("Turn location on"))
        window.click("wifi-location-off-action")
        window.settle()
        assertEquals(true, phone.now.location)
        assertTrue(window.shows("Home"))

        phone.changeElsewhere(phone.now.copy(wifi = false))
        window.advance(SettingsModel.REFRESH_DELAY_MILLIS)
        window.settle()
        assertTrue(window.showsStart("The Wi-Fi is off"))
    }

    @Test
    fun bluetoothListsThePairedAndASearchFindsMoreToPairWith() {
        val phone = SamplePhoneSettings(SamplePhoneSettings.sample.copy(bluetooth = true))
        val (window, model) = open(phone)
        window.click("setting-Bluetooth")
        window.slideDone()
        assertTrue(window.shows("Galaxy Buds3 Pro"))
        assertTrue(window.shows("Headphones"))
        assertTrue(window.shows("Car audio"))
        assertFalse(window.shows("JBL Flip 6"))
        window.click("devices-search")
        window.settle()
        assertTrue(phone.searching)
        assertTrue(window.shows("JBL Flip 6"))
        assertTrue(window.shows("Pixel Watch"))
        window.click("found-00:11:22:33:44:10")
        window.settle()
        assertEquals("JBL Flip 6", phone.pairing.single().name)
        assertFalse(phone.searching, "pairing ends the search")

        window.click("devices-search")
        window.settle()
        window.advance(12_000)
        window.settle()
        assertFalse(phone.searching, "a search ends by itself")
        assertFalse(model.searching)
        window.click("devices-search")
        window.settle()
        model.pause()
        assertFalse(phone.searching, "leaving kpui ends it too")
    }

    @Test
    fun bluetoothWithoutNearbyDevicesAsksForThem() {
        val phone = SamplePhoneSettings(SamplePhoneSettings.sample.copy(bluetooth = true))
        phone.nearbyAllowed = false
        granting = { phone.nearbyAllowed = true }
        val (window, _) = open(phone)
        window.click("setting-Bluetooth")
        window.slideDone()
        assertFalse(window.shows("Galaxy Buds3 Pro"))
        window.click("devices-permission-action")
        window.settle()
        assertEquals(PermissionGroup.Nearby.permissions, askedFor.single())
        assertTrue(window.shows("Galaxy Buds3 Pro"))
    }

    @Test
    fun notificationsListTheKindsAndEachOpensItsPage() {
        val phone = SamplePhoneSettings()
        val (window, _) = open(phone)
        window.click("setting-Notifications")
        window.slideDone()
        assertFalse(window.showsStart("The kpui apps may"), "allowed is the rule and gets no sentence")
        assertTrue(window.shows("Missed calls"))
        assertTrue(window.shows("Phone · Silent"))
        assertTrue(window.shows("Weather · Off"))
        window.click("channel-missed")
        window.settle()
        assertEquals("missed", phone.openedChannels.single().id)
    }

    @Test
    fun notificationsRefusedAreAskedForAndOnceRefusedForGoodLeadToAndroid() {
        val phone = SamplePhoneSettings()
        phone.notifying = phone.notifying.copy(allowed = false)
        userAnswer = PermissionState.DeniedForGood
        val (window, _) = open(phone)
        window.click("setting-Notifications")
        window.slideDone()
        window.click("notifications-off-action")
        window.settle()
        assertEquals(listOf(listOf("android.permission.POST_NOTIFICATIONS")), askedFor)
        assertEquals(listOf(PhoneSetting.Notifications), phone.opened, "the dialog no longer shows")
    }

    @Test
    fun permissionsShowWhatKpuiMayAndAreAskedForOrGivenBack() {
        val phone = SamplePhoneSettings()
        permissionStates["android.permission.CAMERA"] = PermissionState.Granted
        permissionStates["android.permission.RECORD_AUDIO"] = PermissionState.DeniedForGood
        val (window, _) = open(phone)
        window.click("setting-Permissions")
        window.slideDone()
        for (group in PermissionGroup.entries) assertTrue(window.shows(group.title), group.title)
        assertTrue(window.shows("Not allowed · Calls and the call log"))
        assertTrue(window.shows("Not allowed · Camera's videos"))
        assertFalse(window.showsStart("Allowed"), "what is allowed says only who uses it")
        assertTrue(askedFor.isEmpty(), "the page only looks")

        window.click("allow-Contacts")
        window.settle()
        assertEquals(PermissionGroup.Contacts.permissions, askedFor.single())
        assertTrue(window.showsStart("Phone, Messages"), "allowed now: the row says only who uses it")
        assertFalse(window.showsStart("Not allowed · Phone, Messages"))

        window.click("allow-Microphone")
        window.settle()
        assertEquals(1, askedFor.size, "refused for good: no dialog, Android's page")
        assertEquals(listOf(PhoneSetting.Permissions), phone.opened)

        window.click("give-back-Camera")
        window.settle()
        assertEquals(listOf("android.permission.CAMERA"), phone.givenBack)
        assertTrue(window.shows("Given back at the next start"))
    }

    @Test
    fun allAppsAreListedFoundByNameAndEachHasAPage() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        window.click("setting-AllApps")
        window.slideDone()
        assertEquals(listOf("DB Navigator", "Firefox", "kpui", "Maps", "WhatsApp"), model.shownApps.map(InstalledApp::label))
        assertTrue(window.shows("Version 146.0"))
        model.appQuery = "nav"
        window.settle()
        assertEquals(listOf("DB Navigator"), model.shownApps.map(InstalledApp::label))
        assertFalse(window.shows("Firefox"))

        window.click("app-de.bahn.navigator")
        window.slideDone()
        assertTrue(window.shows("2025-08-14"))
        assertTrue(window.shows("de.bahn.navigator"))
        window.click("app-open")
        window.click("app-uninstall")
        window.click("app-outside")
        window.settle()
        assertEquals(listOf("de.bahn.navigator"), phone.launched.map { it.id })
        assertEquals(listOf("de.bahn.navigator"), phone.uninstalled.map { it.id })
        assertEquals(listOf("de.bahn.navigator"), phone.openedApps.map { it.id })

        // Uninstalled while away: coming back, the page says so.
        phone.installed = phone.installed.filter { it.id != "de.bahn.navigator" }
        model.pause()
        model.resume()
        window.settle()
        assertTrue(window.shows("This app is no longer on the phone."))
    }

    @Test
    fun aSystemAppCannotBeUninstalled() {
        val (window, _) = open()
        window.click("setting-AllApps")
        window.slideDone()
        window.click("app-com.example.maps")
        window.slideDone()
        assertTrue(window.shows("Open"))
        assertFalse(window.shows("Uninstall"))
    }

    @Test
    fun anAppsPageComesBackWhenAndroidMadeTheActivityAgain() {
        val (window, model) = open()
        model.tap(PhoneSetting.AllApps)
        window.settle()
        model.show(SamplePhoneSettings.sampleApps.first())
        window.slideDone()
        val saver = model.stateSaver()
        window.dispose()

        val (again, restored) = open()
        saver.saveInto(restored.stateSaver())
        restored.resume()
        again.slideDone()
        assertEquals(SettingsScreen.App("com.example.maps"), restored.nav.top)
        assertTrue(again.shows("11.140"))
    }

    @Test
    fun usageAccessOrdersTheAppsBySizeAndScreenTime() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        window.click("setting-AllApps")
        window.slideDone()
        assertTrue(window.showsStart("With usage access"))
        assertFalse(window.shows("Screen time"), "no order without the sizes")
        window.click("apps-usage-action")
        window.slideDone()
        assertEquals(SettingsScreen.Unlock(Grant.UsageAccess), model.nav.top)
        window.click("unlock-open")
        assertEquals(listOf(Grant.UsageAccess), phone.unlocked)

        // Granted on Android's page; kpui comes back to the front.
        phone.granted.add(Grant.UsageAccess)
        model.pause()
        model.resume()
        window.settle()
        assertTrue(window.shows("Granted. What it allows works here now."))
        window.click("unlock-back")
        window.slideDone()
        assertFalse(window.showsStart("With usage access"))
        window.clickText("Size")
        window.settle()
        assertEquals(listOf("WhatsApp", "Firefox", "Maps", "DB Navigator", "kpui"), model.shownApps.map { it.label })
        assertTrue(window.shows("4.4 GB"))
        window.clickText("Screen time")
        window.settle()
        assertEquals(listOf("kpui", "Firefox", "WhatsApp", "Maps", "DB Navigator"), model.shownApps.map { it.label })
        assertTrue(window.shows("3 h 40 min today"))
        assertTrue(window.shows("Not used today"))
        model.appQuery = "ma"
        window.settle()
        assertEquals(listOf("Maps"), model.shownApps.map { it.label }, "the search still finds")
        model.appQuery = ""
        window.clickText("Name")
        window.settle()
        assertEquals(AppOrder.Name, model.appOrder)
        assertTrue(window.shows("Version 2.26.24"))
    }

    @Test
    fun anAppsPageShowsWhatItTakesAndHowLongItWasUsed() {
        val withoutAccess = SamplePhoneSettings()
        val (first, _) = open(withoutAccess)
        first.click("setting-AllApps")
        first.slideDone()
        first.click("app-org.mozilla.firefox")
        first.slideDone()
        assertTrue(first.shows("Allow usage access"))
        assertFalse(first.shows("Last 7 days"))
        first.dispose()

        val (window, _) = open(SamplePhoneSettings(granted = mutableSetOf(Grant.UsageAccess)))
        window.click("setting-AllApps")
        window.slideDone()
        window.click("app-org.mozilla.firefox")
        window.slideDone()
        assertFalse(window.shows("Allow usage access"))
        for (name in listOf("App", "Data", "Cache", "In all", "Today", "Last 7 days")) assertTrue(window.shows(name), name)
        assertTrue(window.shows("1 h 35 min"))
        assertTrue(window.shows("11 h"))
        assertTrue(window.shows("1.5 GB"), "260 + 820 + 410 MB")
    }

    @Test
    fun theStorageListsTheBiggestAppsAfterItsFacts() {
        val (window, model) = open(SamplePhoneSettings(granted = mutableSetOf(Grant.UsageAccess)))
        window.click("setting-Storage")
        window.slideDone()
        assertTrue(window.shows("Biggest apps"))
        assertEquals(listOf("WhatsApp", "Firefox", "Maps", "DB Navigator", "kpui"), model.biggestApps.map { it.first.label })
        val facts = window.find { it.text == "Free" }.single().bounds
        val biggest = window.boundsOf("big-com.whatsapp")
        assertTrue(facts.y < biggest.y, "the facts come first")
        window.click("big-com.whatsapp")
        window.slideDone()
        assertEquals(SettingsScreen.App("com.whatsapp"), model.nav.top)
        assertTrue(window.shows("4.4 GB"))
    }

    @Test
    fun theStorageAsksForUsageAccessBeforeItsApps() {
        val (window, model) = open()
        window.click("setting-Storage")
        window.slideDone()
        assertTrue(window.shows("41.3 GB"))
        assertFalse(window.shows("Biggest apps"))
        window.click("storage-usage-action")
        window.slideDone()
        assertEquals(SettingsScreen.Unlock(Grant.UsageAccess), model.nav.top)
    }

    @Test
    fun screenTimeReadsAsPeopleSayIt() {
        assertEquals("Not used", formatUse(0))
        assertEquals("Under a minute", formatUse(59_000))
        assertEquals("12 min", formatUse(12 * 60_000L + 30_000))
        assertEquals("2 h 5 min", formatUse(125 * 60_000L))
    }

    @Test
    fun aToneIsPlayedAndSetWithATap() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.WriteSettings))
        val (window, model) = open(phone)
        window.click("setting-Sound")
        window.slideDone()
        assertTrue(window.shows("Over the Horizon"), "the ringtone set shows under its row")
        window.click("tone-Ringtone")
        window.slideDone()
        assertEquals(SettingsScreen.Tones(ToneKind.Ringtone), model.nav.top)
        window.click("tone-pick-Dreams")
        window.renderFrame()
        assertEquals("Dreams", phone.previewed.last()?.title, "it plays")
        assertEquals("Dreams", phone.tonesSet.getValue(ToneKind.Ringtone).title, "and it is set")
        window.click("tone-pick-Silent")
        window.renderFrame()
        assertNull(phone.previewed.last(), "silent plays nothing")
        assertEquals(Tone.SILENT, phone.tonesSet.getValue(ToneKind.Ringtone).id)
        window.click("back")
        window.slideDone()
        assertNull(phone.previewed.last(), "leaving stops it")
        assertEquals(SettingsScreen.Page(PhoneSetting.Sound), model.nav.top)
        assertEquals(Tone.SILENT, model.tonesSet[ToneKind.Ringtone]?.id, "the sound page shows what was set")
    }

    @Test
    fun aToneWithoutTheGrantPlaysAndSaysWhatIsMissing() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        model.nav.push(SettingsScreen.Page(PhoneSetting.Sound))
        model.openTones(ToneKind.Alarm)
        window.slideDone()
        window.click("tone-pick-Rooster")
        window.renderFrame()
        assertEquals("Rooster", phone.previewed.last()?.title)
        assertEquals("Morning Flower", phone.tonesSet.getValue(ToneKind.Alarm).title, "nothing set")
        assertEquals(Change.Needs(Grant.WriteSettings), model.toneChange)
        window.click("tones-needs-action")
        window.slideDone()
        assertEquals(SettingsScreen.Unlock(Grant.WriteSettings), model.nav.top)
    }

    @Test
    fun theStorageShowsWhatTakesItsSpace() {
        val (window, model) = open(SamplePhoneSettings(granted = mutableSetOf(Grant.UsageAccess)))
        window.click("setting-Storage")
        window.slideDone()
        assertTrue(window.shows("What takes the space"))
        assertTrue(window.shows("Pictures"))
        assertTrue(window.shows("18 GB"), "decimal units, as the free space is given")
        val bar = window.find { it.text == "What takes the space" }.single().bounds
        val biggest = window.find { it.text == "Biggest apps" }.single().bounds
        assertTrue(bar.y < biggest.y, "the parts come before the apps")
        assertEquals(31_000_000_000L, model.storageParts?.apps)
    }

    @Test
    fun theStorageAsksBeforeShowingItsParts() {
        val (window, _) = open()
        window.click("setting-Storage")
        window.slideDone()
        assertFalse(window.shows("What takes the space"))
    }

    @Test
    fun theFontSizeIsAChoiceOfTheSystemsSizes() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.WriteSettings))
        val (window, model) = open(phone)
        assertEquals(1, model.phone.value(Knob.FontSize), "the normal size")
        assertEquals(3, PhoneState(fontScale = 1.32f).value(Knob.FontSize), "the nearest offered")
        window.click("setting-Brightness")
        window.slideDone()
        window.click("choice-FontSize-2")
        window.renderFrame()
        assertEquals(2, model.phone.value(Knob.FontSize))
    }

    @Test
    fun theMobileDataPageListsTheAppsThatUsedTheMost() {
        val (window, model) = open(SamplePhoneSettings(granted = mutableSetOf(Grant.UsageAccess)))
        window.click("setting-MobileData")
        window.slideDone()
        assertTrue(window.shows("Mobile data, last 30 days"))
        assertEquals(listOf("Firefox", "WhatsApp", "Maps", "DB Navigator"), model.dataApps.map { it.first.label }, "kpui used none")
        window.click("data-org.mozilla.firefox")
        window.slideDone()
        assertEquals(SettingsScreen.App("org.mozilla.firefox"), model.nav.top)
        assertTrue(window.shows("Data, last 30 days"))
        assertTrue(window.shows("7.7 GB"), "its Wi-Fi")
    }

    @Test
    fun theBatteryPageShowsTheAppsUsedTheLongestAndSaysWhy() {
        val (window, model) = open(SamplePhoneSettings(granted = mutableSetOf(Grant.UsageAccess)))
        window.click("setting-Battery")
        window.slideDone()
        assertEquals(listOf("kpui", "Firefox", "WhatsApp", "Maps"), model.busiestApps.map { it.first.label }, "an app not used today is left out")
        assertTrue(window.shows("3 h 40 min"))
        assertTrue(window.showsStart("Android tells only itself"))
    }

    @Test
    fun theDataAndBatteryListsAskForUsageAccess() {
        val (window, model) = open()
        window.click("setting-MobileData")
        window.slideDone()
        window.click("data-usage-action")
        window.slideDone()
        assertEquals(SettingsScreen.Unlock(Grant.UsageAccess), model.nav.top)
        model.nav.pop()
        model.nav.pop()
        window.slideDone()
        window.click("setting-Battery")
        window.slideDone()
        // A wrapped text is found line by line.
        assertTrue(window.showsStart("With usage access, this page shows which apps"))
        assertTrue(window.shows("were used the longest today."))
    }

    @Test
    fun theWifiPageShowsTheNetworkThePhoneIsOn() {
        val (window, _) = open()
        window.click("setting-Wifi")
        window.slideDone()
        assertTrue(window.shows("This network"))
        for (value in listOf("Good", "866 Mbps", "5 GHz", "WPA3", "192.168.1.23")) assertTrue(window.shows(value), value)
        val details = window.find { it.text == "This network" }.single().bounds
        val around = window.find { it.text == "Networks here" }.single().bounds
        assertTrue(details.y < around.y, "the network the phone is on comes first")
    }

    @Test
    fun theCachesAreEmptiedThroughAndroidsDialog() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.UsageAccess))
        val (window, model) = open(phone)
        window.click("setting-Storage")
        window.slideDone()
        assertEquals(822L * 1024 * 1024, model.cacheBytes)
        assertEquals(335L * 1024 * 1024, model.sharedCacheBytes)
        assertTrue(window.shows("351 MB in shared storage"), "only what Android's dialog may empty, in the storage's units")
        window.click("caches")
        window.slideDone()
        assertEquals(SettingsScreen.Unlock(Grant.AllFiles), model.nav.top, "Android wants all files access for it")
        phone.granted.add(Grant.AllFiles)
        model.nav.pop()
        window.slideDone()
        window.click("caches")
        window.renderFrame()
        assertEquals(1, phone.cachesCleared)
        assertTrue(window.shows("Android asked about it"))
    }

    @Test
    fun theDoNotDisturbPageListsKpuisSchedules() {
        val (window, _) = open(SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb)))
        window.click("setting-DoNotDisturb")
        window.slideDone()
        assertTrue(window.shows("Schedules"))
        assertTrue(window.shows("Night"))
        // The line under a schedule wraps on a phone: its start is enough to know it.
        assertTrue(window.showsStart("Every day · 22:30 to 6:45"))
        assertTrue(window.showsStart("Weekdays · 9:00 to 11:30"))
        assertTrue(window.shows("Add a schedule"))
    }

    @Test
    fun withoutAccessTheSchedulesSayWhatTheyNeed() {
        val (window, model) = open()
        window.click("setting-DoNotDisturb")
        window.slideDone()
        assertTrue(window.showsStart("With Do not disturb access, kpui keeps"))
        window.click("schedules-needs-action")
        window.slideDone()
        assertEquals(SettingsScreen.Unlock(Grant.DoNotDisturb), model.nav.top)
    }

    @Test
    fun aNewScheduleIsMadeOnItsOwnScreen() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb))
        val (window, model) = open(phone)
        window.click("setting-DoNotDisturb")
        window.slideDone()
        window.click("schedule-new")
        window.slideDone()
        assertEquals(SettingsScreen.Schedule(""), model.nav.top)
        assertTrue(window.shows("New schedule"))
        assertTrue(window.shows("Starts 22:00"))
        assertTrue(window.shows("Ends 7:00 next day"))
        window.click("schedule-name")
        window.window.textInput(" at home")
        // Weekdays only, from 21:15, letting through alarms.
        window.click("schedule-day-5")
        window.click("schedule-day-6")
        model.setDraftTime(21, 15)
        window.click("schedule-quiet-Alarms")
        window.renderFrame()
        assertTrue(window.shows("Starts 21:15"))
        window.click("schedule-save")
        window.slideDone()
        assertEquals(SettingsScreen.Page(PhoneSetting.DoNotDisturb), model.nav.top, "back on the page once it is kept")
        val made = phone.schedulesKept.last()
        assertEquals(QuietSchedule("rule-3", "Quiet hours at home", QuietSchedule.WEEKDAYS, 21 * 60 + 15, 7 * 60, Quiet.Alarms), made)
        assertTrue(window.showsStart("Weekdays · 21:15 to 7:00"))
    }

    @Test
    fun theEndIsSetOnTheSameDial() {
        val (window, model) = open(SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb)))
        window.click("setting-DoNotDisturb")
        window.slideDone()
        window.click("schedule-rule-2")
        window.slideDone()
        window.click("schedule-end")
        window.renderFrame()
        model.setDraftTime(12, 0)
        window.renderFrame()
        assertTrue(window.shows("Starts 9:00"), "the start stays")
        assertTrue(window.shows("Ends 12:00"))
        model.setDraftTime(8, 0)
        window.renderFrame()
        assertTrue(window.shows("Ends 8:00 next day"), "an end before the start is on the next day")
    }

    @Test
    fun aScheduleIsSwitchedInTheListAndRemovedOnItsScreen() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb))
        val (window, model) = open(phone)
        window.click("setting-DoNotDisturb")
        window.slideDone()
        window.click("schedule-switch-rule-2")
        window.renderFrame()
        assertTrue(phone.schedulesKept.single { it.id == "rule-2" }.enabled, "Focus is on now")
        assertEquals(SettingsScreen.Page(PhoneSetting.DoNotDisturb), model.nav.top, "a switch does not open the schedule")
        window.click("schedule-rule-1")
        window.slideDone()
        assertEquals(SettingsScreen.Schedule("rule-1"), model.nav.top)
        window.click("schedule-remove")
        window.advance(0)
        assertEquals(2, phone.schedulesKept.size, "it asks first")
        window.click("confirm-action")
        window.slideDone()
        assertEquals(listOf("rule-2"), phone.schedulesKept.map { it.id })
        assertFalse(window.shows("Night"))
    }

    @Test
    fun leavingAChangedScheduleAsksFirst() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb))
        val (window, model) = open(phone)
        window.click("setting-DoNotDisturb")
        window.slideDone()
        val page = SettingsScreen.Page(PhoneSetting.DoNotDisturb)
        window.click("schedule-rule-1")
        window.slideDone()
        assertTrue(window.window.back())
        window.slideDone()
        assertEquals(page, model.nav.top, "nothing changed, nothing to ask")
        window.click("schedule-rule-1")
        window.slideDone()
        window.click("schedule-quiet-Alarms")
        window.renderFrame()
        assertTrue(window.window.back())
        window.advance(0)
        assertTrue(window.shows("Discard your changes?"))
        window.clickText("Keep editing")
        window.slideDone()
        assertEquals(SettingsScreen.Schedule("rule-1"), model.nav.top)
        assertTrue(model.draftChanged)
        assertTrue(window.window.back())
        window.advance(0)
        window.click("confirm-action")
        window.slideDone()
        assertEquals(page, model.nav.top)
        assertNull(model.draft)
    }

    @Test
    fun aScheduleOnNoDayIsNotKept() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb))
        val (window, model) = open(phone)
        window.click("setting-DoNotDisturb")
        window.slideDone()
        window.click("schedule-new")
        window.slideDone()
        for (day in 0..6) window.click("schedule-day-$day")
        window.renderFrame()
        assertTrue(window.shows("Pick a day at least: a schedule on no day is not kept."))
        model.saveSchedule()
        window.renderFrame()
        assertEquals(2, phone.schedulesKept.size)
        assertEquals(SettingsScreen.Schedule(""), model.nav.top)
    }

    @Test
    fun aScheduleComesBackWhenAndroidMadeTheActivityAgain() {
        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb))
        val (window, model) = open(phone)
        window.click("setting-DoNotDisturb")
        window.slideDone()
        window.click("schedule-rule-1")
        window.slideDone()
        val saver = model.stateSaver()
        window.dispose()

        val (again, restored) = open(phone)
        saver.saveInto(restored.stateSaver())
        restored.resume()
        again.slideDone()
        assertEquals(SettingsScreen.Schedule("rule-1"), restored.nav.top)
        assertTrue(again.shows("Starts 22:30"))
    }

    @Test
    fun aScheduleKnowsWhenItIsQuietAndWhenThatChanges() {
        // Weekdays from 22:00 to 07:00: Friday night runs into Saturday morning, Sunday's does not start.
        val nights = QuietSchedule(days = QuietSchedule.WEEKDAYS, start = 22 * 60, end = 7 * 60)
        assertTrue(nights.activeAt(4, 23 * 60), "Friday 23:00")
        assertTrue(nights.activeAt(5, 6 * 60 + 59), "Saturday 06:59, from Friday")
        assertFalse(nights.activeAt(5, 7 * 60), "Saturday 07:00 is the end")
        assertFalse(nights.activeAt(5, 23 * 60), "no Saturday night")
        assertFalse(nights.activeAt(0, 3 * 60), "Monday 03:00: Sunday had none")
        assertEquals(60, nights.minutesToChange(4, 21 * 60), "Friday 21:00 starts in an hour")
        assertEquals(8 * 60, nights.minutesToChange(4, 23 * 60), "and ends at 07:00")
        // Saturday 07:00: the next is Monday 22:00.
        assertEquals(2 * QuietSchedule.DAY_MINUTES + 15 * 60, nights.minutesToChange(5, 7 * 60))
        val focus = QuietSchedule(days = 0b0000001, start = 9 * 60, end = 12 * 60)
        assertTrue(focus.activeAt(0, 9 * 60))
        assertFalse(focus.activeAt(0, 12 * 60))
        assertEquals(7 * QuietSchedule.DAY_MINUTES - 3 * 60, focus.minutesToChange(0, 12 * 60), "next Monday")
        assertFalse(focus.copy(enabled = false).activeAt(0, 10 * 60))
        assertEquals(null, focus.copy(enabled = false).minutesToChange(0, 10 * 60))
        val allDay = QuietSchedule(days = 0b0000001, start = 0, end = 0)
        assertTrue(allDay.activeAt(0, 23 * 60 + 59), "a start and end alike last the whole day")
        assertFalse(allDay.activeAt(1, 0))
    }

    @Test
    fun aSchedulesDaysAndTimesReadAsWords() {
        assertEquals("Mon, Wed, Fri", QuietSchedule(days = 0b0010101).daysText)
        assertEquals("Weekends", QuietSchedule(days = QuietSchedule.WEEKEND).daysText)
        assertEquals("Every day · 22:00 to 7:00 the next day", QuietSchedule().summary)
        assertEquals("Weekdays · 9:05 to 17:00", QuietSchedule(days = QuietSchedule.WEEKDAYS, start = 9 * 60 + 5, end = 17 * 60).summary)
        TimeStyle.twelveHours = { true }
        try {
            assertEquals("Every day · 10:00 PM to 7:00 AM the next day", QuietSchedule().summary)
        } finally {
            TimeStyle.twelveHours = { false }
        }
    }

    @Test
    fun thePrivacyPageSaysWhatIsSharedAndLeadsToEachSwitch() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        assertNull(model.privacy, "nothing is read before the page is asked for")
        window.click("setting-Privacy")
        window.slideDone()
        assertTrue(window.shows("4 of 7 share something"))
        for (reading in phone.shared) assertTrue(window.shows(reading.check.title), reading.check.title)
        assertTrue(window.shows("Not told to apps"))
        assertTrue(window.shows("Automatic"), "private DNS as the phone came")
        assertTrue(phone.opened.isEmpty(), "the page is kpui's own")
        window.screenshot(File("build/settings/privacy.png"))

        window.click("check-Diagnostics")
        window.slideDone()
        assertTrue(window.shows(PrivacyCheck.Diagnostics.what))
        assertTrue(window.shows(PrivacyCheck.Diagnostics.without))
        window.click("check-open")
        assertEquals(listOf(PrivacyCheck.Diagnostics), phone.openedChecks)

        // Switched off there: back in kpui it says so at once.
        phone.shared = phone.shared.map { if (it.check == PrivacyCheck.Diagnostics) PrivacyReading.switch(it.check, false) else it }
        model.pause()
        model.resume()
        window.settle()
        assertEquals(listOf("Now", "Off"), window.find("check-page").mapNotNull { it.text }.filter { it == "Now" || it == "On" || it == "Off" })
        model.nav.pop()
        window.slideDone()
        assertTrue(window.shows("3 of 7 share something"))
    }

    @Test
    fun whatNoAppIsToldIsSaidAndNotGuessed() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        model.tap(PhoneSetting.Privacy)
        window.settle()
        window.click("check-AdvertisingId")
        window.slideDone()
        assertTrue(window.showsStart("Android tells this only to apps with more rights."))
        window.screenshot(File("build/settings/privacy-check.png"))
        assertTrue(askedFor.isEmpty(), "and no permission is asked for to find out")
    }

    @Test
    fun aPrivateDnsServerIsCopiedForAndroidsDialog() {
        val (window, model) = open()
        model.tap(PhoneSetting.Privacy)
        window.settle()
        window.click("check-PrivateDns")
        window.slideDone()
        window.screenshot(File("build/settings/privacy-dns.png"))
        window.click("copy-dns.quad9.net")
        assertEquals("dns.quad9.net", window.window.clipboardText)
    }

    @Test
    fun privateDnsIsOnlyClosedWithAServerSomeoneChose() {
        fun verdict(mode: String?, host: String?) = PrivacyReading.privateDns(mode, host).let { it.verdict to it.says }
        assertEquals(PrivacyVerdict.Open to "Automatic", verdict(null, null))
        assertEquals(PrivacyVerdict.Open to "Automatic", verdict("opportunistic", "dns.quad9.net"), "a server kept from before is not used")
        assertEquals(PrivacyVerdict.Open to "Off", verdict("off", "dns.quad9.net"))
        assertEquals(PrivacyVerdict.Closed to "dns.quad9.net", verdict("hostname", " DNS.quad9.net. "))
        assertEquals(PrivacyVerdict.Closed to "dns.example.org", verdict("hostname", "dns.example.org"), "one's own server")
        assertEquals(PrivacyVerdict.Open to "dns.google", verdict("hostname", "dns.google"), "encrypted, but Google reads it")
        assertEquals(PrivacyVerdict.Open to "Automatic", verdict("hostname", ""))
    }

    @Test
    fun theAppsThatMayUseSomethingAreListedAndTakenBackInAndroid() {
        val phone = SamplePhoneSettings()
        val (window, model) = open(phone)
        window.click("setting-Privacy")
        window.slideDone()
        assertTrue(window.shows("1 app"), "the microphone")
        window.click("access-Location")
        window.slideDone()
        window.screenshot(File("build/settings/privacy-access.png"))
        assertTrue(window.shows("Also while it is closed"))
        assertTrue(window.shows("DB Navigator"))
        assertFalse(window.shows("WhatsApp"))
        window.click("access-app-de.bahn.navigator")
        assertEquals(listOf("de.bahn.navigator"), phone.openedApps.map { it.id })

        // Taken back there.
        phone.allowed = phone.allowed - "de.bahn.navigator" - "com.example.maps"
        model.pause()
        model.resume()
        window.settle()
        assertTrue(window.shows("No app with an icon may use this."))
    }

    @Test
    fun theChecksPagesComeBackWhenAndroidMadeTheActivityAgain() {
        for (screen in listOf(SettingsScreen.Check(PrivacyCheck.Backup), SettingsScreen.Access(AccessKind.Contacts))) {
            val (window, model) = open()
            model.tap(PhoneSetting.Privacy)
            model.nav.push(screen)
            window.slideDone()
            val saver = model.stateSaver()
            window.dispose()

            val (again, restored) = open()
            saver.saveInto(restored.stateSaver())
            restored.resume()
            again.slideDone()
            assertEquals(screen, restored.nav.top)
            assertTrue(again.shows(if (screen is SettingsScreen.Check) "Backup to the cloud" else "WhatsApp"))
        }
    }

    @Test
    fun aPhoneThatSharesNothingFoundSaysSoAndIsFoundByWhatPeopleCallIt() {
        val phone = SamplePhoneSettings()
        phone.shared = listOf(PrivacyReading.switch(PrivacyCheck.WifiScanning, false))
        val (window, model) = open(phone)
        model.query = "werbung"
        window.settle()
        window.click("setting-Privacy")
        window.slideDone()
        assertTrue(window.shows("Nothing found that is shared"))
        assertFalse(window.shows("Advertising ID"), "a phone without Google's services has no such page")
    }
}
