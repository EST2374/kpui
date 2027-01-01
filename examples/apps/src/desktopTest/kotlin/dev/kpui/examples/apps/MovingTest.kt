package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.launcher.AppLook
import dev.kpui.examples.apps.launcher.KidsState
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherFolder
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.OwnIcon
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.WidgetSpot
import dev.kpui.examples.apps.launcher.movedLayout
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** R4 of UPDATES-ROADMAP.md: from the test build, with every app inside, to the apps of their own. */
class MovingTest {
    /** One installed APK: its stores, and what else is on the phone. */
    private class Phone(val stores: MutableMap<String, Map<String, Any>>, var apps: Set<String> = setOf(Moving.TEST_BUILD)) : Moving.Host {
        var file: String? = null
        var cancelled = false
        var restarts = 0

        override fun read(name: String) = stores[name].orEmpty()
        override fun replace(name: String, values: Map<String, Any>) {
            stores[name] = values
        }
        val folders = HashMap<String, MovedFiles>()
        override fun files(name: String) = folders[name]
        override fun layout(text: String?, installed: (String) -> Boolean) = movedLayout(text, installed)
        override fun layoutWithoutPin(text: String) = LauncherLayout.withoutPin(text)
        override fun installed(id: String) = id in apps
        override suspend fun save(window: Window, name: String, text: String): Boolean {
            if (!cancelled) file = text
            return !cancelled
        }
        override fun restart() {
            restarts++
        }
    }

    /** The user allows what an app asks for. */
    private object Allowing : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            if (request is PermissionRequest) PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A else request.fallback
        override suspend fun openSettings() {}
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
        Moving.reset()
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/formats/$name")) { "no fixture $name" }.readText()

    private fun window(view: () -> View): HeadlessWindow =
        HeadlessWindow(390, 800, clock = VirtualClock(), root = view).also { host = it; it.advance(0); it.renderPng() }

    private fun calculator() = window { CalculatorView(CalculatorModel(), symbols = NumberSymbols.English) }

    /** The picker answers with [text], or as if the user went back. */
    private fun HeadlessWindow.pick(text: String?) {
        answerRequests = { r ->
            if (r is PickFilesRequest) PickFilesAnswer(listOfNotNull(text?.let { t -> PickedFile("kpui-test-build.txt", t.length.toLong()) { t.encodeToByteArray() } }))
            else r.fallback
        }
        click("move-choose")
        advance(0)
        renderPng()
    }

    @Test
    fun theFileKeepsEveryValueAndItsType() {
        val stores = mapOf(
            "launcher" to mapOf<String, Any>("layout" to "kpui-launcher 2\ndock a%20b c\n", "empty" to ""),
            "clock" to mapOf<String, Any>("a key" to true, "count" to 3, "at" to 1_797_980_400_000L, "level" to 0.5f),
        )
        assertEquals(stores, MoveFile.parse(MoveFile.write(stores)))
    }

    @Test
    fun aFileOfVersion1StillLoads() {
        val stores = MoveFile.parse(fixture("move-v1.txt"))!!
        assertEquals(setOf("launcher", "calculator", "clock"), stores.keys)
        assertEquals("kpui-launcher 2\ndock sample.phone\n", stores["launcher"]!!["layout"])
        assertEquals(mapOf("history" to "7×8\t56", "degrees" to true), stores["calculator"])
        assertEquals(mapOf<String, Any>("at" to 1797980400000L), stores["clock"], "a line it does not know is left out")
    }

    @Test
    fun whatIsNoExportIsRefused() {
        assertNull(MoveFile.parse(""))
        assertNull(MoveFile.parse("Shopping list\nMilk"))
        assertNull(MoveFile.parse("kpui-move 2\nstore clock"), "a later version may mean something else")
    }

    @Test
    fun theOfferIsThereOnlyBesideTheTestBuild() {
        Moving.start(Phone(HashMap(), apps = emptySet()), "calculator")
        assertFalse(Moving.offered)
        assertFalse(calculator().shows("Take over from the kpui test build?"))
    }

