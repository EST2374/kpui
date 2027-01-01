package dev.kpui.examples.android

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.provider.Settings
import dev.kpui.examples.apps.launcher.DeviceValue
import java.net.Inet4Address
import java.util.Locale

/**
 * What the launcher's search tells a developer about the phone. A value that the phone does not
 * give is left out.
 */
internal fun readDeviceValues(context: Context): List<DeviceValue> = listOfNotNull(
    address(context)?.let { DeviceValue("IP address", it, listOf("Network", "Netzwerk", "Wi-Fi", "WLAN")) },
    wirelessDebugging(context)?.let { DeviceValue("Wireless debugging", if (it) "On" else "Off", listOf("adb", "Debugging über WLAN")) },
    temperature(context)?.let { DeviceValue("Battery temperature", it, listOf("Akku", "Temperatur")) },
    memory(context)?.let { DeviceValue("Free memory", it, listOf("RAM", "Arbeitsspeicher")) },
)

/** The address in the network that is used now, as another computer there reaches the phone. */
private fun address(context: Context): String? = quiet {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val addresses = connectivity.getLinkProperties(connectivity.activeNetwork)?.linkAddresses.orEmpty().map { it.address }
    (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull { !it.isLinkLocalAddress })?.hostAddress
}

// Its port is not among what an app may read, and finding it in the network takes INTERNET,
// which the released launcher does without.
private fun wirelessDebugging(context: Context): Boolean? = quiet {
    Settings.Global.getString(context.contentResolver, "adb_wifi_enabled")?.let { it == "1" }
}

private fun temperature(context: Context): String? = quiet {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
    if (tenths == 0) null else String.format(Locale.getDefault(), "%.1f °C", tenths / 10f)
}

private fun memory(context: Context): String? = quiet {
    val info = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    String.format(Locale.getDefault(), "%.1f of %.1f GB", info.availMem / GIGABYTE, info.totalMem / GIGABYTE)
}

private const val GIGABYTE = 1024.0 * 1024 * 1024
