package dev.kpui.skin

import dev.kpui.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Skins that bring pictures: what may be in them, what is measured on them, how they are shown and where they are kept. */
class PicturesTest {
    private fun picture(width: Int = 48, height: Int = 48, kind: String = "png", argb: (x: Int, y: Int) -> Long): ByteArray {
        val image = BufferedImage(width, height, if (kind == "png") BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, argb(x, y).toInt())
        return ByteArrayOutputStream().also { ImageIO.write(image, kind, it) }.toByteArray()
    }

    private val dark = picture { x, y -> if ((x + y) % 7 == 0) 0xFF3A2A1C else 0xFF402E20 }
    private val sign = picture { x, y -> if (x in 12..35 && y in 12..35) 0xFF00FF00 else 0 }

    private val styles = """"styles": { "sheet": { "fill": "#402e20", "image": "wood.png" }, "name": { "text": "#ffffff" }, "status": { "text": "#ffffff" }, "tool": { "text": "#ffffff" } }"""
    private val sheet = """{ "column": [
        { "image": "wood.png", "fit": "contain", "height": 40 },
        { "slot": "call.name" }, { "slot": "call.status" }, { "slot": "call.mute" }, { "space": 1 },
        { "row": [{ "slot": "call.decline", "weight": 1 }, { "slot": "call.accept", "weight": 1 }], "gap": 24 }
    ], "style": "sheet", "pad": 24 }"""
    private val wood = skin()

    private fun skin(styles: String = this.styles, root: String = sheet, tokens: String = "") =
        manifest("""$styles, ${if (tokens.isEmpty()) "" else "$tokens, "}${arranged(root)}""")

    private fun check(manifest: String = wood, vararg files: Pair<String, ByteArray>): SkinCheck {
        var check: SkinCheck? = null
        kpuiTest { clock ->
            val host = SkinHost(CallContract)
            var given = false
            host.follow({ if (given) null else SkinPackage(manifest, files.toMap()).also { given = true } }) { check = it }
            clock.awaitBackground()
            host.release()
        }
        return assertNotNull(check)
    }

    private fun errors(manifest: String = wood, vararg files: Pair<String, ByteArray>) = check(manifest, *files).errors.map { it.toString() }

    // ---- what the validator says ----------------------------------------------------------

    @Test
    fun aSkinWithItsPicturesIsClean() {
        val check = check(files = arrayOf("wood.png" to dark))
        assertEquals(emptyList(), check.issues)
        assertEquals(setOf("wood.png"), check.skin.manifest.pictures)
        val written = check.skin.manifest.write()
        assertEquals(check.skin.manifest, check(written, "wood.png" to dark).skin.manifest, "written and read again")
        for (kind in listOf("jpg", "png")) assertTrue(check(wood.replace("wood.png", "wood.$kind"), "wood.$kind" to picture(kind = kind) { _, _ -> 0xFF402E20 }).isClean, kind)
    }

    @Test
    fun aPictureThatIsNotThereIsMissed() {
        assertTrue(errors().all { "a skin with pictures is a ZIP file" in it } && errors().size == 2)
        assertTrue(errors(files = arrayOf("a.png" to dark)).all { it.endsWith("there is no picture \"wood.png\"; there are a.png") })
        assertEquals("note at assets/more.png: nothing shows this picture", check(files = arrayOf("wood.png" to dark, "more.png" to dark)).issues.single().toString())
        for (name in listOf("../wood.png", "https://example.com/a.png", "/etc/wood.png", "wood", "wood.svg", "a/b.png")) {
            assertTrue(errors(wood.replace("wood.png", name)).all { "the name of a picture" in it }, name)
        }
    }

    @Test
    fun aPictureNeedsASolidGroundBelowIt() {
        for (fill in listOf("", """"fill": "none", """)) {
            val found = errors(skin(styles.replace(""""fill": "#402e20", """, fill)), "wood.png" to dark)
            assertTrue("error at styles.sheet.image: a picture needs a solid fill below it, in the same style" in found, found.joinToString("\n"))
        }
        assertTrue(errors(skin(root = sheet.replace(""""height": 40""", """"width": 40""")), "wood.png" to dark).single().endsWith("a picture needs a weight or a height here"))
        assertTrue(errors(skin("""$styles, "version": 1""".replace(""""image": "wood.png" }""", """"image": "wood.png", "fit": "tile" }""")), "wood.png" to dark).any { "one of cover, contain, stretch is expected" in it })
    }