    @Test
    fun anAppTakesItsPartAndStartsAfresh() {
        val phone = Phone(hashMapOf("calculator" to mapOf("history" to "1+1")))
        Moving.start(phone, "calculator")
        val window = calculator()
        window.screenshot(File("build/moving/offer.png").apply { parentFile.mkdirs() })
        assertTrue(window.shows("Take over from the kpui test build?"))

        window.pick(null)
        assertEquals(0, phone.restarts, "the user went back")
        window.pick("Shopping list")
        assertTrue(window.shows("kpui-test-build.txt is not an"), Moving.problem)
        assertEquals("1+1", phone.read("calculator")["history"])
        window.screenshot(File("build/moving/refused.png"))

        window.pick(fixture("move-v1.txt"))
        assertEquals(1, phone.restarts)
        assertEquals("7×8\t56", phone.read("calculator")["history"])
        assertEquals("1+1", phone.read("calculator-before-move")["history"], "what was there is kept")
        assertTrue(phone.read("launcher").isEmpty(), "the other apps' parts are not this app's")

        // What the new process does.
        Moving.start(phone, "calculator")
        assertFalse(Moving.offered)
        assertNull(Moving.note)
    }

    @Test
    fun aFileWithoutThisAppChangesNothing() {
        val phone = Phone(HashMap())
        Moving.start(phone, "calculator")
        val window = calculator()
        window.pick("kpui-move 1\nstore clock\n")
        assertEquals("The test build had nothing saved for this app.", Moving.problem)
        assertEquals(0, phone.restarts)
        assertTrue(Moving.offered)
    }

    @Test
    fun aClosedOfferStaysClosed() {
        val phone = Phone(HashMap())
        Moving.start(phone, "calculator")
        val window = calculator()
        window.click("move-close")
        window.renderPng()
        assertFalse(window.shows("Take over from the kpui test build?"))
        Moving.start(phone, "calculator")
        assertFalse(Moving.offered)
    }

    @Test
    fun theClockSaysThatAlarmsRingTwice() {
        val phone = Phone(HashMap())
        Moving.start(phone, "clock")
        // Any window will do: the offer is the same in each app.
        calculator().pick(fixture("move-v1.txt"))
        Moving.start(phone, "clock")
        assertTrue("rings twice" in Moving.note!!)
        Moving.close()
        Moving.start(phone, "clock")
        assertNull(Moving.note)
    }

    @Test
    fun theLauncherTakesItsLayoutOver() {
        val build = Moving.TEST_BUILD
        val clock = "$build/dev.kpui.examples.android.ClockActivity"
        val photos = "$build/dev.kpui.examples.android.GalleryActivity"
        val notes = "$build/dev.kpui.examples.android.NotesActivity"
        val newClock = "dev.kpui.clock/dev.kpui.examples.android.ClockActivity"
        val old = LauncherLayout(
            dock = listOf("a/b", clock),
            pages = listOf(listOf(null, notes, "pin:0/site"), listOf("folder:1", photos)),
            widgets = linkedMapOf("clock" to WidgetSpot(0, 1), "app-12" to WidgetSpot(1, 2), "app-13" to WidgetSpot(0, 3)),
            settings = mapOf("labels" to "off", "hidden-apps" to "a/b,$clock"),
            folders = listOf(LauncherFolder("folder:1", "Time", listOf(clock, "a/b"))),
            drawerFolders = listOf(LauncherFolder("drawer-folder:1", "Tools", listOf(photos, clock))),
            launches = mapOf(clock to 4, "a/b" to 1),
            drawer = listOf(notes, clock),
            kids = KidsState(false, "1234", listOf(clock)),
            looks = mapOf(
                clock to AppLook("Time", OwnIcon("org.lines", "ic_clock")),
                "a/b" to AppLook("B", OwnIcon(null, "icon1.png")),
                photos to AppLook(icon = OwnIcon(null, "icon2.png")),
            ),
            choices = mapOf("Clock" to clock, "Notes" to notes),
            before = mapOf("Clock" to "a/b"),
        )
        val moved: MovedLayout = movedLayout(old.write()) { it == newClock }!!
        assertEquals(
            old.copy(
                dock = listOf("a/b", newClock),
                // The photos are not installed on their own yet; the test build's stay.
                pages = listOf(listOf(null, notes), listOf("folder:1", photos)),
                widgets = mapOf("clock" to WidgetSpot(0, 1)),
                settings = mapOf("labels" to "off", "hidden-apps" to "a/b,$newClock"),
                folders = listOf(LauncherFolder("folder:1", "Time", listOf(newClock, "a/b"))),
                drawerFolders = listOf(LauncherFolder("drawer-folder:1", "Tools", listOf(photos, newClock))),
                launches = mapOf(newClock to 4, "a/b" to 1),
                drawer = listOf(notes, newClock),
                kids = KidsState(false, "1234", listOf(newClock)),
                // The user's own pictures are in the old launcher's files.
                looks = mapOf(newClock to AppLook("Time", OwnIcon("org.lines", "ic_clock")), "a/b" to AppLook("B")),
                // A tap on the time opens the clock that has the old one's icon.
                choices = mapOf("Clock" to newClock, "Notes" to notes),
            ),
            LauncherLayout.parse(moved.text),
        )
        assertTrue("2 widgets and 1 pinned shortcut have to be added again" in moved.left!!, moved.left)
        val one = movedLayout(LauncherLayout(listOf("a/b", "pin:0/site")).write()) { true }!!
        assertTrue("1 pinned shortcut has to be added again; its place is free." in one.left!!, one.left)
        assertNull(movedLayout(null) { true })
        assertNull(movedLayout(LauncherLayout(listOf("a/b")).write()) { true }!!.left)
    }

