package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.IconPack
import dev.kpui.examples.apps.launcher.IconPackFilter
import dev.kpui.examples.apps.launcher.IconShape
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Icon packs: what their file says, and the settings' page that offers them. */
class IconPackTest {
    private val phone = "com.android.dialer/com.android.dialer.main.MainActivity"
    private val calendar = "com.android.calendar/com.android.calendar.AllInOneActivity"

    private fun filter(vararg elements: Pair<String, Map<String, String>>) =
        IconPackFilter(setOf(phone, calendar)).apply { for ((tag, attributes) in elements) add(tag) { attributes[it] } }

    private fun item(component: String, drawable: String) = "item" to mapOf("component" to component, "drawable" to drawable)

    @Test
    fun componentsAreReadAsPacksWriteThem() {
        assertEquals(phone, IconPackFilter.idOf("ComponentInfo{com.android.dialer/com.android.dialer.main.MainActivity}"))
        assertEquals(phone, IconPackFilter.idOf("ComponentInfo{com.android.dialer/.main.MainActivity}"))
        for (none in listOf(null, "", ":SMS", "ComponentInfo{}", "ComponentInfo{com.android.dialer}", "ComponentInfo{/.Main}", "ComponentInfo{com.android.dialer/")) {
            assertNull(IconPackFilter.idOf(none), "$none")
        }
    }

    @Test
    fun aPackGivesTheIconsOfTheAppsItKnows() {
        val pack = filter(
            item("ComponentInfo{com.android.dialer/.main.MainActivity}", "phone"),
            item("ComponentInfo{com.other/.Main}", "other"),
            item(":CAMERA", "camera"),
            item("ComponentInfo{com.android.calendar/.AllInOneActivity}", "calendar"),
        )
        assertEquals(listOf("phone"), pack.picturesOf(phone, 24))
        assertEquals(listOf("calendar"), pack.picturesOf(calendar, 24))
        assertEquals(emptyList(), pack.picturesOf("com.other/com.other.Main", 24), "not installed, not kept")
        assertFalse(pack.hasFrame)
        assertEquals(emptySet(), pack.dated)
    }

    @Test
    fun aCalendarShowsTheDay() {
        val pack = filter(
            item("ComponentInfo{com.android.calendar/.AllInOneActivity}", "calendar"),
            "calendar" to mapOf("component" to "ComponentInfo{com.android.calendar/.AllInOneActivity}", "prefix" to "calendar_"),
        )
        assertEquals(listOf("calendar_7", "calendar"), pack.picturesOf(calendar, 7), "the plain one when the pack lacks the day's")
        assertEquals(setOf(calendar), pack.dated)
    }

    @Test
    fun aClocksHandsTurnToTheTime() {
        val clocks = filter(
            "dynamic-clock" to mapOf(
                "drawable" to "clock", "hourLayerIndex" to "1", "minuteLayerIndex" to "2", "secondLayerIndex" to "-1",
                "defaultHour" to "10", "defaultMinute" to "10",
            ),
            "dynamic-clock" to mapOf("drawable" to "bare", "hourLayerIndex" to "two"),
            "dynamic-clock" to mapOf("hourLayerIndex" to "1"),
        ).clocks
        assertEquals(setOf("clock", "bare"), clocks.keys)
        assertNull(clocks.getValue("bare").hour)
        val hands = clocks.getValue("clock")
        assertEquals(listOf<Int?>(1, 2, null), listOf(hands.hour, hands.minute, hands.second))
        // From where they are drawn, in minutes: the hour hand goes round in 720, the minute hand in 60.
        assertEquals(0, hands.hourLevel(10, 0))
        assertEquals(10, hands.hourLevel(22, 10))
        assertEquals(11 * 60 + 59, hands.hourLevel(9, 59))
        assertEquals(0, hands.minuteLevel(0, 10) % 60)
        assertEquals(50, hands.minuteLevel(15, 0) % 60)
        for (hour in 0..23) for (minute in 0..59) {
            assertTrue(hands.hourLevel(hour, minute) in 0 until 720 && hands.minuteLevel(hour, minute) in 0 until 720, "$hour:$minute")
        }
    }

    @Test
    fun theFrameForAppsAPackDoesNotKnow() {
        val pack = filter(
            "iconback" to mapOf("img1" to "back_1", "img2" to "back_2", "img4" to "after_a_gap"),
            "iconmask" to mapOf("img" to "mask"),
            "iconupon" to emptyMap(),
            "scale" to mapOf("factor" to "0.7"),
        )
        assertTrue(pack.hasFrame)
        assertEquals(listOf("back_1", "back_2"), pack.backs)
        assertEquals(listOf("mask"), pack.masks)
        assertEquals(emptyList(), pack.covers)
        assertEquals(0.7f, pack.scale)
        for ((factor, scale) in listOf("0" to 1f, "-1" to 1f, "big" to 1f, "0.01" to 0.3f, "9" to 1.5f)) {
            assertEquals(scale, filter("scale" to mapOf("factor" to factor)).scale, factor)
        }
    }

