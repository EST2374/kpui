package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.*
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.AppLook
import dev.kpui.examples.apps.launcher.IconPack
import dev.kpui.examples.apps.launcher.IconPackPictures
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.OwnIcon
import dev.kpui.examples.apps.launcher.PackPictures
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.pictureWords
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An app's own name and icon: what is saved, a pack's pictures and the page they are picked on. */
class AppLookTest {
    // What a pack has

    @Test
    fun aPacksPicturesAreNamedOnceWithTheAppsOwn() {
        val pictures = IconPackPictures("com.maps/com.maps.Main")
        fun item(vararg attributes: Pair<String, String>) = pictures.add("item") { attributes.toMap()[it] }
        pictures.add("category") { "Google" }
        item("drawable" to "ic_mail")
        item("drawable" to "blue_pin")
        item("component" to "ComponentInfo{com.maps/com.maps.Main}", "drawable" to "blue_pin")
        item("component" to "ComponentInfo{com.other/com.other.Main}", "drawable" to "ic_other")
        item("component" to "ComponentInfo{com.none/com.none.Main}")
        assertEquals("blue_pin", pictures.found.own)
        assertEquals(listOf("ic_mail", "blue_pin", "ic_other"), pictures.found.names)
    }

    @Test
    fun thePicturesThatFitTheAppComeFirstAndASearchTakesWords() {
        assertEquals("google maps", pictureWords("ic_google_maps"))
        val pictures = PackPictures("blue_pin", listOf("mail", "google_maps", "maps", "mapsy", "blue_pin", "my_app"))
        assertEquals(listOf("blue_pin", "google_maps", "maps", "mail", "mapsy", "my_app"), pictures.ranked(listOf("My Maps", "Maps")))
        assertEquals(listOf("google_maps", "maps", "mapsy"), pictures.matching(" Map "))
        assertEquals(listOf("google_maps"), pictures.matching("maps goo"))
        assertEquals(listOf("mail", "mapsy"), PackPictures(null, listOf("mapsy", "mail")).ranked(listOf("Mail")))
        assertEquals(emptyList(), pictures.matching("tram"))
    }

    // What is saved

    @Test
    fun namesAndIconsAreSavedInALineEach() {
        val looks = mapOf(
            "a/b" to AppLook("100 % mine", OwnIcon("org.lines", "ic_mail")),
            "c/d" to AppLook(icon = OwnIcon(null, "icon 1.png")),
            "e/f" to AppLook("n:i:/"),
        )
        val text = LauncherLayout(listOf("a/b"), looks = looks).write()
        assertEquals(looks, LauncherLayout.parse(text)?.looks)
        // What is broken says nothing.
        val broken = "kpui-launcher 3\ndock\nlook a\nlook b n:\nlook c i:\nlook d i:pack/\nlook e i:x\nlook f n:F i:x\n"
        assertEquals(mapOf("f" to AppLook("F")), LauncherLayout.parse(broken)?.looks)
    }

    // The page

    private class LookCatalog(val samples: SampleCatalog = SampleCatalog()) : AppCatalog by samples {
        var icons: Map<String, OwnIcon> = emptyMap()
        var readings = 0
        val forgotten = ArrayList<OwnIcon>()
        val drawn = ArrayList<String>()
        private var kept = 0

        override fun apps(): List<LauncherApp> {
            readings++
            return samples.apps().map { app -> icons[app.id]?.let { app.copy(icon = image(it.picture)) } ?: app }
        }

        override fun useOwnIcons(icons: Map<String, OwnIcon>) {
            this.icons = icons
        }

        override fun iconPacks() = listOf(IconPack("org.lines", "Lines", image("lines")), IconPack("org.empty", "Empty"))

        override suspend fun picturesOf(pack: String, app: String) =
            if (pack == "org.empty") PackPictures(null, emptyList())
            else PackPictures("pin", listOf("pin", "broken") + (1..2000).map { "shape_$it" } + "world_maps")

        override suspend fun picture(icon: OwnIcon): Image? {
            drawn += icon.picture
            return if (icon.picture == "broken") null else image(icon.picture)
        }

        override val takesPictures get() = true
        override suspend fun keepPicture(bytes: ByteArray) = if (bytes.isEmpty()) null else OwnIcon(null, "kept${++kept}")
        override fun forgetPicture(icon: OwnIcon) {
            forgotten += icon
        }

        private val images = HashMap<String, Image>()

        /** A round picture in a colour that its name decides. */
        fun image(name: String) = images.getOrPut(name) {
            val picture = BufferedImage(96, 96, BufferedImage.TYPE_INT_ARGB)
            picture.createGraphics().apply {
                color = Color.getHSBColor((name.hashCode() and 0xFF) / 256f, 0.6f, 0.9f)
                fillOval(0, 0, 96, 96)
                dispose()
            }
            decodeImage(ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray())
        }
    }

    private val catalog = LookCatalog()
    private val store = MemoryStore()
    private val model = model()
    private val host = HeadlessWindow(390, 844, 2f, clock = VirtualClock()) { LauncherView(model) }.also { it.renderPng() }
    private val window get() = host.window
    private val maps = "sample.maps"

