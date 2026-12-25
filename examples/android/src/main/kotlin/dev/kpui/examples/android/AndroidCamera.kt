package dev.kpui.examples.android

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.media.AudioManager
import android.media.CamcorderProfile
import android.media.ExifInterface
import android.media.ImageReader
import android.media.MediaActionSound
import android.media.MediaCodec
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import dev.kpui.android.ContentImage
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.camera.CameraHardware
import dev.kpui.examples.apps.camera.CameraInfo
import dev.kpui.examples.apps.camera.CameraListener
import dev.kpui.examples.apps.camera.CaptureMode
import dev.kpui.examples.apps.camera.Facing
import dev.kpui.examples.apps.camera.Flash
import dev.kpui.examples.apps.camera.ScannedCode
import dev.kpui.examples.apps.camera.Shot
import dev.kpui.examples.apps.camera.VideoLimits
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The camera of APPS-ROADMAP.md (W6) on Android: Camera2, which the platform has, drawing its
 * preview into a `TextureView` that [host] draws in place (K12), so the grid, the focus ring
 * and the zoom lie over the picture. No CameraX: it would be the example's first library of
 * its kind, and one preview with one still size is little Camera2 code.
 *
 * The activity is upright only, as camera apps are: the camera then turns the preview upright
 * itself, and only the photos are turned by how the phone is held ([OrientationEventListener]).
 * Photos go to `DCIM/Camera` through the media store; for another app's request,
 * into a file of the cache until the user keeps it ([requested]); a video asked for
 * (`VIDEO_CAPTURE`) the same way.
 *
 * Videos are recorded with `MediaRecorder` from a persistent input surface, which the camera's
 * session has as its second stream from the start (in 16:9, at most 1920 × 1080), so that a
 * recording starts without making the session again; they go to `DCIM/Camera` too. Where the
 * camera takes a third stream, that session has one for photos taken while filming.
 */
