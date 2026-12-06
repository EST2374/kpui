package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import dev.kpui.PlatformRequest
import dev.kpui.android.ActivityResultRequest
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.PlatformAsker

/**
 * The apps' [PlatformAsker] on Android: asks through the activity's [KpuiView], which may be made
 * after the model (the view shows the model), and opens the app's page in the system's settings.
 */
class AndroidAsker(private val activity: Activity, private val view: () -> KpuiView) : PlatformAsker {
    override suspend fun <A> ask(request: PlatformRequest<A>): A = view().ask(request)

    override suspend fun openSettings() {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
        view().ask(ActivityResultRequest(details))
    }
}
