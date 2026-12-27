package dev.kpui.examples.messenger

import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.events.m.RelatesTo
import de.connect2x.trixnity.core.model.events.m.room.AudioInfo
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent.FileBased.Audio
import de.connect2x.trixnity.core.serialization.createMatrixEventJson
import dev.kpui.Kpui
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.Voice
import dev.kpui.examples.apps.messages.VoiceListener
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Voice messages: Opus and back, the recording, the playing, and how they look to other messengers. */
class VoiceTest {
    /** A tone of [hertz] that is so loud, for [millis]. */
    private fun tone(rate: Int, millis: Int, hertz: Int = 440, loud: Float = 0.5f) =
        ShortArray(rate / 1_000 * millis) { (sin(2 * PI * hertz * it / rate) * loud * 32_767).toInt().toShort() }

    private fun written(rate: Int, samples: ShortArray): OpusSound {
        val opus = OpusWriter(rate)
        for (at in 0 until samples.size - opus.frame + 1 step opus.frame) opus.add(samples.copyOfRange(at, at + opus.frame))
        return opus.end()
    }

    private fun OpusSound.heard(from: Long = 0): ShortArray {
        val reader = Reader(from)
        val part = ShortArray(OpusSound.MOST_IN_PACKET)
        val all = ArrayList<Short>()
        while (true) {
            val count = reader.read(part)
            if (count == 0) return all.toShortArray()
            for (i in 0 until count) all += part[i]
        }
    }

    /** How high a tone is, by how often it goes up through nothing. */
    private fun ShortArray.hertz(): Int = ((1 until size).count { this[it - 1] < 0 && this[it] >= 0 }.toLong() * OpusSound.RATE / size).toInt()

    @Test
    fun whatIsSaidIsHeardAsLongAndAsLoudAndInTime() {
        for (rate in listOf(16_000, 48_000)) {
            // A low tone and then a high one.
            val sound = written(rate, tone(rate, 1_000, 300) + tone(rate, 1_000, 900, loud = 0.25f))
            assertEquals(2_000, sound.millis)
            val read = assertNotNull(OpusSound.read(sound.file()))
            assertEquals(sound.preSkip to sound.samples, read.preSkip to read.samples)
            assertEquals(sound.packets.size, read.packets.size)
            val heard = read.heard()
            assertEquals(96_000, heard.size)
            val low = heard.copyOfRange(4_800, 43_200)
            val high = heard.copyOfRange(52_800, 91_200)
            assertTrue(abs(low.hertz() - 300) <= 5 && abs(high.hertz() - 900) <= 10, "${low.hertz()} and ${high.hertz()} at $rate")
            assertTrue(low.peak() in 0.35f..0.65f && high.peak() in 0.15f..0.35f, "${low.peak()} and ${high.peak()} at $rate")

            // From a place in it on, it is the same sound.
            val rest = read.heard(from = 72_000)
            assertEquals(24_000, rest.size)
            assertTrue(abs(rest.hertz() - 900) <= 10)
            assertEquals(0, read.heard(from = 96_000).size)
            assertTrue(sound.file().size < 12_000, "${sound.file().size} bytes")
        }
    }

    @Test
    fun aBrokenFileIsNotPlayedAndBreaksNothing() {
        assertNull(OpusSound.read(ByteArray(0)))
        assertNull(OpusSound.read("OggS".encodeToByteArray()))
        assertNull(OpusSound.read(ByteArray(5_000) { it.toByte() }))
        val file = written(16_000, tone(16_000, 1_500)).file()
        // Cut off: what is there is played.
        val half = assertNotNull(OpusSound.read(file.copyOf(file.size * 2 / 3)))
        assertTrue(half.millis in 500..1_499, "${half.millis}")
        val random = Random(5)
        repeat(300) {
            val broken = file.copyOf()
            repeat(1 + random.nextInt(20)) { broken[random.nextInt(broken.size)] = random.nextInt().toByte() }
            OpusSound.read(broken)?.heard(from = random.nextLong(100_000))
        }
    }

