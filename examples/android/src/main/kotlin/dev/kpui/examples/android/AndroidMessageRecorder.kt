package dev.kpui.examples.android

import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.MessageRecorder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Records a voice message (S4): the microphone through Android's `MediaRecorder`, into AAC in
 * an MPEG-4 file in a folder of the app's cache, which [MmsTransport] reads and sends as a part.
 * The file stays until the model [discard]s it (sent, or taken out of the composer) or the
 * recording is thrown away; what a process that died left behind goes when the next recorder
 * is made.
 *
 * A recording that reaches the length or size the model gave stops by itself and waits to be
 * picked up by [stop], so that it stays whole even where nothing stops it sooner.
 */
class AndroidMessageRecorder(context: Context) : MessageRecorder {
    private val app = context.applicationContext
    private val folder = File(app.cacheDir, "voice")

    // What is recorded now, and a recording that stops by itself on a thread of its own; the
    // recorder's listener, the model's coroutines and that thread all reach them, so they are
    // only read and changed under [lock].
    private val lock = Any()
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var ending: Ending? = null

    // A recording that stops by itself: [file] is where it goes, [done] its file once it is
    // whole, or `null` when nothing was recorded.
    private class Ending(val file: File?) {
        val done = CompletableDeferred<File?>()
    }

    init {
        // Recordings of a process that ended before it sent or discarded them. A recording of
        // this process is younger than this: a composer holds it no longer than its activity.
        val old = System.currentTimeMillis() - LEFT_BEHIND_MILLIS
        folder.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
    }

    override val bytesPerSecond: Int get() = BIT_RATE / 8 + CONTAINER_BYTES_PER_SECOND

    override suspend fun start(maxMillis: Long, maxBytes: Long): Boolean {
        // The model starts it on the UI thread, whose looper then hears the recorder's limits.
        // A recording still under way (a start nobody stopped) gives the microphone back first.
        cancel()
        folder.mkdirs()
        val next = File(folder, "voice-${System.currentTimeMillis()}.m4a")
        val made = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            made.setAudioSource(MediaRecorder.AudioSource.MIC)
            made.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            // A voice carries on a tenth of the rate music needs: it keeps the message small.
            made.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            made.setAudioEncodingBitRate(BIT_RATE)
            made.setAudioSamplingRate(16_000)
            made.setAudioChannels(1)
            made.setMaxDuration(maxMillis.coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
            made.setMaxFileSize(maxBytes)
            made.setOnInfoListener { mr, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED
                ) {
                    ranOut(mr)
                }
            }
            made.setOutputFile(next.path)
            made.prepare()
            made.start()
        } catch (e: Exception) {
            made.release()
            next.delete()
            return false
        }
        synchronized(lock) {
            recorder = made
            file = next
        }
        return true
    }

    override suspend fun stop(): Attachment? {
        val running: MediaRecorder?
        val recorded: File?
        val stopping: Ending?
        synchronized(lock) {
            running = recorder
            recorded = file
            stopping = ending
            recorder = null
            file = null
            ending = null
        }
        if (running != null) {
            val ok = withContext(Dispatchers.IO) { finish(running) }
            if (!ok || recorded == null || !recorded.exists() || recorded.length() == 0L) {
                recorded?.delete()
                return null
            }
            return attachment(recorded)
        }
        // It reached its limit and is stopping, or stopped, by itself: wait for its file.
        return stopping?.done?.await()?.let(::attachment)
    }

    override fun cancel() {
        val running: MediaRecorder?
        val recorded: File?
        val stopping: Ending?
        synchronized(lock) {
            running = recorder
            recorded = file
            stopping = ending
            recorder = null
            file = null
            ending = null
        }
        if (running != null) {
            // Whether anything was recorded does not matter: it is thrown away.
            finish(running)
            recorded?.delete()
        }
        // A recording that stops by itself is deleted once it has.
        stopping?.done?.invokeOnCompletion { stopping.file?.delete() }
    }

    override fun discard(attachment: Attachment) {
        val uri = Uri.parse(attachment.key)
        val path = uri.path ?: return
        // Only a recording of this recorder's own: a key can name any file.
        val target = File(path)
        if (uri.scheme == "file" && target.parentFile?.canonicalPath == folder.canonicalPath) target.delete()
    }

    // The recording reached a limit. The listener runs on the thread that made the recorder,
    // which `stop` must not block, so it stops on a thread of its own; [stop] waits for it.
    private fun ranOut(which: MediaRecorder) {
        val end: Ending
        synchronized(lock) {
            // A recorder that was stopped or thrown away meanwhile is no longer this one's.
            if (recorder !== which) return
            end = Ending(file)
            recorder = null
            file = null
            ending = end
        }
        Thread {
            val ok = finish(which)
            val recorded = end.file
            val whole = ok && recorded != null && recorded.exists() && recorded.length() > 0L
            if (!whole) recorded?.delete()
            end.done.complete(if (whole) recorded else null)
        }.start()
    }

    // Stops and releases [running]; `false` when nothing was recorded (too short, or the
    // microphone was taken away).
    private fun finish(running: MediaRecorder): Boolean {
        val ok = try {
            running.stop()
            true
        } catch (e: RuntimeException) {
            false
        }
        running.release()
        return ok
    }

    // The attachment's key is the file's own, which the store and the transport read.
    private fun attachment(file: File) = Attachment(Uri.fromFile(file).toString(), "audio/mp4", file.name, file.length())

    private companion object {
        /** 24 kbit/s of AAC: a voice is clear, and a minute and a half fits in 300 KB. */
        const val BIT_RATE = 24_000

        /** What the MPEG-4 container adds to each second of sound, roughly. */
        const val CONTAINER_BYTES_PER_SECOND = 200

        /** How old a recording in the folder must be to count as left behind. */
        const val LEFT_BEHIND_MILLIS = 24 * 60 * 60 * 1000L
    }
}
