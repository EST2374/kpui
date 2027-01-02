package dev.kpui.skin

import dev.kpui.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A made-up app with a list that is searched and runs on under its bars. */
object ShelfContract : SkinContract("shelf", version = 1, SHELF) {
    val title = value("shelf.title", role = "title", label = "Title", sample = "Shelf", heading = true)
    val back = action("shelf.back", role = "key", label = "Back", sign = "<", collapses = true)
    val add = action("shelf.add", role = "add", label = "Add", sign = "+")
    val search = area("shelf.search", role = "field", label = "Search", room = Size(80f, 44f))
    val note = area("shelf.note", role = "field", label = "Note", room = Size(40f, 44f), clipped = false)
    val books = area("shelf.books", role = "books", label = "Books", room = Size(200f, 60f), mostColumns = 2, inside = mapOf("book" to null, "writer" to "book"))

    val shelf = screen("shelf", slots, flowing = true, typed = listOf(search, books))
}

private const val SHELF = """{
  "format": 1, "app": "shelf", "contract": 1, "id": "default", "name": "kpui",
  "styles": {
    "title": { "size": 24, "align": "start" }, "key": { "size": 20 }, "add": { "size": 24, "fill": "accent", "text": "onAccent", "radius": 24 },
    "field": { "fill": "surface", "size": 16 }, "books": { "size": 16 }, "book": { "fill": "surface", "size": 16 }, "writer": { "text": "textMuted", "size": 14 },
    "float": { "fill": "surface", "radius": 20, "floats": true }
  },
  "screens": { "shelf": [
    { "root": { "page": "shelf.books",
      "top": { "height": 100, "column": [
        { "height": 52, "pad": [2, 8], "row": [{ "style": "float", "row": [{ "slot": "shelf.back" }] }, { "slot": "shelf.title", "weight": 1 }, { "slot": "shelf.note" }] },
        { "height": 48, "pad": [0, 8, 4, 8], "row": [{ "slot": "shelf.search", "weight": 1 }] }
      ] },
      "bottom": { "height": 68, "pad": [4, 16, 16, 16], "row": [{ "space": 1 }, { "slot": "shelf.add", "width": 48 }] }
    } },
    { "when": "low", "root": { "page": "shelf.books", "top": { "height": 48, "pad": [0, 8, 4, 8], "row": [{ "slot": "shelf.search", "weight": 1 }] } } }
  ] }
}"""

/** Content that runs on under what lies over it ([Page]), and what the keyboard leaves of it. */
class PagesTest {
    private class ShelfModel : Entity() {
        var hasBack by state(false)
        var canAdd by state(true)
        var ground: Color? by state(null)
        var inset = Edges.Zero
        var columns: Int? = null
        var ink = Color.Black
        var notes = 0
    }

    private val model = ShelfModel()
    private val host = SkinHost(ShelfContract)
    private val themes = SkinThemes(host, Themes(Theme.light(), Theme.dark(), ThemeMode.Light))

    private inner class NoteView : View() {
        init { model.notes++ }
        override fun render(): Element = div { id("note-form"); size(40.px); onClick { } }
    }

    private val window = Window(Nowhere, object : View() {
        private val form = NoteView()
        private val shelf = ShelfContract.shelf.bind {
            with(ShelfContract) {
                title shows { "Shelf" }
                back does {}
                back isThereWhen { model.hasBack }
                add does {}
                add isThereWhen { model.canAdd }
                add holds { div { id("menu"); absolute(); size(10.px); onClick { } } }
                search draws { div { id("field"); sizeFull(); onClick { } } }
                note draws { child(form) }
                books draws { look ->
                    model.inset = look.inset
                    model.columns = look.columns
                    model.ink = look.text
                    div { id("books"); flex1(); minH(0.px); overflowYScroll(); pt(look.inset.top.px); pb(look.inset.bottom.px); for (i in 0 until 40) div { h(30.px); flexNone() } }
                }
            }
        }

        override fun render(): Element = surface(themes) { col(); skinned(shelf, themes.worn, ground = model.ground) }
    })

