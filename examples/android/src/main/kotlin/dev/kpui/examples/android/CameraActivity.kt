package dev.kpui.examples.android

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Process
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
import dev.kpui.examples.apps.camera.CaptureAnswer
import dev.kpui.examples.apps.camera.CaptureMode
import dev.kpui.examples.apps.camera.CaptureOutput
import dev.kpui.examples.apps.camera.OutputPlace
import dev.kpui.examples.apps.camera.ScannedCode
import dev.kpui.examples.apps.camera.VideoLimits
import dev.kpui.examples.apps.launcher.AppJob
import java.io.File

/**
 * The camera of APPS-ROADMAP.md (W6). It answers the launcher, the camera key's
 * `STILL_IMAGE_CAMERA`, `VIDEO_CAMERA` (which opens in video), and other apps'
 * `IMAGE_CAPTURE` and `VIDEO_CAPTURE`: for those it shows the photo or video taken to keep or
 * to take again, and hands it over into their `EXTRA_OUTPUT` (or as a small picture, or a
 * video of the media store, for an app that gave none). The place an app names has to be one
 * that app could have written itself ([CaptureOutput]): the camera does not lend it its rights.
 * A video keeps to the length, the size and the quality they ask for (`EXTRA_DURATION_LIMIT`,
 * `EXTRA_SIZE_LIMIT`, `EXTRA_VIDEO_QUALITY`).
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

    // Where the asking app wants the photo or video, if it named a place.
    private val output: Uri? by lazy { if (requested) intent.getParcelableExtraCompat(MediaStore.EXTRA_OUTPUT) else null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Said before the photo is taken, not after it: the app that asked gets nothing.
        if (output?.let { outputOf(it).allowed } == false) {
            Toast.makeText(this, "kpui Camera cannot save a photo where this app asked for it", Toast.LENGTH_LONG).show()
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        // The view first, then the model: the camera adds its preview to the view as it is
        // made, and `setKpuiContent` makes the root before it returns the view.
        view = KpuiView(this)
        view.setContent(CameraView(model))
        setContentView(view)
        drawBehindSystemBars()
    }

    override fun onResume() {
        super.onResume()
        ChosenApps.refresh(this)
        model.resume()
    }

    // The camera is given back whenever the app is not in front, so another app can have it.
    override fun onPause() {
        model.pause()
        super.onPause()
    }

    override fun onDestroy() {
        // Without a view the camera was never made: the asking app's place was refused.
        if (::view.isInitialized) model.release()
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
        val job = when (code) {
            is ScannedCode.Place -> AppJob.Maps
            is ScannedCode.Event -> AppJob.Calendar
            else -> null
        }
        if (!ChosenApps.open(this, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), job)) tell(this, NO_APP)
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

    /** The photos app, when the library has nothing to show yet: the chosen one, else kpui's. */
    private fun gallery() {
        val chosen = ChosenApps.of(AppJob.Photos)?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(it) }
        startFirst(this, *listOfNotNull(chosen, Intent(this, GalleryActivity::class.java)).toTypedArray())
    }

    /** The last photo in the chosen photos app, else in kpui's viewer, among the others of the library (G6). */
    private fun review(uri: Uri) {
        val open = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ChosenApps.open(this, open, AppJob.Photos, PhotoViewerActivity::class.java)
    }

    /** The photo or video for the app that asked, then back to it. */
    private fun deliver(file: File) {
        val output = output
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
            // No place given: a small picture in the answer, as Android's own camera does. How
            // small follows the photo: an answer that is too large never arrives.
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, size)
            val options = BitmapFactory.Options().apply { inSampleSize = CaptureAnswer.divisor(size.outWidth, size.outHeight) }
            val small = BitmapFactory.decodeFile(file.path, options)
            if (small != null) result.putExtra("data", small)
            small != null
        }
        file.delete()
        // The app that asked gets a cancelled answer, which says nothing to the user.
        if (!ok) tell(this, "It could not be handed to the other app. There may be too little free space")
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

    /**
     * What the system knows of [uri], the place another app named: whose it is, and whether that
     * app could write there itself. What cannot be found out counts against the place.
     */
    private fun outputOf(uri: Uri): CaptureOutput {
        // Known only for an app that waits for the answer, as every app that wants a photo does.
        val asker = callingPackage
        val askerUid = asker?.let { runCatching { packageManager.getPackageUid(it, 0) }.getOrNull() }
        // "10@media" is the library too, of another user of the phone.
        val authority = uri.authority?.substringAfterLast('@')
        val ownerUid = authority?.let { runCatching { packageManager.resolveContentProvider(it, 0) }.getOrNull() }?.applicationInfo?.uid
        val place = when {
            authority == MediaStore.AUTHORITY -> OutputPlace.Library
            ownerUid == Process.myUid() -> OutputPlace.ThisApp
            ownerUid != null && ownerUid == askerUid -> OutputPlace.Asker
            else -> OutputPlace.Other
        }
        var madeByAsker = false
        var empty = false
        if (place == OutputPlace.Library && uri.scheme == "content") {
            val columns = if (android.os.Build.VERSION.SDK_INT >= 29) {
                arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
            } else {
                arrayOf(MediaStore.MediaColumns.SIZE)
            }
            runCatching {
                contentResolver.query(uri, columns, null, null, null)?.use { row ->
                    // One item, not a whole table of them.
                    if (row.count == 1 && row.moveToFirst()) {
                        empty = !row.isNull(0) && row.getLong(0) == 0L
                        madeByAsker = columns.size > 1 && asker != null && row.getString(1) == asker
                    }
                }
            }
        }
        val askerMayWrite = askerUid != null && uri.scheme == "content" && mayWrite(uri, askerUid)
        return CaptureOutput(uri.scheme, place, fromThisApp = asker == packageName, askerMayWrite = askerMayWrite, madeByAsker = madeByAsker, empty = empty)
    }

    // Android 15 answers for an app's every right to an address, also those the address's
    // owner decides itself (the library does); before it, only for rights given for this very
    // address, such as a file the user picked for that app.
    private fun mayWrite(uri: Uri, uid: Int): Boolean {
        val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val all = android.os.Build.VERSION.SDK_INT >= 35 &&
            runCatching { checkContentUriPermissionFull(uri, -1, uid, write) }.getOrNull() == PackageManager.PERMISSION_GRANTED
        return all || runCatching { checkUriPermission(uri, -1, uid, write) }.getOrNull() == PackageManager.PERMISSION_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun Intent.getParcelableExtraCompat(name: String): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= 33) getParcelableExtra(name, Uri::class.java) else getParcelableExtra(name)
}