    @Test
    fun theTestBuildExportsFromTheLaunchersSettings() {
        val phone = Phone(hashMapOf("launcher" to mapOf("layout" to "kpui-launcher 2\ndock\n"), "weather" to mapOf("place" to "Linz")))
        Moving.start(phone, null)
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" })
        val window = window { LauncherView(model) }
        model.startEditing()
        model.openSettings()
        window.advance(400)
        window.renderPng()
        phone.cancelled = true
        window.scrollSettingsTo("move-export")
        assertTrue(window.shows("It is not protected: delete it once they all have it."))
        window.click("move-export")
        window.advance(0)
        window.renderPng()
        assertFalse(Moving.exported)

        phone.cancelled = false
        window.click("move-export")
        window.advance(0)
        window.renderPng()
        window.screenshot(File("build/moving/export.png").apply { parentFile.mkdirs() })
        assertTrue(window.shows("Saved. Each new app"))
        assertEquals(mapOf("launcher" to phone.read("launcher")), MoveFile.parse(phone.file!!), "only the apps that are released")
    }

    @Test
    fun theFileHasNoPinOfTheKidsMode() {
        val layout = LauncherLayout(dock = listOf("a/b"), kids = KidsState(true, "4711", listOf("a/b", "c/d")), drawer = listOf("a/b"))
        val phone = Phone(hashMapOf("launcher" to mapOf("layout" to layout.write(), "size" to 4711)))
        Moving.start(phone, null)
        val window = window { CalculatorView(CalculatorModel(), symbols = NumberSymbols.English) }
        Moving.export(window.window)
        window.settle()
        assertTrue(Moving.exported)
        val launcher = MoveFile.parse(phone.file!!)!!.getValue("launcher")
        assertFalse("4711" in launcher["layout"] as String)
        // All else is as it was, and the kids mode is off until a parent chooses a PIN again.
        assertEquals(layout.copy(kids = KidsState(false, null, listOf("a/b", "c/d"))), LauncherLayout.parse(launcher["layout"] as String))
        assertEquals(4711, launcher["size"])
        assertEquals(layout.write(), phone.read("launcher")["layout"], "the test build keeps its own")
    }

    /** A folder of its own with the files [texts] in it, by their paths, last changed at [changed]. */
    private fun folder(vararg texts: Pair<String, String>, changed: Long = 1_797_980_400_000L): File {
        val folder = File.createTempFile("moving", "").apply { delete(); mkdirs(); deleteOnExit() }
        for ((path, text) in texts) File(folder, path).apply { parentFile.mkdirs(); writeText(text); setLastModified(changed) }
        return folder
    }

    private fun texts(folder: File): Map<String, String> =
        folder.walk().filter { it.isFile }.associate { it.relativeTo(folder).invariantSeparatorsPath to it.readText() }

