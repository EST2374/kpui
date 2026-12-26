package dev.kpui.examples.messenger

import dev.kpui.PickedFile
import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.ChatFile
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.Message
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.NewMessage
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.ForwardingSink
import okio.buffer
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The C7 check, with the Matrix server of [ServerSignInTest]: pictures and files that go from one user to another. */
class ServerFilesTest {
    private val address = checkNotNull(System.getenv("KPUI_MATRIX_URL")) { "KPUI_MATRIX_URL is not set, see ServerSignInTest" }
    private val open = ArrayList<MatrixChats>()
    private val folder: File = Files.createTempDirectory("chats").toFile()

    /** What any device here gave the server as a file, and the server took. */
    private val uploads = ConcurrentLinkedQueue<ByteArray>()

    @Volatile
    private var online = true

    /** How long 8 KB of a file take to the server, in milliseconds. */
    @Volatile
    private var slow = 0L

    /** How much of files left through [slow]. */
    @Volatile
    private var left = 0L

    private val videoTool = VideoTool.program

    @AfterTest
    fun close() {
        open.forEach { it.close() }
        folder.deleteRecursively()
        VideoTool.program = videoTool
    }

    private fun device(vault: MemoryVault = MemoryVault(), store: ChatStore = NoChatStore): MatrixChats {
        val engine = OkHttp.create {
            config {
                addInterceptor {
                    if (!online) throw IOException("no network")
                    val request = it.request()
                    val body = request.body?.takeIf { request.url.encodedPath.endsWith("/media/v3/upload") } ?: return@addInterceptor it.proceed(request)
                    // It can be read only once.
                    val buffer = Buffer()
                    val line = object : ForwardingSink(buffer) {
                        override fun write(source: Buffer, byteCount: Long) {
                            if (slow > 0) Thread.sleep(slow * byteCount / 8192)
                            super.write(source, byteCount)
                            left += byteCount
                        }
                    }.buffer()
                    body.writeTo(line)
                    line.flush()
                    val bytes = buffer.readByteArray()
                    it.proceed(request.newBuilder().method(request.method, bytes.toRequestBody(body.contentType())).build())
                        .also { answer -> if (answer.isSuccessful) uploads += bytes }
                }
            }
        }
        return MatrixChats(FakeChatBackend().dates, Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault()), vault = vault, engine = engine, store = store).also { open += it }
    }

    private suspend fun MatrixChats.signedIn(user: String) = also {
        it.signIn(ChatServer("probe.test", address, password = true, browser = false), user, TEST_PASSWORD)
        it.until("the chats") { state -> state.chatsKnown }
        it.keyed()
    }

    private suspend fun MatrixChats.withFile(chat: String, name: String): Message =
        chat(chat, name) { it.messages.any { message -> message.file?.name == name && message.isOut } }.messages.last { it.file?.name == name }

    @Test
    fun picturesAndFilesArriveAndTheServerSeesNothingOfThem() = runBlocking<Unit> {
        val anna = device().signedIn(account(address, "anna"))
        val ben = device().signedIn(account(address, "ben"))
        val id = anna.meet(ben)

        val photo = asFromACamera(redAndBlue(3000, 2000), "48.2082 N 16.3738 E")
        val ready = anna.prepare(PickedFile("garden.jpg", photo.size.toLong(), "image/jpeg") { photo }, original = false)
        assertEquals(1365 to 2048, ready.about.width to ready.about.height)
        anna.send(id, NewMessage("From the garden", file = ready))
        val got = ben.withFile(id, "garden.jpg")
        assertEquals("From the garden", got.text)
        assertEquals(ready.about, got.file)
        assertContentEquals(ready.bytes, ben.file(id, got.id))
        val small = assertNotNull(ben.picture(id, got.id, whole = false, 300, 300))
        assertTrue(small.width in 300..533, "${small.width}")
        assertEquals(1365, ben.picture(id, got.id, whole = true, 300, 300)?.width)
        assertNotNull(anna.picture(id, anna.withFile(id, "garden.jpg").id, whole = false, 300, 300))

        val bytes = Random(3).nextBytes(3_000_000)
        val film = anna.prepare(PickedFile("film.mp4", null, "video/mp4") { bytes }, original = false)
        val list = anna.prepare(PickedFile("list.jpg", photo.size.toLong(), "image/jpeg") { photo }, original = true)
        anna.send(id, NewMessage("", file = film))
        anna.send(id, NewMessage("", file = list))
        val video = ben.withFile(id, "film.mp4")
        assertEquals(ChatFile("film.mp4", ChatFile.Kind.Video, "video/mp4", 3_000_000), video.file)
        assertEquals("", video.text)
        assertContentEquals(bytes, ben.file(id, video.id))
        // Sent as a file, a photo is what it was, its place too.
        val original = ben.withFile(id, "list.jpg")
        assertEquals(ChatFile.Kind.Other, original.file?.kind)
        assertContentEquals(photo, ben.file(id, original.id))

        assertEquals(4, uploads.size, "two for the photo, as it has a small one")
        for (upload in uploads) assertFalse(pictureType(upload) != null || upload.contentEquals(bytes), "the server got it as it is")

        // On to somebody else, where it is encrypted anew.
        val again = ben.again(id, got.id)
        ben.send(id, NewMessage(got.text, file = again, forwarded = true))
        anna.chat(id, "it a second time") { chat -> chat.messages.count { it.file?.name == "garden.jpg" } == 2 }
        assertEquals(6, uploads.size)
    }

    @Test
    fun aVideoArrivesWithoutWhereItWasTaken() = runBlocking<Unit> {
        val anna = device().signedIn(account(address, "anna"))
        val ben = device().signedIn(account(address, "ben"))
        val id = anna.meet(ben)
        val seen = Random(1).nextBytes(50_000)
        fun film() = PickedFile("lake.mp4", null, "video/mp4") { aVideo(seen, Random(2).nextBytes(900)) }

        anna.send(id, NewMessage("", file = anna.prepare(film(), original = false)))
        val got = ben.file(id, ben.withFile(id, "lake.mp4").id)
        assertEquals(emptyList(), SAID.filter { got.indexOf(it.toByteArray()) >= 0 })
        assertTrue(got.indexOf(seen) > 0)

        // As a file it goes as it is, and one that can't be cleaned goes in no other way.
        assertContentEquals(film().read(), anna.prepare(film(), original = true).bytes)
        val cut = PickedFile("cut.mp4", null, "video/mp4") { film().read().let { it.copyOf(it.size - 30) } }
        assertTrue("can still send it as a file" in assertFailsWith<ChatProblem> { anna.prepare(cut, original = false) }.message.orEmpty())
        assertEquals(ChatFile.Kind.Other, anna.prepare(cut, original = true).about.kind)
    }

    @Test
    fun aVideoComesWithItsPicture() = runBlocking<Unit> {
        // Only where there is an ffmpeg, which the desktop needs for it.
        val bytes = filmed("-f", "lavfi", "-i", "testsrc=s=640x360:d=3:r=10", "-c:v", "mpeg4", "-metadata", "location=+48.2082+016.3738/", "lake.mp4") ?: return@runBlocking
        fun film(name: String) = PickedFile(name, null, "video/mp4") { bytes.copyOf() }
        val anna = device().signedIn(account(address, "anna"))
        val ben = device().signedIn(account(address, "ben"))
        val id = anna.meet(ben)

        val ready = anna.prepare(film("lake.mp4"), original = false)
        assertEquals(ChatFile("lake.mp4", ChatFile.Kind.Video, "video/mp4", bytes.size.toLong(), 640, 360, still = true, millis = 3_000), ready.about)
        assertEquals(listOf(640, 360), ready.small?.image?.let { listOf(it.width, it.height) })
        anna.send(id, NewMessage("", file = ready))
        val got = ben.withFile(id, "lake.mp4")
        assertEquals(ready.about, got.file)
        val small = assertNotNull(ben.picture(id, got.id, whole = false, 300, 300))
        assertEquals(listOf(533, 300), listOf(small.width, small.height))
        assertNotNull(anna.picture(id, anna.withFile(id, "lake.mp4").id, whole = false, 300, 300))
        assertEquals(-1, ben.file(id, got.id).indexOf("+48.2082".toByteArray()))
        assertEquals(2, uploads.size, "the video and its picture")
        for (upload in uploads) assertFalse(pictureType(upload) != null || isMp4(upload), "the server got it as it is")

        // It goes on to another chat with its picture, and as a file without one.
        val again = ben.again(id, got.id)
        assertEquals(got.file, again.about)
        assertEquals(listOf(640, 360), again.small?.image?.let { listOf(it.width, it.height) })
        assertEquals(ChatFile("lake.mp4", ChatFile.Kind.Other, "video/mp4", bytes.size.toLong()), anna.prepare(film("lake.mp4"), original = true).about)

        // Without ffmpeg it is a file with a name, and nobody loads it to look for a picture.
        VideoTool.program = null
        val plain = anna.prepare(film("plain.mp4"), original = false)
        assertEquals(ChatFile("plain.mp4", ChatFile.Kind.Video, "video/mp4", bytes.size.toLong()), plain.about)
        anna.send(id, NewMessage("", file = plain))
        val bare = ben.withFile(id, "plain.mp4")
        assertEquals(plain.about, bare.file)
        assertEquals(null, ben.picture(id, bare.id, whole = false, 300, 300))
        assertEquals(null, ben.again(id, bare.id).small)
    }

    @Test
    fun aFileOnItsWayShowsHowFarItIsAndCanBeStopped() = runBlocking<Unit> {
        val anna = device().signedIn(account(address, "anna"))
        val ben = device().signedIn(account(address, "ben"))
        val id = anna.meet(ben)
        suspend fun film(name: String) = anna.prepare(PickedFile(name, null, "video/mp4") { Random(5).nextBytes(12_000_000) }, original = false)
        fun MatrixChats.sending(name: String) = state.value.chats.first { it.id == id }.messages.firstOrNull { it.file?.name == name }

        slow = 2
        val seen = ArrayList<Float>()
        anna.send(id, NewMessage("", file = film("first.mp4")))
        anna.chat(id, "the first film") { chat ->
            val message = chat.messages.firstOrNull { it.file?.name == "first.mp4" }
            message?.progress?.let {
                assertTrue(it <= left / 12e6f, "$it of it, and only $left bytes left")
                if (it != seen.lastOrNull()) seen += it
            }
            message?.isOut == true
        }
        assertTrue(seen.size > 5 && seen == seen.sorted(), "the way there: $seen")
        assertEquals(null, anna.sending("first.mp4")?.progress)

        anna.send(id, NewMessage("", file = film("second.mp4")))
        anna.chat(id, "a part of the second film") { chat -> chat.messages.any { it.file?.name == "second.mp4" && (it.progress ?: 0f) > 0.2f } }
        anna.delete(id, anna.sending("second.mp4")!!.id)
        anna.chat(id, "that it is gone") { chat -> chat.messages.none { it.file?.name == "second.mp4" } }

        // It holds up nothing, and one that waits behind others can be stopped as well.
        anna.send(id, NewMessage("", file = film("third.mp4")))
        anna.send(id, NewMessage("Not this"))
        anna.send(id, NewMessage("But this"))
        val waits = anna.chat(id, "that they wait") { chat -> chat.messages.any { it.text == "But this" } }.messages.first { it.text == "Not this" }
        assertEquals(MessageState.Sending, waits.state)
        anna.delete(id, waits.id)
        ben.message(id, "But this")
        val there = ben.state.value.chats.first { it.id == id }.messages
        assertEquals(listOf("first.mp4", "third.mp4", null), there.map { it.file?.name })
        assertEquals(listOf(true, true), uploads.map { it.size >= 12_000_000 }, "nothing of the stopped one is on the server")
    }

    @Test
    fun aPictureWithoutANetworkWaitsThroughAStart() = runBlocking {
        val name = account(address, "anna")
        val vault = MemoryVault()
        val ben = device().signedIn(account(address, "ben"))
        val before = device(vault, FileChatStore(folder)).signedIn(name)
        val id = before.meet(ben)
        before.send(id, NewMessage("First"))
        ben.message(id, "First")
        online = false
        val picture = redAndBlue(400, 300)
        val ready = before.prepare(PickedFile("lake.jpg", null) { picture }, original = false)
        before.send(id, NewMessage("", file = ready))
        val waits = before.chat(id, "that it waits") { it.messages.last().file != null }.messages.last()
        assertEquals(MessageState.Sending, waits.state)
        assertNotNull(before.picture(id, waits.id, whole = false, 100, 100), "it is shown meanwhile")
        before.close()

        val after = device(vault, FileChatStore(folder))
        val still = after.chat(id, "that it still waits") { chat -> chat.messages.any { it.file?.name == "lake.jpg" } }.messages.last()
        assertNotNull(after.picture(id, still.id, whole = false, 100, 100))
        online = true
        assertContentEquals(ready.bytes, ben.file(id, ben.withFile(id, "lake.jpg").id))
        for (file in File(folder, "files").listFiles()!!) assertEquals(null, pictureType(file.readBytes()), "nobody reads it from the disk")
    }

    @Test
    fun whatIsTooLargeIsSaidBeforeItIsSent() = runBlocking<Unit> {
        val anna = device().signedIn(account(address, "anna"))
        val problem = assertFailsWith<ChatProblem> { anna.prepare(PickedFile("film.mp4", 3_000_000_000, "video/mp4") { error("not read") }, original = false) }
        assertTrue(problem.message.startsWith("film.mp4 is too large. Files can have up to "), problem.message)
        assertEquals("text.jpg can't be shown here. Send it as a file.", assertFailsWith<ChatProblem> { anna.prepare(PickedFile("text.jpg", null) { "no picture".encodeToByteArray() }, original = false) }.message)
    }
}