    private fun draw(height: Float = 600f) { repeat(3) { window.draw(360f, height) } }

    private fun isThere(id: String) = window.find { it.key == id && it.isVisible }.isNotEmpty()

    @AfterTest
    fun reset() {
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
        window.dispose()
    }

    private val validator = SkinValidator(ShelfContract)

    private fun check(root: String, styles: String = "{}") =
        validator.check("""{ "format": 1, "app": "shelf", "contract": 1, "id": "test", "name": "Test", "styles": $styles, "screens": { "shelf": [{ "root": $root }] } }""")

    private val bar = """{ "height": 60, "pad": [6, 8], "style": "float", "row": [{ "slot": "shelf.back" }, { "slot": "shelf.search", "weight": 1 }, { "slot": "shelf.note" }, { "slot": "shelf.add" }] }"""
    private val headline = """{ "height": 60, "pad": [8, 24], "row": [{ "slot": "shelf.title", "weight": 1 }] }"""

    @Test
    fun thePageFillsItsPlaceAndKnowsWhatLiesOverIt() {
        SystemAppearance.safeArea = Edges(30f, 0f, 20f, 0f)
        draw()
        val books = window.boundsOf("books")
        assertEquals(listOf(0f, 580f), listOf(books.y, books.bottom), "behind the status bar, and not below the bar at the foot")
        assertEquals(Edges(130f, 0f, 68f, 0f), model.inset)
        assertEquals(82f, window.boundsOf("field").y)
        // Between the bar's parts the page is touched, and under them it is not.
        window.scroll(200f, 560f, 0f, 90f)
        draw()
        assertTrue(window.find { it.key == "books" }.single().bounds == books)
        assertEquals(0f, window.boundsOf("books").y)
    }

    @Test
    fun aBoxWithNothingInItIsNotThere() {
        draw()
        val title = window.scene.ops.filterIsInstance<DrawOp.Text>().size
        assertFalse(isThere("shelf.back"))
        model.hasBack = true
        draw()
        assertTrue(isThere("shelf.back"))
        assertTrue(window.scene.ops.filterIsInstance<DrawOp.Text>().size > title)
        assertEquals(48f, window.boundsOf("shelf.back").width, 2f)
    }

    /** What is beside it would jump otherwise, as the key that calls does on a phone with one SIM. */
    @Test
    fun aBoxWithASizeOfItsOwnKeepsItsRoom() {
        host.tryOut(check("""{ "column": [
            { "height": 48, "row": [{ "width": 90, "row": [{ "slot": "shelf.back" }] }, { "slot": "shelf.add", "width": 48 }, { "slot": "shelf.note" }, { "slot": "shelf.search", "weight": 1 }] },
            $headline, { "slot": "shelf.books", "weight": 1 }] }""").skin.manifest.write())
        draw()
        assertFalse(isThere("shelf.back"))
        assertEquals(90f, window.boundsOf("shelf.add").x)
    }

    /** Only what is typed with is left, and a form that the app had open in a part goes on behind it. */
    @Test
    fun overAnOpenKeyboardOnlyTheFieldIsLeft() {
        draw()
        assertTrue(isThere("shelf.add") && isThere("note-form"))
        SystemAppearance.safeArea = Edges(0f, 0f, 260f, 0f)
        SystemAppearance.keyboardHeight = 260f
        draw(400f)
        assertFalse(isThere("shelf.add") || isThere("note-form"))
        assertEquals(Edges(48f, 0f, 0f, 0f), model.inset)
        assertEquals(1, model.notes)
        // With more room the usual arrangement stays.
        draw(560f)
        assertTrue(isThere("shelf.add"))
    }

