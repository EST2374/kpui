package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.*
import dev.kpui.examples.apps.notes.markdown.NoteText
import dev.kpui.examples.platform.JavaFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.awt.Color as AwtColor
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pictures in the notes: pasted, picked, shared to the app, shown, exported and cleared away. */
class NotesPicturesTest {
    private val now = SampleDates.DEC_6_2026_NOON
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.window?.close()
    }

    /** A tall picture, as a screenshot is: blue with a red frame, to see that nothing is cut off. */
    private val png: ByteArray = run {
        val image = BufferedImage(180, 320, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.color = AwtColor.RED
        g.fillRect(0, 0, 180, 320)
        g.color = AwtColor(0x3366CC)
        g.fillRect(12, 12, 156, 296)
        g.dispose()
        ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun picture(name: String = "shot.png", type: String? = "image/png", read: () -> ByteArray = { png }) =
        PickedFile(name, null, type) { read() }

    private fun open(
        store: NoteStore = MemoryNoteStore(listOf(Note("a.md", "# Trip\n\nBefore after", now))),
        platform: NotesPlatform = object : NotesPlatform {},
    ): Pair<HeadlessWindow, NotesModel> {
        val model = NotesModel(store, SettingsStore.inMemory(), SampleDates(), platform, Dispatchers.Unconfined)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { NotesView(model, notesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.openNote(model: NotesModel): NoteDraft {
        model.open(model.notes.first())
        advance(1000)
        return model.draft!!
    }

    private val first = "pictures/note-$now.png"

    @Test
    fun aPastedPictureStandsWhereTheCaretWas() {
        val store = MemoryNoteStore(listOf(Note("a.md", "# Trip\n\nBefore after", now)))
        val (window, model) = open(store)
        val draft = window.openNote(model)
        window.click("block-${draft.blocks[0].id}")
        window.window.keyDown("home", Modifiers.None)
        repeat("Before ".length) { window.window.keyDown("right", Modifiers.None) }
        window.renderFrame()
        window.copiedPicture = picture()
        window.window.keyDown("v", Modifiers(control = true))
        window.advance(100)
        assertEquals(listOf("Before ", "![]($first)", "after"), draft.blocks.map { it.text })
        assertContentEquals(png, store.pictures[first])
        // Writing goes on below it, and the note is saved with it.
        window.renderFrame()
        window.window.textInput("x")
        window.advance(NotesModel.SAVE_DELAY_MILLIS + 100)
        val saved = store.on(Shelf.Notes).getValue("a.md").text
        assertTrue(saved.startsWith("# Trip\n\nBefore \n![]($first)\n"), saved)
        assertTrue("x" in draft.blocks.last().text, draft.blocks.toString())

        repeat(20) { window.advance(50); Thread.sleep(10) }
        File("build/notes").mkdirs()
        File("build/notes/picture-in-the-editor.png").writeBytes(window.renderPng())
        model.readMode(true)
        window.advance(500)
        File("build/notes/picture-to-read.png").writeBytes(window.renderPng())
        model.back()
        window.advance(1000)
        assertTrue(window.shows("Picture"), "the card says that there is one")
    }

    @Test
    fun aPictureTakenOutComesBackWithUndo() {
        val (window, model) = open(MemoryNoteStore(listOf(Note("a.md", "One\n![]($first)\nTwo", now))))
        val draft = window.openNote(model)
        val before = draft.blocks
        assertEquals(3, before.size)
        window.click("remove-${before[1].id}")
        window.advance(200)
        assertEquals(listOf("One", "Two"), draft.blocks.map { it.text })
        assertTrue(window.shows("Picture removed"))
        window.clickText("Undo")
        assertEquals(before, draft.blocks)
    }

    @Test
    fun whatIsTypedWhileAPictureIsReadStays() {
        val (window, model) = open()
        val draft = window.openNote(model)
        val block = draft.blocks[0]
        val place = PicturePlace(block.id, "Before after", 7, 7)
        draft.edit(block.id, "Before all after")
        draft.insertPicture(first, place)
        assertEquals(listOf("Before ", "![]($first)", "all after"), draft.blocks.map { it.text })
        // The text it was meant for is another one by now: at its end.
        val id = draft.blocks[0].id
        draft.edit(id, "New")
        draft.insertPicture("pictures/note-2.png", PicturePlace(id, "Before ", 7, 7))
        assertEquals(listOf("New", "![](pictures/note-2.png)", ""), draft.blocks.take(3).map { it.text })
    }

    @Test
    fun severalPicturesFollowEachOtherAndAnItemStaysWhole() {
        val (window, model) = open(MemoryNoteStore(listOf(Note("a.md", "- [ ] Milk\n- [ ] Bread", now))))
        val draft = window.openNote(model)
        draft.focused = draft.blocks[0].id
        model.addPictures(listOf(picture("a.png"), picture("b.jpeg", type = null)))
        window.advance(100)
        assertEquals(
            "- [ ] Milk\n![]($first)\n![](pictures/note-$now.jpg)\n\n- [ ] Bread",
            draft.body(),
        )
    }

    @Test
    fun aPictureThatCannotBeAddedSaysWhy() {
        val (window, model) = open()
        val draft = window.openNote(model)
        val text = draft.body()
        model.addPictures(listOf(picture("plan.svg", "image/svg+xml")))
        window.advance(100)
        assertTrue(window.shows("The picture was not added"))
        assertTrue(model.pictureProblem!!.startsWith("plan.svg is no picture that notes can show."), model.pictureProblem)
        model.addPictures(listOf(picture { throw IOException("write failed: ENOSPC (No space left on device)") }))
        window.advance(100)
        assertTrue("free space" in model.pictureProblem!!)
        model.addPictures(listOf(PickedFile("big.png", NotesModel.MAX_PICTURE_BYTES + 1, "image/png") { error("not read") }))
        window.advance(100)
        assertTrue("50 MB" in model.pictureProblem!!)
        assertEquals(text, draft.body())
        assertEquals(0, model.adding)
        window.advance(30_000)
        assertNull(model.pictureProblem)
    }

    @Test
    fun sharedPicturesBecomeANoteWithALineToWriteOn() {
        val store = MemoryNoteStore()
        val (window, model) = open(store)
        model.receive(null, "From the hike", listOf(picture(), picture()))
        window.advance(1000)
        val note = store.on(Shelf.Notes).values.single()
        val second = "pictures/note-$now-1.png"
        assertEquals("From the hike\n\n![]($first)\n![]($second)\n", note.text)
        assertEquals(setOf(first, second), store.pictures.keys)
        assertFalse(NoteText.pictureOf(model.draft!!.blocks.last().text) != null, "a line to write on")

        // One that fails leaves the ones before it, and says so.
        model.receive(null, null, listOf(picture(), picture("x.txt", "text/plain")))
        window.advance(1000)
        assertEquals("![](pictures/note-$now-2.png)\n", model.notes.last().text)
        assertTrue(window.shows("The picture was not added"))
    }

    @Test
    fun onlyThePicturesTheAppKeepsAreBlocksAndANoteIsWrittenBackUnchanged() {
        for (body in listOf(
            "![](pictures/note-1.png)", "a\n\n![x](pictures/note-1-2.jpg)\n\nb", "\n![](pictures/note-1.png)\n",
            "```\n![](pictures/note-1.png)\n```\n![](pictures/note-1.png)", "| a |\n| --- |\n| b |\n![](pictures/note-1.png)\n| c",
        )) {
            var id = 0
            assertEquals(body, NoteText.write(NoteText.blocks(body) { id++ }))
        }
        var id = 0
        val blocks = NoteText.blocks("```\n![](pictures/note-1.png)\n```\n![](pictures/note-1.png)") { id++ }
        assertEquals(2, blocks.size, "in a code block it is code")
        for (source in listOf("https://a.b/note-1.png", "pictures/../a.md", "pictures/mine.png", "../pictures/note-1.png")) {
            assertNull(NoteText.pictureOf("![]($source)"), source)
        }
    }

    @Test
    fun aSharedNoteSaysWhereAPictureIsAndAnExportTakesThemAlong() {
        val source = "Look\n![Plan]($first)\n![](pictures/note-9.png)"
        val store = MemoryNoteStore(listOf(Note("a.md", "# Trip\n\n$source", now))).apply { pictures[first] = png }
        val shared = ArrayList<String>()
        val files = LinkedHashMap<String, ByteArray>()
        val platform = object : NotesPlatform {
            override fun share(subject: String, text: String) { shared += text }
            override suspend fun pickExportFolder() = object : NotesFolder {
                override fun write(name: String, text: String) = write(name, text.encodeToByteArray())
                override fun write(name: String, bytes: ByteArray) { files[name] = bytes }
            }
        }
        val (window, model) = open(store, platform)
        model.share(model.notes.single())
        assertEquals("Trip\n\nLook\n[Plan]\n[Picture]", shared.single())
        model.export()
        window.advance(100)
        assertEquals(setOf("note-$now.png", "Trip.md"), files.keys)
        assertContentEquals(png, files["note-$now.png"])
        // The second picture is on another device: its name stays as it was.
        assertEquals("# Trip\n\nLook\n![Plan](note-$now.png)\n![](pictures/note-9.png)", files.getValue("Trip.md").decodeToString())
        assertEquals(ExportResult(1, 1), model.exported)
    }

    @Test
    fun theFolderKeepsPicturesAndClearsAwayTheOnesNoNoteNames() = runBlocking {
        val dir = Files.createTempDirectory("kpui-notes").toFile()
        try {
            val store = FolderNoteStore(JavaFolder(dir))
            val kept = store.addPicture(png, "png", 1000)
            val trashed = store.addPicture(png, "png", 1000)
            val gone = store.addPicture(png, "png", 1000)
            val young = store.addPicture(png, "png", 9000)
            assertEquals(listOf("pictures/note-1000.png", "pictures/note-1000-1.png", "pictures/note-1000-2.png"), listOf(kept, trashed, gone))
            val mine = dir.resolve("pictures/holiday.png").apply { writeBytes(png) }
            store.write(Note("a.md", "![]($kept)", now))
            store.write(Note("b.md", "![]($trashed)", now), Shelf.Trash)
            store.sweepPictures(5000)
            store.flush()
            assertContentEquals(png, store.readPicture(kept))
            assertContentEquals(png, store.readPicture(trashed))
            assertContentEquals(png, store.readPicture(young))
            assertNull(store.readPicture(gone))
            assertTrue(mine.exists(), "a file somebody put there is never the app's")
            assertNull(store.readPicture("pictures/../a.md"))
            assertEquals(1, store.load(Shelf.Notes).size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aPictureGoesADayAfterItsNoteIsDeletedForGood() {
        val old = "pictures/note-${now - 2 * 86_400_000L}.png"
        val store = MemoryNoteStore(emptyList(), listOf(Note("a.md", "![]($old)", now))).apply { pictures[old] = png }
        val (_, model) = open(store)
        assertEquals(setOf(old), store.pictures.keys, "one in the trash keeps it")
        model.emptyTrash()
        assertEquals(emptySet(), store.pictures.keys)
    }
}
