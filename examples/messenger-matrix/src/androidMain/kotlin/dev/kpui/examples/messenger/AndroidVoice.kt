package dev.kpui.examples.messenger

import android.Manifest
import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.annotation.RequiresPermission
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatSound

/**
 * Records a voice message with the phone's microphone, which the user has allowed. Other apps are
 * quiet meanwhile, as they would be heard in it.
 */
@RequiresPermission(Manifest.permission.RECORD_AUDIO)
suspend fun recordVoice(context: Context): ChatSound.Recording = VoiceRecording.from {
    // Every phone takes 44.1 kHz, but Opus does not.
    RATES.firstNotNullOfOrNull(::openMicrophone)?.let { Phone(it, Quiet(context)) }
        ?: throw ChatProblem("The microphone can't be used. Another app may have it.")
}

private val RATES = listOf(OpusSound.RATE, 16_000)

@RequiresPermission(Manifest.permission.RECORD_AUDIO)
private fun openMicrophone(rate: Int): AudioRecord? {
    val least = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    if (least <= 0) return null
    val record = try {
        // Room for half a second, for when the phone is busy.
        AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, rate))
    } catch (_: IllegalArgumentException) {
        return null
    }
    try {
        if (record.state == AudioRecord.STATE_INITIALIZED) record.startRecording()
    } catch (_: IllegalStateException) {
        // As below.
    }
    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) return record
    record.release()
    return null
}

private class Phone(private val record: AudioRecord, private val quiet: Quiet) : Microphone {
    override val rate: Int get() = record.sampleRate

    override fun read(into: ShortArray): Boolean = record.read(into, 0, into.size) == into.size

    override fun close() {
        record.release()
        quiet.close()
    }
}

/** Asks the other apps to be quiet until it is closed. A recording goes on even where one is not. */
private class Quiet(context: Context) : AutoCloseable {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val nothing = AudioManager.OnAudioFocusChangeListener { }
    private val request = if (Build.VERSION.SDK_INT < 26) null else AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).build()

    init {
        if (request != null) audio.requestAudioFocus(request)
        else @Suppress("DEPRECATION") audio.requestAudioFocus(nothing, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
    }

    override fun close() {
        if (request != null) audio.abandonAudioFocusRequest(request) else @Suppress("DEPRECATION") audio.abandonAudioFocus(nothing)
    }
}
