package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.installer.AppShelf
import dev.kpui.examples.apps.installer.InstallOutcome
import dev.kpui.examples.apps.installer.InstallerModel
import dev.kpui.examples.apps.installer.InstallerView
import dev.kpui.examples.apps.installer.OfferedApp
import dev.kpui.examples.apps.installer.Phone
import dev.kpui.examples.apps.installer.PhoneBridge
import dev.kpui.examples.apps.installer.PhoneInfo
import dev.kpui.examples.apps.installer.PhoneState
import dev.kpui.examples.apps.installer.installerThemes
import dev.kpui.examples.apps.installer.parseDevices
import dev.kpui.examples.apps.installer.parseInCall
import dev.kpui.examples.apps.installer.parseInstall
import dev.kpui.examples.apps.installer.parsePackages
import dev.kpui.examples.apps.installer.versionNameOf
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers

/** The installer of R12: what `adb` prints, read into phones and outcomes, and the page that drives it. */
class InstallerTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    // --- What adb prints ---------------------------------------------------------------------

    @Test
    fun devicesAreReadWithTheirState() {
        val phones = parseDevices(
            """
            * daemon started successfully
            List of devices attached
            R3CX80FJNNJ            device usb:3-5 product:e3qxeea model:SM_S928B device:e3q transport_id:2
            emulator-5554          device product:sdk_gphone64_x86_64 model:sdk_gphone64_x86_64 device:emu64xa transport_id:1
            0123456789ABCDEF       unauthorized usb:1-2 transport_id:3
            ZY22ABCDEF             no permissions (missing udev rules? user is in the plugdev group); see [http://developer.android.com/tools/device.html] usb:1-3
            192.168.1.20:41235     device product:oriole model:Pixel_6 device:oriole transport_id:4
            adb-28181FDH2000CP-abc123._adb-tls-connect._tcp offline transport_id:5

            """.trimIndent(),
        )
        assertEquals(listOf("R3CX80FJNNJ", "emulator-5554", "0123456789ABCDEF", "ZY22ABCDEF", "192.168.1.20:41235", "adb-28181FDH2000CP-abc123._adb-tls-connect._tcp"), phones.map { it.serial })
        assertEquals(
            listOf(PhoneState.Ready, PhoneState.Ready, PhoneState.NotAllowed, PhoneState.NoPermission, PhoneState.Ready, PhoneState.Offline),
            phones.map { it.state },
        )
        assertEquals("SM S928B", phones[0].title)
        assertEquals(null, phones[2].model)
        assertEquals("Phone", phones[2].title)
        assertEquals(listOf(false, false, false, false, true, true), phones.map { it.wireless })
        assertTrue(phones[1].emulator)
        assertEquals(emptyList(), parseDevices("List of devices attached\n\n"))
    }

    @Test
    fun packagesCallsAndInstallsAreRead() {
        val packages = parsePackages("package:dev.kpui.clock versionCode:1000\npackage:com.android.shell versionCode:35\n\npackage:dev.kpui.photos.dev versionCode:2003010\n")
        assertEquals(mapOf("dev.kpui.clock" to 1000L, "com.android.shell" to 35L, "dev.kpui.photos.dev" to 2003010L), packages)

        assertEquals(false, parseInCall("  mCallState=0\n  mCallIncomingNumber=\n  mCallState=0\n"))
        assertEquals(true, parseInCall("  mCallState=0\n  mCallState=2\n"))
        assertEquals(false, parseInCall("Can't find service: telephony.registry"))

        assertEquals(InstallOutcome.Installed, parseInstall("Performing Streamed Install\nSuccess\n", 0))
        val refused = parseInstall(
            "Performing Streamed Install\nadb: failed to install /tmp/a.apk: Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package dev.kpui.clock signatures do not match newer version; ignoring!]\n",
            1,
        )
        assertIs<InstallOutcome.Failed>(refused)
        assertEquals("INSTALL_FAILED_UPDATE_INCOMPATIBLE", refused.code)
        // The way out it names is never to remove the app, which would delete its data.
        assertTrue("leaves it as it is" in refused.words)
        assertIs<InstallOutcome.Failed>(parseInstall("adb: device 'x' not found\n", 1)).also { assertTrue("Plug it in again" in it.words) }
    }

    @Test
    fun versionCodesHaveTheirNames() {
        assertEquals("0.1.0", versionNameOf(1000))
        assertEquals("1.2.3", versionNameOf(1_002_030))
        assertEquals("2.0.0 beta 1", versionNameOf(2_000_001))
    }

    // --- The page ----------------------------------------------------------------------------

    private class FakeShelf(val apps: List<OfferedApp>) : AppShelf {
        override val title = "a test shelf"
        val fetched = ArrayList<String>()
        override suspend fun apps() = apps
        override suspend fun apk(app: OfferedApp, progress: (Float) -> Unit): File {
            fetched += app.id
            progress(0.5f)
            progress(1f)
            return File("${app.id}.apk")
        }
    }

    private class FakeBridge(override val inBrowser: Boolean = false) : PhoneBridge {
        var picks = 0
        var plugged = emptyList<Phone>()

        override suspend fun pick() {
            picks++
            phones = plugged
        }
        var phones = emptyList<Phone>()
        var missing = false
        var calling = false
        val versions = HashMap<String, MutableMap<String, Long>>()
        val installs = ArrayList<String>()
        var answer: InstallOutcome? = null
        var homeOpened = 0
        var homeMissing = false

        override suspend fun openHomeSettings(serial: String) {
            if (homeMissing) throw SaidException("The phone did not open the page")
            homeOpened++
        }
        override suspend fun phones(): List<Phone> {
            if (missing) throw SaidException("No adb was found on this computer")
            return phones
        }
        override suspend fun about(serial: String) = PhoneInfo("Samsung", "16")
        override suspend fun installedVersions(serial: String): Map<String, Long> = versions[serial].orEmpty()
        override suspend fun inCall(serial: String) = calling
        override suspend fun install(serial: String, apk: File): InstallOutcome {
            installs += "$serial ${apk.name}"
            answer?.let { return it }
            val id = apk.name.removeSuffix(".apk")
            versions.getOrPut(serial) { HashMap() }[id] = APPS.first { it.id == id }.versionCode
            return InstallOutcome.Installed
        }
    }

    private fun ready(serial: String = "R3CX80FJNNJ", model: String = "SM_S928B") = Phone(serial, PhoneState.Ready, model.replace('_', ' '), wireless = false)

    private fun page(bridge: FakeBridge, shelf: FakeShelf = FakeShelf(APPS)): Pair<InstallerModel, HeadlessWindow> {
        val model = InstallerModel(shelf, bridge, Dispatchers.Unconfined)
        val window = HeadlessWindow(1040, 720, clock = VirtualClock()) { InstallerView(model, installerThemes(ThemeMode.Light)) }
        host = window
        model.loadApps()
        model.refresh()
        window.settle()
        window.renderFrame()
        return model to window
    }

    private fun HeadlessWindow.look(model: InstallerModel) {
        model.refresh()
        settle()
        renderFrame()
    }

    @Test
    fun withoutAPhoneItSaysHowToPlugOneIn() {
        val bridge = FakeBridge()
        val (_, window) = page(bridge)
        assertTrue(window.shows("Plug in your phone"))
        assertTrue(window.shows("kpui Clock"))
        assertTrue(window.shows("The buttons work once a phone is plugged in and allowed."))
        window.click("install-dev.kpui.clock")
        window.settle()
        assertEquals(emptyList(), bridge.installs)
    }

    @Test
    fun inABrowserTheUserPicksThePhoneFirst() {
        val bridge = FakeBridge(inBrowser = true).apply { plugged = listOf(ready()) }
        val (_, window) = page(bridge)
        window.screenshot(File("build/installer/installer-web-pick.png").apply { parentFile.mkdirs() })
        window.clickText("Choose the phone")
        window.settle()
        window.renderFrame()
        assertEquals(1, bridge.picks)
        assertTrue(window.shows("SM S928B"))
        assertTrue(!window.shows("Choose the phone"))
    }

    @Test
    fun aBrowserWithoutWebUsbNamesThoseThatHaveIt() {
        val bridge = FakeBridge(inBrowser = true).apply { missing = true }
        val (_, window) = page(bridge)
        assertTrue(window.shows("This browser cannot reach phones"))
        assertTrue(!window.shows("This computer cannot reach phones yet"))
        window.screenshot(File("build/installer/installer-web-other-browser.png").apply { parentFile.mkdirs() })
    }

    @Test
    fun aPhoneThatAdbHoldsSaysHowToFreeIt() {
        val bridge = FakeBridge(inBrowser = true).apply { phones = listOf(Phone("0123", PhoneState.InUse, null, false)) }
        val (_, window) = page(bridge)
        assertTrue(window.shows("Another program has the phone"))
        window.screenshot(File("build/installer/installer-web-in-use.png").apply { parentFile.mkdirs() })
        bridge.phones = listOf(ready())
        window.clickText("Try again")
        window.settle()
        window.renderFrame()
        assertTrue(window.shows("SM S928B"))
    }

    @Test
    fun aPhoneThatHasNotAllowedTheComputerIsAskedTo() {
        val bridge = FakeBridge().apply { phones = listOf(Phone("0123", PhoneState.NotAllowed, null, false)) }
        val (_, window) = page(bridge)
        assertTrue(window.shows("Allow this computer on the phone"))
    }

    @Test
    fun withoutAdbItSaysWhatToInstall() {
        val bridge = FakeBridge().apply { missing = true }
        val (model, window) = page(bridge)
        assertTrue(window.shows("This computer cannot reach phones yet"))
        bridge.missing = false
        bridge.phones = listOf(ready())
        window.clickText("Look again")
        window.settle()
        window.renderFrame()
        assertEquals(null, model.bridgeProblem)
        assertTrue(window.shows("SM S928B"))
    }

    @Test
    fun anAppIsInstalledAndThenShownAsInstalled() {
        val bridge = FakeBridge().apply { phones = listOf(ready()) }
        val (model, window) = page(bridge)
        assertTrue(window.shows("SM S928B"))
        assertTrue(window.shows("Samsung · Android 16"))
        window.click("install-dev.kpui.clock")
        window.settle()
        window.renderFrame()
        assertEquals(listOf("R3CX80FJNNJ dev.kpui.clock.apk"), bridge.installs)
        assertTrue(window.shows("0.1.0 on the phone"))
        assertTrue(window.shows("Installed"))
        assertTrue(model.installedSome)
        assertTrue(window.shows("Done for now?"))
    }

    @Test
    fun olderVersionsAreUpdatedTogether() {
        val bridge = FakeBridge().apply {
            phones = listOf(ready())
            versions["R3CX80FJNNJ"] = hashMapOf("dev.kpui.clock" to 900L, "dev.kpui.calculator" to 500L)
        }
        val (_, window) = page(bridge)
        assertTrue(window.shows("0.0.90 on the phone, 0.1.0 here"))
        assertTrue(window.shows("Update all (2)"))
        window.click("update-all")
        window.settle()
        window.renderFrame()
        assertEquals(listOf("R3CX80FJNNJ dev.kpui.calculator.apk", "R3CX80FJNNJ dev.kpui.clock.apk"), bridge.installs.sorted())
        assertTrue(!window.shows("Update all (2)"))
    }

    @Test
    fun aRefusedInstallSaysWhyAndRemovesNothing() {
        val bridge = FakeBridge().apply {
            phones = listOf(ready())
            answer = parseInstall("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]", 1)
        }
        val (model, window) = page(bridge)
        window.click("install-dev.kpui.clock")
        window.settle()
        window.renderFrame()
        assertTrue(window.shows((model.news["dev.kpui.clock"] as dev.kpui.examples.apps.installer.AppNews.Failed).words))
        assertTrue(!model.installedSome)
    }

    @Test
    fun nothingIsReplacedDuringACall() {
        val bridge = FakeBridge().apply { phones = listOf(ready()); calling = true }
        val shelf = FakeShelf(APPS)
        val (_, window) = page(bridge, shelf)
        window.click("install-dev.kpui.clock")
        window.settle()
        window.renderFrame()
        assertTrue(window.shows("A call is going on. Install after it."))
        assertEquals(emptyList(), bridge.installs)
        assertEquals(emptyList(), shelf.fetched)
    }

    @Test
    fun theHomeScreenIsReplacedLastAndOnlyAfterAsking() {
        val bridge = FakeBridge().apply {
            phones = listOf(ready())
            versions["R3CX80FJNNJ"] = hashMapOf("dev.kpui.launcher" to 900L, "dev.kpui.clock" to 900L)
        }
        val (model, window) = page(bridge)
        window.click("update-all")
        window.settle()
        window.renderFrame()
        assertTrue(window.shows("Update the home screen now?"))
        assertEquals(emptyList(), bridge.installs)
        window.click("confirm-cancel")
        window.settle()
        window.renderFrame()
        assertEquals(null, model.asking)
        assertEquals(emptyList(), bridge.installs)

        window.click("update-all")
        window.settle()
        window.renderFrame()
        window.click("confirm-action")
        window.settle()
        assertEquals(listOf("R3CX80FJNNJ dev.kpui.clock.apk", "R3CX80FJNNJ dev.kpui.launcher.apk"), bridge.installs)
    }

    @Test
    fun anUnpluggedPhoneGetsNothingAfterTheQuestion() {
        val bridge = FakeBridge().apply {
            phones = listOf(ready())
            versions["R3CX80FJNNJ"] = hashMapOf("dev.kpui.launcher" to 900L)
            versions["emulator-5554"] = hashMapOf("dev.kpui.launcher" to 900L)
        }
        val (model, window) = page(bridge)
        window.click("install-dev.kpui.launcher")
        window.settle()
        bridge.phones = listOf(ready("emulator-5554", "sdk_gphone64_x86_64"))
        window.look(model)
        window.click("confirm-action")
        window.settle()
        assertEquals(emptyList(), bridge.installs)
    }

    @Test
    fun aFirstLauncherIsInstalledWithoutAskingAndLeadsToTheHomeSetting() {
        val bridge = FakeBridge().apply { phones = listOf(ready()) }
        val (model, window) = page(bridge)
        assertTrue(!window.shows("Open on the phone"))
        window.click("install-dev.kpui.launcher")
        window.settle()
        window.renderFrame()
        assertEquals(listOf("R3CX80FJNNJ dev.kpui.launcher.apk"), bridge.installs)
        window.clickText("Open on the phone")
        window.settle()
        assertEquals(1, bridge.homeOpened)
        bridge.homeMissing = true
        window.clickText("Open on the phone")
        window.settle()
        window.renderFrame()
        assertTrue(window.shows(model.homeProblem!!))
    }

    @Test
    fun onANarrowWindowTheAppsPanelHoldsAllItsApps() {
        val bridge = FakeBridge().apply { phones = listOf(ready()) }
        val model = InstallerModel(FakeShelf(List(12) { OfferedApp("app$it", "App $it", "One of many", "0.1.0", 1000, null, 260_000) }), bridge, Dispatchers.Unconfined)
        val window = HeadlessWindow(420, 720, clock = VirtualClock()) { InstallerView(model, installerThemes(ThemeMode.Light)) }
        host = window
        model.loadApps()
        model.refresh()
        window.settle()
        window.window.scroll(210f, 600f, 0f, 100_000f)
        window.settle()
        val picture = ImageIO.read(window.renderPng().inputStream())
        val last = window.boundsOf("install-app11")
        assertTrue(last.bottom <= 720f, "scrolled to the last app: $last")
        // Beside the last app is the panel, not the window behind it, which shows at the page's edge.
        fun colour(x: Float) = picture.getRGB((x * picture.width / 420).toInt(), ((last.y + last.height / 2f) * picture.height / 720).toInt())
        assertNotEquals(colour(4f), colour(20f))
    }

    @Test
    fun withTwoPhonesTheOnePickedGetsTheApp() {
        val bridge = FakeBridge().apply { phones = listOf(ready(), ready("emulator-5554", "sdk_gphone64_x86_64")) }
        val (model, window) = page(bridge)
        window.click("phone-emulator-5554")
        window.settle()
        window.look(model)
        assertEquals("emulator-5554", model.chosen?.serial)
        window.click("install-dev.kpui.calculator")
        window.settle()
        assertEquals(listOf("emulator-5554 dev.kpui.calculator.apk"), bridge.installs)
    }

    @Test
    fun aPhoneUnpluggedTakesItsAppsAlong() {
        val bridge = FakeBridge().apply {
            phones = listOf(ready())
            versions["R3CX80FJNNJ"] = hashMapOf("dev.kpui.clock" to 1000L)
        }
        val (model, window) = page(bridge)
        assertTrue(window.shows("0.1.0 on the phone"))
        bridge.phones = emptyList()
        window.look(model)
        assertTrue(window.shows("Plug in your phone"))
        assertEquals(emptyMap(), model.installed)
    }

    @Test
    fun thePageIsDrawnLightDarkAndNarrow() {
        val bridge = FakeBridge().apply {
            phones = listOf(ready())
            versions["R3CX80FJNNJ"] = hashMapOf("dev.kpui.clock" to 1000L, "dev.kpui.calculator" to 500L)
        }
        val shelf = FakeShelf(APPS)
        val out = File("build/installer").apply { mkdirs() }
        for ((name, mode, width) in listOf(Triple("light", ThemeMode.Light, 1040), Triple("dark", ThemeMode.Dark, 1040), Triple("narrow", ThemeMode.Light, 420))) {
            val model = InstallerModel(shelf, bridge, Dispatchers.Unconfined)
            val window = HeadlessWindow(width, 720, clock = VirtualClock()) { InstallerView(model, installerThemes(mode)) }
            model.loadApps()
            model.refresh()
            window.settle()
            window.screenshot(File(out, "installer-$name.png"))
            window.dispose()
        }
        val home = FakeBridge().apply {
            phones = listOf(ready())
            versions["R3CX80FJNNJ"] = hashMapOf("dev.kpui.launcher" to 900L)
        }
        for (width in listOf(1040, 420)) {
            val model = InstallerModel(shelf, home, Dispatchers.Unconfined)
            val page = HeadlessWindow(width, 720, clock = VirtualClock()) { InstallerView(model, installerThemes(ThemeMode.Light)) }
            model.loadApps()
            model.refresh()
            page.settle()
            page.screenshot(File(out, "installer-home-$width.png"))
            model.install(APPS.first())
            page.settle()
            page.screenshot(File(out, "installer-asks-$width.png"))
            page.dispose()
        }
        val empty = InstallerModel(shelf, FakeBridge(), Dispatchers.Unconfined)
        val window = HeadlessWindow(1040, 720, clock = VirtualClock()) { InstallerView(empty, installerThemes(ThemeMode.Light)) }
        empty.loadApps()
        empty.refresh()
        window.settle()
        window.screenshot(File(out, "installer-plug-in.png"))
        window.dispose()
    }

    private companion object {
        val APPS = listOf(
            OfferedApp("dev.kpui.launcher", "kpui Launcher", "A calm home screen", "0.1.0", 1000, null, 380_000),
            OfferedApp("dev.kpui.calculator", "kpui Calculator", "Scientific and programmer keys", "0.1.0", 1000, null, 260_000),
            OfferedApp("dev.kpui.clock", "kpui Clock", "Alarms, timer, stopwatch and world clock", "0.1.0", 1000, null, 300_000),
        )
    }
}
