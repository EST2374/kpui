package dev.kpui.examples.apps

import dev.kpui.examples.apps.launcher.HomeGrid
import dev.kpui.examples.apps.launcher.KidsState
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherFolder
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.WidgetSpot
import dev.kpui.examples.apps.messages.ChatCapture
import dev.kpui.examples.apps.messages.MemoryChatFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the apps saved in earlier versions still loads, and what a newer version saved is never
 * written over without a copy (UPDATES-ROADMAP.md, R5). The files in `resources/formats/` were
 * written by the version in their name and are never edited: a format that changes gets a new
 * file, and the old ones must keep loading.
 */
class FormatsTest {
    private val catalog = SampleCatalog()
    private val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/formats/$name")) { "no fixture $name" }.readText()

    private fun model(store: MemoryStore) = LauncherModel(catalog, clock, store = store)

    private fun openAnApp(model: LauncherModel) = model.open(catalog.apps().first { it.id == "sample.maps" })

    @Test
    fun aLauncherLayoutOfVersion1StillGivesItsDock() {
        val layout = LauncherLayout.parse(fixture("launcher-v1.txt"))!!
        assertEquals(listOf("sample.phone", "sample.maps", "sample.notes"), layout.dock)
        assertEquals(null, layout.pages, "version 1 had no pages")
        assertEquals(listOf("sample.phone", "sample.maps", "sample.notes"), model(MemoryStore(fixture("launcher-v1.txt"))).dockIds)
    }

    @Test
    fun aLauncherLayoutOfVersion2LoadsEverything() {
        val text = fixture("launcher-v2.txt")
        val layout = LauncherLayout.parse(text)!!
        assertEquals(listOf("sample.phone", "sample.messages", "sample.camera"), layout.dock)
        assertEquals(listOf(listOf("sample.maps", null, "sample.notes", "folder:1"), emptyList()), layout.pages)
        assertEquals(mapOf("clock" to WidgetSpot(0, 1), "weather" to WidgetSpot(1, 0, 2, 0, 2)), layout.widgets)
        assertEquals(listOf(LauncherFolder("folder:1", "Trips and maps", listOf("sample.weather", "sample.gallery"))), layout.folders)
        assertEquals(mapOf("theme" to "dark"), layout.settings)
        assertEquals(mapOf("sample.maps" to 12, "sample.notes" to 3), layout.launches)
        assertEquals(listOf("sample.notes", "sample.maps"), layout.drawer)
        assertEquals(KidsState(true, "1234", listOf("sample.calculator", "sample.camera")), layout.kids)
        assertEquals(text.replaceFirst("2", "${LauncherLayout.VERSION}"), layout.write(), "only the version is another")
    }

    @Test
    fun aLauncherLayoutOfVersion3KnowsItsGrid() {
        val text = fixture("launcher-v3.txt")
        val layout = LauncherLayout.parse(text)!!
        assertEquals(HomeGrid.FiveBySix, layout.grid)
        assertEquals(mapOf("clock" to WidgetSpot(0, 3, cols = 5), "weather" to WidgetSpot(1, 0, 2, 3, 2)), layout.widgets, "a page is five wide")
        val model = model(MemoryStore(text))
        assertEquals(listOf(30, 30), model.pages.map { it.size })
        assertEquals(listOf("sample.maps", "sample.notes", "folder:1"), listOf(4, 9, 10).map { model.pages[0][it] })
        assertEquals(WidgetSpot(0, 3, cols = 5), model.clockSpot)
        if (LauncherLayout.VERSION == 3) assertEquals(text, layout.write(), "version 3 writes what it read")
    }

    @Test
    fun theFirstSaveOverAnOlderLayoutKeepsACopyOfIt() {
        val old = fixture("launcher-v1.txt")
        val store = MemoryStore(old)
        val model = model(store)
        assertTrue(store.kept.isEmpty(), "loading alone writes nothing")
        openAnApp(model)
        assertEquals(LauncherLayout.VERSION, LauncherLayout.versionOf(store.load()), "saved in this version")
        assertEquals(mapOf("v1" to old), store.kept)
        openAnApp(model)
        assertEquals(mapOf("v1" to old), store.kept, "once")
    }

    @Test
    fun aNewerLayoutIsKeptBeforeThisLauncherWritesOverIt() {
        val newer = "kpui-launcher 7\nshelves 3\ndock sample.maps sample.notes\n"
        val store = MemoryStore(newer)
        val model = model(store)
        assertEquals(listOf("sample.maps", "sample.notes"), model.dockIds, "read as far as this launcher understands it")
        openAnApp(model)
        assertEquals(mapOf("v7" to newer), store.kept, "the line it does not know survives in the copy")
    }

    @Test
    fun anUnreadableLayoutIsKeptAndTheCurrentOneIsNot() {
        val store = MemoryStore("kpui-launcher two\ndock sample.maps\n")
        openAnApp(model(store))
        assertEquals(listOf("unreadable"), store.kept.keys.toList())

        val current = MemoryStore(LauncherLayout(listOf("sample.maps")).write())
        openAnApp(model(current))
        assertTrue(current.kept.isEmpty(), "a layout of this version needs no copy")

        val empty = MemoryStore()
        openAnApp(model(empty))
        assertTrue(empty.kept.isEmpty(), "nor does a first start")
    }

    // Enough repeated chat lines that reading the file writes it afresh without them.
    private fun chatsFile(header: String) = MemoryChatFile().apply {
        lines += header
        repeat(500) { lines += "c\t1\tanna\t0\t\tAnna" }
    }

    @Test
    fun theCapturedChatsAreWrittenAfreshOnlyInThisVersion() {
        val current = chatsFile("kpui-chats\t1")
        assertEquals(listOf("Anna"), ChatCapture(current).chats().map { it.title })
        assertTrue(current.lines.size < 10, "this version's file is tidied")

        val newer = chatsFile("kpui-chats\t2").apply { lines += "z\tsomething\tof version 2" }
        val before = newer.lines.toList()
        assertEquals(listOf("Anna"), ChatCapture(newer).chats().map { it.title })
        assertEquals(before, newer.lines, "a newer app's file keeps every line")
    }
}