internal class AndroidCamera(
    private val context: Context,
    private val host: KpuiView,
    /** Whether another app asked for one photo: it is kept in the cache until the user keeps it. */
    private val requested: Boolean,
    private val onReview: (Uri) -> Unit,
    private val onDeliver: (File) -> Unit,
    /** Opens what a QR code holds in the app that fits it. */
    private val onOpenCode: (ScannedCode) -> Unit = {},
    /** Opens kpui Photos, where there is no photo to show. */
    private val onGallery: () -> Unit = {},
    /** What the app that asked for a video allows it to be. */
    private val limits: VideoLimits = VideoLimits(),
) : CameraHardware, TextureView.SurfaceTextureListener {
    override val previewKey: Any = "camera-preview"

    private val manager = context.getSystemService(CameraManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("kpui-camera").apply { start() }
    private val background = Handler(thread.looper)
    private val texture = TextureView(context)
    private val sound = MediaActionSound()

    private var listener: CameraListener? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    // Small frames of the preview for the QR codes, read on a thread of their own so that a
    // slow frame never holds up a photo.
    private var scanner: ImageReader? = null
    private val scanThread = HandlerThread("kpui-camera-scan").apply { start() }
    private val scanHandler = Handler(scanThread.looper)
    private val qr = QRCodeReader()
    private val qrHints = mapOf(DecodeHintType.CHARACTER_SET to "UTF-8")
    @Volatile private var scanning = false
    private var lastScan = 0L
    private var luminance = ByteArray(0)
    // Set once a session with the scanner's frames failed: this camera runs without them.
    private var scanUnsupported = false
    private var preview: CaptureRequest.Builder? = null
    private var characteristics: CameraCharacteristics? = null
    private var facing = Facing.Back
    private var mode = CaptureMode.Photo
    // Each open counts up: answers for a camera closed meanwhile are dropped.
    private var generation = 0
    private var wanted: Facing? = null
    private var wantedMode = CaptureMode.Photo

    // Video: the encoder's input, kept for the session's life; the recorder and the request
    // that feeds it only while a video is recorded, and where it goes.
    private var recorderSurface: Surface? = null
    private var videoSize = Size(1920, 1080)
    private var recorder: MediaRecorder? = null
    private var record: CaptureRequest.Builder? = null
    private var videoUri: Uri? = null
    private var videoFile: ParcelFileDescriptor? = null
    private var exposureIndex = 0
    private var torchOn = false
    private var lastTilt: Int? = -1
    // The preview's surface in the session: a video's request targets the same one.
    private var previewSurface: Surface? = null
    private var zoom = 1f
    private var deviceDegrees = 0
    private var flashFor: Flash = Flash.Off
    private var soundFor = true
    private var soundForPhoto = true
    private val small = limits.small || (limits.bytes ?: Long.MAX_VALUE) < SMALL_FILE
    // Set once a video session with a stream for photos failed: this camera films without them.
    private var snapUnsupported = false
    private var waitingForExposure = false
    // How far the photo being taken is turned, in degrees clockwise.
    @Volatile private var turn = 0

    private val orientation = object : OrientationEventListener(context) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees != ORIENTATION_UNKNOWN) deviceDegrees = ((degrees + 45) / 90 * 90) % 360
            // On the main thread (the listener has no handler of its own): for the level.
            val tilt = if (degrees == ORIENTATION_UNKNOWN) null else degrees
            if (tilt != lastTilt) {
                lastTilt = tilt
                listener?.tilted(tilt)
            }
        }
    }

    init {
        texture.surfaceTextureListener = this
        // Drawn in place (K12): what the camera paints over the preview lies on it.
        host.addPlatformView(previewKey, texture, inPlace = true)
        sound.load(MediaActionSound.SHUTTER_CLICK)
        sound.load(MediaActionSound.START_VIDEO_RECORDING)
        sound.load(MediaActionSound.STOP_VIDEO_RECORDING)
    }

    override fun open(facing: Facing, mode: CaptureMode, listener: CameraListener) {
        close()
        this.listener = listener
        wanted = facing
        wantedMode = mode
        orientation.enable()
        if (texture.isAvailable) start()
        // Otherwise once the preview's surface is there: onSurfaceTextureAvailable.
    }

    @SuppressLint("MissingPermission") // The model asks for the camera before it opens it.
    private fun start() {
        val facing = wanted ?: return
        wanted = null
        val id = cameraFor(facing)
        if (id == null) {
            listener?.failed("This phone has no camera on that side.")
            return
        }
        val chars = manager.getCameraCharacteristics(id)
        characteristics = chars
        this.facing = facing
        this.mode = wantedMode
        exposureIndex = 0
        torchOn = false
        val gen = ++generation
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (gen != generation) {
                        camera.close()
                        return
                    }
                    device = camera
                    startSession(camera, chars, gen)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (gen == generation) fail("Another app uses the camera. Close that app, then try again.")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (gen == generation) {
                        fail(if (error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE) "Another app uses the camera. Close that app, then try again." else "The camera could not be opened. If it stays this way, restart the phone.")
                    }
                }
            }, main)
        } catch (e: CameraAccessException) {
            fail("The camera could not be opened. If it stays this way, restart the phone.")
        } catch (e: SecurityException) {
            fail("This phone does not let apps use the camera at the moment.")
        }
    }

    private fun startSession(camera: CameraDevice, chars: CameraCharacteristics, gen: Int) {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fail("The camera could not be opened. If it stays this way, restart the phone.")
        if (mode == CaptureMode.Video) return startVideoSession(camera, chars, map, gen)
        // 4:3, the sensor's own shape: the whole picture, as the photo will have it.
        val still = map.getOutputSizes(ImageFormat.JPEG).filter { isFourThree(it) }.maxByOrNull { it.width.toLong() * it.height }
            ?: map.getOutputSizes(ImageFormat.JPEG).maxBy { it.width.toLong() * it.height }
        val previewSize = map.getOutputSizes(SurfaceTexture::class.java)
            .filter { isFourThree(it) && it.width <= 1920 && it.height <= 1440 }
            .maxByOrNull { it.width.toLong() * it.height } ?: Size(1440, 1080)
        val surfaceTexture = texture.surfaceTexture ?: return fail("The camera could not be opened. If it stays this way, restart the phone.")
        surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val surface = Surface(surfaceTexture)
        previewSurface = surface
        val jpeg = photoReader(still)
        reader = jpeg
        val scan = if (scanUnsupported) null else scannerFor(map)
        scanner = scan
        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            if (scan != null) addTarget(scan.surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }
        preview = request
        @Suppress("DEPRECATION") // SessionConfiguration is API 28; this one runs on all.
        camera.createCaptureSession(listOfNotNull(surface, jpeg.surface, scan?.surface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (gen != generation) {
                    s.close()
                    return
                }
                session = s
                applyZoom(request)
                repeat()
                listener?.opened(info(chars))
            }

            override fun onConfigureFailed(s: CameraCaptureSession) {
                if (gen != generation) return
                if (scan != null) {
                    // A third stream is more than some cameras take: again, without the codes.
                    scanUnsupported = true
                    scan.close()
                    scanner = null
                    startSession(camera, chars, gen)
                } else {
                    fail("The camera could not be opened. If it stays this way, restart the phone.")
                }
            }
        }, main)
    }

    /** Takes the photos of [size] the camera makes, and keeps each. */
    private fun photoReader(size: Size): ImageReader {
        val jpeg = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
        jpeg.setOnImageAvailableListener({ r ->
            val image = r.acquireNextImage() ?: return@setOnImageAvailableListener
            val bytes = image.use { val buffer = it.planes[0].buffer; ByteArray(buffer.remaining()).also { b -> buffer.get(b) } }
            save(bytes)
        }, background)
        return jpeg
    }

    /**
     * The size of a photo taken while filming: the video's shape, as large as the camera's
     * largest video, which is what Android promises beside a preview and a recording.
     */
    private fun snapSize(camera: CameraDevice, map: android.hardware.camera2.params.StreamConfigurationMap): Size? {
        @Suppress("DEPRECATION") // getAll, which replaces it, is API 31.
        val largest = runCatching { CamcorderProfile.get(camera.id.toInt(), CamcorderProfile.QUALITY_HIGH) }.getOrNull()
        val width = largest?.videoFrameWidth ?: videoSize.width
        val height = largest?.videoFrameHeight ?: videoSize.height
        val sizes = map.getOutputSizes(ImageFormat.JPEG)?.filter { it.width <= width && it.height <= height } ?: return null
        return sizes.filter { it.width * videoSize.height == it.height * videoSize.width }.maxByOrNull { it.width.toLong() * it.height }
    }

    /**
     * The session for videos: the preview and the encoder's surface, both 16:9 (the preview
     * shows what the video will hold), and the photos' where the camera takes a third. No QR
     * codes meanwhile.
     */
    private fun startVideoSession(camera: CameraDevice, chars: CameraCharacteristics, map: android.hardware.camera2.params.StreamConfigurationMap, gen: Int) {
        val sizes = map.getOutputSizes(MediaRecorder::class.java) ?: emptyArray()
        val most = if (small) SMALL_WIDTH else 1920
        val fitting = sizes.filter { it.width <= most && it.height <= 1080 }
        videoSize = fitting.filter { isSixteenNine(it) }.maxByOrNull { it.width.toLong() * it.height }
            ?: fitting.maxByOrNull { it.width.toLong() * it.height } ?: Size(1280, 720)
        val previewSize = map.getOutputSizes(SurfaceTexture::class.java)
            .filter { it.width * videoSize.height == it.height * videoSize.width && it.width <= 1920 }
            .maxByOrNull { it.width.toLong() * it.height } ?: videoSize
        val surfaceTexture = texture.surfaceTexture ?: return fail("The camera could not be opened. If it stays this way, restart the phone.")
        surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val surface = Surface(surfaceTexture)
        previewSurface = surface
        val input = try {
            persistentSurface()
        } catch (e: Exception) {
            return fail("Videos cannot be recorded on this phone.")
        }
        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }
        preview = request
        // A video for another app is all it gets.
        val jpeg = if (requested || snapUnsupported) null else snapSize(camera, map)?.let { photoReader(it) }
        reader = jpeg
        @Suppress("DEPRECATION") // SessionConfiguration is API 28; this one runs on all.
        camera.createCaptureSession(listOfNotNull(surface, input, jpeg?.surface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (gen != generation) {
                    s.close()
                    return
                }
                session = s
                applyZoom(request)
                repeat()
                listener?.opened(info(chars))
            }

            override fun onConfigureFailed(s: CameraCaptureSession) {
                if (gen != generation) return
                if (jpeg != null) {
                    snapUnsupported = true
                    jpeg.close()
                    reader = null
                    startVideoSession(camera, chars, map, gen)
                } else {
                    fail("The camera could not be opened. If it stays this way, restart the phone.")
                }
            }
        }, main)
    }

    /**
     * The encoder's input surface for this session: given its size and format by a recorder
     * that is prepared and let go at once, as a session needs a surface that is ready (the way
     * of Android's own Camera2Video sample). Made for each session, as the other camera may
     * record at another size.
     */
    private fun persistentSurface(): Surface {
        recorderSurface?.release()
        recorderSurface = null
        val surface = MediaCodec.createPersistentInputSurface()
        val probe = File(context.cacheDir, "camera-probe.mp4")
        newRecorder(surface, audio = false).apply {
            setOutputFile(probe.path)
            prepare()
            release()
        }
        probe.delete()
        recorderSurface = surface
        return surface
    }

    @Suppress("DEPRECATION") // MediaRecorder(Context) is API 31.
    private fun newRecorder(surface: Surface, audio: Boolean): MediaRecorder {
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        return recorder.apply {
            if (audio) setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setVideoEncodingBitRate(if (small) SMALL_BITRATE else VIDEO_BITRATE)
            setVideoFrameRate(30)
            setVideoSize(videoSize.width, videoSize.height)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (audio) {
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(if (small) 64_000 else 128_000)
                setAudioSamplingRate(48_000)
            }
            setInputSurface(surface)
        }
    }

    override fun startRecording(audio: Boolean, sound: Boolean) {
        val camera = device
        val s = session
        val input = recorderSurface
        val chars = characteristics
        val previewRequest = preview
        val shown = previewSurface
        if (camera == null || s == null || input == null || chars == null || previewRequest == null || shown == null || mode != CaptureMode.Video) {
            listener?.captureFailed(video = true)
            return
        }
        soundFor = sound
        val sensor = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val hint = if (facing == Facing.Front) (sensor - deviceDegrees + 360) % 360 else (sensor + deviceDegrees) % 360
        // The microphone only where it is allowed: the model asked, but it may have been taken back.
        val withSound = audio && context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // Another app's video waits in the cache until the user keeps it; the camera's own goes
        // to the media store at once, pending until it is done.
        val uri = if (requested) Uri.fromFile(requestVideo()) else runCatching { newVideo() }.getOrNull()
        val file = uri?.let {
            runCatching {
                if (requested) {
                    ParcelFileDescriptor.open(requestVideo(), ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_WRITE_ONLY)
                } else {
                    context.contentResolver.openFileDescriptor(it, "w")
                }
            }.getOrNull()
        }
        if (uri == null || file == null) {
            uri?.let { discard(it) }
            listener?.captureFailed(video = true)
            return
        }
        try {
            val target = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(shown)
                addTarget(input)
                set(CaptureRequest.CONTROL_AF_MODE, previewRequest.get(CaptureRequest.CONTROL_AF_MODE) ?: CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, exposureIndex)
                if (torchOn) set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                applyZoom(this)
            }
            val next = newRecorder(input, withSound).apply {
                setOutputFile(file.fileDescriptor)
                setOrientationHint(hint)
                limits.bytes?.let { most ->
                    setMaxFileSize(most)
                    // It stopped writing by itself; what there is, is the video.
                    setOnInfoListener { full, what, _ ->
                        if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED && full === recorder) stopRecording()
                    }
                }
                prepare()
            }
            if (shouldSound(soundFor)) this.sound.play(MediaActionSound.START_VIDEO_RECORDING)
            record = target
            recorder = next
            videoUri = uri
            videoFile = file
            repeat()
            next.start()
        } catch (e: Exception) {
            recorder?.release()
            recorder = null
            record = null
            runCatching { file.close() }
            discard(uri)
            videoUri = null
            videoFile = null
            repeat()
            listener?.captureFailed(video = true)
            return
        }
        listener?.recordingStarted()
    }

    override fun pauseRecording(): Boolean = runCatching { recorder!!.pause() }.isSuccess

    override fun resumeRecording() {
        runCatching { recorder?.resume() }
    }

    override fun stopRecording() {
        val active = recorder ?: run {
            listener?.captureFailed(video = true)
            return
        }
        val uri = videoUri
        val file = videoFile
        recorder = null
        record = null
        videoUri = null
        videoFile = null
        // Stopping right after the start has no frame to keep: MediaRecorder throws, and the
        // video is not kept.
        val kept = try {
            active.stop()
            true
        } catch (e: RuntimeException) {
            false
        }
        active.release()
        runCatching { file?.close() }
        if (shouldSound(soundFor)) sound.play(MediaActionSound.STOP_VIDEO_RECORDING)
        repeat()
        if (uri == null) {
            listener?.captureFailed(video = true)
            return
        }
        if (!kept) {
            discard(uri)
            listener?.captureFailed(video = true)
            return
        }
        if (requested) {
            // A file of the cache has no thumbnail; the review shows the video's length.
            listener?.captured(Shot(uri.toString(), null, video = true))
            return
        }
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }
        listener?.captured(Shot(uri.toString(), ContentImage(context, uri, thumbnail = true), video = true))
    }

    /** Where a video for another app waits until the user keeps it. */
    private fun requestVideo() = File(context.cacheDir, "camera-request.mp4")

    /** A video that is not kept: its file in the cache, or its pending row in the media store. */
    private fun discard(uri: Uri) {
        if (uri.scheme == "file") {
            uri.path?.let { File(it).delete() }
        } else {
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    /** A new, still pending video in `DCIM/Camera`. */
    private fun newVideo(): Uri? {
        val name = "VID_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/Camera")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        return context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
    }

    override fun exposure(ev: Float) {
        val step = characteristics?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: return
        val range = characteristics?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: return
        exposureIndex = Math.round(ev / step).coerceIn(range.lower, range.upper)
        preview?.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, exposureIndex)
        record?.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, exposureIndex)
        repeat()
    }

    override fun torch(on: Boolean) {
        if (characteristics?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) return
        torchOn = on
        val flash = if (on) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
        preview?.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        preview?.set(CaptureRequest.FLASH_MODE, flash)
        record?.set(CaptureRequest.FLASH_MODE, flash)
        repeat()
    }

    /** A reader of small frames (at most 1280 wide, 4:3 where it can) for the QR codes. */
    private fun scannerFor(map: android.hardware.camera2.params.StreamConfigurationMap): ImageReader? {
        val sizes = map.getOutputSizes(ImageFormat.YUV_420_888) ?: return null
        val size = sizes.filter { isFourThree(it) && it.width <= 1280 }.maxByOrNull { it.width }
            ?: sizes.filter { it.width <= 1280 }.maxByOrNull { it.width } ?: return null
        val scan = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        scan.setOnImageAvailableListener({ r -> scanFrame(r) }, scanHandler)
        return scan
    }

    /** On the scanner's thread: a QR code in the frame goes to the listener. */
    private fun scanFrame(r: ImageReader) {
        val image = try { r.acquireLatestImage() } catch (e: IllegalStateException) { null } ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (!scanning || now - lastScan < SCAN_MILLIS) {
            image.close()
            return
        }
        lastScan = now
        val width = image.width
        val height = image.height
        // The Y plane alone is the frame's grey picture, all a QR code needs.
        image.use {
            val plane = it.planes[0]
            val buffer = plane.buffer
            val stride = plane.rowStride
            if (luminance.size != width * height) luminance = ByteArray(width * height)
            if (stride == width) {
                buffer.get(luminance, 0, width * height)
            } else {
                for (row in 0 until height) {
                    buffer.position(row * stride)
                    buffer.get(luminance, row * width, width)
                }
            }
        }
        val text = try {
            val source = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
            qr.decode(BinaryBitmap(HybridBinarizer(source)), qrHints).text
        } catch (e: ReaderException) {
            null
        } finally {
            qr.reset()
        }
        if (text != null) main.post { if (scanning) listener?.codeSeen(text) }
    }

    override fun scanCodes(on: Boolean) {
        scanning = on
    }

    override fun openCode(code: ScannedCode) = onOpenCode(code)

    private fun info(chars: CameraCharacteristics): CameraInfo {
        val (min, max) = zoomRange(chars)
        val other = if (facing == Facing.Back) Facing.Front else Facing.Back
        val step = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        return CameraInfo(
            hasOtherSide = cameraFor(other) != null,
            hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
            minZoom = min,
            maxZoom = max,
            aspect = if (mode == CaptureMode.Video) videoSize.width.toFloat() / videoSize.height else 4f / 3f,
            minExposure = if (range != null && step > 0f) range.lower * step else 0f,
            maxExposure = if (range != null && step > 0f) range.upper * step else 0f,
            exposureStep = if (step > 0f) step else 1f / 3f,
            photoWhileFilming = mode == CaptureMode.Video && reader != null,
        )
    }

    private fun zoomRange(chars: CameraCharacteristics): Pair<Float, Float> {
        if (Build.VERSION.SDK_INT >= 30) {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { return it.lower to it.upper }
        }
        return 1f to (chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
    }

    private fun cameraFor(facing: Facing): String? {
        val lens = if (facing == Facing.Back) CameraCharacteristics.LENS_FACING_BACK else CameraCharacteristics.LENS_FACING_FRONT
        // The first of a side is its main camera; the phone's lens switching works within it
        // through the zoom ratio (0.6 is the wide lens on a phone that has one).
        return manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == lens }
    }

    private fun repeat() {
        val s = session ?: return
        // While a video is recorded, its request (the preview and the encoder) repeats.
        val request = record ?: preview ?: return
        try {
            s.setRepeatingRequest(request.build(), exposureWatcher, main)
        } catch (e: Exception) {
            // Closed meanwhile.
        }
    }

    override fun close() {
        // A video being recorded is kept: the app went away, or the camera turned.
        if (recorder != null) stopRecording()
        generation++
        wanted = null
        waitingForExposure = false
        orientation.disable()
        lastTilt = -1
        try {
            session?.close()
        } catch (e: Exception) {
        }
        device?.close()
        reader?.close()
        scanner?.close()
        session = null
        device = null
        reader = null
        scanner = null
        preview = null
        previewSurface?.release()
        previewSurface = null
        recorderSurface?.release()
        recorderSurface = null
    }

    override fun zoom(ratio: Float) {
        zoom = ratio
        val request = preview ?: return
        applyZoom(request)
        record?.let { applyZoom(it) }
        repeat()
    }

    private fun applyZoom(request: CaptureRequest.Builder) {
        if (Build.VERSION.SDK_INT >= 30) {
            request.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
            return
        }
        val active = characteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val z = zoom.coerceAtLeast(1f)
        val w = (active.width() / z).toInt()
        val h = (active.height() / z).toInt()
        val left = (active.width() - w) / 2
        val top = (active.height() - h) / 2
        request.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + w, top + h))
    }

    override fun focus(x: Float, y: Float) {
        val request = preview ?: return
        val s = session ?: return
        val chars = characteristics ?: return
        val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        // From the upright preview to the sensor, which lies turned by its orientation, and
        // mirrored for the front camera.
        val ux = if (facing == Facing.Front) 1 - x else x
        val (sx, sy) = when (chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) {
            90 -> y to 1 - ux
            180 -> 1 - ux to 1 - y
            270 -> 1 - y to ux
            else -> ux to y
        }
        val half = (minOf(active.width(), active.height()) * 0.08f).toInt()
        val cx = (sx * active.width()).toInt().coerceIn(half, active.width() - half)
        val cy = (sy * active.height()).toInt().coerceIn(half, active.height() - half)
        val region = arrayOf(MeteringRectangle(cx - half, cy - half, half * 2, half * 2, MeteringRectangle.METERING_WEIGHT_MAX - 1))
        // While a video is recorded, its request repeats: both learn the point.
        val builders = listOfNotNull(request, record)
        for (builder in builders) {
            if ((chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) builder.set(CaptureRequest.CONTROL_AF_REGIONS, region)
            if ((chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) builder.set(CaptureRequest.CONTROL_AE_REGIONS, region)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
        }
        val trigger = record ?: request
        try {
            // Stopping the repeating request would leave a gap in a video being recorded.
            if (record == null) s.stopRepeating()
            trigger.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            s.capture(trigger.build(), null, main)
            trigger.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            repeat()
        } catch (e: Exception) {
            return
        }
        // Back to following the scene a while later, as cameras do once the subject moves.
        val gen = generation
        main.postDelayed({
            if (gen != generation) return@postDelayed
            val following = if (mode == CaptureMode.Video) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            preview?.set(CaptureRequest.CONTROL_AF_MODE, following)
            record?.set(CaptureRequest.CONTROL_AF_MODE, following)
            repeat()
        }, REFOCUS_MILLIS)
    }

    // Android 13 says where the law wants every photo heard; before it, the old property.
    override val soundRequired: Boolean
        get() = if (Build.VERSION.SDK_INT >= 33) MediaActionSound.mustPlayShutterSound() else false

    override fun capture(flash: Flash, sound: Boolean) {
        soundForPhoto = sound
        val request = preview
        val s = session
        if (request == null || s == null) {
            listener?.captureFailed(video = false)
            return
        }
        flashFor = flash
        if (record != null) {
            takeStill()
            return
        }
        val hasFlash = characteristics?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        if (!hasFlash || flash == Flash.Off) {
            takeStill()
            return
        }
        // With a flash the exposure is measured first, with the flash's short burst; the photo
        // follows once the camera says it is done (or after a second, should it not say).
        request.set(CaptureRequest.CONTROL_AE_MODE, aeMode(flash))
        request.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START)
        waitingForExposure = true
        try {
            s.capture(request.build(), exposureWatcher, main)
        } catch (e: Exception) {
            waitingForExposure = false
            listener?.captureFailed(video = false)
            return
        }
        request.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE)
        repeat()
        val gen = generation
        main.postDelayed({ if (gen == generation && waitingForExposure) exposed() }, 1000)
    }

    private val exposureWatcher = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (!waitingForExposure) return
            val state = result.get(CaptureResult.CONTROL_AE_STATE) ?: return
            if (state != CaptureResult.CONTROL_AE_STATE_PRECAPTURE && state != CaptureResult.CONTROL_AE_STATE_SEARCHING) exposed()
        }
    }

    private fun exposed() {
        waitingForExposure = false
        takeStill()
    }

    // MediaActionSound always plays as "enforced audible", through silent mode too, so the
    // ringer is asked here: a silenced phone takes its photos silently, unless the law says no.
    private fun shouldSound(wanted: Boolean): Boolean {
        if (soundRequired) return true
        if (!wanted) return false
        val audio = context.getSystemService(AudioManager::class.java) ?: return true
        return audio.ringerMode == AudioManager.RINGER_MODE_NORMAL
    }

    private fun aeMode(flash: Flash) = when (flash) {
        Flash.Off -> CaptureRequest.CONTROL_AE_MODE_ON
        Flash.Auto -> CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
        Flash.On -> CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
    }

    private fun takeStill() {
        val camera = device
        val s = session
        val jpeg = reader
        val chars = characteristics
        if (camera == null || s == null || jpeg == null || chars == null) {
            listener?.captureFailed(video = false)
            return
        }
        val sensor = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        // Written into the photo's EXIF by save, not asked of the camera: the S24's ignores
        // JPEG_ORIENTATION and keeps the sensor's landscape.
        turn = if (facing == Facing.Front) (sensor - deviceDegrees + 360) % 360 else (sensor + deviceDegrees) % 360
        val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        try {
            val filming = record != null
            val still = camera.createCaptureRequest(if (filming) CameraDevice.TEMPLATE_VIDEO_SNAPSHOT else CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(jpeg.surface)
                if (filming) {
                    // This one picture goes into the preview and the video too: left out, both
                    // would miss it.
                    previewSurface?.let { addTarget(it) }
                    recorderSurface?.let { addTarget(it) }
                    if (torchOn) set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                }
                set(CaptureRequest.JPEG_ORIENTATION, 0)
                set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                set(CaptureRequest.CONTROL_AF_MODE, preview?.get(CaptureRequest.CONTROL_AF_MODE) ?: CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, if (hasFlash && !filming) aeMode(flashFor) else CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, exposureIndex)
                applyZoom(this)
            }
            s.capture(still.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                    if (shouldSound(soundForPhoto)) sound.play(MediaActionSound.SHUTTER_CLICK)
                }

                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: android.hardware.camera2.CaptureFailure) {
                    listener?.captureFailed(video = false)
                }
            }, main)
        } catch (e: Exception) {
            listener?.captureFailed(video = false)
        }
    }

    /** On the camera's thread: the photo into the media store, or for a request into the cache. */
    private fun save(taken: ByteArray) {
        val bytes = runCatching { turned(taken, turn) }.getOrDefault(taken)
        if (requested) {
            val file = File(context.cacheDir, "camera-request.jpg")
            val ok = runCatching { file.writeBytes(bytes) }.isSuccess
            main.post {
                if (ok) listener?.captured(Shot(Uri.fromFile(file).toString(), ContentImage(context, Uri.fromFile(file))))
                else listener?.captureFailed(video = false)
            }
            return
        }
        val uri = runCatching { store(bytes) }.getOrNull()
        main.post {
            if (uri != null) listener?.captured(Shot(uri.toString(), ContentImage(context, uri)))
            else listener?.captureFailed(video = false)
        }
    }

    /** [bytes] with an EXIF orientation that turns them by [degrees] when shown. */
    private fun turned(bytes: ByteArray, degrees: Int): ByteArray {
        if (degrees == 0) return bytes
        val file = File(context.cacheDir, "camera-turn.jpg")
        file.writeBytes(bytes)
        val exif = ExifInterface(file)
        exif.setAttribute(
            ExifInterface.TAG_ORIENTATION,
            when (degrees) {
                90 -> ExifInterface.ORIENTATION_ROTATE_90
                180 -> ExifInterface.ORIENTATION_ROTATE_180
                else -> ExifInterface.ORIENTATION_ROTATE_270
            }.toString(),
        )
        exif.saveAttributes()
        return file.readBytes().also { file.delete() }
    }

    private fun store(bytes: ByteArray): Uri? {
        val name = "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/Camera")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        // Before Android 10 this needs the storage permission, which the example does not ask
        // for: there the photo is not kept, and the camera says so.
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)!!.use { it.write(bytes) }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            return null
        }
        if (Build.VERSION.SDK_INT >= 29) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }
        return uri
    }

    override fun review(shot: Shot) = onReview(Uri.parse(shot.uri))

    override fun openGallery() = onGallery()

    /**
     * The newest photo or video of the library, as kpui Photos sorts it (when it was taken, or
     * added for a screenshot). The app shares the gallery's package, so it sees what the
     * gallery was allowed to; without that, only what the camera took itself.
     */
    override suspend fun newest(): Shot? = withContext(Dispatchers.IO) {
        val columns = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED,
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"
        var best: Pair<Long, Boolean>? = null
        var bestTaken = Long.MIN_VALUE
        try {
            // The newest additions hold the newest photo: a few of them are enough.
            context.contentResolver.query(MediaStore.Files.getContentUri("external"), columns, selection, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                var rows = 0
                while (c.moveToNext() && rows++ < NEWEST_ROWS) {
                    val taken = c.getLong(2).takeIf { it > 0 } ?: (c.getLong(3) * 1000)
                    if (taken > bestTaken) {
                        bestTaken = taken
                        best = c.getLong(0) to (c.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
                    }
                }
            }
        } catch (e: SecurityException) {
            return@withContext null
        }
        val (id, video) = best ?: return@withContext null
        val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = android.content.ContentUris.withAppendedId(base, id)
        Shot(uri.toString(), ContentImage(context, uri, thumbnail = true), video = video)
    }

    override fun deliver(shot: Shot) = onDeliver(if (shot.video) requestVideo() else File(context.cacheDir, "camera-request.jpg"))

    private fun fail(reason: String) {
        close()
        listener?.failed(reason)
    }

    /** Frees the camera's thread and sound: the activity ends. */
    fun release() {
        close()
        host.removePlatformView(previewKey)
        sound.release()
        thread.quitSafely()
        scanThread.quitSafely()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (wanted != null) start()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        // The preview went away while the camera ran into it: closed, and opened again once
        // the surface is back, as the model knows nothing of it.
        if (device != null) {
            val side = facing
            close()
            wanted = side
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    private companion object {
        const val REFOCUS_MILLIS = 4000L

        /** How often a frame is read for codes: three times a second is quick enough to feel instant. */
        const val SCAN_MILLIS = 300L

        fun isFourThree(size: Size) = size.width * 3 == size.height * 4

        fun isSixteenNine(size: Size) = size.width * 9 == size.height * 16

        /** How many of the newest additions are looked at for the newest photo. */
        const val NEWEST_ROWS = 50

        /** About what phones record 1080p at. */
        const val VIDEO_BITRATE = 17_000_000

        /** A video for sending: 640 pixels wide, a megabyte for about seven seconds. */
        const val SMALL_WIDTH = 640
        const val SMALL_BITRATE = 1_000_000

        /** Below this many bytes a large video would end after a few seconds. */
        const val SMALL_FILE = 20_000_000L
    }
}