    @Test
    fun aTextHasToBeReadWhereThePictureIsWorstForIt() {
        fun faults(picture: ByteArray) = errors(files = arrayOf("wood.png" to picture))
        assertEquals(emptyList(), faults(dark))
        // One bright corner is enough, and so are fine stripes whose mean is as dark as the rest.
        assertTrue(faults(picture { x, y -> if (x < 8 && y < 8) 0xFFF0F0F0 else 0xFF402E20 }).any { it.startsWith("error at styles.name: text on what is behind \"call.name\"") })
        assertTrue(faults(picture { x, _ -> if (x % 4 == 0) 0xFFFFFFFF else 0xFF000000 }).isNotEmpty())
        assertTrue(faults(picture { x, _ -> if (x % 4 == 0) 0xFF503E30 else 0xFF402E20 }).isEmpty())
        // Where it is clear, the fill shows.
        assertTrue(faults(picture { _, _ -> 0 }).isEmpty())
        assertTrue(faults(picture { x, y -> if ((x + y) % 2 == 0) 0xFFFFFFFF else 0 }).isNotEmpty())
        // What covers it has a ground of its own.
        val covered = skin(styles.replace("\"name\": {", "\"card\": { \"fill\": \"#202020\" }, \"name\": {"), sheet.replace("""{ "slot": "call.name" }, { "slot": "call.status" }, { "slot": "call.mute" }""", """{ "column": [{ "slot": "call.name" }, { "slot": "call.status" }, { "slot": "call.mute" }], "style": "card" }"""))
        assertEquals(emptyList(), errors(covered, "wood.png" to picture { _, _ -> 0xFFF0F0F0 }))
    }

    @Test
    fun aFileThatIsNoPictureOrTooLargeIsNotDecoded() {
        fun fault(bytes: ByteArray, name: String = "wood.png") = check(wood.replace("wood.png", name), name to bytes).errors.single().message
        assertEquals("no PNG, JPEG or WebP picture that stands still", fault("<svg/>".encodeToByteArray()))
        // Ten bytes that claim four billion pixels.
        val head = dark.copyOf().also { for (i in listOf(16, 17, 20, 21)) it[i] = 0x7F }
        assertTrue("at most 2048 × 2048 are allowed" in fault(head))
        assertEquals("cannot be read", fault(dark.copyOf(33)))
        assertEquals("cannot be read", fault(dark.copyOf().also { it[19] = 47 }), "another size than it says")
        val large = picture(2048, 2048, "jpg") { _, _ -> 0xFF402E20 }
        assertTrue("8 million are allowed" in errors(wood, "wood.png" to large, "b.png" to large).single())
        // All else of the skin is used, and its fill is there for the picture.
        assertTrue("incoming" in check(files = arrayOf("wood.png" to head)).skin.manifest.screens)
    }

    @Test
    fun aPictureGivesAnIconItsShape() {
        fun icon(picture: ByteArray) = check(skin(tokens = """"tokens": { "icons": { "call.mute": "mute.png" } }"""), "wood.png" to dark, "mute.png" to picture)
        val clean = icon(sign)
        assertEquals(emptyList(), clean.issues)
        assertTrue("no clear parts" in icon(dark).errors.single().message)
        assertTrue("next to nothing" in icon(picture { _, _ -> 0 }).errors.single().message)
        val drawn = draw(clean.skin).filterIsInstance<DrawOp.Picture>()
        assertEquals(listOf(Color.White), drawn.mapNotNull { it.tint })
    }

    // ---- what is drawn --------------------------------------------------------------------

    private val app = Themes(Theme.light(), Theme.dark(), ThemeMode.Light)

    private fun draw(skin: ResolvedSkin): List<DrawOp> {
        val host = SkinHost(CallContract)
        val themes = SkinThemes(host, app)
        val window = Window(Nowhere, object : View() {
            override fun render() = surface(app) { col(); skinPicture(CallContract.incoming, themes.of(skin), 1f) { flex1() } }
        })
        repeat(2) { window.draw(360f, 640f) }
        return window.scene.ops.also { window.dispose() }
    }

    @Test
    fun aPictureLiesOnItsFillAndUnderWhatIsInTheBox() {
        val skin = check(files = arrayOf("wood.png" to dark)).skin
        val ops = draw(skin)
        val images = ops.withIndex().filter { it.value is DrawOp.Picture }
        assertEquals(2, images.size, "the ground, and the one that is there to be seen")
        val ground = images[0].value as DrawOp.Picture
        assertEquals(Rect(0f, 0f, 360f, 640f), ground.bounds)
        val fill = ops.indexOfFirst { it is DrawOp.Quad && it.bounds == ground.bounds && it.fill == rgb(0x402E20) }
        assertTrue(fill in 0 until images[0].index && images[0].index < ops.indexOfFirst { it is DrawOp.Text })
        assertEquals(Rect(160f, 24f, 40f, 40f), (images[1].value as DrawOp.Picture).bounds, "as large as it fits")
        // While it is not loaded the fill is there, and all else is where it was.
        val bare = SkinValidator(CallContract).check(wood, emptyMap(), names = null)
        assertTrue(bare.isClean)
        assertEquals(ops.filter { it !is DrawOp.Picture }.size, draw(bare.skin).size)
    }

    @Test
    fun aColourOfTheUsersGoesBeforeThePicture() {
        val look = check(files = arrayOf("wood.png" to dark)).skin.wear(app.light).look("sheet")
        assertNotNull(look.picture)
        assertNull(look.filled(rgb(0xFFE08A)).picture)
    }

    // ---- kept -----------------------------------------------------------------------------

