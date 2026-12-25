package dev.kpui.examples.android

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.android.drawBehindSystemBars
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.CameraView
import dev.kpui.examples.apps.camera.CaptureMode
import dev.kpui.examples.apps.camera.ScannedCode
import dev.kpui.examples.apps.camera.VideoLimits
import java.io.File

/**
 * The camera of APPS-ROADMAP.md (W6). It answers the launcher, the camera key's
 * `STILL_IMAGE_CAMERA`, `VIDEO_CAMERA` (which opens in video), and other apps'
 * `IMAGE_CAPTURE` and `VIDEO_CAPTURE`: for those it shows the photo or video taken to keep or
 * to take again, and hands it over into their `EXTRA_OUTPUT` (or as a small picture, or a
 * video of the media store, for an app that gave none). A video keeps to the length, the size
 * and the quality they ask for (`EXTRA_DURATION_LIMIT`, `EXTRA_SIZE_LIMIT`,
 * `EXTRA_VIDEO_QUALITY`).
 */
class CameraActivity : Activity() {
    private lateinit var view: KpuiView
    private lateinit var camera: AndroidCamera

    private val requested get() = intent?.action == MediaStore.ACTION_IMAGE_CAPTURE || intent?.action == MediaStore.ACTION_VIDEO_CAPTURE

    private val video get() = intent?.action == MediaStore.ACTION_VIDEO_CAPTURE || intent?.action == MediaStore.INTENT_ACTION_VIDEO_CAMERA

    /** How long, how large and how good a video the app that asks for one wants. */
    private val limits by lazy {
        val extras = intent?.extras
        if (intent?.action != MediaStore.ACTION_VIDEO_CAPTURE || extras == null) return@lazy VideoLimits()
        // Apps put the size in as an int as well as the long it should be.
        @Suppress("DEPRECATION")
        val bytes = (extras.get(MediaStore.EXTRA_SIZE_LIMIT) as? Number)?.toLong()
        VideoLimits(
            seconds = extras.getInt(MediaStore.EXTRA_DURATION_LIMIT).takeIf { it > 0 },
            bytes = bytes?.takeIf { it > 0 },
            // 0 for a message, 1 for the best; without a word, the best.
            small = extras.getInt(MediaStore.EXTRA_VIDEO_QUALITY, 1) == 0,
        )
    }

