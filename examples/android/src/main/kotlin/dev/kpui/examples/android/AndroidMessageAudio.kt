package dev.kpui.examples.android

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.kpui.examples.apps.messages.MessageAudio
import dev.kpui.examples.apps.messages.VoiceListener
import dev.kpui.examples.apps.messages.VoicePlayer

/**
 * The sounds of the messages (S4): a voice message or other audio part of an MMS, played with
 * Android's `MediaPlayer` from the part in the phone's message store. No dependency besides the
 * platform's own player.
 */
class AndroidMessageAudio(context: Context) : MessageAudio {
    private val app = context.applicationContext

    override fun player(key: String, listener: VoiceListener): VoicePlayer =
        AndroidVoice(app, listener) { setDataSource(app, uriOf(key)) }

    private fun uriOf(key: String): Uri =
        if (key.startsWith("part:")) Uri.parse("content://mms/part/${key.removePrefix("part:")}") else Uri.parse(key)
}

/**
 * One voice message. It asks for the audio focus only for a while, as a voice message does (the
 * music in the background ducks or pauses and goes on after it), and pauses when another app
 * takes it, as `MediaPlayer` itself does not.
 */
class AndroidVoice(context: Context, private val listener: VoiceListener, source: MediaPlayer.() -> Unit) : VoicePlayer {
    private val player = MediaPlayer()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var prepared = false
    private var wanted = false
    // A seek asked for before the player was prepared: done once it is.
    private var pendingSeek = -1L
    private var released = false
    private var focus: AudioFocusRequest? = null

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // Another app took the sound: pause, and say so, as the user did not.
    private val onFocus = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (prepared && !released && player.isPlaying) player.pause()
            wanted = false
            listener.paused()
        }
    }

    init {
        player.setAudioAttributes(attributes)
        player.setOnPreparedListener {
            prepared = true
            listener.prepared(it.duration.toLong().coerceAtLeast(0))
            if (pendingSeek >= 0) player.seekTo(pendingSeek.toInt())
            pendingSeek = -1
            if (wanted) start()
        }
        player.setOnCompletionListener {
            wanted = false
            abandonFocus()
            listener.ended()
        }
        player.setOnErrorListener { _, _, _ ->
            fail()
            true
        }
        try {
            player.source()
            player.prepareAsync()
        } catch (e: Exception) {
            // Told after this returns: the model has not taken the player yet.
            main.post { fail() }
        }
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
    }

    override fun pause() {
        wanted = false
        if (prepared && !released && player.isPlaying) player.pause()
        abandonFocus()
    }

    override fun seekTo(millis: Long) {
        if (released) return
        if (prepared) player.seekTo(millis.toInt()) else pendingSeek = millis
    }

    override fun release() {
        if (released) return
        released = true
        main.removeCallbacksAndMessages(null)
        abandonFocus()
        player.release()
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
            return audio.requestAudioFocus(onFocus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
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
}
