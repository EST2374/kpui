package dev.kpui.examples.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import dev.kpui.examples.apps.settings.LockEditor

/**
 * Samsung's editor for the lock screen, where the shortcuts at its bottom are chosen. It is part of
 * One UI's wallpaper app, which people turn off to be rid of its suggestions; then neither the
 * settings' "Edit lock screen" nor a finger held on the lock screen opens it.
 *
 * One UI also names the shortcuts in the system table (`lock_application_shortcut`), but kpui
 * leaves that alone: the lock screen draws and starts what its own profile says and puts the table
 * back to it (S24, One UI 9), so a value read there can be wrong and one written there does nothing.
 *
 * The editor lists every activity with a launcher icon, so kpui Phone and kpui Camera each have a
 * place in it. The lock screen starts them only after the phone was unlocked, whatever they declare:
 * without it, it starts Samsung's own apps and a few others it knows by their signature.
 */
internal object SamsungLockEditor {
    const val PACKAGE = "com.samsung.android.app.dressroom"

    /** The editor on this phone, `null` on one that is not Samsung's. */
    fun of(context: Context): LockEditor? = try {
        val packages = context.packageManager
        val app = packages.getApplicationInfo(PACKAGE, 0)
        LockEditor(packages.getApplicationLabel(app).toString(), app.enabled)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /**
     * One UI's page for the lock screen, whose end leads to the editor: the editor itself opens
     * only for apps with `WRITE_SECURE_SETTINGS`. While its app is off, that app's page, where it
     * is turned on.
     */
    fun pages(on: Boolean): List<Intent> = if (on) {
        listOf(
            Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$LockscreenSettingsActivity")),
            Intent(Settings.ACTION_SECURITY_SETTINGS),
        )
    } else {
        listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", PACKAGE, null)))
    }
}
