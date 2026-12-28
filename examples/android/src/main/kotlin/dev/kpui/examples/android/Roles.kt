package dev.kpui.examples.android

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Telephony

/** Whether this APK is the one Android lets do what [role] stands for (`android.app.role...`). */
internal fun holdsRole(context: Context, role: String): Boolean =
    Build.VERSION.SDK_INT >= 29 && context.getSystemService(RoleManager::class.java)?.isRoleHeld(role) == true

/**
 * The package that sends and keeps the phone's SMS, or `null` where none does.
 *
 * The role comes first: with `getDefaultSmsPackage` alone, "Your apps" found no SMS app on a
 * Galaxy S24 although kpui held the role. An app may ask for its own role only, so another app is found by who opens a message to
 * a number, which Android sets together with the role.
 */
internal fun smsApp(context: Context): String? {
    if (isSmsApp(context)) return context.packageName
    Telephony.Sms.getDefaultSmsPackage(context)?.let { return it }
    val write = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
    return context.packageManager.resolveActivity(write, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        // Android's own question which app to take: none is set.
        ?.takeIf { it != "android" && it != context.packageName }
}

/** Whether this APK is the phone's SMS app, the only one that may write messages into the phone's store. */
internal fun isSmsApp(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 29) holdsRole(context, RoleManager.ROLE_SMS)
    else Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
