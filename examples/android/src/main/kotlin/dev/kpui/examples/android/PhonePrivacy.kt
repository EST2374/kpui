package dev.kpui.examples.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.kpui.examples.apps.settings.PrivacyCheck
import dev.kpui.examples.apps.settings.PrivacyReading
import dev.kpui.examples.apps.settings.PrivacyVerdict

/**
 * What the phone shares, for the privacy page of kpui Settings (ROADMAP.md, X5): read with no
 * permission at all, and changed only on the system's own pages. The names of the settings and of
 * Google's pages are not public API; each was compared with its switch on Android 17 (emulator
 * with Google Play, 2026-12-29), Samsung's on a Galaxy S24 (One UI 9). A phone that has none of
 * them, or keeps one to itself, says so.
 */
internal object PhonePrivacy {
    /** How each check stands that this phone has a switch for. */
    fun read(context: Context): List<PrivacyReading> {
        val google = answers(context, ADS_PAGE)
        return listOfNotNull(
            // Reading the number itself would need the permission for advertising.
            if (google) PrivacyReading(PrivacyCheck.AdvertisingId, PrivacyVerdict.Unsaid, "Not told to apps") else null,
            if (google) PrivacyReading.switch(PrivacyCheck.Diagnostics, diagnostics(context)) else null,
            if (answers(context, SAMSUNG_DIAGNOSTICS)) PrivacyReading.switch(PrivacyCheck.SamsungDiagnostics, samsungDiagnostics(context)) else null,
            customization(context),
            if (answers(context, ACCURACY_PAGE)) accuracy(context) else null,
            PrivacyReading.switch(PrivacyCheck.WifiScanning, global(context, "wifi_scan_always_enabled")),
            PrivacyReading.switch(PrivacyCheck.BluetoothScanning, global(context, "ble_scan_always_enabled")),
            PrivacyReading.switch(PrivacyCheck.Backup, backup(context)),
            // Android 9 brought it.
            if (Build.VERSION.SDK_INT >= 28) privateDns(context) else null,
        )
    }

    /** The pages for [check], the narrowest first. */
    fun pages(check: PrivacyCheck): List<Intent> = when (check) {
        PrivacyCheck.AdvertisingId -> listOf(Intent(ADS_PAGE))
        PrivacyCheck.Diagnostics -> listOf(Intent("android.settings.PRIVACY_ADVANCED_SETTINGS"))
        PrivacyCheck.SamsungDiagnostics -> listOf(Intent(SAMSUNG_DIAGNOSTICS))
        // Not PERSONALIZATION_SERVICES_SETTINGS of Samsung's settings: that is Android's own service,
        // which keeps what it learns on the phone. A service turned off as a whole has no page but
        // the one about its app.
        PrivacyCheck.SamsungCustomization -> listOf(
            Intent("com.samsung.android.rubin.CS_SETTINGS").setPackage(CUSTOMIZATION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", CUSTOMIZATION, null)),
        )
        PrivacyCheck.LocationAccuracy -> listOf(Intent(ACCURACY_PAGE), Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        PrivacyCheck.WifiScanning, PrivacyCheck.BluetoothScanning ->
            listOf(Intent("android.settings.LOCATION_SCANNING_SETTINGS"), Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        PrivacyCheck.Backup -> listOf(Intent("com.android.settings.action.ACCOUNTS_AND_BACKUP_SETTINGS"), Intent("com.android.settings.BACKUP_SETTINGS"))
        // One UI keeps it a page further in than Android does.
        PrivacyCheck.PrivateDns -> listOf(Intent("com.samsung.android.settings.MORE_CONNECTION_SETTINGS"), Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }

    /** What the user has allowed the app [name], of all it asks for. */
    fun granted(context: Context, name: String): Set<String> {
        val info = quiet { context.packageManager.getPackageInfo(name, PackageManager.GET_PERMISSIONS) } ?: return emptySet()
        val asked = info.requestedPermissions ?: return emptySet()
        val flags = info.requestedPermissionsFlags ?: return emptySet()
        return asked.indices.filter { flags[it] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }.mapTo(HashSet()) { asked[it] }
    }

    // 1 is yes, 2 is no, and with 0 Google's own switch is off too; before anybody was asked there is nothing.
    private fun diagnostics(context: Context): Boolean? = when (quiet { Settings.Global.getString(context.contentResolver, "multi_cb") }) {
        "1" -> true
        "0", "2" -> false
        else -> null
    }

    private fun samsungDiagnostics(context: Context): Boolean? = when (quiet { Settings.System.getString(context.contentResolver, "samsung_errorlog_agree") }) {
        "1" -> true
        "0" -> false
        else -> null
    }

    // Its switch is told to no app, but one that is turned off as a whole shares nothing.
    private fun customization(context: Context): PrivacyReading? {
        val app = quiet { context.packageManager.getApplicationInfo(CUSTOMIZATION, 0) } ?: return null
        return if (app.enabled) PrivacyReading.switch(PrivacyCheck.SamsungCustomization, null)
        else PrivacyReading(PrivacyCheck.SamsungCustomization, PrivacyVerdict.Closed, "Turned off")
    }

    // The place by networks is Google's where Google's services are, and goes with their switch.
    // With location off altogether there is no telling, and nothing is sent.
    private fun accuracy(context: Context): PrivacyReading {
        val manager = quiet { context.getSystemService(LocationManager::class.java) }
        val location = quiet {
            if (Build.VERSION.SDK_INT >= 28) manager?.isLocationEnabled
            else @Suppress("DEPRECATION") (Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE) != Settings.Secure.LOCATION_MODE_OFF)
        }
        if (location == false) return PrivacyReading(PrivacyCheck.LocationAccuracy, PrivacyVerdict.Closed, "Location is off")
        return PrivacyReading.switch(PrivacyCheck.LocationAccuracy, quiet { manager?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) })
    }

    // Not there until it is first switched on, which for the system is off.
    private fun global(context: Context, name: String): Boolean? = quiet { Settings.Global.getInt(context.contentResolver, name, 0) != 0 }

    private fun backup(context: Context): Boolean? = quiet { Settings.Secure.getInt(context.contentResolver, "backup_enabled", 0) != 0 }

    private fun privateDns(context: Context): PrivacyReading = try {
        val resolver = context.contentResolver
        PrivacyReading.privateDns(Settings.Global.getString(resolver, "private_dns_mode"), Settings.Global.getString(resolver, "private_dns_specifier"))
    } catch (e: SecurityException) {
        PrivacyReading.switch(PrivacyCheck.PrivateDns, null)
    }

    private fun answers(context: Context, action: String): Boolean =
        quiet { context.packageManager.resolveActivity(Intent(action), 0) } != null

    private inline fun <T> quiet(read: () -> T?): T? = try {
        read()
    } catch (e: Exception) {
        null
    }

    private const val ADS_PAGE = "com.google.android.gms.settings.ADS_PRIVACY"
    private const val SAMSUNG_DIAGNOSTICS = "com.samsung.settings.ReportDiagnosticinfo"

    /** Samsung's customization service, an app of its own. */
    const val CUSTOMIZATION = "com.samsung.android.rubin.app"
    private const val ACCURACY_PAGE = "com.google.android.gms.location.settings.LOCATION_ACCURACY"
}
