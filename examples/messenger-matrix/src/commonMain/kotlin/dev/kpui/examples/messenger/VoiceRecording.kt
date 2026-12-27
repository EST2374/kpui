package dev.kpui.examples.messenger

import dev.kpui.examples.apps.chat.ChatFile
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatSound
import dev.kpui.examples.apps.chat.ReadyFile
import dev.kpui.examples.apps.chat.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlin.math.sqrt

/** A microphone that is open and listens. */
internal interface Microphone : AutoCloseable {
    /** How many samples it gives a second. */
    val rate: Int

    /** Waits until it has filled [into]; `false` when it is gone. */
    fun read(into: ShortArray): Boolean
}

/** What comes out of a [Microphone], in Opus as it comes, so that a long recording takes no more memory than its file. */
internal class VoiceRecording private constructor(private val microphone: Microphone) : ChatSound.Recording {
    private class Peaks {
        private var all = FloatArray(1_024)
        var size = 0
            private set

        operator fun get(at: Int): Float = all[at]

        operator fun plusAssign(peak: Float) {
            if (size == all.size) all = all.copyOf(size * 2)
            all[size++] = peak
        }
    }

    @Volatile
    private var listens = true

    @Volatile
    private var wanted = true

    @Volatile
    private var frames = 0

    @Volatile
    private var peak = 0f

    /** What was heard and is not in Opus yet, and [END] behind the last of it. */
    private val waiting = LinkedBlockingQueue<ShortArray>()
    private val heard = CompletableDeferred<Peaks?>()
    private val done = CompletableDeferred<OpusSound?>()

    init {
        val rate = microphone.rate
        // Two threads, since a phone's first recording runs in code that is not compiled yet, too slow for what comes in:
        // the microphone has room for half a second only, and what is said after that would be lost.
        thread(name = "voice message", isDaemon = true) {
            heard.complete(
                try {
                    microphone.use(::listen)
                } catch (_: Exception) {
                    null
                },
            )
            waiting += END
        }
        thread(name = "voice message to Opus", isDaemon = true) {
            done.complete(
                try {
                    write(OpusWriter(rate))
                } catch (_: Exception) {
                    null
                },
            )
        }
    }

    private fun listen(from: Microphone): Peaks {
        val peaks = Peaks()
        while (listens && peaks.size < Voice.MOST_MILLIS / FRAME_MILLIS) {
            val sound = ShortArray(from.rate / FRAMES)
            if (!from.read(sound)) break
            waiting += sound
            peak = sound.peak()
            peaks += peak
            frames = peaks.size
        }
        return peaks
    }

    private fun write(opus: OpusWriter): OpusSound? {
        while (wanted) {
            val sound = waiting.take()
            if (sound === END) return opus.end()
            opus.add(sound)
        }
        return null
    }

    override val millis: Long get() = frames * FRAME_MILLIS

    // Speech is far below what a microphone can take, and would hardly be seen.
    override val loudness: Float get() = sqrt(peak)

    override fun hold() {
        listens = false
    }

    override fun cancel() {
        wanted = false
        hold()
    }

    override suspend fun end(): ChatSound.Recorded {
        hold()
        // A device that was pulled out may leave it waiting for sound that never comes.
        withTimeoutOrNull(PATIENCE) { heard.join() } ?: withContext(NonCancellable + Dispatchers.IO) { microphone.close() }
        val peaks = withTimeoutOrNull(PATIENCE) { heard.await() }
        if (peaks == null) {
            cancel()
            waiting += END
            throw ChatProblem(LOST)
        }
        val loudest = (0 until peaks.size).maxOfOrNull { peaks[it] } ?: throw ChatProblem(LOST)
        // Even a quiet room is not this quiet.
        if (loudest == 0f) throw ChatProblem("The microphone heard nothing. It may be switched off.")
        val sound = done.await() ?: throw ChatProblem(LOST)
        val most = maxOf(loudest, QUIET)
        val wave = Voice.parts(peaks.size, minOf(peaks.size, WAVE)) { from, until -> (from until until).maxOf { peaks[it] } / most }
        val bytes = withContext(Dispatchers.Default) { sound.file() }
        return ChatSound.Recorded(Voice(sound.millis, wave), ReadyFile(ChatFile(VOICE_NAME, ChatFile.Kind.Sound, VOICE_TYPE, bytes.size.toLong()), bytes))
    }

    companion object {
        private const val FRAME_MILLIS = 20L

        /** How many of them are in a second. */
        private const val FRAMES = 50
        private val END = ShortArray(0)
        private const val PATIENCE = 1_000L
        private const val LOST = "The microphone stopped, and nothing was recorded."

        /** Below this it was a whisper, and is shown as one. */
        private const val QUIET = 0.05f

        /** How many parts the loudness has that goes with a voice message: at most 120, says the proposal. */
        private const val WAVE = 100

        /** Records from what [open] opens, which may take its time and fails with a [ChatProblem]. */
        suspend fun from(open: () -> Microphone): ChatSound.Recording {
            var opened: Microphone? = null
            try {
                withContext(Dispatchers.IO) { opened = open() }
            } catch (e: Throwable) {
                // The user may have left the chat meanwhile.
                withContext(NonCancellable + Dispatchers.IO) { opened?.close() }
                throw e
            }
            return VoiceRecording(opened!!)
        }
    }
}

/** What Element calls them too. */
internal const val VOICE_NAME = "Voice message.ogg"
internal const val VOICE_TYPE = "audio/ogg"