    @Test
    fun theWordsAreReadOnTheUsersColour() {
        host.tryOut("""{ "format": 1, "app": "shelf", "contract": 1, "id": "test", "name": "Test",
            "tokens": { "colors": { "light": { "window": "#ffffff", "text": "#101010" } } }, "styles": { "books": { "text": "#402020" } } }""")
        draw()
        assertEquals(rgb(0x402020), model.ink)
        model.ground = rgb(0x303030)
        draw()
        assertEquals(Color.White, model.ink)
        val look = themes.worn.look("book")
        for (color in listOf(Color.Black, rgb(0x777777), Color.White, rgb(0xF5D76E))) {
            val filled = look.filled(color)
            assertTrue(filled.fill == color && contrast(filled.text, color) >= SMALL_TEXT, "$color")
        }
    }

    @Test
    fun aSkinOrdersTheContentInColumns() {
        val check = check("""{ "page": "shelf.books", "columns": 2, "top": $headline, "bottom": $bar }""")
        assertEquals(emptyList(), check.issues)
        assertEquals(check.skin.manifest, validator.check(check.skin.manifest.write()).skin.manifest, "written and read again")
        host.tryOut(check.skin.manifest.write())
        draw()
        assertEquals(2, model.columns)
        assertEquals(Edges(60f, 0f, 60f, 0f), model.inset)
        assertTrue("at most 2" in check("""{ "page": "shelf.books", "columns": 3, "top": $headline, "bottom": $bar }""").errors.single().message)
        assertTrue("no columns" in check("""{ "column": [$headline, { "slot": "shelf.search", "columns": 2 }, { "slot": "shelf.back" }, { "slot": "shelf.note" }, { "slot": "shelf.add" }, { "slot": "shelf.books", "weight": 1 }] }""").errors.single().message)
    }

    @Test
    fun aPageThatCannotBeUsedFallsBack() {
        assertEquals(emptyList(), validator.check(ShelfContract.defaultSkin).issues)
        fun messages(root: String) = check(root).also { assertFalse(it.skin.arranges("shelf")) }.errors.joinToString()
        assertTrue("needs a height" in messages("""{ "page": "shelf.books", "top": { "row": [{ "slot": "shelf.title" }] }, "bottom": $bar }"""))
        assertTrue("no part that can scroll" in messages("""{ "column": [{ "page": "shelf.title" }, $bar, { "slot": "shelf.books", "weight": 1 }] }"""))
        // The list would pass behind the button, and behind a line of text at the foot.
        val bare = """{ "height": 60, "pad": [6, 8], "row": [{ "slot": "shelf.back" }, { "slot": "shelf.search", "weight": 1 }, { "slot": "shelf.note" }, { "slot": "shelf.add" }] }"""
        assertTrue("\"shelf.back\" lies over" in messages("""{ "page": "shelf.books", "top": $headline, "bottom": $bare }"""))
        assertTrue("\"shelf.title\" lies over" in messages("""{ "page": "shelf.books", "top": $bar, "bottom": $headline }"""))
        // Upright the page is large enough, and over the keyboard nothing is left of it.
        assertTrue("what a keyboard leaves" in messages("""{ "page": "shelf.books", "top": { "height": 160, "pad": [8, 24], "row": [{ "slot": "shelf.title", "weight": 1 }] }, "bottom": $bar }"""))
    }

    @Test
    fun whatTheAppWritesInAPartCanBeRead() {
        val all = """{ "page": "shelf.books", "top": $headline, "bottom": $bar }"""
        val grey = check(all, """{ "book": { "fill": "#444444", "text": "#ffffff" }, "writer": { "text": "#555555" } }""")
        assertTrue(grey.errors.any { it.path == "styles.writer" && "the fill of \"book\"" in it.message }, "${grey.errors}")
        assertTrue(check(all, """{ "book": { "fill": "none", "text": "#eeeeee" } }""").errors.any { it.path == "styles.book" })
    }

    @Test
    fun trueAndFalseAreValues() {
        val check = check("""{ "page": "shelf.books", "top": $headline, "bottom": $bar }""", """{ "add": { "floats": "yes" } }""")
        assertEquals("styles.add.floats", check.errors.single().path)
    }
}