    private fun model() = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)

    private fun LauncherModel.labelOf(id: String) = apps.single { it.id == id }.label

    private fun picture(name: String) = File("build/launcher-icons").apply { mkdirs() }.resolve("$name.png").writeBytes(settled())

    private fun settled(): ByteArray {
        repeat(3) { host.advance(200); host.renderPng() }
        return host.renderPng()
    }

    @AfterTest
    fun close() = host.dispose()

    private fun openPage() {
        model.openAppLook(model.apps.single { it.id == maps })
        settled()
    }

    @Test
    fun anAppIsRenamedFromItsMenu() {
        val at = window.boundsOf(maps)
        window.touchDown(0, at.x + at.width / 2, at.y + 20f, host.timeNanos / 1_000_000)
        host.advance(700)
        host.renderPng()
        window.touchUp(0, at.x + at.width / 2, at.y + 20f, host.timeNanos / 1_000_000)
        host.renderPng()
        window.clickText("Name and icon")
        settled()
        assertFalse(model.editing, "back leads to where the app was held")
        window.click("app-name")
        val readings = catalog.readings
        window.textInput("Atlas")
        picture("name-and-icon")
        assertEquals("Atlas", model.labelOf(maps))
        assertEquals(readings, catalog.readings, "a letter does not have all apps read")
        assertTrue(model.apps.zipWithNext().all { (a, b) -> a.label.lowercase() <= b.label.lowercase() })

        window.back()
        settled()
        assertFalse(model.settingsOpen)
        assertTrue(window.shows("Atlas") && !window.shows("Maps"))
        model.search("atl")
        assertEquals(listOf(maps), model.visibleApps.map { it.id })
        assertEquals(5, model().let { it.openMenu(it.apps.single { app -> app.id == maps }, dev.kpui.Point(0f, 0f)); catalog.samples.shortcuts(it.apps.single { app -> app.id == maps }).size }, "it is the same app")

        assertEquals("Atlas", model().labelOf(maps))
        model.renameApp(maps, "  ")
        assertEquals("Maps", model.labelOf(maps))
        assertFalse("look" in store.load().orEmpty())
    }

    @Test
    fun anIconIsPickedFromAPack() {
        openPage()
        window.click("icon-from-org.lines")
        settled()
        assertTrue(catalog.drawn.size in 20..90, "only what is on the screen: ${catalog.drawn.size}")
        assertEquals(setOf("pin", "world_maps"), catalog.drawn.toSet() - catalog.drawn.filter { it.startsWith("shape") }.toSet() - "broken", "first what fits")
        picture("pack-pictures")
        window.click("pictures-search")
        window.textInput("shape 1999")
        settled()
        window.click("picture-shape_1999")
        settled()
        assertEquals(OwnIcon("org.lines", "shape_1999"), catalog.icons[maps])
        assertNotNull(model.apps.single { it.id == maps }.icon)
        assertTrue(model.settingsOpen && window.shows("Name and icon"), "back on the app's page")
        picture("icon-picked")
        assertEquals(catalog.icons, LookCatalog().let { other -> LauncherModel(other, LauncherClock { "" to "" }, store = store); other.icons }, "and from the first reading on")

        window.click("icon-own")
        settled()
        assertNull(model.apps.single { it.id == maps }.icon)
        assertTrue(model.looks.isEmpty())
    }

    @Test
    fun scrollingFastReadsOnlyWhatStays() {
        openPage()
        window.click("icon-from-org.lines")
        settled()
        val before = catalog.drawn.size
        window.scroll(195f, 500f, 0f, 100_000f)
        settled()
        assertTrue(catalog.drawn.size - before < 120, "${catalog.drawn.size - before}")
        assertEquals("shape_2000", catalog.drawn.drop(before).maxByOrNull { it.substringAfter('_').toIntOrNull() ?: 0 })
    }

    @Test
    fun aPackThatNamesNothingSaysSo() {
        openPage()
        window.click("icon-from-org.empty")
        settled()
        assertTrue(window.shows("This pack does not say what icons it has."))
        window.back()
        settled()
        assertTrue(window.shows("The usual one"))
    }

    @Test
    fun aPictureOfTheUsersIsKeptAndTheOneBeforeDeleted() {
        var bytes = byteArrayOf(1)
        // The picker covers the launcher meanwhile, and what is open there would close.
        host.answerRequests = {
            model.leave()
            if (it is PickFilesRequest) PickFilesAnswer(listOf(PickedFile("leaf.jpg", 1, "image/jpeg") { bytes })) else it.fallback
        }
        openPage()
        window.click("icon-picture")
        settled()
        assertTrue(model.settingsOpen, "the page is still there")
        assertEquals(OwnIcon(null, "kept1"), catalog.icons[maps])
        window.click("icon-picture")
        settled()
        assertEquals(OwnIcon(null, "kept2"), catalog.icons[maps])
        assertEquals(listOf(OwnIcon(null, "kept1")), catalog.forgotten)

        bytes = byteArrayOf()
        window.click("icon-picture")
        settled()
        assertTrue(window.shows("That file is not a picture the launcher can read."))
        assertEquals(OwnIcon(null, "kept2"), catalog.icons[maps], "it keeps the one it had")
        window.click("icon-own")
        settled()
        assertEquals(2, catalog.forgotten.size)
        model.leave()
        assertFalse(model.settingsOpen)
    }

    @Test
    fun aPinnedShortcutHasNoSuchPage() {
        catalog.samples.pin("Timetable")
        model.refreshPins()
        model.openAppLook(model.pins.single())
        assertFalse(model.settingsOpen)
    }
}
