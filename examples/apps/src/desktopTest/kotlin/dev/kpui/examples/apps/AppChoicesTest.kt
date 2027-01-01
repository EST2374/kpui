package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.AppJob
import dev.kpui.examples.apps.launcher.GuideStep
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.choicesThatCount
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which app does what: kpui's or the phone's own (ROADMAP.md, X2), on a phone-sized window. */
class AppChoicesTest {
    private val catalog = SampleCatalog(suite = true)
    private val store = MemoryStore()

    /** The roles Android is asked for, in order, and what the user answers. */
    private val questions = ArrayList<String>()
    private var answer = true

    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A {
            val role = (request as? RoleRequest)?.role ?: return request.fallback
            questions.add(role)
            if (answer) AppJob.entries.first { it.role == role }.let { catalog.systemChoices[it] = "kpui.${it.name.lowercase()}" }
            return answer as A
        }

        override suspend fun openSettings() {}
    }

    private lateinit var host: HeadlessWindow
    private lateinit var model: LauncherModel

    private fun newModel(store: MemoryStore = this.store) =
        LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store, asker = asker, guideNewUsers = true)

    @BeforeTest
    fun open() {
        model = newModel()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        settle()
    }

    @AfterTest
    fun close() = host.dispose()

    private fun settle() {
        host.advance(900)
        host.renderPng()
    }

    private fun showPage() {
        model.showChoices()
        settle()
    }

    private fun idOf(job: AppJob) = model.choices.current(job)?.id

    @Test
    fun someoneNewKeepsTheirAppsUntilTheyChoose() {
        assertEquals(0, model.choices.byKpuiCount)
        model.openClock()
        assertEquals("clock:sample.clock", catalog.launched.last())
        // Ending the guide changes nothing about that, nor does starting again.
        model.guide.finish()
        assertEquals("sample.clock", newModel().choices.toOpen(AppJob.Clock)?.id)
    }

    @Test
    fun aLauncherFromBeforeTheChoiceGoesOnOpeningKpuisApps() {
        val old = newModel(MemoryStore("kpui-launcher 2\ndock sample.phone\npage kpui.clock sample.clock\n"))
        assertEquals("kpui.clock", old.choices.toOpen(AppJob.Clock)?.id)
        // Unless the user had put only the other one on the home screen.
        val theirs = newModel(MemoryStore("kpui-launcher 2\ndock sample.phone\npage sample.clock\n"))
        assertEquals("sample.clock", theirs.choices.toOpen(AppJob.Clock)?.id)
    }

    @Test
    fun aTapSwitchesAndTheIconTakesTheOldOnesPlace() {
        val before = model.pages
        showPage()
        host.click("kpui-Clock")
        settle()
        assertEquals("kpui.clock", idOf(AppJob.Clock))
        assertEquals(before.map { page -> page.map { if (it == "sample.clock") "kpui.clock" else it } }, model.pages)
        model.openClock()
        assertEquals("clock:kpui.clock", catalog.launched.last())
        // Kept for the next start.
        assertEquals("kpui.clock", newModel().choices.toOpen(AppJob.Clock)?.id)
        // And back, to exactly what was there.
        host.click("own-Clock")
        settle()
        assertEquals("sample.clock", idOf(AppJob.Clock))
        assertEquals(before, model.pages)
    }

    @Test
    fun kpuisOtherAppsAreToldWhatWasChosen() {
        assertEquals("sample.maps", catalog.told["Maps"], "someone new keeps their own, also where the calendar opens a place")
        model.choices.choose(AppJob.Maps, model.choices.kpui(AppJob.Maps)!!)
        assertEquals("kpui.maps", catalog.told["Maps"])
        // Told again at the next start, for an update from a launcher that did not say it yet.
        catalog.chose(emptyMap())
        newModel()
        assertEquals("kpui.maps", catalog.told["Maps"])
        // Who never chose is not decided for: each app goes on as before.
        newModel(MemoryStore("kpui-launcher 2\ndock sample.phone\npage sample.clock\n"))
        assertEquals(emptyMap(), catalog.told)
    }

    @Test
    fun appsThatAreBothOnTheHomeScreenChangePlaces() {
        val model = newModel(
            MemoryStore(
                "kpui-launcher 2\ndock sample.camera kpui.camera\npage sample.maps folder:1\n" +
                    "folder folder:1 n:kpui kpui.maps kpui.notes\napp Maps sample.maps\n",
            ),
        )
        val pages = model.pages
        val folders = model.folders
        model.choices.lookOnce()
        model.choices.choose(AppJob.Maps, model.choices.kpui(AppJob.Maps)!!)
        assertEquals("kpui.maps", model.pages[0][0])
        assertEquals(listOf("sample.maps", "kpui.notes"), model.folders.values.single().apps)
        model.choices.choose(AppJob.Maps, model.choices.own(AppJob.Maps)!!)
        assertEquals(pages, model.pages)
        assertEquals(folders, model.folders)
        model.choices.choose(AppJob.Camera, model.choices.own(AppJob.Camera)!!)
        assertEquals(listOf("kpui.camera", "sample.camera"), model.dockIds)
    }

    @Test
    fun androidIsAskedBeforeItsAppsChange() {
        showPage()
        answer = false
        host.click("kpui-Phone")
        settle()
        assertEquals(listOf("android.app.role.DIALER"), questions)
        assertEquals("sample.phone", idOf(AppJob.Phone))
        assertTrue("sample.phone" in model.dockIds, "a no leaves the icon")
        // Android shows its question only so often: the next tap leads to its page.
        host.click("kpui-Phone")
        settle()
        assertEquals("choose:Phone", catalog.launched.last())
        assertEquals(1, questions.size)
        // The user chose it there: the icon follows when the launcher is back in front.
        model.leave()
        catalog.systemChoices[AppJob.Phone] = "kpui.phone"
        model.arrive()
        assertTrue(model.choicesOpen, "back on the page that led there")
        assertEquals("kpui.phone", idOf(AppJob.Phone))
        assertTrue("kpui.phone" in model.dockIds)
        assertFalse("sample.phone" in model.dockIds)
        // Left for anything else it closes, as the other settings do.
        model.leave()
        assertFalse(model.settingsOpen)
    }

    @Test
    fun allAtOnceAsksAndroidOneAfterTheOther() {
        showPage()
        host.clickText("Use kpui for all")
        settle()
        assertEquals(listOf("HOME", "DIALER", "SMS").map { "android.app.role.$it" }, questions)
        // Everything but the keyboard, which is chosen in Android's own list.
        assertEquals(AppJob.entries.size - 1, model.choices.byKpuiCount)
        assertEquals("sample.old.keyboard", idOf(AppJob.Keyboard))
        assertFalse(host.window.shows("Use kpui for all"))
        host.clickText("Back to mine")
        settle()
        assertEquals(3, model.choices.byKpuiCount, "what Android decides is changed back in its row")
    }

    @Test
    fun allAtOnceAfterARefusalLeadsToAndroidsPage() {
        showPage()
        answer = false
        host.clickText("Use kpui for all")
        settle()
        assertEquals(3, questions.size)
        assertEquals("sample.phone", idOf(AppJob.Phone))
        // Android does not ask again: the button must not do nothing.
        host.clickText("Use kpui for all")
        settle()
        assertEquals(3, questions.size)
        assertEquals("choose:Home", catalog.launched.last())
    }

    @Test
    fun aRowListsTheAppsWithWhatIsGoodToKnow() {
        showPage()
        host.click("job-Messages")
        settle()
        assertEquals(AppJob.Messages, model.choices.picking)
        // A piece of the note: a lookup reads line by line, and the note takes two.
        assertTrue(host.window.shows("RCS chats"))
        host.window.back()
        settle()
        assertNull(model.choices.picking)
        assertTrue(model.choicesOpen, "back closes the list alone")
        host.window.back()
        settle()
        assertFalse(model.settingsOpen)
    }

    @Test
    fun anAppThatIsNotInstalledIsOffered() {
        catalog.missing = setOf(AppJob.Maps)
        model.refresh()
        showPage()
        host.window.scroll(195f, 600f, 0f, 2000f)
        settle()
        host.click("get-Maps")
        assertEquals("get:Maps", catalog.launched.last())
        catalog.missing = emptySet()
        model.refresh()
        assertEquals("sample.maps", idOf(AppJob.Maps), "installed alone it changes nothing")
        assertEquals("kpui.maps", model.choices.kpui(AppJob.Maps)?.id)
    }

    @Test
    fun theSettingsLeadToThePageAndBackToTheirList() {
        model.openSettings()
        settle()
        host.click("apps-open")
        settle()
        assertTrue(model.choicesOpen)
        // The launcher is back in front after a dialog of Android's: the page is still there.
        model.arrive()
        assertTrue(model.choicesOpen)
        host.window.back()
        settle()
        assertFalse(model.choicesOpen)
        assertTrue(model.settingsOpen)
    }

    @Test
    fun theGuideOffersTheChoiceOnlyWhereThereIsOne() {
        while (model.guide.step != GuideStep.Apps) model.guide.next()
        settle()
        host.click("guide-apps")
        settle()
        assertTrue(model.choicesOpen)
        host.window.back()
        settle()
        assertFalse(model.settingsOpen)
        assertFalse(model.editing)
        assertEquals(GuideStep.Finish, model.guide.step, "having looked moves the guide on")
        val alone = LauncherModel(SampleCatalog(), LauncherClock { "" to "" }, guideNewUsers = true)
        assertFalse(GuideStep.Apps in alone.guide.steps)
    }

    @Test
    fun theChoicesAreSavedWithTheLayout() {
        val layout = LauncherLayout(listOf("a"), choices = mapOf("Clock" to "kpui.clock"), before = mapOf("Clock" to "sample.clock"))
        assertEquals(layout, LauncherLayout.parse(layout.write()))
    }

    @Test
    fun theHomeScreenInUseSaysWhatWasChosen() {
        val mine = mapOf(AppJob.Maps.name to "mine")
        val theirs = mapOf(AppJob.Maps.name to "theirs")
        fun count(own: Map<String, String>, home: String?, vararg others: Pair<String, Map<String, String>>) =
            choicesThatCount(own, "kpui.all", others.toMap(), home)

        assertEquals(theirs, count(mine, "kpui.launcher", "kpui.launcher" to theirs))
        assertEquals(emptyMap(), count(mine, "kpui.launcher", "kpui.launcher" to emptyMap()), "nothing chosen there")
        assertNull(count(mine, "kpui.all", "kpui.launcher" to theirs))
        // Another maker's home screen, or none chosen yet.
        assertNull(count(mine, "maker.home", "kpui.launcher" to theirs))
        assertEquals(theirs, count(emptyMap(), "maker.home", "kpui.other" to emptyMap(), "kpui.launcher" to theirs))
        assertEquals(theirs, count(emptyMap(), null, "kpui.launcher" to theirs))
        assertNull(count(emptyMap(), "maker.home"))
    }
}
