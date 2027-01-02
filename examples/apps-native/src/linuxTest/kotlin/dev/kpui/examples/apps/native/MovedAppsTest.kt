package dev.kpui.examples.apps.native

import dev.kpui.*
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.CameraView
import dev.kpui.examples.apps.camera.SampleCamera
import dev.kpui.examples.apps.db.DbModel
import dev.kpui.examples.apps.db.DbView
import dev.kpui.examples.apps.db.SampleDatabase
import dev.kpui.examples.apps.db.dbThemes
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.health.HealthView
import dev.kpui.examples.apps.health.SampleUse
import dev.kpui.examples.apps.health.healthThemes
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.messagesThemes
import dev.kpui.examples.apps.pdf.PdfModel
import dev.kpui.examples.apps.pdf.PdfOpening
import dev.kpui.examples.apps.pdf.PdfSource
import dev.kpui.examples.apps.pdf.PdfStatus
import dev.kpui.examples.apps.pdf.PdfView
import dev.kpui.examples.apps.pdf.SamplePdf
import dev.kpui.examples.apps.pdf.pdfThemes
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.phoneThemes
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsView
import dev.kpui.examples.apps.settings.settingsThemes
import dev.kpui.examples.apps.statusbar.BarNotification
import dev.kpui.examples.apps.statusbar.BarStatus
import dev.kpui.examples.apps.statusbar.MediaKey
import dev.kpui.examples.apps.statusbar.ShadePanelView
import dev.kpui.examples.apps.statusbar.StatusBarModel
import dev.kpui.examples.apps.statusbar.StatusBarPlatform
import dev.kpui.examples.apps.statusbar.StatusBarView
import dev.kpui.examples.platform.zoneNamed
import dev.kpui.native.HeadlessWindow
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import platform.posix.mkdir

/**
 * The apps that are held free of Java's classes without a program of their own yet: the phone,
 * its contacts, the messages, the camera, the PDF reader, the settings, the database client, the
 * status bar, and the health app with its step counter. Nothing on Linux gives them calls,
 * messages, a camera or steps so far, so each is opened here on what it makes up, drawn without
 * Skia and used a little.
 */
class MovedAppsTest {
    // No phone asks here: what an app may do is what a desktop lets it, and it holds no role.
    private val asker = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    @Test
    fun thePhoneDialsAndListsItsContacts() = kpuiTest {
        val model = PhoneModel(asker)
        val host = HeadlessWindow(390, 800, scale = 2f) { PhoneView(model, phoneThemes(ThemeMode.Light)) }
        model.resume()
        host.settle()
        model.tab = PhoneTab.Keypad
        host.settle()
        for (key in listOf("dial.key.0", "dial.key.1", "dial.key.7", "dial.key.0")) host.click(key)
        host.settle()
        assertEquals("0170", model.dial.typed)
        picture(host, "phone-keypad")
        model.tab = PhoneTab.Contacts
        host.settle()
        assertTrue(host.shows("Anna Berg") && host.shows("Mobile · +49 151 23456789"), host.texts())
        picture(host, "phone-contacts")
        model.release()
        host.dispose()
    }

    @Test
    fun theMessagesListConversationsAndOpenOne() = kpuiTest {
        val model = MessagesModel(asker, io = Dispatchers.Unconfined)
        val host = HeadlessWindow(390, 800, scale = 2f) { MessagesView(model, messagesThemes(ThemeMode.Light)) }
        model.resume()
        host.settle()
        assertTrue(model.conversations.isNotEmpty(), host.texts())
        val first = model.conversations.first()
        assertTrue(host.shows(first.title), host.texts())
        picture(host, "messages")
        model.openConversation(first.id)
        host.settle()
        assertTrue(model.messages.isNotEmpty())
        picture(host, "messages-thread")
        model.release()
        host.dispose()
    }

    @Test
    fun theCameraShowsItsModesOverWhatItSees() = kpuiTest {
        val model = CameraModel(SampleCamera())
        val host = HeadlessWindow(390, 800, scale = 2f) { CameraView(model) }
        model.resume()
        host.settle()
        assertTrue(host.shows("Photo") && host.shows("Video"), host.texts())
        picture(host, "camera")
        model.release()
        host.dispose()
    }

    @Test
    fun thePdfReaderOpensADocument() = kpuiTest {
        val sample = SamplePdf()
        val model = PdfModel(PdfSource { PdfOpening.Opened(sample) })
        val host = HeadlessWindow(390, 800, scale = 2f) { PdfView(model, pdfThemes(ThemeMode.Light)) }
        model.start()
        host.settle()
        assertIs<PdfStatus.Open>(model.status)
        assertTrue(host.shows(sample.name.removeSuffix(".pdf")) || host.shows(sample.name), host.texts())
        picture(host, "pdf")
        model.release()
        host.dispose()
    }

