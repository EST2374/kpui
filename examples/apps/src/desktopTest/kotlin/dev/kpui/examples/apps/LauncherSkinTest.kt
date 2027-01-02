package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.*
import dev.kpui.skin.*
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The launcher in its skins (docs/SKINS.md): the home screen, its edit mode and the drawer do the same in each. */
class LauncherSkinTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun SkinHost.choose(name: String) = choose(skins.first { it.name == name })

    private class Opened(val window: HeadlessWindow, val model: LauncherModel, val skins: SkinHost, val catalog: SampleCatalog, val view: LauncherView)

    private fun open(width: Int = 390, height: Int = 800, skin: String = "kpui", skins: SkinHost = launcherSkins()): Opened {
        host?.dispose()
        val catalog = SampleCatalog()
        val model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(null), guideNewUsers = false)
        skins.choose(skin)
        val view = LauncherView(model, skins = skins)
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { view }
        host = window
        window.settle()
        return Opened(window, model, skins, catalog, view)
    }

    private fun HeadlessWindow.has(id: String) = find { it.key == id && it.isVisible && it.bounds.height > 0f }.isNotEmpty()

    @Test
    fun everySkinThatComesAlongIsClean() {
        val checks = launcherManifests.map { SkinValidator(LauncherContract).check(it) } + SkinValidator(LauncherContract).check(LauncherContract.defaultSkin)
        assertEquals("", checks.filter { it.issues.isNotEmpty() }.joinToString("\n") { "${it.skin.name}: ${it.issues.joinToString("\n  ")}" })
    }

    @Test
    fun theDocumentNamesAllThereIsToUse() {
        val document = java.io.File("../../docs/SKINS.md").readText()
        for (name in LauncherContract.roles + LauncherContract.screens.map { it.id } + LauncherContract.slots.map { it.id }) {
            assertTrue("`$name`" in document, "the document says nothing of $name")
        }
    }

    @Test
    fun everySkinHasEverythingAndItDoesTheSame() {
        for (skin in launcherSkins().skins) {
            val opened = open(skin = skin.name)
            val window = opened.window
            val model = opened.model
            val name = skin.name
            assertTrue(window.shows("09:41") && window.shows("Mail"), name)
            for (id in listOf("pager", "dock-slot-0", "home.apps", "clock")) assertTrue(window.has(id), "$id in $name")
            // A long press on a free place, and the buttons of the edit mode.
            model.startEditing()
            window.settle()
            assertFalse(window.has("home.apps"), name)
            val pages = model.pages.size
            window.click("edit.add-page")
            window.settle()
            assertEquals(pages + 1, model.pages.size, name)
            window.click("edit.remove-page")
            window.settle()
            window.click("removal-confirm")
            window.settle()
            assertEquals(pages, model.pages.size, name)
            window.click("edit.widgets")
            window.settle()
            assertTrue(model.widgetPickerOpen, name)
            window.click("close-widgets")
            window.settle()
            window.click("edit.wallpaper")
            assertTrue("wallpaper" in opened.catalog.launched, name)
            window.click("edit.settings")
            window.settle()
            assertTrue(model.settingsOpen, name)
            model.closeSettings()
            window.settle()
            window.click("edit.done")
            window.settle()
            assertFalse(model.editing, name)
            // All apps, and what the search finds in them.
            window.click("home.apps")
            window.settle()
            assertTrue(model.drawerOpen && window.has("search") && window.has("apps"), name)
            window.click("search")
            for (letter in "calc") window.window.textInput(letter.toString())
            window.settle()
            assertEquals("calc", model.query, name)
            assertTrue(window.has("result-0"), name)
            window.click("sample.calculator")
            assertTrue("sample.calculator" in opened.catalog.launched, name)
        }
    }

    /** Where a skin has the apps in lines, the line takes the finger and not only the height of the icon in it. */
    @Test
    fun aLineOfTheDrawerIsHighEnoughForAFinger() {
        for (skin in launcherSkins().skins) {
            val opened = open(skin = skin.name)
            opened.model.openDrawer()
            opened.window.settle()
            val window = opened.window
            val app = window.find { it.key == "sample.calculator" && it.isVisible && it.bounds.height > 0f }.last().bounds
            assertTrue(app.height >= 48f, "${app.height} in ${skin.name}")
            window.click(app.x + app.width / 2f, app.bottom - 2f)
            assertTrue("sample.calculator" in opened.catalog.launched, skin.name)
        }
    }

    /** The page is turned and an app is dragged where the skin has the pages, and not at the window's sides. */
    @Test
    fun aPageTurnsAsFarAsItIsWide() {
        for (skin in launcherSkins().skins) {
            val opened = open(skin = skin.name)
            opened.model.addPage()
            opened.model.showPage(0)
            opened.window.settle()
            val window = opened.window.window
            val pages = window.boundsOf("pager")
            val y = pages.y + pages.height * 0.95f
            window.touchDown(0, pages.right - 20f, y, 0)
            for (step in 1..10) window.touchMove(0, pages.right - 20f - pages.width * 0.03f * step, y, step * 16L)
            window.touchMove(0, pages.right - 20f - pages.width * 0.3f, y, 600)
            window.touchUp(0, pages.right - 20f - pages.width * 0.3f, y, 700)
            opened.window.settle()
            assertEquals(1, opened.model.page, skin.name)
        }
    }

    /** What one was doing goes on in another skin: the page, the open drawer and what was typed there. */
    @Test
    fun theDrawerGoesOnInAnotherSkin() {
        val opened = open()
        val window = opened.window
        opened.model.openDrawer()
        window.settle()
        window.click("search")
        for ((letter, name) in "maps".toList().zip(listOf("Paper", "Rail", "Mono", "kpui"))) {
            window.window.textInput(letter.toString())
            window.settle()
            opened.skins.choose(name)
            window.settle()
        }
        assertEquals("maps", opened.model.query)
        assertTrue(opened.model.drawerOpen)
    }

    /** The signs in the phone's bars are read on the skin's ground, and on the wallpaper where it shows. */
    @Test
    fun theBarsSignsFollowTheGround() {
        val opened = open(skin = "Paper")
        assertTrue(opened.view.darkSigns, "on paper they are dark, whatever the wallpaper")
        opened.model.openDrawer()
        assertTrue(opened.view.darkSigns)
        opened.skins.choose("Mono")
        assertFalse(opened.view.darkSigns)
        opened.model.closeDrawer()
        opened.model.wallpaperTone = WallpaperTone.Light
        assertFalse(opened.view.darkSigns)
        for (name in listOf("Rail", "kpui")) {
            opened.skins.choose(name)
            assertTrue(opened.view.darkSigns, name)
            opened.model.openDrawer()
            assertFalse(opened.view.darkSigns, name)
            opened.model.closeDrawer()
        }
    }

    /** An icon keeps its size while the home screen is arranged, in every skin. */
    @Test
    fun iconsKeepTheirSizeInTheEditMode() {
        for (skin in launcherSkins().skins) for (height in listOf(600, 800)) {
            val opened = open(360, height, skin.name)
            val before = opened.window.renderIcon("sample.mail")
            opened.model.startEditing()
            opened.window.settle()
            assertTrue(opened.model.editing)
            assertEquals(before, opened.window.renderIcon("sample.mail"), 0.5f, "${skin.name} at $height")
        }
    }

    // An icon with its name below is as high as both.
    private fun HeadlessWindow.renderIcon(id: String): Float = window.boundsOf(id).height

    @Test
    fun theLookIsChosenInTheSettingsAndKept() {
        val settings = SettingsStore.inMemory()
        val opened = open(skins = launcherSkins(settings))
        opened.model.openSettings()
        opened.window.settle()
        opened.window.window.scroll(195f, 400f, 0f, 4000f)
        opened.window.settle()
        opened.window.click("skins-open")
        opened.window.settle()
        assertFalse(opened.model.settingsOpen)
        opened.window.click("skin-dev.kpui.rail")
        opened.window.settle()
        assertEquals("Rail", opened.skins.current.name)
        // Back closes the page with them before anything else.
        assertTrue(opened.window.window.back())
        opened.window.settle()
        assertFalse(opened.skins.isOpen)
        assertEquals("Rail", launcherSkins(settings).current.name)
    }

    /** The user's wish for the search field at the foot holds in the launcher's look and in a skin without a drawer of its own. */
    @Test
    fun theSearchFieldIsWhereTheUserOrTheSkinWantsIt() {
        for ((name, atFoot) in listOf("kpui" to true, "Paper" to false, "Rail" to true)) {
            val opened = open(skin = name)
            opened.model.changeSettings { it.copy(searchBar = SearchBarPlace.Bottom) }
            opened.model.openDrawer()
            opened.window.settle()
            assertEquals(atFoot, opened.window.window.boundsOf("search").y > 400f, name)
        }
    }
}
