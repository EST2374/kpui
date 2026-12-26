package dev.kpui.examples.apps.messages

import dev.kpui.Entity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** What a platform's player tells the [VoiceModel] about the clip it plays, on the UI thread. */
interface VoiceListener {
    /** The clip can play now; it runs [durationMillis] (0 where the player cannot tell). */
    fun prepared(durationMillis: Long)

    /** It played to its end. */
    fun ended()

    /** It paused on its own: another app took the sound (a call, music). */
    fun paused()

    /** It cannot be played: broken, gone, or in a format the phone has no decoder for. */
    fun failed()
}

/** The platform's player of one voice message or other sound of an MMS. */
interface VoicePlayer {
    /** Where it is, in milliseconds from the start. */
    val position: Long

    /** Plays, as soon as it can: asked before it is prepared, it starts then. */
    fun play()

    fun pause()

    /** Moves to [millis]. */
    fun seekTo(millis: Long)

    /** Stops it and frees the decoder. */
    fun release()
}

/** Where the sounds of the messages are played (S4): on Android a `MediaPlayer` per clip. */
interface MessageAudio {
    /** A player for the sound [key] of the store, or `null` where sounds do not play. */
    fun player(key: String, listener: VoiceListener): VoicePlayer?
}

/** No sounds: the desktop's sample messages and the tests that do not play any. */
object NoAudio : MessageAudio {
    override fun player(key: String, listener: VoiceListener): VoicePlayer? = null
}

/**
 * The voice message that plays, or played last, in the open conversation (S4), and what its
 * bubble shows: whether it plays, where it is, how long it runs. One plays at a time, as in
 * the phone's own messages app; starting another stops it. While it plays, a coroutine reads
 * the player's position a few times a second; on a [dev.kpui.VirtualClock] only when the test
 * moves it. [onEnded] hears the key of one that played to its end, once the model is done with it.
 */
class VoiceModel(private val audio: MessageAudio, private val onEnded: (String) -> Unit = {}) : Entity() {
    /** The sound that is loaded, or `null` when none is. */
    var key: String? by state(null)
        private set

    /** Whether it plays, or will as soon as it is prepared. */
    var playing: Boolean by state(false)
        private set

    /** Whether it cannot be played here. */
    var failed: Boolean by state(false)
        private set

    /** How long it runs, in milliseconds: what the store said, until the player knows better. */
    var duration: Long by state(0L)
        private set

    /** Where it is, in milliseconds. */
    var position: Long by state(0L)
        private set

    private var player: VoicePlayer? = null
    private var clip: Clip? = null
    private var ended = false
    private var ticker: Job? = null

    /** Plays [part] when it does not, pauses it when it does: its play button. */
    fun toggle(part: MessagePart.Audio) {
        if (key == part.key && playing) pause() else play(part)
    }

    /** Plays [part], from where it was if it is the one loaded, else from the start. */
    fun play(part: MessagePart.Audio) {
        if (key != part.key) load(part)
        val p = player ?: return
        if (failed) return
        if (ended) {
            ended = false
            position = 0
            p.seekTo(0)
        }
        p.play()
        if (!failed) changePlaying(true)
    }

    fun pause() {
        player?.pause()
        changePlaying(false)
    }

    /** Moves [part] to [millis], as its bar says; a part that is not loaded is loaded paused. */
    fun seek(part: MessagePart.Audio, millis: Long) {
        if (key != part.key) load(part)
        val p = player ?: return
        val to = millis.coerceIn(0, maxOf(0, duration))
        position = to
        ended = false
        p.seekTo(to)
    }

    /** Stops what plays and frees its player: the user left the conversation. */
    fun stop() {
        changePlaying(false)
        player?.release()
        player = null
        clip = null
        key = null
        failed = false
        ended = false
        position = 0
        duration = 0
    }

    private fun load(part: MessagePart.Audio) {
        stop()
        key = part.key
        duration = part.durationMillis
        val next = Clip()
        clip = next
        player = audio.player(part.key, next)
        if (player == null) failed = true
    }

    private fun changePlaying(value: Boolean) {
        playing = value
        if (!value) {
            ticker?.cancel()
            ticker = null
            player?.let { position = it.position }
        } else if (ticker == null) {
            ticker = launch {
                while (true) {
                    delay(TICK_MILLIS)
                    player?.let { position = it.position }
                }
            }
        }
    }

    override fun release() {
        stop()
        super.release()
    }

    // The listener of one player: a clip that was stopped since says nothing any more.
    private inner class Clip : VoiceListener {
        private val current get() = clip === this

        override fun prepared(durationMillis: Long) {
            if (current && durationMillis > 0) duration = durationMillis
        }

        override fun ended() {
            if (!current) return
            changePlaying(false)
            ended = true
            position = duration
            key?.let(onEnded)
        }

        override fun paused() {
            if (current) changePlaying(false)
        }

        override fun failed() {
            if (!current) return
            changePlaying(false)
            failed = true
        }
    }

    private companion object {
        // A voice message runs seconds, and its bar is a few hundred points wide: a quarter of
        // a second moves it smoothly enough and draws the window no more often than needed.
        const val TICK_MILLIS = 250L
    }
}

/** A duration of [millis] as a voice message shows it: `0:07`, `1:23`. */
fun clipTime(millis: Long): String {
    val seconds = (maxOf(0, millis) + 500) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