    private val model by lazy {
        camera = AndroidCamera(this, view, requested, onReview = ::review, onDeliver = ::deliver, onOpenCode = ::openCode, onGallery = ::gallery, limits = limits)
        CameraModel(
            camera, Kpui.settings("camera"), AndroidAsker(this) { view },
            request = requested, startIn = if (video) CaptureMode.Video else CaptureMode.Photo,
            limits = limits,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The view first, then the model: the camera adds its preview to the view as it is
        // made, and `setKpuiContent` makes the root before it returns the view.
        view = KpuiView(this)
        view.setContent(CameraView(model))
        setContentView(view)
        drawBehindSystemBars()
    }

    override fun onResume() {
        super.onResume()
        model.resume()
    }

    // The camera is given back whenever the app is not in front, so another app can have it.
    override fun onPause() {
        model.pause()
        super.onPause()
    }

    override fun onDestroy() {
        model.release()
        if (::camera.isInitialized) camera.release()
        super.onDestroy()
    }

    // The volume keys take a photo, as on every phone's camera; holding one does not repeat.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_CAMERA) {
            if (event.repeatCount == 0) model.shutter()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_CAMERA) return true
        return super.onKeyUp(keyCode, event)
    }

    /** What a QR code holds, in the app that opens it. */
    private fun openCode(code: ScannedCode) {
        val intent = when (code) {
            is ScannedCode.Link -> Intent(Intent.ACTION_VIEW, Uri.parse(code.url))
            is ScannedCode.Phone -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", code.number, null))
            is ScannedCode.Email -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", code.address, null))
            is ScannedCode.Place -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:${code.latitude},${code.longitude}?q=${code.latitude},${code.longitude}"))
            // Joining needs the system's question; the Wi-Fi settings are one tap from it.
            is ScannedCode.Wifi -> Intent(Settings.ACTION_WIFI_SETTINGS)
            // The system finishes a passkey sign-in (Google Play services on Android 14+ hands
            // it to the passkey provider); the phone's own camera does the same.
            is ScannedCode.Passkey -> Intent(Intent.ACTION_VIEW, Uri.parse(code.text.trim()))
            // An authenticator app (Google Authenticator, Aegis, 2FAS, ...) takes otpauth links.
            is ScannedCode.OneTimeCodes -> Intent(Intent.ACTION_VIEW, Uri.parse(code.text.trim()))
            is ScannedCode.Sms -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", code.number, null))
                .putExtra("sms_body", code.message)
            is ScannedCode.Contact -> Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
                .putExtra(ContactsContract.Intents.Insert.NAME, code.name)
                .apply {
                    code.phone?.let { putExtra(ContactsContract.Intents.Insert.PHONE, it) }
                    code.email?.let { putExtra(ContactsContract.Intents.Insert.EMAIL, it) }
                }
            is ScannedCode.Event -> Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, code.summary)
                .apply {
                    code.location?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
                    millisOf(code.start)?.let { putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
                    millisOf(code.end)?.let { putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
                }
            is ScannedCode.Text -> return
        }
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "No app opens this", Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            Toast.makeText(this, "No app opens this", Toast.LENGTH_SHORT).show()
        }
    }

    /** An iCalendar time ("20261224T180000", "...Z" in UTC, or a day) in milliseconds, or `null`. */
    private fun millisOf(value: String?): Long? {
        if (value == null) return null
        val utc = value.endsWith("Z")
        val digits = value.removeSuffix("Z")
        val pattern = if ('T' in digits) "yyyyMMdd'T'HHmmss" else "yyyyMMdd"
        val format = java.text.SimpleDateFormat(pattern, java.util.Locale.ROOT)
        if (utc) format.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return runCatching { format.parse(digits)?.time }.getOrNull()
    }

    /** kpui Photos, when the library has nothing to show yet. */
    private fun gallery() {
        startActivity(Intent(this, GalleryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The last photo in kpui's viewer, among the others of the library (G6). */
    private fun review(uri: Uri) {
        val open = Intent(Intent.ACTION_VIEW, uri)
            .setComponent(ComponentName(this, PhotoViewerActivity::class.java))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(open)
    }

    /** The photo or video for the app that asked, then back to it. */
    private fun deliver(file: File) {
        val output = intent.getParcelableExtraCompat(MediaStore.EXTRA_OUTPUT)
        val result = Intent()
        val ok = if (output != null) {
            runCatching { contentResolver.openOutputStream(output)!!.use { file.inputStream().use { input -> input.copyTo(it) } } }.isSuccess
                .also { result.data = output; result.clipData = ClipData.newRawUri("", output) }
        } else if (file.extension == "mp4") {
            // No place given for a video: kept in the media store, and its address in the
            // answer with the right to read it, as Android's own camera answers.
            val kept = runCatching { keepVideo(file) }.getOrNull()
            if (kept != null) {
                result.data = kept
                result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            kept != null
        } else {
            // No place given: a small picture in the answer, as Android's own camera does.
            val options = BitmapFactory.Options().apply { inSampleSize = 8 }
            val small = BitmapFactory.decodeFile(file.path, options)
            if (small != null) result.putExtra("data", small)
            small != null
        }
        file.delete()
        setResult(if (ok) RESULT_OK else RESULT_CANCELED, result)
        finish()
    }

    /** [file] as a video of `DCIM/Camera`; its address in the media store. */
    private fun keepVideo(file: File): Uri? {
        val name = "VID_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".mp4"
        val values = android.content.ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_DCIM + "/Camera")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            return null
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            contentResolver.update(uri, android.content.ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }
        return uri
    }

    @Suppress("DEPRECATION")
    private fun Intent.getParcelableExtraCompat(name: String): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= 33) getParcelableExtra(name, Uri::class.java) else getParcelableExtra(name)
}
