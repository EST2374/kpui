package dev.kpui.examples.android

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.android.AndroidSettingsHost
import dev.kpui.examples.apps.Feedback

/**
 * What every app shares is set once here, before any activity starts, in each of the two
 * processes: the main one with the home screen and most apps, and `:media` with the camera and
 * the photos, whose memory Android can take back while the home screen stays. Between the two
 * only the settings are shared; anything else kept in an `object` exists twice.
 *
 * Beside the settings' host that is where the apps' feedback buttons send their reports
 * (Feedback.kt): the feedback service a build names, the phone's mail app, or the browser.
 */
class ExamplesApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        @OptIn(ExperimentalKpuiApi::class)
        Kpui.settingsHost = AndroidSettingsHost(this)
        Feedback.platform = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, ${Build.MODEL})"
        // The APK's versionName is kpui's version (examples/android/build.gradle.kts).
        packageManager.getPackageInfo(packageName, 0).versionName?.let { Feedback.version = it }
        // Where a build names the project's feedback service (the manifest's meta-data, from
        // -Pkpui.feedbackServer=...); without one the reports go by mail.
        Feedback.server = runCatching {
            packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA).metaData?.getString("dev.kpui.feedback.server")
        }.getOrNull()?.takeIf { it.isNotBlank() }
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
        Feedback.openMail = { address ->
            // SENDTO with a mailto: address reaches mail apps only, not everything that shares text.
            val write = Intent(Intent.ACTION_SENDTO, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(write)
                true
            } catch (e: ActivityNotFoundException) {
                false
            } catch (e: SecurityException) {
                false
            }
        }
    }
}