    private class Shelf : SkinFiles {
        val files = LinkedHashMap<String, ByteArray>()
        var fails = false
        override suspend fun list() = files.keys.toList()
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, bytes: ByteArray) { if (fails) throw IOException("full"); files[name] = bytes }
        override suspend fun delete(name: String) { files.remove(name) }
    }

    private val settings = SettingsStore.inMemory()
    private val shelf = Shelf()

    private fun host(store: SkinFiles? = shelf) = SkinHost(CallContract, settings = settings, store = store) { "The disk is full." }

    private fun file(manifest: String = wood, picture: ByteArray = dark) =
        zip(Zipped("manifest.json", manifest), Zipped("assets/wood.png", picture)).let { PickedFile("wood.zip", it.size.toLong()) { it } }

    @Test
    fun itIsKeptWithItsPicturesAndWornAgainAfterTheNextStart() = kpuiTest { clock ->
        val host = host()
        host.offer(file())
        clock.awaitBackground()
        assertTrue(shelf.files.isEmpty(), "only looked at")
        host.add()
        clock.awaitBackground()
        assertFalse(host.isOpen)
        assertEquals(setOf("wood.png"), host.current.pictures.keys, "at once")
        assertEquals(setOf("test.zip"), shelf.files.keys)

        val next = host()
        assertEquals("test", next.current.id)
        assertTrue(next.current.pictures.isEmpty() && "incoming" in next.current.manifest.screens, "its colours and its arrangement are there before its pictures")
        clock.awaitBackground()
        assertEquals(setOf("wood.png"), next.current.pictures.keys)
        assertSame(next.current, next.current)

        // Not worn, it takes no room in the memory but while its picture is shown among the others.
        next.choose(next.skins.first())
        next.open()
        next.close()
        clock.awaitBackground()
        assertTrue(next.own.single().pictures.isEmpty())
        next.open()
        clock.awaitBackground()
        assertEquals(1, next.own.single().pictures.size)
        next.choose(next.own.single())
        next.close()
        clock.awaitBackground()
        assertEquals(1, next.current.pictures.size)
    }

    @Test
    fun itsFileGoesWhenItCannotBeBroughtBackAnyMore() = kpuiTest { clock ->
        val host = host()
        host.offer(file())
        clock.awaitBackground()
        host.add()
        clock.awaitBackground()
        host.open()
        host.remove(host.current)
        clock.awaitBackground()
        assertEquals(1, shelf.files.size)
        host.undoRemove()
        assertEquals(1, host.current.pictures.size)
        host.remove(host.current)
        host.close()
        clock.awaitBackground()
        assertTrue(shelf.files.isEmpty())
        // One whose file is gone is still a skin.
        host.offer(file())
        clock.awaitBackground()
        host.add()
        clock.awaitBackground()
        shelf.files.clear()
        val next = host()
        next.current
        clock.awaitBackground()
        assertEquals("test", next.current.id)
        shelf.files["test.zip"] = byteArrayOf(1, 2, 3)
        val last = host()
        last.current
        clock.awaitBackground()
        assertEquals("test", last.current.id)
    }

    @Test
    fun whatCannotBeKeptIsSaid() = kpuiTest { clock ->
        shelf.fails = true
        val host = host()
        host.offer(file())
        clock.awaitBackground()
        host.add()
        clock.awaitBackground()
        assertEquals("Test could not be kept. The disk is full.", host.problem)
        assertTrue(host.own.isEmpty() && host.current.isDefault && host.isOpen)
        val without = host(store = null)
        without.offer(file())
        clock.awaitBackground()
        assertEquals("Test has pictures, and there is no place to keep them here.", without.problem)
        // A ZIP file with nothing but the manifest in it needs none.
        without.offer(zip(Zipped("manifest.json", manifest())).let { PickedFile("plain.zip", null) { it } })
        clock.awaitBackground()
        without.add()
        assertEquals("test", without.current.id)
        assertTrue(shelf.files.isEmpty())
    }

    @Test
    fun aFileThatIsMadeToDoHarmIsAnsweredAsAnyOtherThatIsNoSkin() = kpuiTest { clock ->
        val host = host()
        fun offer(bytes: ByteArray) { host.offer(PickedFile("evil.zip", null) { bytes }); clock.awaitBackground(); host.add(); clock.awaitBackground() }
        offer(zip(Zipped("manifest.json", wood), Zipped("../../settings", "x")))
        assertTrue(assertNotNull(host.offer).check.isRefused)
        assertEquals("a name in it leads out of it: \"../../settings\"", host.offer!!.check.errors.single().message)
        offer(file(picture = "no picture".encodeToByteArray()).let { runBlocking { it.read() } })
        assertEquals("assets/wood.png", host.offer!!.check.errors.single().path)
        offer(ByteArray(SkinPackage.MAX_BYTES + 1).also { zip(Zipped("a", "")).copyInto(it) })
        assertEquals("evil.zip is too large for a skin.", host.problem)
        offer(ByteArray(300_000))
        assertEquals("evil.zip is too large for a skin.", host.problem)
        assertTrue(host.own.isEmpty() && shelf.files.isEmpty() && host.current.isDefault)
    }

    private fun <T> runBlocking(block: suspend () -> T): T = kotlinx.coroutines.runBlocking { block() }
}
