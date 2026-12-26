package dev.kpui.examples.android

import android.annotation.TargetApi
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import dev.kpui.examples.apps.gallery.Clip
import dev.kpui.examples.apps.gallery.LabelLook
import dev.kpui.examples.apps.gallery.PhotoEdit
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.gallery.Tempo
import dev.kpui.examples.apps.gallery.cameFrom
import dev.kpui.examples.apps.gallery.markLayer
import dev.kpui.examples.apps.gallery.videoSize
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException

/**
 * Writes the video at [source] into [target] as [edit] says (APPS-ROADMAP.md, G9), with the
 * platform's own codecs and no dependency: the decoder draws each picture into a texture, OpenGL
 * draws that turned, cropped and coloured into the encoder's surface with what is drawn and
 * written on the video over it ([markLayer]), and the sound is copied, or made faster ([Tempo])
 * and encoded again.
 *
 * Where only the ends, the quarter turn or the sound change and the piece begins with a picture
 * that stands for itself, nothing is encoded: the samples are copied, which takes moments and
 * loses nothing.
 *
 * [run] blocks its thread, asks [stopped] all the time, and throws when it cannot be done.
 */
@TargetApi(29)
internal class VideoExport(
    private val context: Context,
    private val source: Uri,
    private val edit: PhotoEdit,
    private val target: FileDescriptor,
    private val place: Pair<Float, Float>?,
    private val write: (LabelLook, Int) -> Pixels?,
    private val stopped: () -> Boolean,
    private val progress: (Float) -> Unit,
) {
    private val clip: Clip = edit.clip
    private val from = clip.from * 1000
    private var to = Long.MAX_VALUE
    private val closing = ArrayList<() -> Unit>()

    private fun <T> T.closedBy(close: T.() -> Unit): T = also { closing += { close() } }

    private fun check() {
        if (stopped()) throw CancellationException()
    }

    fun run() {
        try {
            val video = open("video/") ?: error("no video track")
            val format = video.getTrackFormat(video.trackOf("video/"))
            val length = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            to = if (clip.to == Clip.END) Long.MAX_VALUE else clip.to * 1000
            val end = if (length > 0) minOf(to, length) else to
            val sound = if (clip.silent) null else sound()
            val muxer = MediaMuxer(target, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).closedBy { release() }
            place?.let { (latitude, longitude) -> runCatching { muxer.setLocation(latitude, longitude) } }
            if (canCopy(video, format)) copy(video, format, muxer, sound, end) else encode(video, format, muxer, sound, end)
            // Only this writes the file's index: failing here, it is no video.
            muxer.stop()
        } finally {
            for (close in closing.reversed()) runCatching(close)
        }
    }

    private fun MediaExtractor.trackOf(kind: String): Int =
        (0 until trackCount).firstOrNull { getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(kind) == true } ?: -1

    // Reads the first track of [kind] by itself, from the last picture that stands for itself before the piece.
    private fun open(kind: String): MediaExtractor? {
        val extractor = MediaExtractor().closedBy { release() }
        extractor.setDataSource(context, source, null)
        val track = extractor.trackOf(kind)
        if (track < 0) return null
        extractor.selectTrack(track)
        extractor.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        return extractor
    }

    private val MediaFormat.mime: String get() = getString(MediaFormat.KEY_MIME) ?: ""
    private fun MediaFormat.int(key: String, otherwise: Int): Int = if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(otherwise) else otherwise
    private val MediaFormat.isHdr: Boolean
        get() = int(MediaFormat.KEY_COLOR_TRANSFER, 0).let { it == MediaFormat.COLOR_TRANSFER_HLG || it == MediaFormat.COLOR_TRANSFER_ST2084 }
    private val MediaFormat.rotation: Int get() = int(MediaFormat.KEY_ROTATION, 0)

    // Copying.

    private fun canCopy(video: MediaExtractor, format: MediaFormat): Boolean {
        val shape = edit.copy(clip = Clip(), quarterTurns = 0)
        if (!shape.isNone || clip.speed != 1f || format.mime !in COPIED_PICTURES) return false
        // A piece can begin only with a picture that needs no other one; a few milliseconds more nobody sees.
        return from == 0L || (video.sampleTime >= 0 && from - video.sampleTime <= NEAR_ENOUGH)
    }

    private fun copy(video: MediaExtractor, format: MediaFormat, muxer: MediaMuxer, sound: Iterator<Packet>?, end: Long) {
        muxer.setOrientationHint((format.rotation + edit.quarterTurns * 90).mod(360))
        val writer = Writer(muxer, sound)
        writer.start(format)
        val largest = format.int(MediaFormat.KEY_MAX_INPUT_SIZE, 0).coerceAtLeast(4 shl 20)
        val buffer = ByteBuffer.allocateDirect(largest)
        val info = MediaCodec.BufferInfo()
        val first = maxOf(0L, minOf(from, video.sampleTime))
        var past = 0
        while (true) {
            check()
            val at = video.sampleTime
            if (at < 0) break
            // One picture past the end stays: the ones before it may be made from it.
            if (at >= to && past++ > 0) break
            val size = video.readSampleData(buffer, 0)
            if (size < 0) break
            val key = video.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
            info.set(0, size, maxOf(0L, at - first), if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            writer.picture(buffer, info)
            progress(share(at, end))
            if (!video.advance()) break
        }
        writer.finish()
    }

    private fun share(at: Long, end: Long): Float =
        if (end == Long.MAX_VALUE || end <= from) 0f else ((at - from).toFloat() / (end - from)).coerceIn(0f, 1f)

    // Turning, cropping, colouring.

    private fun encode(video: MediaExtractor, format: MediaFormat, muxer: MediaMuxer, sound: Iterator<Packet>?, end: Long) {
        val rotation = format.rotation
        val codedW = format.getInteger(MediaFormat.KEY_WIDTH)
        val codedH = format.getInteger(MediaFormat.KEY_HEIGHT)
        val (w, h) = if (rotation % 180 == 0) codedW to codedH else codedH to codedW

        val encoder = MediaCodec.createEncoderByType(OUTPUT).closedBy { release() }
        val shape = shapeFor(encoder, w, h)
        val rate = format.int(MediaFormat.KEY_FRAME_RATE, 30).coerceIn(1, 240)
        val outRate = (rate * clip.speed).toInt().coerceIn(1, 60)
        val out = MediaFormat.createVideoFormat(OUTPUT, shape.width, shape.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate(encoder, format, codedW * codedH, rate, shape, outRate))
            setInteger(MediaFormat.KEY_FRAME_RATE, outRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        encoder.configure(out, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val into = encoder.createInputSurface().closedBy { release() }
        // What is drawn and written on it, once for all its pictures and as large as they are.
        val marks = if (shape.turned) edit.markLayer(shape.height, shape.width, write) else edit.markLayer(shape.width, shape.height, write)
        val painter = Painter(into, corners(shape, w, h, rotation), edit.colourMatrix(), marks, shape.turned).closedBy { release() }

        // The decoder would turn the pictures itself, but not every phone's does: [corners] has the turn.
        format.setInteger(MediaFormat.KEY_ROTATION, 0)
        if (Build.VERSION.SDK_INT >= 31 && format.isHdr) {
            // HDR as the encoder's colours can show it, not washed out. Only for HDR: Qualcomm's
            // decoder, asked for it with any other video, gives up at the first picture.
            format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        val decoder = MediaCodec.createDecoderByType(format.mime).closedBy { release() }
        decoder.configure(format, painter.surface, null, 0)
        encoder.start()
        decoder.start()

        if (shape.turned) muxer.setOrientationHint(90)
        val writer = Writer(muxer, sound)
        val info = MediaCodec.BufferInfo()
        var fed = false
        var decoded = false
        var last = -SMALLEST_GAP
        while (true) {
            check()
            if (!fed) fed = feed(decoder, video)
            if (!decoded) {
                val index = decoder.dequeueOutputBuffer(info, WAIT)
                if (index >= 0) {
                    val at = info.presentationTimeUs
                    val over = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || at >= to
                    val outAt = ((at - from) / clip.speed.toDouble()).toLong()
                    // Played faster, a video would have more pictures a second than a screen or an encoder.
                    val shows = !over && info.size > 0 && at >= from && outAt - last >= SMALLEST_GAP
                    decoder.releaseOutputBuffer(index, shows)
                    if (shows) {
                        painter.paint(outAt * 1000)
                        last = outAt
                        progress(share(at, end))
                    }
                    if (over) {
                        decoded = true
                        encoder.signalEndOfInputStream()
                    }
                }
            }
            if (drain(encoder, writer, wait = decoded)) break
        }
        writer.finish()
    }

    private fun feed(decoder: MediaCodec, from: MediaExtractor): Boolean {
        val index = decoder.dequeueInputBuffer(0)
        if (index < 0) return false
        val size = from.readSampleData(decoder.getInputBuffer(index)!!, 0)
        // Up to a little past the end: pictures do not always come in the order they show.
        if (size < 0 || from.sampleTime - 1_000_000 > to) {
            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return true
        }
        decoder.queueInputBuffer(index, 0, size, from.sampleTime, 0)
        from.advance()
        return false
    }

    // Hands what the encoder has made to the writer; whether that was the last of it.
    private fun drain(encoder: MediaCodec, writer: Writer, wait: Boolean): Boolean {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = encoder.dequeueOutputBuffer(info, if (wait) WAIT else 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) writer.start(encoder.outputFormat)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return false
            if (index < 0) continue
            // The codec's own data is in the format already.
            val isPicture = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            if (isPicture) writer.picture(encoder.getOutputBuffer(index)!!, info)
            encoder.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
        }
    }

    /** The encoded picture's size; [turned], it lies on its side and the file says to turn it back. */
    private class Shape(val width: Int, val height: Int, val turned: Boolean)

    // The edited video's size as this phone can encode it: smaller where it must be, and lying on
    // its side where the encoder takes no upright pictures.
    private fun shapeFor(encoder: MediaCodec, w: Int, h: Int): Shape {
        val can = encoder.codecInfo.getCapabilitiesForType(OUTPUT).videoCapabilities!!
        for (longest in intArrayOf(LARGEST, 2560, 1920, 1280, 720)) {
            val (width, height) = edit.videoSize(w, h, longest)
            for (turned in booleanArrayOf(false, true)) {
                val a = (if (turned) height else width).alignedTo(can.widthAlignment)
                val b = (if (turned) width else height).alignedTo(can.heightAlignment)
                if (can.isSizeSupported(a, b)) return Shape(a, b, turned)
            }
        }
        error("no size this phone can encode")
    }

    private fun Int.alignedTo(step: Int): Int = maxOf(step, this / step * step)

    // As many bits for each pixel as the source has, more where its format needed fewer. Twice the
    // pictures a second get about 1.4 times the bits and not twice: each is seen half as long,
    // and ten seconds of 4K would take 170 MB.
    private fun bitRate(encoder: MediaCodec, format: MediaFormat, pixels: Int, rate: Int, shape: Shape, outRate: Int): Int {
        var source = format.int(MediaFormat.KEY_BIT_RATE, 0).toDouble()
        if (source <= 0) {
            val bytes = runCatching { context.contentResolver.openAssetFileDescriptor(this.source, "r")?.use { it.length } }.getOrNull() ?: 0L
            val length = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (bytes > 0 && length > 0) source = bytes * 8e6 / length
        }
        val out = shape.width.toDouble() * shape.height * outRate
        val better = if (format.mime == MediaFormat.MIMETYPE_VIDEO_AVC) 1.0 else 1.6
        val faster = outRate.toDouble() / rate
        val pictures = if (faster > 1) sqrt(faster) else faster
        val wanted = (source * better * shape.width * shape.height / pixels * pictures).coerceIn(out * 0.06, out * 0.25)
        val can = encoder.codecInfo.getCapabilitiesForType(OUTPUT).videoCapabilities!!.bitrateRange
        return wanted.toInt().coerceIn(can.lower, can.upper)
    }

    // Where on the decoder's texture the encoded picture's corners are: two numbers each, for the
    // bottom left, the bottom right, the top left and the top right one.
    private fun corners(shape: Shape, w: Int, h: Int, rotation: Int): FloatArray {
        val out = FloatArray(8)
        for (i in 0 until 4) {
            val a = (i % 2).toFloat()
            val b = 1f - i / 2
            val from = if (shape.turned) edit.cameFrom(1f - b, a, w, h) else edit.cameFrom(a, b, w, h)
            var u = from.x
            var v = from.y
            // The pictures in the file lie as the camera was held.
            repeat(rotation / 90) {
                val was = u
                u = v
                v = 1f - was
            }
            out[2 * i] = u
            out[2 * i + 1] = 1f - v
        }
        return out
    }

    // The sound.

    /** A piece of the sound as the file has it; the first of them says in which [format]. */
    private class Packet(val format: MediaFormat, val data: ByteBuffer?, val at: Long, val size: Int)

    // The piece's sound, made as it is asked for, so that none of it has to be kept.
    private fun sound(): Iterator<Packet>? {
        val extractor = open("audio/") ?: return null
        val format = extractor.getTrackFormat(extractor.trackOf("audio/"))
        val made = if (clip.speed == 1f && format.mime in COPIED_SOUNDS) copied(extractor, format) else encoded(extractor, format)
        return made.takeIf { it.hasNext() }
    }

    private fun copied(extractor: MediaExtractor, format: MediaFormat): Iterator<Packet> = iterator {
        yield(Packet(format, null, 0, 0))
        val buffer = ByteBuffer.allocateDirect(maxOf(format.int(MediaFormat.KEY_MAX_INPUT_SIZE, 0), 64 shl 10))
        while (true) {
            val at = extractor.sampleTime
            if (at < 0 || at >= to) break
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            if (at >= from) yield(Packet(format, buffer, at - from, size))
            if (!extractor.advance()) break
        }
    }

    private fun encoded(extractor: MediaExtractor, format: MediaFormat): Iterator<Packet> = iterator {
        val decoder = MediaCodec.createDecoderByType(format.mime).closedBy { release() }
        decoder.configure(format, null, null, 0)
        decoder.start()
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).closedBy { release() }
        val info = MediaCodec.BufferInfo()
        var channels = format.int(MediaFormat.KEY_CHANNEL_COUNT, 2)
        var rate = format.int(MediaFormat.KEY_SAMPLE_RATE, 44_100)
        var kept = 0
        var tempo: Tempo? = null
        // What waits for the encoder, and how many frames it already took.
        val waiting = ArrayDeque<ShortArray>()
        var offset = 0
        var taken = 0L
        var fed = false
        var over = false
        var told = false
        var outFormat: MediaFormat? = null
        val enqueue = { samples: ShortArray, count: Int -> waiting.addLast(samples.copyOf(count)) }
        while (true) {
            check()
            if (!fed) fed = feed(decoder, extractor)
            // No more than a few pieces ahead of the encoder.
            if (!over && waiting.size < 8) {
                val index = decoder.dequeueOutputBuffer(info, WAIT)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && tempo == null) {
                    // The decoder knows better than the file: HE-AAC has twice the rate it says.
                    channels = decoder.outputFormat.int(MediaFormat.KEY_CHANNEL_COUNT, channels)
                    rate = decoder.outputFormat.int(MediaFormat.KEY_SAMPLE_RATE, rate)
                }
                if (index >= 0) {
                    if (tempo == null) {
                        kept = minOf(2, channels)
                        tempo = Tempo(kept, rate, clip.speed, enqueue)
                        encoder.configure(
                            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, kept).apply {
                                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                                setInteger(MediaFormat.KEY_BIT_RATE, 96_000 * kept)
                            },
                            null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
                        )
                        encoder.start()
                    }
                    if (info.size > 0) {
                        val samples = pieceOf(decoder.getOutputBuffer(index)!!, info, channels, kept, rate)
                        // At its own speed it is only encoded again: a format that no MP4 holds.
                        if (clip.speed == 1f) enqueue(samples, samples.size) else tempo.feed(samples)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || info.presentationTimeUs >= to) {
                        over = true
                        if (clip.speed != 1f) tempo.end()
                    }
                    decoder.releaseOutputBuffer(index, false)
                }
            }
            if (tempo == null) continue
            while (waiting.isNotEmpty() || (over && !told)) {
                val index = encoder.dequeueInputBuffer(0)
                if (index < 0) break
                val at = taken * 1_000_000 / rate
                if (waiting.isEmpty()) {
                    encoder.queueInputBuffer(index, 0, 0, at, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    told = true
                    break
                }
                val into = encoder.getInputBuffer(index)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                val piece = waiting.first()
                val count = minOf(into.remaining() / kept * kept, piece.size - offset)
                into.put(piece, offset, count)
                offset += count
                if (offset == piece.size) {
                    waiting.removeFirst()
                    offset = 0
                }
                taken += count / kept
                encoder.queueInputBuffer(index, 0, count * 2, at, 0)
            }
            val index = encoder.dequeueOutputBuffer(info, if (over) WAIT else 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                outFormat = encoder.outputFormat
                yield(Packet(outFormat, null, 0, 0))
            }
            if (index < 0) continue
            val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && outFormat != null) {
                val data = encoder.getOutputBuffer(index)!!
                data.position(info.offset)
                yield(Packet(outFormat, data.slice(), maxOf(0L, info.presentationTimeUs), info.size))
            }
            encoder.releaseOutputBuffer(index, false)
            if (end) break
        }
    }

    // The samples of a decoded buffer that lie in the piece; of more than two channels the first two, the front ones.
    private fun pieceOf(buffer: ByteBuffer, info: MediaCodec.BufferInfo, channels: Int, kept: Int, rate: Int): ShortArray {
        buffer.position(info.offset).limit(info.offset + info.size)
        val samples = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val frames = samples.remaining() / channels
        fun frameAt(time: Long) = ((time - info.presentationTimeUs) * rate / 1_000_000).coerceIn(0, frames.toLong()).toInt()
        val first = frameAt(from)
        val end = if (to == Long.MAX_VALUE) frames else frameAt(to)
        val out = ShortArray(maxOf(0, end - first) * kept)
        for (i in 0 until out.size / kept) for (c in 0 until kept) out[i * kept + c] = samples.get((first + i) * channels + c)
        return out
    }

    /** Writes pictures and sound into the file side by side, as a player reads them. */
    private class Writer(private val muxer: MediaMuxer, private val sound: Iterator<Packet>?) {
        private var pictures = -1
        private var sounds = -1
        private var waiting: Packet? = null
        private var lastSound = -1L

        fun start(format: MediaFormat) {
            pictures = muxer.addTrack(format)
            if (sound != null) sounds = muxer.addTrack(sound.next().format)
            muxer.start()
        }

        fun picture(data: ByteBuffer, info: MediaCodec.BufferInfo) {
            soundUpTo(info.presentationTimeUs)
            muxer.writeSampleData(pictures, data, info)
        }

        fun finish() = soundUpTo(Long.MAX_VALUE)

        private fun soundUpTo(time: Long) {
            val sound = sound ?: return
            val info = MediaCodec.BufferInfo()
            while (true) {
                val packet = waiting ?: if (sound.hasNext()) sound.next() else return
                waiting = packet
                if (packet.at > time) return
                // The muxer takes no two at one time.
                val at = maxOf(packet.at, lastSound + 1)
                info.set(0, packet.size, at, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                packet.data?.let { muxer.writeSampleData(sounds, it, info) }
                lastSound = at
                waiting = null
            }
        }
    }

    /**
     * Draws the decoder's pictures, which come to [surface], into the encoder's: the [corners]
     * of the texture stretched over all of it, its colours through the matrix [colours], and
     * [marks] over each, which lies on its side as the pictures do when [turned].
     */
    private class Painter(into: Surface, private val corners: FloatArray, colours: FloatArray, marks: Pixels?, turned: Boolean) {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: android.opengl.EGLContext
        private val window: android.opengl.EGLSurface
        private val texture: SurfaceTexture
        private val thread = HandlerThread("video-export").apply { start() }
        private val lock = Object()
        private var arrived = false
        private val place = FloatArray(16)
        private val placeAt: Int
        private val size = IntArray(2)

        // The program that draws the video's picture, and the one that lays the marks over it. Two:
        // one shader that read the decoder's texture and a plain one drew the video black in an
        // emulator, and without marks the second costs nothing.
        private val video: Int
        private val over: Int
        private val picture: Int
        private val drawn: Int

        // What the corners' numbers are read from at every draw: kept, or they would be collected.
        private val arrays = ArrayList<java.nio.Buffer>()

        val surface: Surface

        init {
            EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)
            val configs = arrayOfNulls<EGLConfig>(1)
            val wanted = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
            )
            EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, IntArray(1), 0)
            context = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
            )
            window = EGL14.eglCreateWindowSurface(display, configs[0], into, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, window, window, context)) { "no OpenGL for the encoder" }
            EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, size, 0)
            EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, size, 1)

            video = program(VERTEX, FRAGMENT)
            GLES20.glUseProgram(video)
            // OpenGL has its matrices column by column.
            val matrix = FloatArray(9) { colours[it % 3 * 5 + it / 3] }
            GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(video, "colours"), 1, false, matrix, 0)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(video, "lift"), colours[4], colours[9], colours[14])
            placeAt = GLES20.glGetUniformLocation(video, "place")
            attribute(AT, floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            attribute(CORNER, corners)

            val names = IntArray(2)
            GLES20.glGenTextures(2, names, 0)
            if (marks == null) {
                over = 0
            } else {
                over = program(VERTEX_OVER, FRAGMENT_OVER)
                // The same four corners in the marks' picture, whose first row is its top.
                attribute(MARK, if (turned) floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f, 1f, 1f) else floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))
                smooth(GLES20.GL_TEXTURE_2D, names[1])
                upload(marks)
            }
            drawn = names[1]
            picture = names[0]
            smooth(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, picture)
            texture = SurfaceTexture(names[0])
            // Told on a thread of its own: this one waits for it.
            texture.setOnFrameAvailableListener({
                synchronized(lock) {
                    arrived = true
                    lock.notifyAll()
                }
            }, Handler(thread.looper))
            surface = Surface(texture)
        }

        private fun program(vertex: String, fragment: String): Int {
            val program = GLES20.glCreateProgram()
            for ((kind, code) in listOf(GLES20.GL_VERTEX_SHADER to vertex, GLES20.GL_FRAGMENT_SHADER to fragment)) {
                val shader = GLES20.glCreateShader(kind)
                GLES20.glShaderSource(shader, code)
                GLES20.glCompileShader(shader)
                GLES20.glAttachShader(program, shader)
            }
            // The same places in both programs: the corners are set once.
            for ((at, name) in listOf(AT to "at", CORNER to "corner", MARK to "mark")) GLES20.glBindAttribLocation(program, at, name)
            GLES20.glLinkProgram(program)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(program) }
            return program
        }

        private fun smooth(kind: Int, name: Int) {
            GLES20.glBindTexture(kind, name)
            for (side in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
                GLES20.glTexParameteri(kind, side, GLES20.GL_CLAMP_TO_EDGE)
            }
            for (filter in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
                GLES20.glTexParameteri(kind, filter, GLES20.GL_LINEAR)
            }
        }

        // The marks into the texture that is bound. A bitmap has its colours times their opacity,
        // which is how they are laid over the video.
        private fun upload(marks: Pixels) {
            var bitmap = Bitmap.createBitmap(marks.argb, marks.width, marks.height, Bitmap.Config.ARGB_8888)
            val largest = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, largest, 0)
            val longest = maxOf(bitmap.width, bitmap.height)
            if (largest[0] in 1 until longest) {
                // More than this phone's textures hold: smaller, and stretched over the picture again.
                val small = Bitmap.createScaledBitmap(bitmap, maxOf(1, bitmap.width * largest[0] / longest), maxOf(1, bitmap.height * largest[0] / longest), true)
                bitmap.recycle()
                bitmap = small
            }
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            bitmap.recycle()
        }

        private fun attribute(at: Int, values: FloatArray) {
            val buffer = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values)
            buffer.position(0)
            arrays += buffer
            GLES20.glEnableVertexAttribArray(at)
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, buffer)
        }

        /** Draws the picture the decoder just let go of, to be shown at [nanos]. */
        fun paint(nanos: Long) {
            synchronized(lock) {
                val until = System.nanoTime() + LONGEST_WAIT * 1_000_000
                while (!arrived) {
                    val left = (until - System.nanoTime()) / 1_000_000
                    check(left > 0) { "the decoder's picture did not come" }
                    lock.wait(left)
                }
                arrived = false
            }
            texture.updateTexImage()
            texture.getTransformMatrix(place)
            GLES20.glUseProgram(video)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, picture)
            GLES20.glUniformMatrix4fv(placeAt, 1, false, place, 0)
            GLES20.glViewport(0, 0, size[0], size[1])
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            if (over != 0) {
                // After the colours: a filter leaves the marks theirs.
                GLES20.glUseProgram(over)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, drawn)
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
            EGLExt.eglPresentationTimeANDROID(display, window, nanos)
            check(EGL14.eglSwapBuffers(display, window)) { "the encoder took no picture" }
        }

        fun release() {
            surface.release()
            texture.release()
            thread.quitSafely()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, window)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }

    private companion object {
        /** What every phone and program plays. */
        const val OUTPUT = MediaFormat.MIMETYPE_VIDEO_AVC

        /** The longest side of a saved video: 4K, which is as much as most encoders take. */
        const val LARGEST = 3840

        val COPIED_PICTURES = setOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_MPEG4)
        val COPIED_SOUNDS = setOf(MediaFormat.MIMETYPE_AUDIO_AAC, MediaFormat.MIMETYPE_AUDIO_AMR_NB, MediaFormat.MIMETYPE_AUDIO_AMR_WB)

        /** How long the codecs are waited for before the others have their turn, in microseconds. */
        const val WAIT = 5_000L

        /** How long one picture may take, in milliseconds. */
        const val LONGEST_WAIT = 5_000L

        /** How much earlier than asked a copied piece may begin, in microseconds: a picture. */
        const val NEAR_ENOUGH = 34_000L

        /** The least time between two pictures, in microseconds: a little less than at 60 a second. */
        const val SMALLEST_GAP = 15_000L

        // Where the corners' numbers go in both programs.
        const val AT = 0
        const val CORNER = 1
        const val MARK = 2

        const val VERTEX = """
            attribute vec2 at;
            attribute vec2 corner;
            uniform mat4 place;
            varying highp vec2 from;
            void main() {
                gl_Position = vec4(at, 0.0, 1.0);
                from = (place * vec4(corner, 0.0, 1.0)).xy;
            }
        """

        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES picture;
            uniform mat3 colours;
            uniform vec3 lift;
            varying highp vec2 from;
            void main() {
                gl_FragColor = vec4(clamp(colours * texture2D(picture, from).rgb + lift, 0.0, 1.0), 1.0);
            }
        """

        const val VERTEX_OVER = """
            attribute vec2 at;
            attribute vec2 mark;
            varying highp vec2 from;
            void main() {
                gl_Position = vec4(at, 0.0, 1.0);
                from = mark;
            }
        """

        const val FRAGMENT_OVER = """
            precision mediump float;
            uniform sampler2D marks;
            varying highp vec2 from;
            void main() {
                gl_FragColor = texture2D(marks, from);
            }
        """
    }
}

/**
 * Writes into the MP4 [file] that it was made at [millis] (since 1970): `MediaMuxer` always says
 * now, and the media library believes the file. Without it an edited copy would lie among
 * today's videos and not beside its original.
 */
internal fun dateMp4(file: FileDescriptor, millis: Long) {
    val input = FileInputStream(file).channel
    val output = FileOutputStream(file).channel
    fun read(at: Long, count: Int): ByteBuffer? {
        val buffer = ByteBuffer.allocate(count)
        while (buffer.hasRemaining()) if (input.read(buffer, at + buffer.position()) < 0) return null
        buffer.flip()
        return buffer
    }
    // A file of this format is boxes in boxes, each beginning with its size and four letters.
    fun find(name: String, from: Long, to: Long): Pair<Long, Long>? {
        var at = from
        while (at + 8 <= to) {
            val head = read(at, 8) ?: return null
            var size = head.int.toLong() and 0xFFFFFFFFL
            val letters = String(ByteArray(4).also { head.get(it) }, Charsets.US_ASCII)
            var header = 8L
            if (size == 1L) {
                size = read(at + 8, 8)?.long ?: return null
                header = 16
            } else if (size == 0L) {
                size = to - at
            }
            if (size < header) return null
            if (letters == name) return at + header to at + size
            at += size
        }
        return null
    }
    val index = find("moov", 0, input.size()) ?: return
    val head = find("mvhd", index.first, index.second) ?: return
    val version = read(head.first, 1)?.get() ?: return
    // Seconds since 1904: when it was made, and when it was changed.
    val seconds = millis / 1000 + 2_082_844_800L
    val dates = if (version.toInt() == 1) ByteBuffer.allocate(8).putLong(seconds) else ByteBuffer.allocate(4).putInt(seconds.toInt())
    dates.flip()
    output.write(dates, head.first + 4)
}