    /** Another Opus, the one everybody has, on both ends. */
    @Test
    fun ffmpegReadsAndWritesTheSame() {
        val folder = File.createTempFile("voice", "").apply { delete(); mkdirs() }
        // `null` where there is no ffmpeg, and else what it complains about.
        fun ffmpeg(vararg arguments: String): String? = try {
            val process = ProcessBuilder("ffmpeg", "-v", "error", "-xerror", "-y", *arguments).directory(folder).redirectErrorStream(true).start()
            val said = process.inputStream.readBytes().decodeToString()
            if (process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0) said else "It failed: $said"
        } catch (_: IOException) {
            null
        }
        try {
            File(folder, "ours.ogg").writeBytes(written(48_000, tone(48_000, 3_000, 500)).file())
            assertEquals("", ffmpeg("-i", "ours.ogg", "-f", "s16le", "-ac", "1", "ours.raw") ?: return)
            val raw = File(folder, "ours.raw").readBytes()
            val samples = ShortArray(raw.size / 2) { (raw[2 * it + 1].toInt() shl 8 or (raw[2 * it].toInt() and 0xFF)).toShort() }
            assertEquals(144_000, samples.size)
            assertTrue(abs(samples.copyOfRange(4_800, 139_200).hertz() - 500) <= 5)

            // In stereo and in packets of 60 ms, as nobody here writes them.
            assertEquals("", ffmpeg("-f", "lavfi", "-i", "sine=700:duration=2", "-ac", "2", "-c:a", "libopus", "-frame_duration", "60", "theirs.ogg"))
            val theirs = assertNotNull(OpusSound.read(File(folder, "theirs.ogg").readBytes()))
            assertTrue(theirs.millis in 1_990..2_010, "${theirs.millis}")
            assertTrue(abs(theirs.heard().copyOfRange(4_800, 86_400).hertz() - 700) <= 5)
        } finally {
            folder.deleteRecursively()
        }
    }

    /** A microphone that hears [samples] at once, and then nothing until it is closed. */
    private class Tape(private val samples: ShortArray, override val rate: Int = 16_000) : Microphone {
        private var at = 0

        @Volatile
        var closed = false

        override fun read(into: ShortArray): Boolean {
            while (at + into.size > samples.size) if (closed) return false else Thread.sleep(5)
            samples.copyInto(into, 0, at, at + into.size)
            at += into.size
            return true
        }

