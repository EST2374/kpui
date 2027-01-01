package dev.kpui.examples.messenger

import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.ChatFile
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.ChatSound
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.Message
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.Voice
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The C13 check for voice messages, with the Matrix server of [ServerSignInTest]. */
class ServerVoiceTest {
    private val address = checkNotNull(System.getenv("KPUI_MATRIX_URL")) { "KPUI_MATRIX_URL is not set, see ServerSignInTest" }
    private val open = ArrayList<MatrixChats>()
    private val folder: File = Files.createTempDirectory("chats").toFile()

    @AfterTest
    fun close() {
        open.forEach { it.close() }
        folder.deleteRecursively()
    }

    private fun device(vault: MemoryVault, name: String) = MatrixChats(
        FakeChatBackend().dates, Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault()), vault = vault, store = FileChatStore(File(folder, name)),
    ).also { open += it }

    private suspend fun signedIn(name: String, vault: MemoryVault = MemoryVault()): MatrixChats = device(vault, name).also {
        it.signIn(ChatServer("probe.test", address, password = true, browser = false), account(address, name), TEST_PASSWORD)
        it.until("the chats") { state -> state.chatsKnown }
        it.keyed()
    }

    /** Two and a half seconds of a tone that gets louder. */
    private suspend fun spoken(): ChatSound.Recorded {
        val recording = VoiceRecording.from {
            object : Microphone {
                override val rate = 48_000
                private var at = 0

                override fun read(into: ShortArray): Boolean {
                    if (at == rate * 5 / 2) return false
                    for (i in into.indices) into[i] = (sin(at * 0.05) * 20_000 * at++ / (rate * 5 / 2)).toInt().toShort()
                    return true
                }

                override fun close() {}
            }
        }
        while (recording.millis < 2_500) Thread.sleep(5)
        return recording.end()
    }

    private suspend fun MatrixChats.voice(id: String, what: String): Message = chat(id, what) { chat -> chat.messages.any { it.voice != null && it.isOut } }.messages.last { it.voice != null }

    @Test
    fun whatIsSaidArrivesWithItsLengthAndItsLoudness() = runBlocking<Unit> {
        val vault = MemoryVault()
        val anna = signedIn("anna", vault)
        val ben = signedIn("ben")
        val id = anna.meet(ben)
        ben.send(id, NewMessage("Where are you?"))
        val question = anna.message(id, "Where are you?")

        val said = spoken()
        anna.send(id, NewMessage("", voice = said.voice, file = said.file, replyTo = question.id))
        val got = ben.voice(id, "her voice")
        assertEquals(2_500, got.voice!!.millis)
        assertEquals(100, got.voice!!.wave.size)
        assertTrue(got.voice!!.wave.first() < 0.05f && got.voice!!.wave.last() > 0.9f, "${got.voice}")
        assertEquals(question.id, got.replyTo, "an answer is a voice message too")
        assertEquals("" to "Voice message, 0:03", got.text to got.summary)
        assertEquals(ChatFile("Voice message.ogg", ChatFile.Kind.Sound, "audio/ogg", said.file.bytes.size.toLong()), got.file)
        assertContentEquals(said.file.bytes, ben.file(id, got.id))
        assertEquals(got.voice, anna.voice(id, "her own").voice)

        // After a start it still is one, and not a file like any other.
        anna.close()
        val later = device(vault, "anna")
        val kept = later.voice(id, "what was kept")
        assertEquals(got.voice, kept.voice)
        assertEquals(2_500, OpusSound.read(later.file(id, kept.id))?.millis)

        // Passed on, it is one as well.
        val again = ben.again(id, got.id)
        ben.send(id, NewMessage("", voice = got.voice, file = again, forwarded = true))
        val back = later.chat(id, "his") { chat -> chat.messages.any { !it.mine && it.voice != null } }.messages.last { !it.mine }
        assertEquals(got.voice, back.voice)
    }

    /** What Element sends, in a chat that is not encrypted, and what it gets to see of ours there. */
    @Test
    fun otherMessengersSendAndGetTheSame() = runBlocking<Unit> {
        val anna = signedIn("anna")
        val login = call("POST", "v3/login", """{"type":"m.login.password","identifier":{"type":"m.id.user","user":"${account(address, "ben")}"},"password":"$TEST_PASSWORD"}""")
        val token = login.part("access_token")
        val room = call("POST", "v3/createRoom", """{"name":"Party","invite":["${anna.state.value.me.address}"]}""", token).part("room_id")
        anna.accept(anna.until("the invite") { it.invites.isNotEmpty() }.invites.single())
        call(
            "PUT", "v3/rooms/$room/send/m.room.message/1",
            """{"body":"Voice message.ogg","msgtype":"m.audio","url":"mxc://probe.test/none","info":{"duration":61000,"mimetype":"audio/ogg","size":7000},
               "org.matrix.msc1767.text":"Voice message","org.matrix.msc1767.audio":{"duration":61000,"waveform":[0,512,1024]},"org.matrix.msc3245.voice":{}}""",
            token,
        )
        assertEquals(Voice(61_000, listOf(0f, 0.5f, 1f)), anna.voice(room, "his voice").voice)

        val said = spoken()
        anna.send(room, NewMessage("", voice = said.voice, file = said.file))
        anna.chat(room, "her voice") { chat -> chat.messages.any { it.mine && it.voice != null && it.isOut } }
        val seen = call("GET", "v3/rooms/$room/messages?dir=b&limit=5", null, token)
        assertTrue(""""org.matrix.msc3245.voice":{}""" in seen && """"waveform":[""" in seen, seen)
        assertTrue(""""duration":2500""" in seen && "formatted_body" !in seen && "voice:" !in seen, seen)
    }

    private fun String.part(name: String) = Regex("\"$name\"\\s*:\\s*\"([^\"]+)\"").find(this)!!.groupValues[1]

    private fun call(method: String, path: String, body: String?, token: String? = null): String = (URI("$address/_matrix/client/$path").toURL().openConnection() as HttpURLConnection).run {
        requestMethod = method
        token?.let { setRequestProperty("Authorization", "Bearer $it") }
        if (body != null) {
            doOutput = true
            outputStream.use { it.write(body.encodeToByteArray()) }
        }
        check(responseCode == 200) { "$path: $responseCode ${errorStream?.reader()?.readText()}" }
        inputStream.reader().readText()
    }
}
