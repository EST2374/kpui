package dev.kpui.desktop

import dev.kpui.Element
import dev.kpui.Kpui
import dev.kpui.Entity
import dev.kpui.PickFilesAnswer
import dev.kpui.PickFilesRequest
import dev.kpui.PickedFile
import dev.kpui.SharedFile
import dev.kpui.ShareFilesRequest
import dev.kpui.View
import dev.kpui.VirtualClock
import dev.kpui.Window
import dev.kpui.div
import dev.kpui.filterNameOf
import dev.kpui.knownExtensionsOf
import dev.kpui.pickFiles
import dev.kpui.shareFiles
import dev.kpui.text
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Asks for files and shares one, as the messenger's composer (C7) will. */
private class FileAsking : Entity() {
    lateinit var window: Window
    var names by state("")
    var bytes by state("")
    var shared by state("")

    fun pick() {
        launch {
            val files = window.pickFiles(types = listOf("image/png"), multiple = true)
            names = files.joinToString { it.name }
            bytes = files.firstOrNull()?.let { it.read().decodeToString() } ?: ""
        }
    }

    fun share() {
        launch {
            window.shareFiles(listOf(SharedFile("note.txt", "text/plain", "hello".encodeToByteArray())), "A note")
            shared = "asked"
        }
    }
}

private class FileAskingView(val model: FileAsking) : View() {
    override fun render(): Element = div {
        text("Picked: ${model.names}")
        text("Read: ${model.bytes}")
        text("Shared: ${model.shared}")
    }
}

@OptIn(dev.kpui.InternalKpuiApi::class)
class FilesTest {
    @AfterTest
    fun reset() {
        Kpui.hostDispatcher = null
    }

    private fun window(model: FileAsking) =
        HeadlessWindow(240, 120, clock = VirtualClock()) { FileAskingView(model) }.also { model.window = it.window }

    @Test
    fun droppedFilesCanBeReadAndFoldersAreOnlyPaths() = runBlocking {
        val folder = Files.createTempDirectory("kpui-drop").toFile()
        try {
            val note = File(folder, "note.txt").apply { writeText("hello") }
            File(folder, "inside").mkdir()
            val files = droppedFiles(listOf(note.path, File(folder, "inside").path, File(folder, "gone").path))
            assertEquals(listOf("note.txt"), files.map { it.name })
            assertEquals(5L, files[0].size)
            assertEquals("hello", files[0].read().decodeToString())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun pickingAnswersWithTheFilesTheHostAnswered() {
        val model = FileAsking()
        val window = window(model)
        val answer = PickFilesAnswer(
            listOf(
                PickedFile("note.txt", 5, "text/plain") { "hello".encodeToByteArray() },
                PickedFile("picture.png", null, null) { ByteArray(3) },
            ),
        )
        window.answerRequests = { if (it is PickFilesRequest) answer else it.fallback }
        try {
            model.pick()
            window.advance(0)
            assertTrue(window.shows("Picked: note.txt, picture.png"))
            assertTrue(window.shows("Read: hello"))
            assertEquals(PickFilesRequest(listOf("image/png"), multiple = true).toString(), window.requests.single().toString())
        } finally {
            window.dispose()
        }
    }

    @Test
    fun withoutAnAnswerOfItsOwnTheWindowAnswersWithNothing() {
        val model = FileAsking()
        val window = window(model)
        try {
            model.pick()
            window.advance(0)
            assertTrue(window.shows("Picked: "))
            assertTrue(window.shows("Read: "))
            // Even unanswered, the request is the one the app asked, with its types and multiple.
            assertEquals(PickFilesRequest(listOf("image/png"), multiple = true).toString(), window.requests.single().toString())
        } finally {
            window.dispose()
        }
    }

    @Test
    fun sharingHandsTheFilesToTheHostAndAsksTheirBytesOnlyThen() {
        val model = FileAsking()
        val window = window(model)
        val shared = ArrayList<SharedFile>()
        var subject: String? = null
        window.answerRequests = { request ->
            if (request is ShareFilesRequest) {
                shared += request.files
                subject = request.subject
                Unit
            } else request.fallback
        }
        try {
            model.share()
            window.advance(0)
            assertTrue(window.shows("Shared: asked"))
            assertEquals("note.txt", shared.single().name)
            assertEquals("text/plain", shared.single().type)
            assertEquals("hello", kotlinx.coroutines.runBlocking { shared.single().read() }.decodeToString())
            assertEquals("A note", subject)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun anOpenPickWaitsAndTheNextWaitsForIt() {
        val model = FileAsking()
        val window = window(model)
        window.answerRequests = null
        try {
            model.pick()
            window.advance(0)
            assertTrue(window.shows("Picked: "))
            val open = window.openRequests.single()
            assertTrue(open is PickFilesRequest)
            window.answer(open, PickFilesAnswer(listOf(PickedFile("a.txt", 1, null) { "A".encodeToByteArray() })))
            assertTrue(window.shows("Picked: a.txt"))
            assertTrue(window.shows("Read: A"))
            // Sharing waits for the pick to be done, as one question follows the other.
            model.share()
            window.advance(0)
            assertEquals(1, window.openRequests.size)
            window.answer(window.openRequests.single(), Unit)
            assertTrue(window.shows("Shared: asked"))
            assertTrue(window.openRequests.isEmpty())
        } finally {
            window.dispose()
        }
    }

    @Test
    fun theDialogFiltersTranslateTheTypes() {
        assertTrue("png" in knownExtensionsOf("image/*"))
        assertTrue("pdf" in knownExtensionsOf("application/pdf"))
        assertTrue(knownExtensionsOf("application/x-unknown").isEmpty())
        assertEquals("Images", filterNameOf("image/*"))
        assertEquals("PDF", filterNameOf("application/pdf"))
    }

    @Test
    fun aChooserOfOneFileAnswersTheFileItHolds() {
        // Swing keeps a single choice in selectedFile and leaves selectedFiles empty.
        val single = javax.swing.JFileChooser().apply { selectedFile = java.io.File("/tmp/one.txt") }
        assertEquals(listOf("one.txt"), chosenFiles(single).map { it.name })
        val several = javax.swing.JFileChooser().apply {
            isMultiSelectionEnabled = true
            selectedFiles = arrayOf(java.io.File("/tmp/a.txt"), java.io.File("/tmp/b.txt"))
        }
        assertEquals(listOf("a.txt", "b.txt"), chosenFiles(several).map { it.name })
    }

    @Test
    fun aShareOfNothingIsRefused() {
        kotlin.test.assertFailsWith<IllegalArgumentException> { ShareFilesRequest(emptyList()) }
    }
}
