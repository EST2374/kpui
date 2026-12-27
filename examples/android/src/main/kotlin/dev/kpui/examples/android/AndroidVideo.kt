package dev.kpui.examples.android

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.gallery.PhotoEdit
import dev.kpui.examples.apps.gallery.VideoListener
import dev.kpui.examples.apps.gallery.VideoPlayer
import dev.kpui.examples.apps.gallery.cameFrom

/**
 * A video of the gallery (APPS-ROADMAP.md, G3): Android's `MediaPlayer` drawing into a
 * `TextureView` that [host] shows in the platform view [key]. No dependency besides the
 * platform's own player.
 *
 * A `TextureView` rather than a `SurfaceView`: it is an ordinary view in the window, so it
 * moves, clips and fades with the pages as kpui places it, where a `SurfaceView`'s own layer
 * lags a frame behind a swipe, and it can be drawn in place among kpui's elements, so the
 * controls lie over the picture. It takes no touches, so a tap on it shows and hides the viewer's
 * bars and a swipe turns the pages, as on a photo. Its surface comes once the view is shown;
 * until then the player prepares, and plays the sound alone if asked to.
 *
 * The sound asks for the audio focus while it plays and pauses when another app takes it (a
 * call, a voice message), as `MediaPlayer` itself does not.
 */
internal class AndroidVideo(
    context: Context,
    private val host: KpuiView,
    uri: Uri,
    private val listener: VideoListener,
) : VideoPlayer, TextureView.SurfaceTextureListener {
    override val key: Any = "video:$uri"

    private val texture = TextureView(context)
    private val player = MediaPlayer()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var surface: Surface? = null
    private var prepared = false
    private var wanted = false
    // A seek asked for before the player was prepared: done once it is.
    private var pendingSeek = -1L
    // One seek at a time: a finger on the seek bar asks for one at every move, which the player
    // would work through one by one, long behind the finger. The latest waits for the one
    // under way.
    private var seeking = false
    private var nextSeek = -1L
    private var nextExact = false
    private var released = false
    private var speed = 1f
    private var edit: PhotoEdit? = null
    private var focus: AudioFocusRequest? = null

    // Another app took the sound: pause, and say so, as the user did not.
    private val onFocus = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (prepared && player.isPlaying) player.pause()
            wanted = false
            listener.paused()
        }
    }

    init {
        texture.surfaceTextureListener = this
        texture.isOpaque = false
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build(),
        )
        player.setOnPreparedListener {
            prepared = true
            place()
            listener.prepared(it.duration.toLong().coerceAtLeast(0))
            if (pendingSeek >= 0) seekTo(pendingSeek, exact = true)
            pendingSeek = -1
            if (wanted) start()
        }
        player.setOnSeekCompleteListener {
            seeking = false
            if (nextSeek >= 0 && !released) {
                val to = nextSeek
                nextSeek = -1
                seek(to, nextExact)
            }
        }
        player.setOnCompletionListener {
            texture.keepScreenOn = false
            wanted = false
            abandonFocus()
            listener.ended()
        }
        player.setOnErrorListener { _, _, _ ->
            fail()
            true
        }
        try {
            player.setDataSource(context, uri)
            player.prepareAsync()
        } catch (e: Exception) {
            // Told after this returns: the model is not built yet.
            main.post { fail() }
        }
        // Drawn in place (K12): the viewer's bars and the video's controls lie over the picture.
        host.addPlatformView(key, texture, inPlace = true)
    }

    override val position: Long
        get() = if (prepared && !released) player.currentPosition.toLong() else 0

    override fun play() {
        if (released) return
        wanted = true
        if (prepared) start()
    }

    private fun start() {
        if (!askFocus()) {
            wanted = false
            listener.paused()
            return
        }
        player.start()
        // Only now: on a paused player, setting a speed is what starts it.
        if (speed != 1f) applySpeed()
        texture.keepScreenOn = true
    }

    override fun pause() {
        wanted = false
        if (prepared && !released && player.isPlaying) player.pause()
        texture.keepScreenOn = false
        abandonFocus()
    }

    override fun seekTo(millis: Long, exact: Boolean) {
        if (released) return
        if (!prepared) {
            pendingSeek = millis
            return
        }
        if (seeking) {
            nextSeek = millis
            nextExact = exact
            return
        }
        seek(millis, exact)
    }

    private fun seek(millis: Long, exact: Boolean) {
        seeking = true
        if (Build.VERSION.SDK_INT >= 26) {
            player.seekTo(millis, if (exact) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_PREVIOUS_SYNC)
        } else {
            player.seekTo(millis.toInt())
        }
    }

    override fun mute(on: Boolean) {
        if (released) return
        val volume = if (on) 0f else 1f
        player.setVolume(volume, volume)
    }

    override fun speed(factor: Float) {
        speed = factor
        if (prepared && !released && player.isPlaying) applySpeed()
    }

    private fun applySpeed() {
        try {
            player.playbackParams = player.playbackParams.setSpeed(speed).setPitch(1f)
        } catch (e: RuntimeException) {
            // A speed this phone's player does not do: the saved video has it all the same.
        }
    }

    override fun show(edit: PhotoEdit) {
        if (released) return
        this.edit = edit
        place()
        texture.setLayerPaint(if (!edit.hasColour) null else Paint().apply {
            val matrix = edit.colourMatrix()
            // Android counts what is added in 255ths.
            for (row in 0 until 4) matrix[row * 5 + 4] *= 255f
            colorFilter = ColorMatrixColorFilter(ColorMatrix(matrix))
        })
    }

    // Puts the video's picture where the edit has it: three of its corners say it all, since an
    // edit bends nothing. What the crop leaves out lies outside the view.
    private fun place() {
        val edit = edit ?: return
        val w = texture.width.toFloat()
        val h = texture.height.toFloat()
        if (w <= 0f || h <= 0f || !prepared || player.videoWidth <= 0) return
        val from = FloatArray(6)
        val to = floatArrayOf(0f, 0f, w, 0f, 0f, h)
        for (i in 0 until 3) {
            val at = edit.cameFrom(to[2 * i] / w, to[2 * i + 1] / h, player.videoWidth, player.videoHeight)
            from[2 * i] = at.x * w
            from[2 * i + 1] = at.y * h
        }
        texture.setTransform(Matrix().apply { setPolyToPoly(from, 0, to, 0, 3) })
    }

    override fun release() {
        if (released) return
        released = true
        main.removeCallbacksAndMessages(null)
        abandonFocus()
        texture.keepScreenOn = false
        host.removePlatformView(key)
        player.release()
        surface?.release()
        surface = null
    }

    private fun fail() {
        if (released) return
        wanted = false
        abandonFocus()
        listener.failed()
    }

    private fun askFocus(): Boolean {
        if (Build.VERSION.SDK_INT < 26) {
            @Suppress("DEPRECATION")
            return audio.requestAudioFocus(onFocus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build(),
            )
            .setOnAudioFocusChangeListener(onFocus, main)
            .build()
            .also { focus = it }
        return audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT < 26) {
            @Suppress("DEPRECATION")
            audio.abandonAudioFocus(onFocus)
        } else {
            focus?.let(audio::abandonAudioFocusRequest)
        }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        val s = Surface(texture)
        surface = s
        player.setSurface(s)
        place()
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = place()

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        if (!released) player.setSurface(null)
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
}
