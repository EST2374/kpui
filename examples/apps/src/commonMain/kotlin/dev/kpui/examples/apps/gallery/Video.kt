package dev.kpui.examples.apps.gallery

import dev.kpui.Entity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** What a platform's player tells the [VideoModel] it plays for, on the UI thread. */
interface VideoListener {
    /** The video can play now; it runs [durationMillis] (0 where the player cannot tell). */
    fun prepared(durationMillis: Long)

    /** Its picture is [width] by [height] pixels, upright: said before [prepared], for a source whose items do not know it. */
    fun sized(width: Int, height: Int) {}

    /** It played to its end. */
    fun ended()

    /** It paused on its own: another app took the sound (a call, a voice message). */
    fun paused()

    /** It plays on its own: a key of the keyboard for that, or the browser's own controls. */
    fun played() {}

    /** It cannot be played: the file is broken, gone, or in a format the phone has no decoder for. */
    fun failed()
}

/**
 * The platform's player of one video (G3). Its picture shows in the [dev.kpui.PlatformView]
 * [key]: on Android a `TextureView` that a `MediaPlayer` draws into. It is made for the video in
 * front only and [release]d as soon as that changes, since a phone has few hardware decoders.
 */
interface VideoPlayer {
    /** The key of the platform view the picture shows in. */
    val key: Any

    /** Where it is, in milliseconds from the start. */
    val position: Long

    /** Plays, as soon as it can: asked before it is prepared, it starts then. */
    fun play()

    fun pause()

    /**
     * Moves to [millis]. While a finger still drags the seek bar [exact] is false: the nearest
     * key frame, which shows at once; the frame itself when the finger lets go.
     */
    fun seekTo(millis: Long, exact: Boolean)

    /** Turns the sound off, or on again. */
    fun mute(on: Boolean)

    /** Plays [factor] times as fast, the voices as high as they were. */
    fun speed(factor: Float) {}

    /** Shows its picture as [edit] turns, crops and colours it (the video editor's preview, G9). */
    fun show(edit: PhotoEdit) {}

    /** Frees the decoder and takes the picture away. */
    fun release()
}

/**
 * The video in the viewer's front page (G3) and what its controls show: whether it plays, where
 * it is, how long it runs, whether its sound is off. It plays as soon as it opens, as the
 * phone's gallery does. While it plays, a coroutine reads the player's position a few times a
 * second ([tickMillis]); on a [dev.kpui.VirtualClock] it moves only when the test says so.
 */
class VideoModel(
    val item: MediaItem,
    source: MediaSource,
    /** Where it starts, in milliseconds: where it was when the app went to the background. */
    startAt: Long = 0,
    /** Whether it plays at once; coming back to the app, it waits paused where it was. */
    autoplay: Boolean = true,
) : Entity(), VideoListener {
    /** The platform's player, or `null` where the source plays no videos (the desktop's folder). */
    val player: VideoPlayer? = source.player(item, this)

    /** Whether it plays, or will as soon as it is prepared. */
    var playing: Boolean by state(false)
        private set

    /** Whether the player is ready: until then the thumbnail shows and the seek bar waits. */
    var ready: Boolean by state(false)
        private set

    /** Whether it played to its end: the next play starts it over. */
    var ended: Boolean by state(false)
        private set

    /** Whether it cannot be played here. */
    var failed: Boolean by state(player == null)
        private set

    /** Whether the sound is off. */
    var muted: Boolean by state(false)
        private set

    /** How long it runs: what the library said, until the player knows better. */
    var duration: Long by state(item.durationMillis)
        private set

    /** How large its picture is: what the library said, or the player where that knew nothing; 0 until one has. */
    var size: Pair<Int, Int> by state(item.width to item.height)
        private set

    /** Where it is, in milliseconds. */
    var position: Long by state(startAt)
        private set

    private var ticker: Job? = null

    // The part that plays, and how fast: all of it but in the editor.
    private var partFrom = 0L
    private var partTo = Long.MAX_VALUE
    private var speed = 1f

    init {
        if (player != null) {
            if (startAt > 0) player.seekTo(startAt, exact = true)
            if (autoplay) play()
        }
    }

    /** Plays, from the start again once it ended. */
    fun play() {
        val p = player ?: return
        if (failed) return
        if (ended) {
            ended = false
            position = 0
            p.seekTo(0, exact = true)
        }
        if (position < partFrom || position >= partTo) seek(partFrom, dragging = false)
        p.play()
        // A player may fail at once, before it ever played.
        if (!failed) changePlaying(true)
    }

    fun pause() {
        player?.pause()
        changePlaying(false)
    }

    /** Plays when it is paused, pauses when it plays: the play button. */
    fun toggle() = if (playing) pause() else play()

    /** Plays only from [from] to [to] from now on (`Long.MAX_VALUE`: its end), [speed] times as fast. */
    fun playPart(from: Long, to: Long, speed: Float) {
        partFrom = from
        partTo = to
        if (speed == this.speed) return
        this.speed = speed
        player?.speed(speed)
    }

    /**
     * Moves to [millis], as the seek bar says. While [dragging] the player shows the nearest key
     * frame; the exact frame once the finger lets go ([seekDone]).
     */
    fun seek(millis: Long, dragging: Boolean = true) {
        val p = player ?: return
        val to = millis.coerceIn(0, maxOf(0, duration))
        position = to
        if (ended && to < duration) ended = false
        p.seekTo(to, exact = !dragging)
    }

    /** The finger left the seek bar: the frame exactly where it let go. */
    fun seekDone() = seek(position, dragging = false)

    /** Turns the sound off, or on again. */
    fun toggleMute() {
        val p = player ?: return
        muted = !muted
        p.mute(muted)
    }

    override fun prepared(durationMillis: Long) {
        ready = true
        if (durationMillis > 0) duration = durationMillis
    }

    override fun sized(width: Int, height: Int) {
        if (item.width <= 0 || item.height <= 0) size = width to height
    }

    override fun ended() {
        changePlaying(false)
        ended = true
        position = duration
    }

    override fun paused() {
        changePlaying(false)
    }

    override fun played() {
        ended = false
        changePlaying(true)
    }

    override fun failed() {
        changePlaying(false)
        failed = true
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
                    val left = if (partTo == Long.MAX_VALUE) Long.MAX_VALUE else ((partTo - position) / speed).toLong()
                    delay(minOf(tickMillis(duration), maxOf(MIN_TICK, left)))
                    player?.let { if (ready) position = it.position }
                    if (position >= partTo) {
                        pause()
                        position = partTo
                    }
                }
            }
        }
    }

    private companion object {
        /** No more often than a picture comes. */
        const val MIN_TICK = 16L
    }

    /** Stops it and frees the player. */
    override fun release() {
        ticker = null
        player?.release()
        super.release()
    }
}

/**
 * How often the position moves while a video of [duration] milliseconds plays: about as often
 * as the seek bar on a phone moves by a point (some 250 points wide), and at least once a
 * second for the time beside it. Each step draws the whole window again, which costs about
 * 8 ms on a Galaxy S24 (FEEDBACK.md, gallery 38), so no more often than that.
 */
internal fun tickMillis(duration: Long): Long = (duration / 250).coerceIn(100, 1000)
