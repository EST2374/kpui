package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Appearance
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.EditorStore
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.model.MemoryStore
import dev.kpui.editor.model.ReadAhead
import dev.kpui.editor.model.RecentProjects
import dev.kpui.editor.model.SavingFrames
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.model.TestDisk
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The desktop editor's window: the start screen, Open Folder and Open File, and changing the project. */
class WorkbenchTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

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

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun disk() = TestDisk(
        "/home/me/.config/kpui-editor/token" to "",
        "/home/me/notes.txt" to "remember the milk\n",
        "/home/me/Work/kpui/settings.gradle.kts" to "rootProject.name = \"kpui\"\n",
        "/home/me/Work/kpui/src/App.kt" to "fun main() {\n    println(\"Hello\")\n}\n",
        "/home/me/Work/kpui/src/Util.kt" to "fun twice(x: Int) = 2 * x\n",
        "/home/me/Work/kpui-site/index.html" to "<html></html>\n",
        "/home/me/Work/Über uns/日本 語/Straße.kt" to "val straße = 1\n",
        "/home/me/Work/notes/todo.md" to "# To do\n",
    )

    private val kpui = "/home/me/Work/kpui"
    private val site = "/home/me/Work/kpui-site"

    private fun bench(fs: TestDisk, store: EditorStore? = MemoryStore()) = Workbench(fs, emptyList(), "/home/me", store, fs::exists)

    private fun open(bench: Workbench, vararg paths: String, width: Int = 1000, height: Int = 640, theme: Theme = Theme.light(), scale: Float = 1f, fs: TestDisk? = null): HeadlessWindow {
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, bench) }
        host = window
        val plan = if (fs == null) StartPlan(paths.firstOrNull(), paths.drop(1), emptyList(), emptyList()) else StartPlan.of(paths.toList(), fs::kind, fs::exists)
        bench.start(plan)
        settle(window)
        return window
    }

    // Lets the coroutines run: listing on the UI thread, reading a file on another one.
    private fun settle(window: HeadlessWindow) {
        repeat(8) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private fun HeadlessWindow.type(text: String) {
        for (c in text) window.textInput(c.toString())
        settle(this)
    }

    private fun HeadlessWindow.press(id: Any) {
        click(id)
        settle(this)
    }

    private fun HeadlessWindow.doubleClick(id: Any) {
        val at = window.find { it.key == id }.single().center
        click(at.x, at.y)
        window.mouseDown(at.x, at.y, clickCount = 2)
        window.mouseUp(at.x, at.y, clickCount = 2)
        settle(this)
    }

    private val ctrl = Modifiers(control = true)
    private val ctrlShift = Modifiers(control = true, shift = true)
    private val alt = Modifiers(alt = true)

    @Test
    fun withoutAPathItShowsTheStartScreenAndAFolderOpensWithTheKeys() {
        val fs = disk()
        val store = MemoryStore()
        val bench = bench(fs, store)
        val window = open(bench)
        assertNull(bench.ide)
        assertTrue(window.shows("kpui Editor"))
        assertTrue(window.shows("Open Folder…") && window.shows("Open File…"))
        assertTrue(window.shows("No project was opened yet."))
        assertTrue(window.shows("Ctrl+Shift+O opens a folder, Ctrl+O a file, and so does dragging one here."), "the keys are said, in one line")
        assertFalse(window.shows("Open a folder as a project, or a single file."), "the buttons say that")
        // Ctrl+Shift+O asks for a folder, starting at home.
        window.key("o", ctrlShift)
        val picker = assertNotNull(bench.picker)
        assertTrue(window.shows("Open Folder"))
        assertEquals("~/", picker.text)
        assertTrue(window.shows("Work"))
        assertFalse(window.shows(".config"), "hidden folders stay out")
        // Typing narrows, Tab goes into the folder, typing narrows again, Enter opens.
        window.type("wo")
        assertEquals("~/wo", picker.text)
        assertEquals(listOf("Work"), picker.matches.map { it.name })
        assertTrue(window.shows("Enter opens ~/Work · Tab or a double click goes into it"))
        window.key(Keys.Tab)
        assertEquals("~/Work/", picker.text)
        window.type("kp")
        assertEquals("~/Work/kp", picker.text, "the caret is at the end after Tab")
        assertEquals(listOf("kpui", "kpui-site"), picker.matches.map { it.name })
        window.key(Keys.Down)
        assertTrue(window.shows("Enter opens ~/Work/kpui-site · Tab or a double click goes into it"))
        window.key(Keys.Up)
        window.key(Keys.Enter)
        assertNull(bench.picker, "the prompt closed")
        val ide = assertNotNull(bench.ide)
        assertEquals(kpui, ide.root)
        assertEquals(listOf("src", "settings.gradle.kts"), ide.tree.rows.map { it.entry.name })
        assertTrue(window.shows("settings.gradle.kts"))
        assertEquals(listOf(kpui), RecentProjects.decode(store.texts.getValue(EditorStore.RECENT)).paths, "remembered for the next start")
    }

    @Test
    fun theSettingsOutliveTheProjectAndTheProgram() {
        val fs = disk()
        val store = MemoryStore()
        val first = bench(fs, store)
        val window = open(first, kpui)
        assertNull(store.texts[EditorStore.SETTINGS], "nothing is written before something was changed")
        window.key("s", Modifiers(control = true, alt = true))
        window.clickText("Save files automatically")
        window.clickText("Dark")
        val chosen = EditorSettings(appearance = Appearance.Dark, autoSave = false)
        assertEquals(chosen, first.ide!!.settings)
        // The start screen after closing the project, and the next project.
        first.closeProject()
        settle(window)
        assertEquals(chosen, first.settings)
        first.openFolder(site)
        settle(window)
        assertEquals(chosen, first.ide!!.settings)
        window.dispose()
        // The next start.
        val second = bench(fs, store)
        open(second, kpui)
        assertEquals(chosen, second.ide!!.settings)
    }

    @Test
    fun theWindowDrawsFewerPicturesWhileTheSystemSavesPower() {
        val fs = disk()
        val store = MemoryStore()
        val bench = bench(fs, store)
        val window = open(bench, kpui)
        assertEquals(0f, window.window.maxFrameRate, "nobody said that the system saves power")
        window.key("s", Modifiers(control = true, alt = true))
        assertFalse(window.shows("Pictures a second while the system saves power"), "a choice that would change nothing")
        window.key(Keys.Escape)

        // As the thread that follows the power profile says it.
        val teller = Thread { bench.systemSavesPower(true) }
        teller.start()
        teller.join()
        settle(window)
        assertTrue(bench.savingPower)
        assertEquals(30f, window.window.maxFrameRate)

        window.key("s", Modifiers(control = true, alt = true))
        assertTrue(window.shows("Pictures a second while the system saves power"))
        window.clickText("At most 60")
        settle(window)
        assertEquals(SavingFrames.Sixty, bench.settings.savingFrames)
        assertEquals(60f, window.window.maxFrameRate)
        window.clickText("No limit")
        settle(window)
        assertEquals(0f, window.window.maxFrameRate)
        window.clickText("At most 30")
        settle(window)
        assertEquals(30f, window.window.maxFrameRate)
        window.key(Keys.Escape)

        bench.systemSavesPower(false)
        settle(window)
        assertEquals(0f, window.window.maxFrameRate, "the system stopped saving power")

        // The start screen is the same window, and the next project offers the choice too.
        bench.systemSavesPower(true)
        bench.closeProject()
        settle(window)
        assertEquals(30f, window.window.maxFrameRate)
        bench.openFolder(site)
        settle(window)
        window.key("s", Modifiers(control = true, alt = true))
        assertTrue(window.shows("At most 60"))
        window.dispose()

        // Kept for the next start.
        val chosen = bench(fs, store.also { it.write(EditorStore.SETTINGS, EditorSettings(savingFrames = SavingFrames.Sixty).encode()) })
        val next = open(chosen, kpui)
        chosen.systemSavesPower(true)
        settle(next)
        assertEquals(60f, next.window.maxFrameRate)
    }

    @Test
    fun aFolderOpensWithTheMouse() {
        val bench = bench(disk())
        val window = open(bench)
        window.press("openFolder")
        val picker = assertNotNull(bench.picker)
        // A click marks a folder, a double click goes into it, as in a file dialog.
        window.press("pick:Work")
        assertEquals("~/", picker.text)
        assertEquals("Work", picker.matches[picker.selected].name)
        window.doubleClick("pick:Work")
        assertEquals("~/Work/", picker.text)
        assertEquals(-1, picker.selected, "the second click did not mark what came under the pointer")
        // The marked folder opens with the button.
        window.press("pick:kpui-site")
        assertEquals("~/Work/", picker.text)
        assertTrue(window.shows("Enter opens ~/Work/kpui-site"))
        window.press("pickerOpen")
        assertEquals(site, bench.ide?.root)
        assertNull(bench.picker)
        // Gone into, the folder shown is the one the button opens.
        window.press("projectName")
        window.clickText("Open folder…")
        settle(window)
        window.doubleClick("pick:kpui")
        assertEquals("~/Work/kpui/", bench.picker?.text)
        assertTrue(window.shows("Enter opens ~/Work/kpui"))
        window.press("pickerOpen")
        assertEquals(kpui, bench.ide?.root)
    }

    @Test
    fun aPastedPathWithSpacesAndOtherScriptsOpens() {
        val bench = bench(disk())
        val window = open(bench)
        window.key("o", ctrlShift)
        window.key("a", ctrl)
        window.window.clipboardText = "~/Work/Über uns/日本 語"
        window.key("v", ctrl)
        assertEquals("~/Work/Über uns/日本 語", bench.picker?.text)
        window.key(Keys.Enter)
        assertEquals("/home/me/Work/Über uns/日本 語", bench.ide?.root)
        assertTrue(window.shows("Straße.kt"))
    }

    @Test
    fun goingUpHiddenFoldersAndPlaces() {
        val bench = bench(disk())
        val window = open(bench, kpui)
        window.key("o", ctrlShift)
        val picker = assertNotNull(bench.picker)
        assertEquals("~/Work/", picker.text, "a project is looked for among its neighbours")
        assertEquals("kpui", picker.matches[picker.selected].name, "the one that is open is marked")
        // Backspace on the slash and Alt+Up both go up.
        window.key(Keys.Backspace)
        assertEquals("~/", picker.text)
        assertEquals("Work", picker.matches[picker.selected].name)
        window.key(Keys.Up, alt)
        assertEquals("/home/", picker.text)
        // The places: home, the project, the top.
        window.press("place:/home/me")
        assertEquals("~/", picker.text)
        assertFalse(window.shows(".config"))
        window.key("h", ctrl)
        assertTrue(picker.showHidden)
        assertTrue(window.shows(".config"))
        window.press("pickerHidden")
        assertFalse(window.shows(".config"))
        window.press("place:$kpui")
        assertEquals("~/Work/kpui/", picker.text)
        window.press("pickerUp")
        assertEquals("~/Work/", picker.text)
        // Escape closes it and the project stays.
        window.key(Keys.Escape)
        assertNull(bench.picker)
        assertEquals(kpui, bench.ide?.root)
    }

    @Test
    fun theProjectsNameAndTheCommandPaletteOpenAnotherFolder() {
        val bench = bench(disk())
        val window = open(bench, kpui)
        // The project's name lists what can be opened, with the keys.
        window.press("projectName")
        assertNull(bench.picker)
        assertTrue(window.shows("Open folder…") && window.shows("Ctrl+Shift+O"))
        assertTrue(window.shows("Open file…") && window.shows("Ctrl+O"))
        assertTrue(window.shows("Close project"))
        assertFalse(window.shows("Recent projects"), "this is the only project so far")
        window.clickText("Open folder…")
        settle(window)
        assertEquals(dev.kpui.editor.model.PathPicker.Mode.Folder, bench.picker?.mode)
        assertFalse(window.shows("Close project"), "the menu closed")
        window.key(Keys.Escape)
        assertNull(bench.picker)
        window.key("a", ctrlShift)
        window.type("open fo")
        assertTrue(window.shows("Open folder…"))
        assertTrue(window.shows("Ctrl+Shift+O"))
        window.key(Keys.Enter)
        val picker = assertNotNull(bench.picker, "the command asks for a folder")
        assertEquals(dev.kpui.editor.model.PathPicker.Mode.Folder, picker.mode)
        window.type("kpui-s")
        window.key(Keys.Enter)
        assertEquals(site, bench.ide?.root)
        assertTrue(window.shows("index.html"))
        assertFalse(window.shows("settings.gradle.kts"), "the tree is the new project's")
    }

    private fun recents(vararg paths: String) = MemoryStore().also { it.texts[EditorStore.RECENT] = paths.joinToString("") { path -> "$path\n" } }

    @Test
    fun theProjectsNameListsTheRecentProjectsAndOpensOne() {
        val fs = disk()
        val store = recents(kpui, site, "/home/me/Work/Über uns/日本 語", "/home/me/Work/moved")
        val bench = bench(fs, store)
        val window = open(bench, kpui)
        assertEquals(listOf(site, "/home/me/Work/Über uns/日本 語"), bench.ide!!.recentProjects.map { it.path }, "without this project and the one that is gone")
        window.press("projectName")
        assertTrue(window.shows("Recent projects"))
        assertTrue(window.shows("kpui-site") && window.shows("~/Work/kpui-site"), "the name and where it is")
        assertTrue(window.shows("日本 語") && window.shows("~/Work/Über uns/日本 語"))
        assertFalse(window.shows("moved"))
        // A click opens it in this window, and the menu of that project offers the way back.
        window.press("recent:$site")
        assertEquals(site, bench.ide?.root)
        assertTrue(window.shows("index.html"))
        assertFalse(window.shows("Recent projects"), "the menu closed")
        assertEquals(listOf(kpui, "/home/me/Work/Über uns/日本 語"), bench.ide!!.recentProjects.map { it.path })
        window.press("projectName")
        window.press("recent:$kpui")
        assertEquals(kpui, bench.ide?.root)
        assertEquals(listOf(kpui, site, "/home/me/Work/Über uns/日本 語", "/home/me/Work/moved"), bench.recent.paths)
    }

    @Test
    fun aRecentProjectFromTheMenuAsksAboutUnsavedFilesFirst() {
        val fs = disk()
        val bench = bench(fs, recents(kpui, site))
        val window = open(bench, kpui)
        saveByHand(bench)
        val path = changeUtil(bench, window)
        window.press("projectName")
        window.press("recent:$site")
        assertEquals(listOf(path), bench.unsaved)
        assertTrue(window.shows("Save changes?"))
        window.press("unsavedCancel")
        assertEquals(kpui, bench.ide?.root)
        window.press("projectName")
        window.press("recent:$site")
        window.press("unsavedSave")
        settle(window)
        assertEquals(site, bench.ide?.root)
        assertTrue("re" in fs.contents.getValue(path))
    }

    @Test
    fun aProjectThatWasDeletedMeanwhileLeavesTheMenu() {
        val fs = disk()
        val bench = bench(fs, recents(kpui, site))
        val window = open(bench, kpui)
        assertEquals(listOf(site), bench.ide!!.recentProjects.map { it.path })
        // Deleted while the editor runs: the next project that opens looks again.
        fs.contents.remove("$site/index.html")
        fs.folders.remove(site)
        bench.openFolder("/home/me/Work/notes")
        settle(window)
        assertEquals("/home/me/Work/notes", bench.ide?.root)
        assertEquals(listOf(kpui), bench.ide!!.recentProjects.map { it.path })
        // Taken off the list, it leaves the menu of the project that is open too.
        bench.forget(kpui)
        settle(window)
        assertEquals(emptyList(), bench.ide!!.recentProjects)
        window.press("projectName")
        assertFalse(window.shows("Recent projects"))
    }

    @Test
    fun theMenuBarOpensFoldersFilesAndRecentProjects() {
        val fs = disk()
        val bench = bench(fs, recents(kpui, site))
        val window = open(bench, kpui)
        for (title in listOf("File", "Edit", "View", "Navigate", "Code")) assertTrue(window.shows(title), title)
        // Nothing has focus yet: the commands of the window still work from the menu.
        window.press("File")
        assertTrue(window.shows("Open folder…") && window.shows("Ctrl+Shift+O"))
        assertTrue(window.shows("Open recent") && window.shows("Close project") && window.shows("Settings…"))
        window.clickText("Open file…")
        settle(window)
        assertEquals(dev.kpui.editor.model.PathPicker.Mode.File, bench.picker?.mode)
        window.key("a", ctrl)
        window.type("~/notes.txt")
        window.key(Keys.Enter)
        assertEquals("/home/me/notes.txt", bench.ide!!.files.activePath, "a file from outside the project, in a tab")
        assertTrue(window.shows("/home/me/notes.txt"), "the status bar has its whole path")
        assertTrue(window.shows("remember the milk"))
        // With the code focused, Alt+F opens the menu; Open recent hangs a menu of its own.
        window.clickText("remember the milk")
        window.key("f", alt)
        assertTrue(window.shows("Open recent"))
        window.clickText("Open recent")
        settle(window)
        assertTrue(window.shows("~/Work/kpui-site"))
        window.press("recent:$site")
        assertEquals(site, bench.ide?.root)
        assertFalse(window.shows("Open recent"), "the menus closed")
        // Close project is there too.
        window.press("File")
        window.clickText("Close project")
        settle(window)
        assertNull(bench.ide)
        assertTrue(window.shows("kpui Editor"))
    }

    @Test
    fun theMenuBarRunsTheCommandsOfTheIde() {
        val bench = bench(disk())
        val window = open(bench, kpui, "$kpui/src/App.kt")
        val ide = bench.ide!!
        window.clickText("fun main() {")
        window.key("n", alt)
        assertTrue(window.shows("Class…") && window.shows("Ctrl+N"))
        assertTrue(window.shows("File…") && window.shows("Ctrl+Shift+N"))
        window.clickText("File…")
        settle(window)
        assertTrue(ide.goToFileOpen)
        window.key(Keys.Escape)
        assertFalse(ide.goToFileOpen)
        // View | Project tool window hides the tree; the stripe then has the project's menu.
        window.press("View")
        window.clickText("Project tool window")
        settle(window)
        assertFalse(ide.projectToolOpen)
        assertEquals(0, window.window.find { it.key == "projectName" }.size)
        window.press("Open (Ctrl+Shift+O)")
        assertTrue(window.shows("Open folder…") && window.shows("Open file…"))
        window.clickText("Open folder…")
        settle(window)
        assertEquals(dev.kpui.editor.model.PathPicker.Mode.Folder, bench.picker?.mode)
        window.key(Keys.Escape)
        // Code | Duplicate works on the file in front.
        window.clickText("fun main() {")
        window.press("Edit")
        window.clickText("Duplicate line or selection")
        settle(window)
        assertTrue(ide.editorOf("$kpui/src/App.kt")!!.isModified)
    }

    @Test
    fun aDoubleShiftOfTheProgramOpensSearchEverywhere() {
        val bench = bench(disk())
        bench.doubleShift = true
        val window = open(bench, kpui)
        val ide = bench.ide!!
        assertTrue(window.shows("Search everywhere") && window.shows("Double Shift"), "the empty editor names the keys")
        bench.searchEverywhere()
        settle(window)
        assertTrue(ide.everywhereOpen)
        window.type("util")
        window.key(Keys.Enter)
        assertEquals("$kpui/src/Util.kt", ide.files.activePath)
        // The menu has it with its keys, and the magnifier at the bar's end opens it too.
        window.press("Navigate")
        assertTrue(window.shows("Search everywhere…") && window.shows("Double Shift"))
        window.clickText("Search everywhere…")
        settle(window)
        assertTrue(ide.everywhereOpen)
        window.key(Keys.Escape)
        window.press("searchEverywhere")
        assertTrue(ide.everywhereOpen)
        window.key(Keys.Escape)
        // Not over the prompt for a folder, which has the keys then.
        window.key("o", ctrlShift)
        bench.searchEverywhere()
        settle(window)
        assertFalse(ide.everywhereOpen)
    }

    @Test
    fun aFolderDroppedOnTheStartScreenOpensAsTheProject() {
        val fs = disk()
        val store = MemoryStore()
        val bench = bench(fs, store)
        val window = open(bench)
        assertTrue(window.window.acceptsFiles(500f, 600f), "anywhere on the start screen")
        window.dropFiles("startScreen", "/home/me/Work/Über uns/日本 語")
        settle(window)
        assertEquals("/home/me/Work/Über uns/日本 語", bench.ide?.root)
        assertEquals(listOf("/home/me/Work/Über uns/日本 語"), bench.recent.paths, "a project like one opened by its name")
    }

    @Test
    fun filesDroppedOnTheStartScreenOpenInOneProjectOfTheirOwn() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench)
        window.dropFiles("startScreen", "$kpui/src/Util.kt", "$kpui/src/App.kt", "/home/me/gone.txt")
        settle(window)
        val ide = assertNotNull(bench.ide)
        assertEquals(kpui, ide.root, "the folder with the build file above the first one")
        assertEquals(listOf("$kpui/src/Util.kt", "$kpui/src/App.kt"), ide.files.paths, "what is not there is left out")
    }

    @Test
    fun aDropWithoutPathsIsForTheProgramToFindThem() {
        val fs = disk()
        val bench = bench(fs)
        bench.opensFiles = false
        // As in a browser, which hands over files and says no paths.
        bench.takeDropped = { bench.openDropped(listOf("$kpui/src/Util.kt")) }
        val window = open(bench)
        assertTrue(window.window.shows("A folder or a file dragged here opens too."))
        val file = PickedFile("Util.kt", null) { ByteArray(0) }
        window.dropFiles("startScreen", files = listOf(file))
        settle(window)
        assertEquals(listOf("$kpui/src/Util.kt"), bench.ide?.files?.paths)

        bench.takeDropped = { bench.openDropped(listOf("$kpui/src/App.kt")) }
        assertTrue(window.window.dropFiles(700f, 300f, emptyList(), files = listOf(file)))
        settle(window)
        assertEquals(listOf("$kpui/src/Util.kt", "$kpui/src/App.kt"), bench.ide?.files?.paths)
    }

    @Test
    fun filesDroppedOnTheIdeOpenInTabsAndAFolderBecomesTheProject() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench, kpui)
        // Over the code, the tree or a tool: the IDE takes them wherever they land.
        for ((x, y) in listOf(700f to 300f, 100f to 300f, 500f to 12f)) assertTrue(window.window.acceptsFiles(x, y), "at $x, $y")
        window.window.dropFiles(700f, 300f, listOf("/home/me/notes.txt", "$kpui/src/Util.kt"))
        settle(window)
        val ide = assertNotNull(bench.ide)
        assertEquals(kpui, ide.root)
        assertEquals(listOf("/home/me/notes.txt", "$kpui/src/Util.kt"), ide.files.paths)
        assertEquals("$kpui/src/Util.kt", ide.files.activePath, "the last one is in front")
        // A folder among them is the new project; the files beside it are not its business.
        window.window.dropFiles(100f, 300f, listOf("/home/me/notes.txt", site))
        settle(window)
        assertEquals(site, bench.ide?.root)
        assertEquals(emptyList(), bench.ide!!.files.paths)
        window.window.dropFiles(700f, 300f, listOf("/home/me/gone.txt"))
        settle(window)
        assertTrue(window.shows("~/gone.txt is not there any more"))
    }

    @Test
    fun aDroppedFolderAsksAboutUnsavedFilesAndADialogTakesNoDrops() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench, kpui)
        saveByHand(bench)
        val path = changeUtil(bench, window)
        window.window.dropFiles(700f, 300f, listOf(site))
        settle(window)
        assertEquals(listOf(path), bench.unsaved)
        assertTrue(window.shows("Save changes?"))
        assertFalse(window.window.acceptsFiles(700f, 300f), "the IDE is behind the question")
        assertFalse(window.window.dropFiles(700f, 300f, listOf("/home/me/Work/notes")))
        window.press("unsavedSave")
        settle(window)
        assertEquals(site, bench.ide?.root)
        assertTrue("re" in fs.contents.getValue(path))
        // The prompt for a folder is such a dialog too.
        window.key("o", ctrlShift)
        assertNotNull(bench.picker)
        assertFalse(window.window.acceptsFiles(700f, 300f))
    }

    @Test
    fun closingTheWindowWithUnsavedFilesAsksAndSavesBeforeItGoes() {
        val fs = disk()
        val store = MemoryStore()
        val bench = bench(fs, store)
        val window = open(bench, kpui)
        assertTrue(window.window.closeRequested(), "nothing unsaved: the window may go at once")
        saveByHand(bench)
        val path = changeUtil(bench, window)
        assertFalse(window.window.closeRequested(), "it stays open and asks")
        settle(window)
        assertEquals(listOf(path), bench.unsaved)
        assertTrue(window.shows("Save changes?"))
        // Cancel: the window stays, and so does the change.
        window.press("unsavedCancel")
        assertFalse(window.isClosed)
        assertEquals(kpui, bench.ide?.root)
        assertFalse(window.window.closeRequested())
        settle(window)
        window.press("unsavedSave")
        settle(window)
        assertTrue(window.isClosed, "saved, then closed without asking again")
        assertTrue("re" in fs.contents.getValue(path))
        assertTrue(store.texts.keys.any { it != EditorStore.RECENT }, "which files were open is written down")
    }

    @Test
    fun closingTheWindowCanGiveTheChangesUp() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench, kpui)
        saveByHand(bench)
        val path = changeUtil(bench, window)
        val before = fs.contents.getValue(path)
        assertFalse(window.window.closeRequested())
        settle(window)
        window.press("unsavedDiscard")
        assertTrue(window.isClosed)
        assertEquals(before, fs.contents.getValue(path))
        // The start screen has nothing to lose.
        val empty = bench(disk())
        assertTrue(open(empty).window.closeRequested())
    }

    @Test
    fun anEmptyEditorSaysHowToOpenAFile() {
        val bench = bench(disk())
        val window = open(bench, kpui)
        val ide = bench.ide!!
        assertTrue(window.shows("No file open"))
        assertTrue(window.shows("Go to file") && window.shows("Ctrl+Shift+N"))
        assertTrue(window.shows("Open file") && window.shows("Ctrl+O"))
        assertTrue(window.shows("Open folder") && window.shows("Ctrl+Shift+O"))
        window.press("hint:GoToFile")
        assertTrue(ide.goToFileOpen)
        window.key(Keys.Escape)
        window.press("hint:OpenFile")
        assertEquals(dev.kpui.editor.model.PathPicker.Mode.File, bench.picker?.mode)
        window.type("src/Ut")
        window.key(Keys.Enter)
        assertEquals("$kpui/src/Util.kt", ide.files.activePath)
        assertFalse(window.shows("No file open"))
    }

    private fun changeUtil(bench: Workbench, window: HeadlessWindow): String {
        val path = "$kpui/src/Util.kt"
        bench.ide!!.open(path)
        settle(window)
        window.clickText("fun twice(x: Int) = 2 * x")
        // The click lands on the middle of a letter: which side of it depends on the font.
        window.key(Keys.End)
        window.type("re")
        assertTrue(bench.ide!!.editorOf(path)!!.isModified)
        return path
    }

    // Files that wait for Ctrl+S, as the settings offer.
    private fun saveByHand(bench: Workbench) = bench.ide!!.let { it.changeSettings(it.settings.copy(autoSave = false)) }

    @Test
    fun anotherProjectAsksAboutUnsavedFilesFirst() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench, kpui)
        saveByHand(bench)
        val path = changeUtil(bench, window)
        val before = fs.contents.getValue(path)
        // Cancel: the project and the change stay.
        window.key("o", ctrlShift)
        window.type("kpui-s")
        window.key(Keys.Enter)
        assertEquals(listOf(path), bench.unsaved)
        assertTrue(window.shows("Save changes?"))
        assertTrue(window.shows("Util.kt has changes that were not saved."))
        window.press("unsavedCancel")
        assertEquals(kpui, bench.ide?.root)
        assertTrue(bench.ide!!.editorOf(path)!!.isModified)
        assertEquals(before, fs.contents[path])
        // Save all: written, then the other project.
        bench.openFolder(site)
        settle(window)
        window.press("unsavedSave")
        settle(window)
        assertEquals(site, bench.ide?.root)
        assertTrue("re" in fs.contents.getValue(path), "saved before leaving: ${fs.contents[path]}")
    }

    @Test
    fun discardLeavesTheFileAsItWasAndAFailedSaveKeepsTheProject() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench, kpui)
        saveByHand(bench)
        val path = changeUtil(bench, window)
        val before = fs.contents.getValue(path)
        // The disk refuses: the project stays open and says why.
        fs.failWrites = true
        bench.openFolder(site)
        settle(window)
        window.press("unsavedSave")
        settle(window)
        assertEquals(kpui, bench.ide?.root)
        assertTrue(bench.notice.orEmpty().contains("the disk is full"), bench.notice)
        assertTrue(window.shows("The project stays open."))
        window.press("noticeOk")
        assertNull(bench.notice)
        // Discard: the other project, and the file as it was.
        bench.openFolder(site)
        settle(window)
        window.press("unsavedDiscard")
        assertEquals(site, bench.ide?.root)
        assertEquals(before, fs.contents[path])
    }

    @Test
    fun filesThatSaveThemselvesAreWrittenOnTheWayOutWithoutAQuestion() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench, kpui)
        val path = changeUtil(bench, window)
        assertFalse("re" in fs.contents.getValue(path), "not yet: ${fs.contents[path]}")
        bench.openFolder(site)
        settle(window)
        assertEquals(site, bench.ide?.root)
        assertEquals(emptyList(), bench.unsaved)
        assertTrue("re" in fs.contents.getValue(path), "written: ${fs.contents[path]}")
    }

    @Test
    fun theWindowClosesOnceTheFilesAreWrittenAndAsksWhereOneCannotBe() {
        val fs = disk()
        val store = MemoryStore()
        val bench = bench(fs, store)
        val window = open(bench, kpui)
        val path = changeUtil(bench, window)
        var closed = 0
        // The disk refuses: the window stays and asks.
        fs.failWrites = true
        assertTrue(bench.closing { closed++ })
        settle(window)
        assertEquals(0, closed)
        assertEquals(listOf(path), bench.unsaved)
        assertTrue(window.shows("Save changes?"))
        window.press("unsavedCancel")
        assertEquals(0, closed)
        // It has room again.
        fs.failWrites = false
        assertTrue(bench.closing { closed++ })
        settle(window)
        assertEquals(1, closed)
        assertTrue("re" in fs.contents.getValue(path), "written: ${fs.contents[path]}")
        assertTrue(path in store.texts.getValue(EditorStore.sessionOf(kpui)), "and what was open is noted")
    }

    @Test
    fun theClosingWindowSavesWithoutAQuestion() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench, kpui)
        val path = changeUtil(bench, window)
        assertFalse(window.window.closeRequested(), "it waits for the file")
        settle(window)
        assertTrue(window.isClosed)
        assertEquals(emptyList(), bench.unsaved)
        assertTrue("re" in fs.contents.getValue(path), "written: ${fs.contents[path]}")
    }

    @Test
    fun aFileRenamedOrDeletedBeforeItSavedItselfDoesNotComeBack() {
        val fs = disk()
        val bench = bench(fs)
        val window = openTree(bench, "$src/Util.kt")
        val ide = bench.ide!!
        val path = changeUtil(bench, window)
        ide.openRenameFile()
        settle(window)
        window.type("Helfer.kt")
        window.key(Keys.Enter)
        val now = "$src/Helfer.kt"
        assertTrue(ide.editorOf(now)!!.isModified)
        repeat(16) { settle(window) }
        assertFalse(path in fs.contents)
        assertTrue("re" in fs.contents.getValue(now), "it saved itself under its new name")
        assertNull(ide.editorOf(now)!!.error)
        window.clickText("fun twice(x: Int) = 2 * xre")
        window.type("x")
        ide.openDeleteFile()
        ide.confirmDelete()
        repeat(16) { settle(window) }
        assertEquals(listOf(now), fs.deleted)
        assertFalse(now in fs.contents)
    }

    @Test
    fun aRecentProjectComesBackWithItsTabs() {
        val fs = disk()
        val store = MemoryStore()
        val bench = bench(fs, store)
        val window = open(bench, kpui)
        bench.ide!!.open("$kpui/src/Util.kt")
        bench.ide!!.open("$kpui/src/App.kt")
        settle(window)
        bench.openFolder(site)
        settle(window)
        assertEquals(site, bench.ide?.root)
        assertEquals(emptyList(), bench.ide!!.files.paths)
        // Close project: the start screen lists both, the latest first.
        window.key("a", ctrlShift)
        window.type("close proj")
        window.key(Keys.Enter)
        assertNull(bench.ide)
        assertEquals(listOf(site, kpui), bench.recent.paths)
        assertTrue(window.shows("~/Work/kpui-site") && window.shows("~/Work/kpui"))
        window.press("recent:$kpui")
        val ide = assertNotNull(bench.ide)
        assertEquals(kpui, ide.root)
        assertEquals(listOf("$kpui/src/Util.kt", "$kpui/src/App.kt"), ide.files.paths, "its tabs are back")
        assertEquals("$kpui/src/App.kt", ide.files.activePath)
        assertTrue(window.shows("println(\"Hello\")"))
        // The next start reads the same list.
        assertEquals(listOf(kpui, site), bench(fs, store).recent.paths)
    }

    @Test
    fun aTabOfAFileThatWasDeletedDoesNotComeBack() {
        val fs = disk()
        val store = MemoryStore()
        val first = bench(fs, store)
        val window = open(first, kpui)
        first.ide!!.open("$kpui/src/Util.kt")
        first.ide!!.open("$kpui/src/App.kt")
        settle(window)
        first.keep()
        window.dispose()
        fs.contents.remove("$kpui/src/App.kt")
        val second = bench(fs, store)
        open(second, kpui)
        assertEquals(listOf("$kpui/src/Util.kt"), second.ide!!.files.paths)
    }

    @Test
    fun theFileInFrontTakesTheKeysWithoutAClick() {
        val fs = disk()
        val store = MemoryStore()
        val first = bench(fs, store)
        val window = open(first, "$kpui/src/App.kt", "$kpui/src/Util.kt", fs = fs)
        window.type("// ")
        fun text(bench: Workbench, path: String) = bench.ide!!.editorOf(path)!!.code.document.rope.toString()
        assertEquals("// fun twice(x: Int) = 2 * x\n", text(first, "$kpui/src/Util.kt"))
        // One opened by the prompt, which had the keys, and one let go over the window.
        window.key("o", ctrl)
        window.type("app")
        window.key(Keys.Enter)
        assertEquals("$kpui/src/App.kt", first.ide!!.files.activePath)
        window.type("1")
        assertEquals("1fun main() {", text(first, "$kpui/src/App.kt").lineSequence().first())
        first.openDropped(listOf("/home/me/notes.txt"))
        settle(window)
        window.type("2")
        assertEquals("2remember the milk\n", text(first, "/home/me/notes.txt"))
        first.keep()
        window.dispose()
        // The files of the last time, at the place they were left.
        val second = bench(fs, store)
        val again = open(second, kpui)
        again.type("3")
        assertEquals("/home/me/notes.txt", second.ide!!.files.activePath)
        assertEquals("r3emember the milk\n", text(second, "/home/me/notes.txt"), "the 2 was not saved yet")
    }

    @Test
    fun severalPathsOpenAFolderAndFilesInTabs() {
        val fs = disk()
        val bench = bench(fs)
        val window = open(bench, "$kpui/src/App.kt", kpui, "/home/me/notes.txt", "/home/me/gone.txt", fs = fs)
        val ide = assertNotNull(bench.ide)
        assertEquals(kpui, ide.root)
        assertEquals(listOf("$kpui/src/App.kt", "/home/me/notes.txt"), ide.files.paths)
        assertTrue(window.shows("Not found: /home/me/gone.txt"))
        window.press("noticeOk")
        assertTrue(window.shows("remember the milk"), "the file from outside the project is in front")
    }

    @Test
    fun filesAloneOpenTheirProject() {
        val fs = disk()
        val bench = bench(fs)
        open(bench, "$kpui/src/App.kt", "$kpui/src/Util.kt", fs = fs)
        assertEquals(kpui, bench.ide?.root, "the folder of the build's settings")
        assertEquals(listOf("$kpui/src/App.kt", "$kpui/src/Util.kt"), bench.ide!!.files.paths)
    }

    @Test
    fun aFileFromAnywhereOpensInATabOfTheProject() {
        val bench = bench(disk())
        val window = open(bench, kpui)
        window.key("o", ctrl)
        val picker = assertNotNull(bench.picker)
        assertEquals(dev.kpui.editor.model.PathPicker.Mode.File, picker.mode)
        assertTrue(window.shows("Open File"))
        assertEquals("~/Work/kpui/", picker.text, "without a file open it starts in the project")
        // A folder is gone into; a file opens.
        window.type("sr")
        window.key(Keys.Enter)
        assertEquals("~/Work/kpui/src/", picker.text)
        window.type("ut")
        window.key(Keys.Enter)
        assertNull(bench.picker)
        assertEquals(listOf("$kpui/src/Util.kt"), bench.ide!!.files.paths)
        // One from outside the project: a tab beside the project's, and the project stays.
        window.key("o", ctrl)
        assertEquals("~/Work/kpui/src/", bench.picker?.text, "it starts beside the file in front")
        window.key("a", ctrl)
        window.type("~/notes.txt")
        window.key(Keys.Enter)
        assertEquals(kpui, bench.ide?.root)
        assertEquals("/home/me/notes.txt", bench.ide!!.files.activePath)
        assertTrue(window.shows("remember the milk"))
        // With a click.
        window.key("o", ctrl)
        window.press("place:$kpui")
        window.doubleClick("pick:src")
        assertEquals("~/Work/kpui/src/", bench.picker?.text)
        window.press("pick:App.kt")
        assertNotNull(bench.picker, "one click marks the file")
        assertTrue(window.shows("Enter or a double click opens App.kt"))
        window.doubleClick("pick:App.kt")
        assertNull(bench.picker)
        assertEquals("$kpui/src/App.kt", bench.ide!!.files.activePath)
    }

    @Test
    fun aFileOpenedFromTheStartScreenBringsItsProject() {
        val bench = bench(disk())
        val window = open(bench)
        window.press("openFile")
        window.type("Work/kpui/src/App.kt")
        window.key(Keys.Enter)
        assertEquals(kpui, bench.ide?.root)
        assertEquals(listOf("$kpui/src/App.kt"), bench.ide!!.files.paths)
    }

    @Test
    fun whatCannotBeOpenedIsSaidAndNothingBreaks() {
        val fs = disk()
        fs.folders += "/home/me/Work/secret"
        fs.denied += "/home/me/Work/secret"
        val store = MemoryStore()
        store.texts[EditorStore.RECENT] = "/home/me/Work/moved\n$kpui\n"
        val bench = bench(fs, store)
        val window = open(bench)
        // A recent project that is gone is marked, says so when asked for, and can be taken off the list.
        assertTrue(window.shows("not found"))
        window.press("recent:/home/me/Work/moved")
        assertNull(bench.ide)
        assertTrue(window.shows("~/Work/moved is not there any more"))
        window.press("noticeOk")
        window.press("forget:/home/me/Work/moved")
        assertEquals(listOf(kpui), bench.recent.paths)
        assertFalse(window.shows("not found"))
        // A folder that may not be read: in the prompt, and when it is opened.
        window.key("o", ctrlShift)
        window.type("Work/secret/")
        assertTrue(window.shows("Cannot list /home/me/Work/secret: permission denied"))
        window.key(Keys.Enter)
        assertNotNull(bench.picker, "nothing to open: the prompt stays")
        window.key(Keys.Escape)
        bench.openFolder("/home/me/Work/secret")
        settle(window)
        assertNull(bench.ide)
        assertTrue(window.shows("Cannot list /home/me/Work/secret: permission denied"))
        window.press("noticeOk")
        // A name that is not there.
        window.key("o", ctrlShift)
        window.type("Nowhere")
        window.key(Keys.Enter)
        assertTrue(window.shows("No folder named \"Nowhere\" in ~"))
        assertNotNull(bench.picker)
    }

    @Test
    fun aHomeFolderOfThousandsStaysOneListing() {
        val fs = disk()
        for (i in 0 until 4000) fs.contents["/home/me/Downloads/thing$i/deep/deeper/file$i.bin"] = ""
        val bench = bench(fs)
        val window = open(bench)
        fs.listed.clear()
        window.key("o", ctrlShift)
        window.type("Downloads/")
        val picker = assertNotNull(bench.picker)
        assertEquals(4000, picker.matches.size)
        assertTrue(window.window.find { it.text?.startsWith("thing") == true }.size < 40, "only the rows in view are built")
        window.type("thing39")
        assertEquals(111, picker.matches.size)
        window.key(Keys.PageDown)
        window.key(Keys.PageDown)
        assertEquals(20, picker.selected)
        assertTrue(window.shows(picker.matches[20].name), "the marked row is scrolled into view")
        assertEquals(listOf("/home/me", "/home/me/Downloads"), fs.listed.distinct(), "nothing below is walked")
        // Opened as a project it lists its own entries, and no more.
        fs.listed.clear()
        window.key(Keys.Escape)
        bench.openFolder("/home/me/Downloads")
        settle(window)
        assertEquals(4000, bench.ide!!.tree.rows.size)
        assertEquals(emptyList(), fs.listed.filter { it.startsWith("/home/me/Downloads/") }, "nothing below is walked")
    }

    private val shift = Modifiers(shift = true)
    private val src = "$kpui/src"

    // The project with src unfolded and [select] selected in its tree, which has the keys.
    private fun openTree(bench: Workbench, select: String): HeadlessWindow {
        val window = open(bench, kpui)
        window.doubleClick(src)
        window.press(select)
        assertEquals(select, bench.ide!!.selected)
        return window
    }

    @Test
    fun altInsertInTheTreeMakesAFileAndOpensIt() {
        val fs = disk()
        val bench = bench(fs)
        val window = openTree(bench, src)
        val ide = bench.ide!!
        window.key("insert", alt)
        assertEquals(IdeView.FilePrompt.NewFile, ide.filePrompt)
        assertTrue(window.shows("New file") && window.shows("In kpui/src"))
        // An empty name, and one that is taken, stay in the prompt with the reason.
        window.key(Keys.Enter)
        assertTrue(window.shows("Type a name"))
        window.type("App.kt")
        assertFalse(window.shows("Type a name"))
        window.key(Keys.Enter)
        assertTrue(window.shows("Cannot make $src/App.kt: it is already there"))
        assertEquals(IdeView.FilePrompt.NewFile, ide.filePrompt)
        window.key("a", ctrl)
        window.type("ui/Knopf.kt")
        window.key(Keys.Enter)
        assertNull(ide.filePrompt)
        val made = "$src/ui/Knopf.kt"
        assertEquals("", fs.contents[made])
        assertEquals(listOf(made), ide.files.paths)
        assertTrue(ide.tree.indexOf(made) > ide.tree.indexOf("$src/ui"), "it shows in the tree, unfolded")
        // The next key is typed into it.
        window.type("val x = 1")
        window.key("s", ctrl)
        assertEquals("val x = 1", fs.contents[made])
    }

    @Test
    fun aNewFolderGoesBesideTheSelectedFileAndTheMenusOfferBoth() {
        val fs = disk()
        val bench = bench(fs)
        val window = openTree(bench, "$src/Util.kt")
        val ide = bench.ide!!
        val row = window.window.find { it.key == "$src/Util.kt" }.single().center
        window.window.mouseDown(row.x, row.y, MouseButton.Right)
        window.window.mouseUp(row.x, row.y, MouseButton.Right)
        settle(window)
        assertTrue(window.shows("Rename…") && window.shows("Delete…") && window.shows("Shift+F6"))
        window.clickText("New folder…")
        settle(window)
        window.type("docs")
        window.key(Keys.Enter)
        assertTrue("$src/docs" in fs.folders)
        assertEquals("$src/docs", ide.selected)
        assertEquals(emptyList(), ide.files.paths)
        window.press("File")
        window.clickText("New file…")
        settle(window)
        assertTrue(window.shows("In kpui/src/docs"))
        window.key(Keys.Escape)
        assertNull(ide.filePrompt)
    }

    @Test
    fun aRenamedFileKeepsItsTabItsUnsavedTextAndItsUndo() {
        val fs = disk()
        val bench = bench(fs)
        val window = openTree(bench, "$src/Util.kt")
        val ide = bench.ide!!
        saveByHand(bench)
        changeUtil(bench, window)
        window.press("$src/Util.kt")
        window.key("f6", shift)
        assertEquals(IdeView.FilePrompt.Rename, ide.filePrompt)
        assertTrue(window.shows("Rename Util.kt"))
        window.type("a/b")
        window.key(Keys.Enter)
        assertTrue(window.shows("A name cannot hold a slash"))
        window.key("a", ctrl)
        window.type("Helfer.kt")
        window.key(Keys.Enter)
        assertNull(ide.filePrompt)
        val now = "$src/Helfer.kt"
        assertEquals("fun twice(x: Int) = 2 * x\n", fs.contents[now], "the disk has the text as it was saved")
        assertFalse("$src/Util.kt" in fs.contents)
        assertEquals(listOf(now), ide.files.paths)
        assertEquals(now, ide.selected)
        val editor = ide.editorOf(now)!!
        assertTrue(editor.isModified)
        assertEquals("Helfer.kt", editor.fileName)
        editor.code.focus.focus()
        settle(window)
        window.key("s", ctrl)
        assertTrue("re" in fs.contents.getValue(now), "it is saved under its new name")
        assertFalse("$src/Util.kt" in fs.contents)
        window.key("z", ctrl)
        assertTrue(editor.isModified, "the undo history went along")
    }

    @Test
    fun aRenamedFolderTakesTheOpenFilesInItAlong() {
        val fs = disk()
        val bench = bench(fs)
        val window = openTree(bench, src)
        val ide = bench.ide!!
        ide.open("$src/App.kt")
        ide.open("/home/me/notes.txt")
        settle(window)
        // A file from outside the project is not the tree's to rename.
        ide.openRenameFile()
        assertNull(ide.filePrompt)
        ide.select(src)
        ide.openRenameFile()
        settle(window)
        window.type("source")
        window.key(Keys.Enter)
        assertEquals(listOf("$kpui/source/App.kt", "/home/me/notes.txt"), ide.files.paths)
        assertTrue(ide.tree.isExpanded("$kpui/source"))
        assertTrue(window.shows("Util.kt"))
        assertTrue(ide.recent.paths.none { it.startsWith("$src/") })
    }

    @Test
    fun bookmarksOfAClosedFileGoWithItsNameAndWithTheFile() {
        val bench = bench(disk())
        val window = openTree(bench, src)
        val ide = bench.ide!!
        for (name in listOf("Util.kt", "App.kt")) {
            ide.open("$src/$name")
            settle(window)
            ide.activeEditor!!.code.edit(EditCommand.ToggleBookmark)
        }
        ide.close(ide.files.paths.indexOf("$src/Util.kt"))
        assertEquals(listOf("$src/App.kt", "$src/Util.kt"), ide.bookmarks().map { it.path })
        ide.select(src)
        ide.openRenameFile()
        settle(window)
        window.type("source")
        window.key(Keys.Enter)
        assertEquals(listOf("$kpui/source/App.kt", "$kpui/source/Util.kt"), ide.bookmarks().map { it.path })
        ide.select("$kpui/source")
        ide.openDeleteFile()
        settle(window)
        ide.confirmDelete()
        settle(window)
        assertEquals(emptyList(), ide.bookmarks())
    }

    @Test
    fun deleteAsksAndClosesTheTabWithoutWritingTheFileAgain() {
        val fs = disk()
        val bench = bench(fs)
        val window = openTree(bench, "$src/App.kt")
        val ide = bench.ide!!
        val path = changeUtil(bench, window)
        window.press(path)
        window.key(Keys.Delete)
        assertEquals(listOf(path), ide.deleting)
        assertTrue(window.shows("Delete Util.kt?") && window.shows("It has changes that were not saved."))
        assertTrue(window.shows("The file will be deleted for good. This cannot be undone."))
        // Enter is "Cancel", as Escape is: the focus is not on what deletes.
        window.key(Keys.Enter)
        assertEquals(emptyList(), ide.deleting)
        assertTrue(path in fs.contents)
        window.key(Keys.Delete)
        window.key(Keys.Escape)
        assertEquals(emptyList(), ide.deleting)
        assertTrue(path in fs.contents)
        // The disk refuses: the question stays and says why, and so does the tab.
        window.key(Keys.Delete)
        fs.failWrites = true
        window.press("deleteConfirm")
        assertTrue("Cannot delete $path: the disk is read-only" in window.window.semantics().toString())
        assertEquals(listOf(path), ide.files.paths)
        fs.failWrites = false
        window.press("deleteConfirm")
        settle(window)
        assertEquals(emptyList(), ide.deleting)
        assertEquals(listOf(path), fs.deleted)
        assertFalse(path in fs.contents)
        assertEquals(emptyList(), ide.files.paths)
        assertEquals(-1, ide.tree.indexOf(path))
        assertEquals(src, ide.selected)
    }

    @Test
    fun deleteInTheCodeStaysAKeyOfTheCodeAndThePathCanBeCopied() {
        val fs = disk()
        val bench = bench(fs)
        val window = openTree(bench, "$src/Util.kt")
        val ide = bench.ide!!
        window.key("c", ctrlShift)
        assertEquals("$src/Util.kt", window.window.clipboardText)
        val path = changeUtil(bench, window)
        window.key(Keys.Home)
        window.key(Keys.Delete)
        assertEquals(emptyList(), ide.deleting)
        assertTrue(ide.editorOf(path)!!.code.document.rope.toString().startsWith("un"))
        window.key("f6", shift)
        assertNull(ide.filePrompt, "Shift+F6 in the code renames the symbol")
    }

    @Test
    fun aProjectThatCannotChangeFilesOffersNoneOfIt() {
        val disk = disk()
        val fs = object : dev.kpui.editor.model.ProjectFs by disk {
            override val managesFiles: Boolean get() = false
        }
        val bench = Workbench(fs, emptyList(), "/home/me", MemoryStore(), disk::exists)
        val window = openTree(bench, "$src/Util.kt")
        window.key(Keys.Delete)
        window.key("insert", alt)
        window.key("f6", shift)
        assertEquals(emptyList(), bench.ide!!.deleting)
        assertNull(bench.ide!!.filePrompt)
        window.press("File")
        assertFalse(window.shows("New file…"))
    }

    @Test
    fun aProjectThatIsOnlyToBeReadIsNotChanged() {
        val disk = disk()
        val fs = object : dev.kpui.editor.model.ProjectFs by disk {
            override fun isReadOnly(path: String) = path.startsWith(kpui)

            // A request to a server each, but for the one that was read already.
            override fun isNear(path: String) = path == "$src/Util.kt"

            override suspend fun read(path: String): String {
                assertEquals("$src/Util.kt", path, "Nobody opened it")
                return disk.read(path)
            }
        }
        val bench = Workbench(fs, emptyList(), "/home/me", MemoryStore(), disk::exists)
        val window = openTree(bench, "$src/Util.kt")
        val ide = bench.ide!!
        window.doubleClick("$src/Util.kt")
        repeat(3) { settle(window) }
        window.press("$src/Util.kt")
        val before = ide.editorOf("$src/Util.kt")!!.code.document.rope.toString()
        window.key(Keys.Delete)
        window.key("insert", alt)
        window.key("f6", shift)
        assertEquals(emptyList(), ide.deleting)
        assertNull(ide.filePrompt)

        ide.focusCode()
        settle(window)
        window.type("x")
        window.key("r", ctrl)
        window.key(Keys.Enter)
        window.key("r", ctrlShift)
        ide.replaceAllInFiles()
        settle(window)
        assertEquals(before, ide.editorOf("$src/Util.kt")!!.code.document.rope.toString())
        assertFalse(ide.editorOf("$src/Util.kt")!!.isModified)
        assertTrue(window.shows("Read only"))

        ide.openFindInFiles()
        ide.findInFiles(dev.kpui.editor.model.SearchQuery("fun"))
        repeat(5) { settle(window) }
        assertEquals(listOf("src/Util.kt"), ide.findResult!!.files.map { it.file.relative })
        assertTrue(window.shows("Only the 1 file opened so far of 3 can be searched"))
    }

    // A program's start: the files it will show are read before its window is made.
    private fun startAhead(fs: TestDisk, store: MemoryStore, plan: StartPlan): Pair<Workbench, HeadlessWindow> {
        val ahead = ReadAhead(fs, Workbench.filesAtStart(plan, store))
        runBlocking { ahead.join() }
        val bench = Workbench(ahead, emptyList(), "/home/me", store, fs::exists)
        val window = HeadlessWindow(1000, 640, clock = clock) { Themed(Theme.light(), bench) }
        host = window
        bench.start(plan)
        return bench to window
    }

    @Test
    fun aFileThatWasReadAheadIsInTheFirstPicture() {
        val fs = disk()
        val (bench, window) = startAhead(fs, MemoryStore(), StartPlan.of(listOf("$kpui/src/App.kt"), fs::kind, fs::exists))
        // One frame, and no time for a coroutine on another thread to read anything.
        window.renderFrame()
        val ide = bench.ide!!
        assertEquals(listOf("$kpui/src/App.kt"), ide.files.paths)
        assertFalse(ide.activeEditor!!.loading)
        assertTrue(window.shows("println(\"Hello\")"), "the text is in the window's first picture")
        assertTrue(window.shows("App.kt"))
        // The first key is written where the caret shows, as after any other start.
        window.type("// ")
        assertTrue(ide.activeEditor!!.code.document.rope.toString().startsWith("// fun main()"))
    }

    @Test
    fun theFilesOfTheLastTimeAreInTheFirstPictureToo() {
        val fs = disk()
        val store = MemoryStore()
        val session = IdeSession(kpui, listOf("$kpui/src/Util.kt", "$kpui/src/App.kt"), "$kpui/src/Util.kt", mapOf("$kpui/src/App.kt" to IdeSession.Caret(1, 4)))
        store.write(EditorStore.sessionOf(kpui), session.encode())
        val plan = StartPlan.of(listOf(kpui), fs::kind, fs::exists)
        assertEquals(listOf("$kpui/src/Util.kt", "$kpui/src/App.kt"), Workbench.filesAtStart(plan, store), "the one in front first")
        val (bench, window) = startAhead(fs, store, plan)
        window.renderFrame()
        val ide = bench.ide!!
        assertEquals(listOf("$kpui/src/Util.kt", "$kpui/src/App.kt"), ide.files.paths, "in the order they had")
        assertEquals("$kpui/src/Util.kt", ide.files.activePath)
        assertTrue(window.shows("fun twice(x: Int) = 2 * x"))
        // The other tab has its text and its caret as well.
        val app = ide.editorOf("$kpui/src/App.kt")!!
        assertFalse(app.loading)
        assertEquals(1, app.code.document.rope.lineOf(app.code.document.primary.head))
        // A file the program was asked for comes in front of them.
        val asked = StartPlan.of(listOf("/home/me/notes.txt", kpui), fs::kind, fs::exists)
        assertEquals(listOf("$kpui/src/Util.kt", "/home/me/notes.txt", "$kpui/src/App.kt"), Workbench.filesAtStart(asked, store))
        host?.dispose()
        val (second, other) = startAhead(fs, store, asked)
        other.renderFrame()
        assertEquals("/home/me/notes.txt", second.ide!!.files.activePath)
        assertTrue(other.shows("remember the milk"))
    }

    @Test
    fun whatWasNotAllReadAheadOpensAsEver() {
        val fs = disk()
        val store = MemoryStore()
        // One of the files of the last time was deleted since: its tab does not come back.
        val session = IdeSession(kpui, listOf("$kpui/src/Gone.kt", "$kpui/src/App.kt"), "$kpui/src/App.kt")
        store.write(EditorStore.sessionOf(kpui), session.encode())
        val (bench, window) = startAhead(fs, store, StartPlan.of(listOf(kpui), fs::kind, fs::exists))
        settle(window)
        val ide = bench.ide!!
        assertEquals(listOf("$kpui/src/App.kt"), ide.files.paths)
        assertTrue(window.shows("println(\"Hello\")"))
        // Without a project there is nothing to read.
        assertEquals(emptyList(), Workbench.filesAtStart(StartPlan(null, emptyList(), emptyList(), emptyList()), store))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        val shots = listOf(
            Triple("start-light", Theme.light(), 1100 to 700),
            Triple("start-dark", Theme.dark(), 1100 to 700),
            Triple("start-phone", Theme.light(), 400 to 760),
            Triple("open-folder-light", Theme.light(), 1100 to 700),
            Triple("open-folder-dark", Theme.dark(), 1100 to 700),
            Triple("open-folder-phone", Theme.dark(), 400 to 760),
            Triple("open-file-light", Theme.light(), 1100 to 700),
            Triple("open-folder-denied", Theme.light(), 1100 to 700),
            Triple("unsaved-dark", Theme.dark(), 1100 to 700),
            Triple("project-menu-light", Theme.light(), 1100 to 700),
            Triple("project-menu-dark", Theme.dark(), 1100 to 700),
            Triple("main-menu-light", Theme.light(), 1100 to 700),
            Triple("main-menu-recent-dark", Theme.dark(), 1100 to 700),
            Triple("tree-menu-light", Theme.light(), 1100 to 700),
            Triple("tree-menu-dark", Theme.dark(), 1100 to 700),
            Triple("new-file-light", Theme.light(), 1100 to 700),
            Triple("new-file-taken-dark", Theme.dark(), 1100 to 700),
            Triple("delete-file-light", Theme.light(), 1100 to 700),
            Triple("empty-editor-light", Theme.light(), 1100 to 700),
            Triple("empty-editor-dark", Theme.dark(), 1100 to 700),
        )
        for ((name, theme, size) in shots) {
            val fs = disk()
            fs.folders += "/home/me/Documents"
            fs.folders += "/home/me/Downloads"
            fs.folders += "/home/me/Work/secret"
            fs.denied += "/home/me/Work/secret"
            val store = MemoryStore()
            store.texts[EditorStore.RECENT] = "$kpui\n$site\n/home/me/Work/Über uns/日本 語\n/home/me/Work/moved\n"
            val bench = bench(fs, store)
            val inProject = !name.startsWith("start") && name != "open-folder-phone"
            val window = if (name.startsWith("empty-editor")) open(bench, kpui, width = size.first, height = size.second, theme = theme, scale = 2f)
            else if (inProject) open(bench, kpui, "$kpui/src/App.kt", width = size.first, height = size.second, theme = theme, scale = 2f)
            else open(bench, width = size.first, height = size.second, theme = theme, scale = 2f)
            when {
                name.startsWith("open-folder-denied") -> {
                    window.key("o", ctrlShift)
                    window.type("secret/")
                }
                name.startsWith("open-folder") -> {
                    window.key("o", ctrlShift)
                    if (!inProject) window.type("Work/")
                    window.type("kp")
                    window.key(Keys.Down)
                }
                name.startsWith("open-file") -> {
                    window.key("o", ctrl)
                    window.type("u")
                }
                name.startsWith("project-menu") -> window.press("projectName")
                name.startsWith("main-menu-recent") -> {
                    window.press("File")
                    window.clickText("Open recent")
                }
                name.startsWith("main-menu") -> window.press("Navigate")
                name.startsWith("tree-menu") -> {
                    val row = window.window.find { it.key == src }.single().center
                    window.window.mouseDown(row.x, row.y, MouseButton.Right)
                    window.window.mouseUp(row.x, row.y, MouseButton.Right)
                }
                name.startsWith("new-file") -> {
                    window.press(src)
                    window.key("insert", alt)
                    window.type(if ("taken" in name) "App.kt" else "ui/Knopf.kt")
                    if ("taken" in name) window.key(Keys.Enter)
                }
                name.startsWith("delete-file") -> {
                    window.press(src)
                    window.key(Keys.Delete)
                }
                name.startsWith("unsaved") -> {
                    changeUtil(bench, window)
                    bench.openFolder(site)
                    settle(window)
                }
            }
            repeat(4) { settle(window) }
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "start-light.png").length() > 0)
    }
}
