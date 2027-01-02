package dev.kpui.skin

import dev.kpui.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A made-up app that lies on the user's wallpaper, with parts it orders by numbers. */
object DeskContract : SkinContract("desk", version = 1, DESK) {
    override val wallpaper: LinearGradient get() = linearGradient(160f, rgb(0x102030), rgb(0x302040))

    val icons = area("desk.icons", role = "icons", label = "Icons", room = Size(200f, 120f), upright = 300f, inside = mapOf("name" to null), mostColumns = 2) { _, _ -> div { id("icons-picture"); size(10.px) } }
    val marks = area("desk.marks", role = "marks", label = "Marks", room = Size(40f, 20f), collapses = true)
    val strip = area("desk.strip", role = "strip", label = "Strip", room = Size(64f, 64f), collapses = true) { _, _ -> text("strip-picture") }
    val open = action("desk.open", role = "open", label = "Open", sign = "^", word = SlotWord("Open everything", "openWord", lines = 2))
    val close = action("desk.close", role = "open", label = "Close", sign = "x")
    val desk = screen("desk", slots, behind = "ground")
}

private const val DESK = """{
  "format": 1, "app": "desk", "contract": 1, "id": "default", "name": "kpui",
  "styles": {
    "ground": { "fill": "none" }, "icons": { "text": "ink" }, "name": { "text": "inkMuted", "size": 12 }, "marks": { "text": "ink" },
    "strip": { "fill": "#ffffff", "alpha": [0.2, 0.4], "text": "ink", "radius": 20 }, "open": { "text": "ink", "size": 20 }, "openWord": { "size": 10 },
    "plate": { "fill": "veil", "alpha": 0.5, "radius": 10 }
  },
  "screens": { "desk": [
    { "root": { "pad": [12, 0], "column": [
      { "slot": "desk.icons", "weight": 1 }, { "slot": "desk.marks" },
      { "height": 72, "style": "plate", "pad": [4, 8], "gap": 4, "row": [{ "slot": "desk.open", "weight": 1 }, { "slot": "desk.close", "weight": 1 }] },
      { "pad": [8, 16, 0, 16], "column": [{ "slot": "desk.strip" }] }
    ] } },
    { "when": "wide", "root": { "row": [
      { "weight": 1, "column": [{ "slot": "desk.icons", "weight": 1 }, { "slot": "desk.marks" }] },
      { "width": 72, "column": [{ "slot": "desk.strip", "weight": 1 }, { "slot": "desk.open", "height": 64 }, { "slot": "desk.close" }] }
    ] } }
  ] }
}"""

/** Screens on a picture that the skin does not know, and what is known of their parts before they are laid out. */
class WallpaperTest {
    private class DeskModel : Entity() {
        var paper by state(Color.Black)
        var hasStrip by state(true)
        var hasMarks by state(true)
        var room by state(Size(360f, 640f))
        val boxes = HashMap<String, Rect?>()
        var ink = Color.Transparent
    }

    private val model = DeskModel()
    private val host = SkinHost(DeskContract)
    private val themes = SkinThemes(host, Themes(Theme.dark(), Theme.dark(), ThemeMode.Dark), Themes(Theme.light(), Theme.dark(), ThemeMode.Light))
    private val desk = DeskContract.desk.bind {
        with(DeskContract) {
            for (slot in listOf(icons, marks, strip)) slot draws { look ->
                model.boxes[slot.id] = look.box
                if (slot == icons) model.ink = look.text
                div { id(slot.id.substringAfter('.')); flex1(); onClick { } }
            }
            marks isAsHighAs { 24f }
            marks isThereWhen { model.hasMarks }
            strip isAsHighAs { 90f }
            strip isThereWhen { model.hasStrip }
            open does {}
            close does {}
        }
    }

    private val window = Window(Nowhere, object : View() {
        override fun render(): Element = surface(themes) { col(); skinned(desk, themes.worn, ground = model.paper, room = model.room) }
    })

    private fun draw(size: Size = Size(360f, 640f)) {
        model.room = size
        repeat(3) { window.draw(size.width, size.height) }
    }