    @Test
    fun theSettingsShowWhatThePhoneSays() = kpuiTest {
        val model = SettingsModel(SamplePhoneSettings(), asker)
        val host = HeadlessWindow(390, 800, scale = 2f) { SettingsView(model, settingsThemes(ThemeMode.Light)) }
        model.resume()
        host.settle()
        // The search field stands where the title was.
        assertTrue(host.find { it.key == "settings-search" }.isNotEmpty() && host.shows("Connections"), host.texts())
        assertTrue(host.shows("Display") || host.shows("Sound") || host.shows("Battery"), host.texts())
        picture(host, "settings")
        model.release()
        host.dispose()
    }

    @Test
    fun theDatabaseClientOpensATable() = kpuiTest {
        val model = DbModel(SampleDatabase(), io = Dispatchers.Unconfined)
        val host = HeadlessWindow(1100, 700, scale = 2f) { DbView(model, dbThemes(ThemeMode.Light)) }
        model.start()
        host.settle()
        assertTrue(host.shows("notes") && host.shows("contacts"), host.texts())
        model.open("contacts")
        host.settle()
        assertTrue(host.shows("Anna Berger") && host.shows("8 rows"), host.texts())
        picture(host, "db")
        model.release()
        host.dispose()
    }

    @Test
    fun theStatusBarAndItsPanel() = kpuiTest {
        val done = ArrayList<String>()
        val platform = object : StatusBarPlatform {
            override fun showPanel(shown: Boolean) { done += if (shown) "show" else "hide" }
            override fun open(notification: BarNotification) {}
            override fun act(notification: BarNotification, index: Int) {}
            override fun dismiss(notification: BarNotification) { done += "dismiss ${notification.key}" }
            override fun showMedia(shown: Boolean) {}
            override fun mediaPosition(): Long = 0
            override fun press(key: MediaKey) {}
            override fun pressMedia(index: Int) {}
            override fun seekMedia(position: Long) {}
            override fun openMedia() {}
            override fun setTorch(on: Boolean) { done += "torch $on" }
            override fun openSystemPanel() {}
            override fun openSettings() {}
            override fun requestNotificationAccess() {}
        }
        val model = StatusBarModel(SamplePhoneSettings(), platform, now = { 1_766_310_060_000L })
        model.status = BarStatus("09:41", "Mon, 21 December", battery = 78, wifi = 3, mobile = 4)
        model.screenHeight = 800f
        model.notifications = listOf(
            BarNotification("a", "kpui Messages", "Anna", "Are you coming to the market later?", "now", actions = listOf("Mark as read")),
            BarNotification("b", "Calendar", "Dentist", "Tomorrow, 08:30", "12 min"),
        )
        val host = HeadlessWindow(390, 800, scale = 2f) { Phone(model, kpuiThemes(ThemeMode.Dark)) }
        host.settle()
        assertTrue(host.shows("09:41"), host.texts())
        picture(host, "statusbar")
        model.openPanel()
        host.settle()
        assertTrue(model.showing)
        assertTrue(host.shows("Dentist"), host.texts())
        picture(host, "statusbar-panel")
        model.release()
        host.dispose()
    }

    @Test
    fun theHealthAppCountsStepsAndTheTimeOnThePhone() = kpuiTest {
        // A Saturday morning in Vienna, by the zone files of this system.
        val time = SetClockTime(1_796_463_660_000L, zoneNamed("Europe/Vienna"))
        val model = SampleUse.model(time)
        val host = HeadlessWindow(390, 800, scale = 2f) { HealthView(model, null, healthThemes(ThemeMode.Light)) }
        model.resume()
        host.settle()
        assertTrue(host.shows("Health"), host.texts())
        assertTrue((model.steps.best()?.total ?: 0) > 5000, "the best day of eighty")
        picture(host, "health")
        model.release()
        host.dispose()
    }

    /** The bar and the panel over a stand-in for an app, as their two windows lie on a phone. */
    private class Phone(val model: StatusBarModel, themes: Themes) : View() {
        private val bar = StatusBarView(model, themes)
        private val panel = ShadePanelView(model, themes)

        override fun render(): Element = div {
            relative(); sizeFull(); bg(rgb(0x7A8F86))
            div { absolute(); left(0.px); right(0.px); top(0.px); child(bar) }
            if (model.showing) div { id("panel"); absolute(); inset(0.px); child(panel) }
        }
    }

    // What is drawn, for the message of a check that did not find its text.
    private fun HeadlessWindow.texts(): String = find { it.text != null }.mapNotNull { it.text }.joinToString(" | ")

    // For looking at, in examples/apps-native/build/apps/.
    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build", 0x1FFu)
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }
}
