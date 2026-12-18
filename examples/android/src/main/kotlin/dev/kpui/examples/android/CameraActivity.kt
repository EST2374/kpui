package dev.kpui.examples.android

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.CameraView
import dev.kpui.examples.apps.camera.ScannedCode
import java.io.File

/**
 * The camera of APPS-ROADMAP.md (W6). It answers the launcher, the camera key's
 * `STILL_IMAGE_CAMERA` and other apps' `IMAGE_CAPTURE`: for those it shows the photo taken
 * to keep or to take again, and hands it over into their `EXTRA_OUTPUT` (or as a small
 * picture, for an app that gave none).
 */
class CameraActivity : Activity() {
    private lateinit var view: KpuiView
    private lateinit var camera: AndroidCamera

    private val requested get() = intent?.action == MediaStore.ACTION_IMAGE_CAPTURE

    private val model by lazy {
        camera = AndroidCamera(this, view, requested, onReview = ::review, onDeliver = ::deliver, onOpenCode = ::openCode, onGallery = ::gallery)
        CameraModel(camera, Kpui.settings("camera"), AndroidAsker(this) { view }, request = requested)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The view first, then the model: the camera adds its preview to the view as it is
        // made, and `setKpuiContent` makes the root before it returns the view.
        view = KpuiView(this)
        view.setContent(CameraView(model))
        setContentView(view)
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

    /** The photo for the app that asked, then back to it. */
    private fun deliver(file: File) {
        val output = intent.getParcelableExtraCompat(MediaStore.EXTRA_OUTPUT)
        val result = Intent()
        val ok = if (output != null) {
            runCatching { contentResolver.openOutputStream(output)!!.use { file.inputStream().use { input -> input.copyTo(it) } } }.isSuccess
                .also { result.data = output; result.clipData = ClipData.newRawUri("", output) }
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

    @Suppress("DEPRECATION")
    private fun Intent.getParcelableExtraCompat(name: String): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= 33) getParcelableExtra(name, Uri::class.java) else getParcelableExtra(name)
}