    @AfterTest
    fun end() = window.dispose()

    private val validator = SkinValidator(DeskContract)

    private fun manifest(styles: String = "{}", screens: String = "{}", tokens: String = "{}") =
        """{ "format": 1, "app": "desk", "contract": 1, "id": "test", "name": "Test", "tokens": $tokens, "styles": $styles, "screens": $screens }"""

    private val covered = """{ "ground": { "fill": "window" }, "icons": { "text": "text" }, "name": { "text": "text" }, "marks": { "text": "accent" }, "strip": { "fill": "surface", "text": "text" }, "open": { "text": "text" } }"""

    @Test
    fun theInkGoesByTheWallpaper() {
        assertEquals(emptyList(), validator.check(DeskContract.defaultSkin).issues)
        draw()
        assertEquals(Color.White, model.ink)
        val onDark = themes.worn.over(rgb(0x202020))
        assertEquals(0.2f, onDark.look("strip").fill!!.alpha / 255f, 0.01f)
        assertEquals(Color.Black.withAlpha(0.5f), onDark.look("plate").fill)
        model.paper = rgb(0xF0F0F0)
        draw()
        assertTrue(contrast(model.ink, model.paper) > 10f)
        val onLight = themes.worn.over(model.paper)
        assertEquals(0.4f, onLight.look("strip").fill!!.alpha / 255f, 0.01f)
        assertEquals(Color.White.withAlpha(0.5f), onLight.look("plate").fill)
        assertTrue(onLight === themes.worn.over(model.paper) && onLight.over(Color.Black) === onDark, "made once")
    }

    @Test
    fun aSkinMayCoverTheWallpaper() {
        val tokens = """{ "colors": { "light": { "window": "#ffffff", "text": "#202020" }, "dark": { "window": "#101010", "text": "#e0e0e0" } } }"""
        val check = validator.check(manifest(covered, tokens = tokens))
        assertEquals(emptyList(), check.issues)
        host.tryOut(check.skin.manifest.write())
        draw()
        // The app's own look is dark here at all times, and a skin has the colours of the phone's mode.
        assertEquals(rgb(0x202020), model.ink)
        assertTrue("contrast" in validator.check(manifest(covered.replace("\"icons\": { \"text\": \"text\" }", "\"icons\": { \"text\": \"#e0e0e0\" }"), tokens = tokens)).errors.first().message)
    }

    /** A word in a colour of the skin's own cannot be measured on a picture, so the engine sees to it as it draws. */
    @Test
    fun aColourThatCannotBeReadOnThisWallpaperIsReplaced() {
        val check = validator.check(manifest("""{ "icons": { "text": "#ffe08a" } }"""))
        assertEquals(emptyList(), check.issues)
        host.tryOut(check.skin.manifest.write())
        draw()
        assertEquals(rgb(0xFFE08A), model.ink)
        model.paper = Color.White
        draw()
        assertTrue(contrast(model.ink, Color.White) >= SMALL_TEXT)
    }

    @Test
    fun aFillMayLetTheWallpaperThrough() {
        val check = validator.check(manifest("""{ "strip": { "fill": "#204060", "alpha": [0.3, 0.6] }, "open": { "alpha": 2 }, "icons": { "alpha": [0.1, 0.2, 0.3] } }"""))
        assertEquals(listOf("styles.icons.alpha", "styles.open.alpha"), check.errors.map { it.path }.sorted())
        val skin = check.skin.wear(Theme.dark())
        assertEquals(0.3f, skin.look("strip").fill!!.alpha / 255f, 0.01f)
        val solid = validator.check(manifest("""{ "strip": { "fill": "#204060" } }""")).skin.wear(Theme.dark())
        assertEquals(rgb(0x204060), solid.look("strip").fill, "a fill of its own does not take over how strong the app's was")
        assertEquals(check.skin.manifest, validator.check(check.skin.manifest.write()).skin.manifest, "written and read again")
        // Nothing is behind the windows of other apps.
        val elsewhere = SkinValidator(ShelfContract).check("""{ "format": 1, "app": "shelf", "contract": 1, "id": "test", "name": "Test", "styles": { "add": { "alpha": 0.5 }, "book": { "text": "ink" } } }""")
        assertEquals(listOf("styles.add.alpha", "styles.book.text"), elsewhere.issues.map { it.path }.sorted())
    }

