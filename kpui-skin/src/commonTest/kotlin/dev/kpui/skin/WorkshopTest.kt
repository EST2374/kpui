package dev.kpui.skin

import dev.kpui.*
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A skin that is made in the app itself: what is done to an arrangement, and what is kept of it. */
class WorkshopTest {
    private val settings = SettingsStore.inMemory()

    private fun host() = SkinHost(CallContract, listOf(PAPER), settings)

    private fun SkinHost.making(): SkinWorkshop {
        open()
        make()
        return assertNotNull(workshop)
    }

    private val keys = Box(Direction.Column, listOf(
        Place("top", height = SkinSize(fixed = 60f)), Space(1f),
        Grid(listOf(listOf("a", "a", "b"), listOf("c", null, "d")), weight = 2f),
        Box(Direction.Row, listOf(Place("e", weight = 1f), Place("f", weight = 1f))),
    ))

    private fun sized(node: Node, slot: String, isLarger: Boolean = true) = node.resized(slot, isLarger, { it.fixed }) { 48f to 48f }

    @Test
    fun twoPartsChangePlacesWhateverTheirPlacesAre() {
        val swapped = keys.swapped("a", "e") as Box
        assertEquals(Grid(listOf(listOf("e", "e", "b"), listOf("c", null, "d")), weight = 2f), swapped.children[2])
        assertEquals(Place("a", weight = 1f), (swapped.children[3] as Box).children[0], "the place keeps its size")
        assertEquals(keys, swapped.swapped("a", "e"))
        val page = Page("list", top = Place("search", height = SkinSize(fixed = 50f)), columns = 2)
        assertEquals(Page("other", columns = null), page.copy(top = null).swapped("list", "other"), "columns go with the part, not with the place")
        assertEquals(Page("search", top = Place("list", height = SkinSize(fixed = 50f), columns = 2)), page.swapped("list", "search"))
    }

    @Test
    fun aPartGoesAndAnotherComes() {
        assertEquals(Grid(listOf(listOf(null, null, "b"), listOf("c", null, "d")), weight = 2f), (keys.without("a") as Box).children[2])
        assertEquals(3, (keys.without("e")?.without("f") as Box).children.size, "a row with nothing in it goes too")
        assertNull(Box(Direction.Row, listOf(Space(1f), Place("a"))).without("a"))
        assertEquals(Grid(listOf(listOf("a", "a", "b"), listOf("c", CallContract.mute.id, "d")), weight = 2f), (keys.with(CallContract.mute) as Box).children[2], "a button fills a gap between others")
        assertEquals(Place(CallContract.notes.id), (keys.with(CallContract.notes) as Box).children.last())
        val page = Page("list")
        assertEquals(Box(Direction.Column, listOf(page.copy(weight = 1f), Place(CallContract.mute.id))), page.with(CallContract.mute))
    }

    @Test
    fun aPartIsMadeLargerWithWhateverGivesItItsRoom() {
        assertEquals(SkinSize(fixed = 64f), (sized(keys, "top") as Box).children[0].height)
        assertEquals(SkinSize(fixed = 56f), (sized(keys, "top", isLarger = false) as Box).children[0].height)
        assertEquals(2.3f, (sized(keys, "b") as Box).children[2].weight, "a key with the block it is in")
        assertEquals(1.15f, ((sized(keys, "f") as Box).children[3] as Box).children[1].weight)
        assertNull(sized(Box(Direction.Column, listOf(Place("a", weight = 1f))), "a"), "it has all the room there is")
        assertNull(sized(Box(Direction.Column, listOf(Place("a", height = SkinSize(fixed = 9f)))), "a", isLarger = false))
        val page = Page("list", top = Place("search", height = SkinSize(fixed = 50f)))
        assertEquals(SkinSize(fixed = 54f), (sized(page, "search") as Page).top?.height)
        assertNull(sized(page, "list"))
    }

