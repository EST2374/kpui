package dev.kpui.examples.android

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import dev.kpui.examples.apps.Feedback

/**
 * The examples' process: what every app shares is set once here, before any activity starts.
 * Today that is where the apps' feedback buttons send their reports (Feedback.kt).
 */
class ExamplesApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Feedback.platform = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, ${Build.MODEL})"
        // The APK's versionName is kpui's version (examples/android/build.gradle.kts).
        packageManager.getPackageInfo(packageName, 0).versionName?.let { Feedback.version = it }
        Feedback.open = { address ->
            val view = Intent(Intent.ACTION_VIEW, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(view)
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, "No browser to open the report in", Toast.LENGTH_SHORT).show()
            } catch (e: SecurityException) {
                Toast.makeText(this, "No browser to open the report in", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