    @Test
    fun theNotesComeBesideThoseThatAreThere() {
        val old = folder("a.md" to "# Shopping\n\n- [ ] Milk 50 %\n", ".trash/b.md" to "Old", ".a.md.tmp" to "half", "photo.jpg" to "x")
        val test = Phone(hashMapOf("notes" to mapOf("pinned" to "a.md", "colors" to "a.md\tBlue", "reading" to "true", "format" to "1"))).apply { folders["notes"] = MovedFiles.notes(JavaFolder(old)) }
        Moving.start(test, null)
        calculator().let { window ->
            Moving.export(window.window)
            window.advance(0)
        }
        assertTrue(Moving.exported, Moving.problem)
        host?.dispose()

        val new = folder("c.md" to "Written here", changed = 1_800_000_000_000L)
        val phone = Phone(hashMapOf("notes" to mapOf("pinned" to "c.md", "reading" to "false", "format" to "1"))).apply { folders["notes"] = MovedFiles.notes(JavaFolder(new)) }
        Moving.start(phone, "notes")
        val window = window { NotesView(NotesModel(MemoryNoteStore()).apply { start() }) }
        window.screenshot(File("build/moving/notes.png").apply { parentFile.mkdirs() })
        assertTrue(window.shows("Your notes here stay."))
        window.pick(test.file)
        assertEquals(1, phone.restarts, Moving.problem)
        assertEquals(mapOf("a.md" to "# Shopping\n\n- [ ] Milk 50 %\n", ".trash/b.md" to "Old", "c.md" to "Written here"), texts(new))
        assertEquals(1_797_980_400_000L, File(new, "a.md").lastModified(), "the list is sorted by it")
        assertEquals(mapOf<String, Any>("pinned" to "a.md\nc.md", "colors" to "a.md\tBlue", "reading" to "true", "format" to "1"), phone.read("notes"), "only lists are joined")
    }

    @Test
    fun theCalendarTakesTheCalendarsFromTheWeb() {
        val old = folder("k1/calendar.ics" to "BEGIN:VCALENDAR", "k1/address" to "https://example.org/a.ics", "k1/.calendar.ics.tmp" to "half")
        val new = folder()
        val phone = Phone(HashMap()).apply { folders["calendar"] = MovedFiles.webCalendars(JavaFolder(new)) }
        Moving.start(phone, "calendar")
        val window = window { CalendarView(CalendarModel(MemoryCalendars.sample(18_000), Allowing, SetClockTime(1_797_980_400_000L, TimeZone.getTimeZone("Europe/Vienna")))) }
        window.screenshot(File("build/moving/calendar.png").apply { parentFile.mkdirs() })
        window.pick(MoveFile.write(mapOf("calendar-files" to MovedFiles.webCalendars(JavaFolder(old)).read())))
        assertEquals(1, phone.restarts, Moving.problem)
        assertEquals(mapOf("k1/calendar.ics" to "BEGIN:VCALENDAR", "k1/address" to "https://example.org/a.ics"), texts(new))
        assertTrue("rings twice" in phone.read("moving")["note"] as String)
    }

    @Test
    fun theMapsOfferItUnderTheirSearch() {
        Moving.start(Phone(HashMap()), "maps")
        val window = window { MapsView(MapsModel(SampleMapServer())) }
        window.screenshot(File("build/moving/maps.png").apply { parentFile.mkdirs() })
        window.click("move-close")
        window.renderPng()
        assertFalse(window.shows("Take over from the kpui test build?"))
    }

    @Test
    fun noFileOfAnExportLeavesItsFolder() {
        val root = folder("keep.md" to "mine")
        val notes = MovedFiles.notes(JavaFolder(File(root, "notes")))
        notes.add(mapOf("../keep.md" to "theirs", "a/../../keep.md" to "theirs", "/x.md" to "x", "sub/x.md" to "x", ".trash/../x.md" to "x", "x.sh" to "x", "ok.md" to "ok"))
        MovedFiles.webCalendars(JavaFolder(File(root, "web"))).add(mapOf("../address" to "x", "a/../address" to "x", "address" to "x"))
        assertEquals(mapOf("keep.md" to "mine", "notes/ok.md" to "ok"), texts(root))
    }

    @Test
    fun theReleasedLauncherOffersItInItsSettings() {
        Moving.start(Phone(HashMap()), "launcher")
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" })
        val window = window { LauncherView(model) }
        assertFalse(window.shows("Take over from the kpui test build?"), "never over the home screen")
        model.startEditing()
        model.openSettings()
        window.advance(400)
        window.renderPng()
        window.screenshot(File("build/moving/launcher.png").apply { parentFile.mkdirs() })
        assertTrue(window.shows("Take over from the kpui test build?"))
        assertTrue(window.find { it.key == "move-export" }.isEmpty())
    }
}
