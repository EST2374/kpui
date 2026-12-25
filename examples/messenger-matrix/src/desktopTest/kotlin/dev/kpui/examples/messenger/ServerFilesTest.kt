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

    /** What any device here gave the server as a file. */
    private val uploads = ConcurrentLinkedQueue<ByteArray>()

    @Volatile
    private var online = true

    @AfterTest
    fun close() {
        open.forEach { it.close() }
        folder.deleteRecursively()
    }

    private fun device(vault: MemoryVault = MemoryVault(), store: ChatStore = NoChatStore): MatrixChats {
        val engine = OkHttp.create {
            config {
                addInterceptor {
                    if (!online) throw IOException("no network")
                    val request = it.request()
                    val body = request.body?.takeIf { request.url.encodedPath.endsWith("/media/v3/upload") } ?: return@addInterceptor it.proceed(request)
                    // It can be read only once.
                    val bytes = Buffer().also(body::writeTo).readByteArray()
                    uploads += bytes
                    it.proceed(request.newBuilder().method(request.method, bytes.toRequestBody(body.contentType())).build())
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