    @Test
    fun aBlockMovesUpAndDown() {
        val up = keys.moved("d", isUp = true) as Box
        assertTrue(up.children[1] is Grid && up.children[2] is Space)
        assertNull(keys.moved("top", isUp = true))
        assertNull(keys.moved("f", isUp = false))
        val page = Page("list", top = Place("search"), bottom = Place("add"))
        assertEquals(Page("list", top = Place("add"), bottom = Place("search")), page.moved("search", isUp = false))
        assertNull(page.moved("search", isUp = true))
        assertNull(page.moved("list", isUp = true))
    }

    @Test
    fun whatIsArrangedIsWornAtOnceAndCanBeTakenBack() = kpuiTest {
        val host = host()
        val shop = host.making()
        assertEquals("My look", shop.shown.name)
        assertTrue(shop.check.isClean, "${shop.check.issues}")
        assertNull(host.unfinished, "nothing was done yet")
        val before = shop.text
        shop.select("call.mute")
        shop.isSwapping = true
        shop.select("call.status")
        assertEquals(listOf("call.name", "call.mute", "call.status", "call.decline", "call.accept"), host.current.arrangement("incoming", null)!!.root.slots())
        assertEquals("call.mute", shop.selected)
        assertFalse(shop.isSwapping)
        assertEquals("My look", host.unfinished)
        assertEquals(listOf<Slot>(CallContract.notes), shop.leftOut)

        // Answer and decline must not be hit for each other: the app stays with the last that was right.
        val right = host.current
        shop.write(shop.text.replace("\"gap\": 24", "\"gap\": 4"))
        assertFalse(shop.check.isClean)
        assertFalse(shop.isReady)
        assertTrue(shop.isReadable, "it can be arranged on")
        assertTrue(shop.isFaulty(CallContract.accept))
        assertEquals(right, host.current)

        // A mistake in the text keeps the picture, and nothing of the text is lost by arranging on.
        shop.write(shop.text.dropLast(5))
        assertFalse(shop.isReadable)
        val text = shop.text
        shop.swap("call.mute", "call.name")
        shop.add(CallContract.notes)
        assertEquals(text, shop.text)

        shop.undo()
        shop.undo()
        assertEquals(before, shop.text, "what is written in one go is one step")
        shop.redo()
        assertEquals(right.manifest, host.current.manifest)
        assertFalse(shop.canRedo && !shop.canUndo)
    }

    @Test
    fun whatIsNeededStaysAndTheRestMayGo() = kpuiTest {
        val host = host()
        host.choose(host.skins.last())
        val shop = host.making()
        shop.select("call.accept")
        assertNull(shop.removed())
        shop.select("call.notes")
        assertNotNull(shop.removed())()
        assertEquals(listOf<Slot>(CallContract.notes), shop.leftOut)
        assertNull(shop.selected)
        shop.add(CallContract.notes)
        assertEquals("call.notes", shop.selected)
        assertTrue("call.notes" in shop.parts())
    }

    /** An arrangement that the app lends the skin becomes the skin's own, for one size or for all of them. */
    @Test
    fun theAppsArrangementsBecomeTheSkinsOwn() = kpuiTest {
        val host = host()
        host.choose(host.skins.last())
        val shop = host.making()
        shop.open(CallContract.incoming, SizeRule.Wide)
        shop.swap("call.name", "call.mute")
        assertTrue(shop.check.isClean, "${shop.check.issues}")
        val all = shop.shown.manifest.screens.getValue("incoming")
        assertEquals(listOf(null, SizeRule.Wide), all.map { it.whenSize })
        assertEquals("call.mute", all[1].root.slots().first())
        assertEquals("call.accept", all[0].root.slots().first(), "the other stays")
    }

