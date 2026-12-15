package dev.kpui.examples.android

import android.app.Activity
import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.MessageRecorder
import java.io.File

/**
 * Records a voice message (S4): the microphone through Android's `MediaRecorder`, into AAC in
 * an MPEG-4 file of the app's cache, which [MmsTransport] reads and sends as a part. The file
 * stays until the message is sent or the recording is thrown away.
 *
 * A recording longer than what one MMS still takes stops by itself and waits to be picked up,
 * so that its length is what it is even where nothing stops it sooner.
 */
class AndroidMessageRecorder(private val activity: Activity, private val view: () -> KpuiView) : MessageRecorder {
    private val app = activity.applicationContext
    private var recorder: MediaRecorder? = null
    private var file: File? = null

    // Where a recording waits that ran to its own end (its maximum) before anyone stopped it.
    private var finished: File? = null

    override suspend fun start(): Boolean {
        val next = File(app.cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        val made = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            made.setAudioSource(MediaRecorder.AudioSource.MIC)
            made.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            // A voice carries on a tenth of the rate music needs: it keeps the message small.
            made.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            made.setAudioEncodingBitRate(24_000)
            made.setAudioSamplingRate(16_000)
            made.setAudioChannels(1)
            made.setMaxDuration(MAX_RECORD_MILLIS)
            made.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) ranOut()
            }
            made.setOutputFile(next.path)
            made.prepare()
        } catch (e: Exception) {
            made.release()
            next.delete()
            return false
        }
        try {
            made.start()
        } catch (e: RuntimeException) {
            made.release()
            next.delete()
            return false
        }
        recorder = made
        file = next
        return true
    }

    override suspend fun stop(): Attachment? {
        val running = recorder
        if (running != null) {
            recorder = null
            val recorded = file
            file = null
            try {
                running.stop()
            } catch (e: RuntimeException) {
                // Nothing was recorded: too short, or the microphone was taken away.
                running.release()
                recorded?.delete()
                return null
            }
            running.release()
            if (recorded == null || !recorded.exists() || recorded.length() == 0L) {
                recorded?.delete()
                return null
            }
            finished = null
            return attachment(recorded)
        }
        // It ran to its own end while no one looked.
        val recorded = finished
        finished = null
        return recorded?.let(::attachment)
    }

    override fun cancel() {
        val running = recorder
        recorder = null
        val recorded = file
        file = null
        finished = null
        if (running != null) {
            try {
                running.stop()
            } catch (e: RuntimeException) {
                // Nothing was recorded, which is why it is thrown away.
            }
            running.release()
        }
        recorded?.delete()
    }

    // The recording reached its maximum: stop it on a thread of its own (the listener's is the
    // one that made the recorder, which stop must not block), and keep the file for whoever
    // stops it.
    private fun ranOut() {
        val running = recorder ?: return
        val recorded = file
        recorder = null
        file = null
        Thread {
            try {
                running.stop()
                finished = recorded
            } catch (e: RuntimeException) {
                recorded?.delete()
            }
            running.release()
        }.start()
    }

    // The attachment's key is the file's own, which the store and the transport read.
    private fun attachment(file: File) = Attachment(Uri.fromFile(file).toString(), "audio/mp4", file.name)

    private companion object {
        /** What one message still takes: three minutes of this rate, as the model counts it. */
        const val MAX_RECORD_MILLIS = 3 * 60_000
    }
}
