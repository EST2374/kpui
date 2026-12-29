package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.installer.AdbBridge
import dev.kpui.examples.apps.installer.AppStanding
import dev.kpui.examples.apps.installer.BuildShelf
import dev.kpui.examples.apps.installer.InstallerModel
import dev.kpui.examples.apps.installer.InstallerView
import dev.kpui.examples.apps.installer.PhoneState
import dev.kpui.examples.apps.installer.installerThemes
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers

/**
 * The installer against a real phone or emulator through `adb`, with the debug build of the
 * released apps (`./gradlew :examples:released-apps:assembleDebug`). It runs only when
 * `KPUI_INSTALLER_SERIAL` names the device, since it installs apps there: an emulator, or a phone
 * on which the `.dev` builds may sit beside the released ones.
 */
class InstallerDeviceTest {
    @Test
    fun theDebugBuildGoesOntoTheDevice() {
        val serial = System.getenv("KPUI_INSTALLER_SERIAL")?.takeIf { it.isNotBlank() } ?: return
        val checkout = BuildShelf.checkoutAbove(File("."))!!
        val model = InstallerModel(BuildShelf(checkout), AdbBridge(), Dispatchers.Unconfined)
        val window = HeadlessWindow(1040, 720, clock = VirtualClock()) { InstallerView(model, installerThemes(ThemeMode.Light)) }
        try {
            model.loadApps()
            model.refresh()
            window.settle()
            val device = model.phones.first { it.serial == serial }
            assertEquals(PhoneState.Ready, device.state)
            model.choose(device)
            window.settle()
            window.renderFrame()
            assertEquals(serial, model.chosen?.serial)
            assertTrue(model.apps.isNotEmpty(), "no debug build in ${checkout.path}")

            val clock = model.apps.first { it.id == "dev.kpui.clock.dev" }
            val calculator = model.apps.first { it.id == "dev.kpui.calculator.dev" }
            model.installAll(listOf(clock, calculator).filter { model.canInstall(it) })
            window.awaitUntil(120_000) { settle(); model.working.isEmpty() }
            window.settle()
            window.renderFrame()
            assertEquals(emptyMap(), model.news.filterValues { it is dev.kpui.examples.apps.installer.AppNews.Failed })
            assertEquals(AppStanding.Current, model.standing(clock))
            assertEquals(AppStanding.Current, model.standing(calculator))
            assertTrue(window.shows("${clock.versionName} on the phone"))
            // The phone's own page opens, which the page leads to once the launcher is there.
            model.openHomeSettings()
            window.settle()
            assertEquals(null, model.homeProblem)
            window.screenshot(File("build/installer/installer-device.png").apply { parentFile.mkdirs() })
        } finally {
            window.dispose()
            model.release()
        }
    }
}