    @Test
    fun itIsGoneOnWithAfterTheNextStartAndKeptInTheEnd() = kpuiTest {
        var host = host()
        host.choose(host.skins.last())
        host.making().apply {
            swap("call.accept", "call.decline")
            rename("Evening")
            sign("Ada")
        }
        host.close()
        assertEquals("Evening", host.current.name, "it can be tried out")

        host = host()
        assertEquals("Test", host.current.name)
        assertEquals("Evening", host.unfinished)
        var shop = host.making()
        assertEquals("Evening", host.current.name)
        host.finishWorkshop()
        assertNull(host.unfinished)
        assertFalse(host.isOpen)
        val kept = host.own.single()
        assertEquals(kept, host.current)
        assertEquals("Ada", kept.author)
        assertEquals(1, kept.manifest.version)
        assertTrue(host.isMade(kept))

        // One's own is changed, and not copied.
        shop = host.making()
        assertEquals(kept.id, shop.shown.id)
        shop.rename("Night")
        host.finishWorkshop()
        assertEquals("Night", host.own.single().name)
        assertEquals(2, host.own.single().manifest.version)
        assertEquals("Night", host().current.name)

        // Another's is copied.
        host.choose(host.skins[1])
        assertNotEquals("test", host.making().shown.id)
        host.leaveWorkshop()
        assertNull(host.unfinished, "nothing was changed")
    }

    @Test
    fun anIdOfAnotherSkinIsRefusedAndWhatWasThrownAwayComesBack() = kpuiTest {
        val host = host()
        val shop = host.making()
        shop.write(shop.text.replace(shop.shown.id, "test"))
        assertTrue(shop.isReady)
        host.finishWorkshop()
        assertTrue("has the id test already" in host.problem.orEmpty(), host.problem)
        assertEquals(emptyList(), host.own)
        host.discardWorkshop()
        assertNull(host.workshop)
        assertTrue(host.current.isDefault)
        assertEquals("My look", host.discarded)
        host.undoDiscard()
        assertEquals("test", host.workshop?.shown?.id)
        assertEquals("test", host.current.id)
    }

    /** Colours are changed with the controls the user has, and written into the text. */
    @Test
    fun coloursGoIntoTheText() = kpuiTest {
        val shop = host().making()
        val work = shop.adjustment()
        assertEquals(ThemeColor.entries.map { it.key }, work.colors(dark = true).keys.toList(), "the app's own colours are written out")
        work.setColor("accent", rgb(0x123456))
        work.setColor("accent", rgb(0x654321))
        assertTrue("\"accent\": \"#654321\"" in shop.text)
        assertEquals(work, shop.adjustment(), "the slider that is held stays")
        shop.undo()
        assertFalse("654321" in shop.text || "123456" in shop.text)
        assertNotEquals(work, shop.adjustment())
    }

    @Test
    fun aSkinWithPicturesIsWrittenAsTheFileItIsReadFrom() = runTest {
        val picture = byteArrayOf(1, 2, 3, -4)
        val zip = SkinPackage.write(PAPER, mapOf("wood.png" to picture, "b.webp" to ByteArray(300) { it.toByte() }))
        assertTrue(SkinPackage.isZip(zip))
        val skin = SkinPackage.read(zip)
        assertEquals(PAPER, skin.manifest)
        assertEquals(listOf("wood.png", "b.webp"), skin.files.keys.toList())
        assertTrue(picture.contentEquals(skin.files.getValue("wood.png")))
    }

    @Test
    fun aManifestIsWrittenForAPersonToGoOnWith() {
        assertEquals("""{ "a": [1, null, "b\"c"], "d": {}, "e": true }""" + "\n", SkinJson.write(mapOf("a" to listOf(1f, null, "b\"c"), "d" to emptyMap<String, Any>(), "e" to true)))
        val long = "x".repeat(60)
        assertEquals("{\n  \"grid\": [\n    [\"$long\"],\n    [\"$long\"]\n  ]\n}\n", SkinJson.write(mapOf("grid" to listOf(listOf(long), listOf(long)))))
    }
}
