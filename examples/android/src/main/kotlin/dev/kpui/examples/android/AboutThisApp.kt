package dev.kpui.examples.android

import android.content.Context
import dev.kpui.backend.AppInfo
import dev.kpui.examples.apps.Feedback

/** This app as it introduces itself to kpui-backend, and where its update is. */
internal fun appInfo(context: Context): AppInfo {
    val id = context.packageName
    val version = context.packageManager.getPackageInfo(id, 0).versionName ?: "0"
    // A released app is named by its id, dev.kpui.<app>; the development APK holds them all.
    val name = id.removePrefix("dev.kpui.").takeIf { id.startsWith("dev.kpui.") && !it.startsWith("examples") }
    return AppInfo(name ?: "examples", version, "Android") { Feedback.open(APPS_PAGE) }
}

// The page of the released apps (docs/RELEASING.md).
private const val APPS_PAGE = "https://est2374.github.io/kpui/apps/"