    /** What is worked out before the layout is what the layout comes to, in every kind of arrangement. */
    @Test
    fun theBoxesAreKnownBeforeAnythingIsLaidOut() {
        fun compare(what: String) {
            for (id in listOf("icons", "marks", "strip")) {
                val told = desk.boxOf(DeskContract.slots.first { it.id == "desk.$id" }, themes.worn, model.room, SizeRule.Wide.takeIf { model.room.width > model.room.height })
                if (id == "strip" && !model.hasStrip || id == "marks" && !model.hasMarks) { assertNull(told, "$id, $what"); continue }
                val real = window.boundsOf(id)
                assertEquals(told, model.boxes["desk.$id"], what)
                for ((a, b) in listOf(real.x to told!!.x, real.y to told.y, real.width to told.width, real.height to told.height)) assertEquals(a, b, 0.6f, "$id, $what: $real and $told")
            }
        }
        val grid = """{ "desk": [{ "root": { "pad": [6, 10, 20, 30], "gap": 7, "column": [
            { "height": 100, "gap": 5, "pad": 4, "grid": [["desk.open", "desk.strip", "desk.strip"], ["desk.close", "desk.strip", "desk.strip"]] },
            { "row": [{ "space": 1 }, { "slot": "desk.marks", "width": 77 }, { "space": 2 }] },
            { "weight": 1, "gap": 3, "row": [{ "space": 1 }, { "slot": "desk.icons", "weight": 5 }] }
        ] } }] }"""
        for (skin in listOf(null, manifest(screens = grid))) {
            if (skin != null) host.tryOut(skin)
            for (size in listOf(Size(360f, 640f), Size(412f, 860f), Size(780f, 360f))) for (strip in listOf(true, false)) for (marks in listOf(true, false)) {
                model.hasStrip = strip
                model.hasMarks = marks
                draw(size)
                compare("${host.current.name} $size $strip $marks")
            }
        }
    }

    @Test
    fun aPartMayNeedMoreHeightUpright() {
        fun high(height: Int) = validator.check(manifest(screens = """{ "desk": [{ "root": { "column": [
            { "slot": "desk.icons", "height": $height }, { "slot": "desk.marks" }, { "slot": "desk.open", "height": 64 }, { "slot": "desk.close" }, { "slot": "desk.strip" }, { "space": 1 }] } }] }"""))
        assertTrue("needs 200 × 300" in high(200).errors.first().message, "${high(200).issues}")
        assertEquals(emptyList(), high(310).errors)
    }

    /** The icons of the buttons stay in a line, whether their words take one line or two. */
    @Test
    fun aWordOfTwoLinesNeedsTheRoomForBoth() {
        fun narrow(height: Int) = validator.check(manifest(screens = """{ "desk": [{ "root": { "column": [
            { "slot": "desk.icons", "weight": 1 }, { "slot": "desk.marks" }, { "row": [{ "slot": "desk.open", "width": 80, "height": $height }, { "slot": "desk.close" }] }, { "slot": "desk.strip" }] } }] }"""))
        assertTrue("larger than" in narrow(46).errors.first().message, "${narrow(46).issues}")
        assertEquals(emptyList(), narrow(58).errors)
    }

    /** A picture shows what comes and goes only if the app has something to stand for it. */
    @Test
    fun aPictureHasTheStripInIt() {
        val picture = Window(Nowhere, object : View() {
            override fun render(): Element = surface(themes) { col(); skinPicture(DeskContract.desk, themes.worn, 0.5f) }
        })
        picture.draw(180f, 320f)
        assertTrue(picture.find { it.text == "strip-picture" }.isNotEmpty())
        picture.dispose()
    }
}
