package dev.kpui.examples.messenger

import dev.kpui.Kpui
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatSound
import dev.kpui.examples.apps.messages.VoiceListener
import dev.kpui.examples.apps.messages.VoicePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread

/** The microphone and the loudspeaker that the system has chosen, through Java's own sound. It plays Opus and nothing else. */
class DesktopChatSound : ChatSound {
    override suspend fun record(): ChatSound.Recording = VoiceRecording.from {
        try {
            val line = AudioSystem.getTargetDataLine(FORMAT)
            line.open(FORMAT, FORMAT_BYTES / 5)
            line.start()
            Heard(line)
        } catch (e: LineUnavailableException) {
            throw ChatProblem("Another program has the microphone.", e)
        } catch (e: IllegalArgumentException) {
            // This is how it says that there is none.
            throw ChatProblem("No microphone was found.", e)
        }
    }

    private class Heard(private val line: TargetDataLine) : Microphone {
        override val rate get() = OpusSound.RATE
        private var bytes = ByteArray(0)

        override fun read(into: ShortArray): Boolean {
            if (bytes.size != into.size * 2) bytes = ByteArray(into.size * 2)
            // Less only when the line was closed.
            if (line.read(bytes, 0, bytes.size) < bytes.size) return false
            for (i in into.indices) into[i] = (bytes[2 * i + 1].toInt() shl 8 or (bytes[2 * i].toInt() and 0xFF)).toShort()
            return true
        }

        override fun close() = line.close()
    }

    override fun player(bytes: ByteArray, type: String?, listener: VoiceListener): VoicePlayer = OpusPlayer(bytes, listener) {
        val line = AudioSystem.getSourceDataLine(FORMAT)
        line.open(FORMAT, FORMAT_BYTES / 5)
        line.start()
        Said(line)
    }

    private class Said(private val line: SourceDataLine) : Loudspeaker {
        private var bytes = ByteArray(0)

        override val played: Long get() = line.longFramePosition

        override fun write(samples: ShortArray, count: Int) {
            if (bytes.size < count * 2) bytes = ByteArray(count * 2)
            for (i in 0 until count) {
                bytes[2 * i] = samples[i].toByte()
                bytes[2 * i + 1] = (samples[i].toInt() shr 8).toByte()
            }
            line.write(bytes, 0, count * 2)
        }

        override fun finish() = line.drain()

        override fun close() {
            line.stop()
            line.flush()
            line.close()
        }
    }

    private companion object {
        val FORMAT = AudioFormat(OpusSound.RATE.toFloat(), 16, 1, true, false)

        /** What a second takes. */
        const val FORMAT_BYTES = OpusSound.RATE * 2
    }
}

/** A loudspeaker that is open, for one channel at [OpusSound.RATE]. */
internal interface Loudspeaker : AutoCloseable {
    /** How many samples were heard by now. */
    val played: Long

    /** Waits while there is enough in front of these. */
    fun write(samples: ShortArray, count: Int)

    /** Waits until everything was heard. */
    fun finish()
}

/** Plays a voice message through what [open] opens. For the UI thread, on which [listener] is told as well. */
internal class OpusPlayer(bytes: ByteArray, private val listener: VoiceListener, private val open: () -> Loudspeaker) : VoicePlayer {
    private val sound = OpusSound.read(bytes)
    private val scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher)
    private var stands = 0L
    private var run: Run? = null
    private var again: Job? = null

    init {
        scope.launch { if (sound == null) listener.failed() else listener.prepared(sound.millis) }
    }

    override val position: Long get() = run?.position ?: stands

    override fun play() {
        again?.cancel()
        if (run == null && sound != null) run = Run(sound, stands)
    }

    override fun pause() {
        again?.cancel()
        stands = position
        run?.stops = true
        run = null
    }

    override fun seekTo(millis: Long) {
        val plays = run != null || again?.isActive == true
        pause()
        stands = millis
        // Whoever pulls along the bar asks for many places, and means the last.
        if (plays) again = scope.launch {
            delay(SETTLED)
            play()
        }
    }

    override fun release() {
        pause()
        scope.cancel()
    }

    private companion object {
        const val SETTLED = 120L
    }

    /** One stretch of [sound], from a start to a stop or the end. */
    private inner class Run(sound: OpusSound, private val from: Long) {
        @Volatile
        var stops = false

        @Volatile
        private var through: Loudspeaker? = null
        private val length = sound.millis

        @Volatile
        private var over = false
        val position: Long get() = if (over) length else minOf(from + (through?.played ?: 0L) / OpusSound.PER_MILLI, length)

        init {
            thread(name = "voice message", isDaemon = true) {
                val played = try {
                    open().use { through ->
                        this.through = through
                        val reader = sound.Reader(from * OpusSound.PER_MILLI)
                        val samples = ShortArray(OpusSound.MOST_IN_PACKET)
                        while (!stops) {
                            val count = reader.read(samples)
                            if (count == 0) break
                            through.write(samples, count)
                        }
                        if (!stops) through.finish()
                        over = !stops
                    }
                    true
                } catch (_: Exception) {
                    // No loudspeaker, or one that was pulled out.
                    false
                }
                scope.launch {
                    if (run !== this@Run) return@launch
                    run = null
                    stands = length
                    if (played) listener.ended() else listener.failed()
                }
            }
        }
    }
}