    // The clocks on the home screen

    @Test
    fun aClocksIconIsDrawnAnewEveryMinuteThatTheLauncherIsInSight() = kpuiTest { clock ->
        val samples = SampleCatalog()
        val id = samples.apps().first().id
        val drawn = ArrayList<Image>()
        val clockwork = object : AppCatalog by samples {
            override fun clockIcons() = mapOf(id to Image(1, 1, Any()).also { drawn += it })
        }
        var time = "09:41"
        val model = LauncherModel(clockwork, LauncherClock { time to "Wednesday, 2 December" }, store = MemoryStore())
        model.renameApp(id, "Zeit")
        val icon = { model.apps.single { it.id == id }.icon }
        model.tick()
        assertEquals(0, drawn.size, "still the minute the icons were read in")
        time = "09:42"
        model.tick()
        model.tick()
        assertEquals(1, drawn.size)
        assertSame(drawn.last(), icon())
        assertEquals("Zeit", model.apps.single { it.id == id }.label)

        model.leave()
        time = "09:43"
        model.tick()
        assertEquals(1, drawn.size, "nobody looks")
        model.arrive()
        assertEquals("09:43", model.time, "the time itself is there at once")
        model.tick()
        assertEquals(1, drawn.size, "the first picture after unlocking does not wait for the icons")
        clock.advance(200)
        assertEquals(2, drawn.size)
        assertSame(drawn.last(), icon())
        model.tick()
        assertEquals(2, drawn.size)
    }

    // The settings

    private class PackCatalog(private val samples: SampleCatalog = SampleCatalog()) : AppCatalog by samples {
        var packs: List<IconPack>? = listOf(IconPack("org.lines", "Lines"), IconPack("org.paper", "Paper"))
        var used: String? = null
        val readWith = ArrayList<String?>()

        override fun iconPacks() = packs
        override fun useIconPack(id: String?) {
            used = id
        }

        override fun apps(): List<LauncherApp> {
            readWith += used
            return samples.apps()
        }
    }

    private val catalog = PackCatalog()
    private val store = MemoryStore()
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun model() = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)

    private fun show(model: LauncherModel) =
        HeadlessWindow(390, 1200, 2f, clock = VirtualClock()) { LauncherView(model) }.also { host?.dispose(); host = it; it.renderPng() }

    @Test
    fun aPackIsPickedOnItsPageAndKept() {
        val model = model()
        val shown = show(model)
        model.openSettings()
        shown.renderPng()
        shown.window.click("icon-packs-open")
        shown.renderPng()
        shown.window.click("icon-pack-org.paper")
        File("build/launcher-icons").apply { mkdirs() }.resolve("packs.png").writeBytes(shown.renderPng())
        assertEquals("org.paper", model.settings.iconPack)
        assertEquals(listOf(null, "org.paper"), catalog.readWith)
        model.changeSettings { it.copy(homeLabels = false) }
        assertEquals(2, catalog.readWith.size, "another setting needs no icons")

        shown.window.back()
        shown.renderPng()
        assertTrue(model.settingsOpen && shown.window.shows("Paper"), "back in the list, which names it")

        catalog.used = null
        catalog.readWith.clear()
        val again = model()
        assertEquals(listOf<String?>("org.paper"), catalog.readWith, "from the first time they are read")
        again.changeSettings { it.copy(iconPack = null) }
        assertNull(model().settings.iconPack)
    }

    @Test
    fun aPackThatIsGoneLeavesTheAppsTheirOwnIcons() {
        val model = model()
        model.changeSettings { it.copy(iconPack = "org.paper", iconShape = IconShape.Round) }
        catalog.packs = emptyList()
        val shown = show(model)
        model.openIconPacks()
        File("build/launcher-icons").apply { mkdirs() }.resolve("no-packs.png").writeBytes(shown.renderPng())
        assertEquals(true, shown.window.semantics().nodes.single { it.label == "The apps' own icons" && it.selected != null }.selected)
    }

    @Test
    fun whereThereAreNoPacksNothingSpeaksOfThem() {
        catalog.packs = null
        val model = model()
        val shown = show(model)
        model.openIconPacks()
        shown.renderPng()
        assertTrue(model.settingsOpen && shown.window.shows("Icon size"))
        assertFalse(shown.window.shows("Icon pack"))
    }
}
