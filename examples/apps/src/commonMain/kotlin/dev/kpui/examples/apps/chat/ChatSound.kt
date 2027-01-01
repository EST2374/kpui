package dev.kpui.examples.apps.chat

import dev.kpui.examples.apps.messages.VoiceListener
import dev.kpui.examples.apps.messages.VoicePlayer

/** The microphone and the loudspeaker of this device, as far as voice messages need them. Everything here is for the UI thread. */
interface ChatSound {
    /** Listens from now on; where the user has to allow that, they are asked first. Throws a [ChatProblem] where nothing can be heard. */
    suspend fun record(): Recording

    /** Plays the sound in [bytes], a file of [type]. What becomes of it, [listener] is told after this has returned. */
    fun player(bytes: ByteArray, type: String?, listener: VoiceListener): VoicePlayer

    interface Recording {
        /** How long it is by now. It stops growing at [Voice.MOST_MILLIS]. */
        val millis: Long

        /** How loud it is at the moment, 0 to 1. */
        val loudness: Float

        /** Listens no longer, but keeps what was said for [end]. */
        fun hold()

        /** Listens no longer, and returns what was said. Throws a [ChatProblem] where nothing was heard. */
        suspend fun end(): Recorded

        /** Listens no longer, and throws away what was said. */
        fun cancel()
    }

    /** A recording as it goes into a chat. */
    class Recorded(val voice: Voice, val file: ReadyFile)
}

/** How long a voice message is, and how loud over that time. */
data class Voice(
    val millis: Long,
    /** Evenly over the whole time, each 0 to 1; empty where nobody said. */
    val wave: List<Float> = emptyList(),
) {
    val seconds: Int get() = ((millis + 500) / 1_000).toInt()

    /** [wave] in [count] parts, each as loud as the loudest in it; `null` where nobody said. */
    fun loudness(count: Int): List<Float>? = if (wave.isEmpty()) null else parts(wave.size, count) { from, until -> (from until until).maxOf { wave[it] } }

    companion object {
        /** A recording ends by itself after a quarter of an hour: it is held in memory, and nobody listens longer. */
        const val MOST_MILLIS = 15 * 60_000L

        /** Divides [size] things into [count] parts, of which none is empty, and returns what [of] makes of each. */
        fun <T> parts(size: Int, count: Int, of: (from: Int, until: Int) -> T): List<T> = List(count) { part ->
            val from = (part.toLong() * size / count).toInt()
            of(from, maxOf(from + 1, ((part + 1L) * size / count).toInt()))
        }
    }
}
