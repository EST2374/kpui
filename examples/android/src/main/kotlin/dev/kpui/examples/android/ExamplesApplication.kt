package dev.kpui.examples.android

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import android.widget.Toast
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.android.AndroidSettingsHost
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.Feedback
import dev.kpui.examples.apps.Moving
import dev.kpui.examples.apps.TimeStyle
import dev.kpui.examples.apps.WhatsNew
import dev.kpui.examples.statusbar.StatusBarTeller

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
        // The shape and the colour the user picked for all apps, before the first one shows.
        AppLook.keepIn(Kpui.settings(AppLook.STORE))
        // Times as the phone's own clock shows them, which the user can switch while an app is open.
        TimeStyle.twelveHours = { !DateFormat.is24HourFormat(this) }
        LookProvider.announceChanges(this)
        LookFollower.start(this)
        // Over an app kpui's own status bar takes the app's colour.
        StatusBarTeller.start(this)
        Feedback.platform = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, ${Build.MODEL})"
        val named = runCatching { packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA).metaData }.getOrNull()
        // The development APK's versionName is kpui's version (examples/android/build.gradle.kts).
        // A released app has a version of its own and names the kpui in it beside that.
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        val kpui = named?.getString("dev.kpui.version")
        if (kpui != null) Feedback.version = "$kpui ($packageName $version)" else if (version != null) Feedback.version = version
        // Where a build names the project's feedback service (the manifest's meta-data, from
        // -Pkpui.feedbackServer=...); without one the reports go by mail.
        Feedback.server = named?.getString("dev.kpui.feedback.server")?.takeIf { it.isNotBlank() }
        // A released app carries its version's changelog (examples/released-apps/build.gradle.kts).
        if (kpui != null) startWhatsNew()
        // The test build hands its settings over, a released app takes its own (R4).
        if (kpui == null) Moving.start(AndroidMoving(this), null)
        else AndroidMoving.storeOf(packageName)?.let { Moving.start(AndroidMoving(this), it) }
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

    @Suppress("DEPRECATION")
    private fun startWhatsNew() {
        val info = packageManager.getPackageInfo(packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
        val changelog = runCatching { assets.open("whats-new.txt").bufferedReader().use { it.readText() } }.getOrNull()
        WhatsNew.start(code, changelog, Kpui.settings("updates"))
    }
}