        override fun close() {
            closed = true
        }
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "Waited too long for $what" }
            Thread.sleep(5)
        }
    }

    @Test
    fun aRecordingKnowsHowLoudItWas() = runBlocking {
        val tape = Tape(tone(16_000, 1_000, loud = 0.1f) + tone(16_000, 1_000, loud = 0.4f))
        val recording = VoiceRecording.from { tape }
        until("the tape") { recording.millis == 2_000L }
        assertTrue(recording.loudness in 0.6f..0.65f, "${recording.loudness}")
        val recorded = recording.end()
        assertTrue(tape.closed)
        assertEquals(2_000, recorded.voice.millis)
        assertEquals(100, recorded.voice.wave.size)
        assertTrue(recorded.voice.wave.take(49).all { it in 0.2f..0.3f } && recorded.voice.wave.takeLast(49).all { it in 0.95f..1f }, "${recorded.voice.wave}")
        assertEquals("audio/ogg", recorded.file.about.type)
        assertEquals(2_000, OpusSound.read(recorded.file.bytes)?.millis)
    }

    @Test
    fun whatIsNotInOpusYetWhenTheRecordingEndsIsKept() = runBlocking {
        val recording = VoiceRecording.from { Tape(tone(48_000, 60_000, loud = 0.4f), rate = 48_000) }
        until("the tape") { recording.millis == 60_000L }
        val recorded = recording.end()
        assertEquals(60_000, recorded.voice.millis)
        assertEquals(60_000, OpusSound.read(recorded.file.bytes)?.millis)
    }

    @Test
    fun aMicrophoneThatIsSwitchedOffIsSaid() = runBlocking<Unit> {
        val off = VoiceRecording.from { Tape(ShortArray(32_000)) }
        until("the tape") { off.millis == 2_000L }
        assertTrue("switched off" in assertFailsWith<ChatProblem> { off.end() }.message)
        assertFailsWith<ChatProblem> { VoiceRecording.from { Tape(ShortArray(0)) }.end() }
        val none = assertFailsWith<ChatProblem> { VoiceRecording.from { throw ChatProblem("None.") } }
        assertEquals("None.", none.message)
        val thrown = Tape(ShortArray(0))
        VoiceRecording.from { thrown }.cancel()
        thrown.close()
    }

    /** A loudspeaker that takes [speed] times as long as it says. */
    private class Speaker(private val speed: Long = 20) : Loudspeaker {
        @Volatile
        override var played = 0L

        @Volatile
        var closed = false

        override fun write(samples: ShortArray, count: Int) {
            Thread.sleep(count / OpusSound.PER_MILLI / speed)
            played += count
        }

        override fun finish() {}

        override fun close() {
            closed = true
        }
    }

    private class Told : VoiceListener {
        val what = CopyOnWriteArrayList<String>()

        override fun prepared(durationMillis: Long) {
            what += "$durationMillis"
        }

        override fun ended() {
            what += "ended"
        }

        override fun paused() {
            what += "paused"
        }

        override fun failed() {
            what += "failed"
        }
    }

    private fun <T> onUi(block: () -> T): T = runBlocking(Kpui.uiDispatcher) { block() }

    @Test
    fun itPlaysStopsJumpsAndEnds() {
        val file = written(16_000, tone(16_000, 10_000)).file()
        val speakers = CopyOnWriteArrayList<Speaker>()
        val told = Told()
        val player = onUi { OpusPlayer(file, told) { Speaker().also { speakers += it } } }
        until("the file") { told.what == listOf("10000") }
        onUi { player.play() }
        until("a second") { onUi { player.position } > 1_000 }
        onUi { player.pause() }
        val stood = onUi { player.position }
        until("the loudspeaker's end") { speakers.single().closed }
        assertEquals(stood, onUi { player.position })
        assertEquals(listOf("10000"), told.what, "a stop is no end")
        onUi { player.play() }
        onUi { repeat(5) { player.seekTo(8_000L + it * 100) } }
        until("the end") { "ended" in told.what }
        assertEquals(10_000, onUi { player.position })
        assertEquals(3, speakers.size, "of many places only the last is played")
        assertEquals(1_600, speakers.last().played / OpusSound.PER_MILLI)
        assertTrue(speakers.all { it.closed })
        onUi { player.release() }

        val broken = Told()
        onUi { OpusPlayer(ByteArray(10), broken) { Speaker() } }
        until("the news") { broken.what == listOf("failed") }
        val silent = Told()
        onUi { OpusPlayer(file, silent) { throw IllegalArgumentException("no line") }.play() }
        until("the news") { "failed" in silent.what }
    }

    // -----------------------------------------------------------------------------------------
    // As events
    // -----------------------------------------------------------------------------------------

    private val json = createMatrixEventJson()

    private fun read(content: String): Audio = json.decodeFromString(VoiceSerializer, content) as Audio

    @Test
    fun elementsVoiceMessageIsOneHereToo() {
        val audio = read(
            """{"body":"Voice message.ogg","msgtype":"m.audio","url":"mxc://a.test/b","info":{"duration":2500,"mimetype":"audio/ogg","size":7000},
            "org.matrix.msc1767.text":"Voice message","org.matrix.msc1767.file":{"url":"mxc://a.test/b","name":"Voice message.ogg","mimetype":"audio/ogg","size":7000},
            "org.matrix.msc1767.audio":{"duration":2500,"waveform":[0,256,1024,512]},"org.matrix.msc3245.voice":{}}""",
        )
        assertEquals(Voice(2_500, listOf(0f, 0.25f, 1f, 0.5f)), voiceOf(audio))
        assertEquals("audio/ogg", MatrixFiles.about(audio).type)
        assertEquals("", MatrixFiles.words(audio))
        // The store writes it down and reads it again.
        assertEquals(audio, read(json.encodeToString(VoiceSerializer, audio)))
    }

    @Test
    fun oursHasWhatOthersLookForAndNothingElse() {
        val reply = RelatesTo.Reply(RelatesTo.ReplyTo(EventId("\$a")))
        val voice = Voice(4_000, listOf(0f, 0.5f, 1f))
        val audio = Audio(
            body = VOICE_NAME, fileName = VOICE_NAME, format = "org.matrix.custom.html", formattedBody = voice.packed(), info = AudioInfo(4_000, VOICE_TYPE, 9), url = "mxc://a.test/b", relatesTo = reply,
        )
        val content = json.encodeToJsonElement(VoiceSerializer, audio).jsonObject
        assertEquals("""{"duration":4000,"waveform":[0,512,1024]}""", content["org.matrix.msc1767.audio"].toString())
        assertEquals(JsonObject(emptyMap()), content["org.matrix.msc3245.voice"])
        assertEquals("""{"m.in_reply_to":{"event_id":"${'$'}a"}}""", content["m.relates_to"].toString())
        assertFalse("format" in content || "formatted_body" in content)
        assertEquals(voice, voiceOf(json.decodeFromJsonElement(VoiceSerializer, content)))
    }

    @Test
    fun nobodyMakesAVoiceMessageOfWhatIsNone() {
        fun sound(more: String) = """{"body":"song.mp3","msgtype":"m.audio","url":"mxc://a.test/b"$more}"""
        assertNull(voiceOf(read(sound(""))))
        assertNull(voiceOf(read(sound(""","formatted_body":"voice:1,2,3""""))))
        // Without numbers, or with wild ones.
        assertEquals(Voice(0), voiceOf(read(sound(""","org.matrix.msc3245.voice":{}"""))))
        assertEquals(
            listOf(0f, 1f, 0f, 0f, 0f),
            voiceOf(read(sound(""","org.matrix.msc2516.voice":{},"org.matrix.msc1767.audio":{"waveform":[-5,99999999999,"x",1.5,null]}""")))?.wave,
        )
        // The scale of the later proposal.
        assertEquals(listOf(0.5f, 1f), voiceOf(read(sound(""","org.matrix.msc3245.voice":{},"org.matrix.msc1767.audio":{"waveform":[128,256]}""")))?.wave)
        val text = json.decodeFromString(VoiceSerializer, """{"body":"voice:1","msgtype":"m.text"}""")
        assertTrue(text is RoomMessageEventContent.TextBased.Text)
    }
}
