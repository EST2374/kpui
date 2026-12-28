package dev.kpui.examples.android

import android.Manifest
import android.app.Activity
import dev.kpui.examples.apps.settings.QuietSchedule
import android.app.NotificationManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.os.Process
import android.os.storage.StorageManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import dev.kpui.Kpui
import dev.kpui.PermissionRequest
import dev.kpui.android.ActivityResultRequest
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.Image
import dev.kpui.examples.apps.settings.AppUsage
import dev.kpui.examples.apps.settings.BluetoothThing
import dev.kpui.examples.apps.settings.BrightnessCurve
import dev.kpui.examples.apps.settings.Change
import dev.kpui.examples.apps.settings.Charging
import dev.kpui.examples.apps.settings.Channel
import dev.kpui.examples.apps.settings.ChannelState
import dev.kpui.examples.apps.settings.DeviceKind
import dev.kpui.examples.apps.settings.Devices
import dev.kpui.examples.apps.settings.InstalledApp
import dev.kpui.examples.apps.settings.NotificationsState
import dev.kpui.examples.apps.settings.PermissionGroup
import dev.kpui.examples.apps.settings.StorageParts
import dev.kpui.examples.apps.settings.WifiDetails
import dev.kpui.examples.apps.settings.DATA_DAYS
import dev.kpui.examples.apps.settings.Tone
import dev.kpui.examples.apps.settings.ToneKind
import dev.kpui.examples.apps.settings.fontScales
import dev.kpui.examples.apps.settings.WifiNetwork
import dev.kpui.examples.apps.settings.WifiScan
import dev.kpui.examples.apps.settings.Grant
import dev.kpui.examples.apps.settings.Knob
import dev.kpui.examples.apps.settings.LockShortcut
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.PhoneSettings
import dev.kpui.examples.apps.settings.PhoneState
import dev.kpui.examples.apps.settings.Quiet
import dev.kpui.examples.apps.settings.RingerMode
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.util.Locale
import kotlin.math.roundToInt
import java.util.TimeZone

/**
 * The settings of APPS-ROADMAP.md (W9): the phone's settings as far as an app may read and
 * change them (SETTINGS-ROADMAP.md), the system's pages for the rest, and the kpui apps' roles
 * and own switches. Every app of this package keeps its settings in a preferences file of its
 * name, which is how this one reaches them.
 */
class SettingsActivity : Activity() {
    private lateinit var view: KpuiView
    private val asker by lazy { AndroidAsker(this) { view } }
    private val model by lazy {
        SettingsModel(AndroidPhoneSettings(this, asker), asker, { name -> Kpui.settings(name) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { SettingsView(model) }
        view.keepState("screens", model.stateSaver())
        if (savedInstanceState == null) showRule(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showRule(intent)
    }

    // Android's page of Do not disturb modes opens one of kpui's schedules here: kpui is the
    // activity that changes the rules it made.
    private fun showRule(intent: Intent?) {
        val id = intent?.getStringExtra(NotificationManager.EXTRA_AUTOMATIC_RULE_ID) ?: return
        model.showSchedule(id)
    }

    // Each time it comes to the front: the user was in the system's page, or anywhere.
    override fun onResume() {
        super.onResume()
        model.resume()
    }

    override fun onPause() {
        model.pause()
        super.onPause()
    }

    // Dark mode switched from the quick settings reaches the activity as a change of its
    // configuration, without a pause.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        model.resume()
    }

    override fun onDestroy() {
        if (isFinishing) model.release()
        super.onDestroy()
    }
}

/**
 * The phone's settings through Android's public API. Each value is read on its own and left
 * out when the phone refuses or lacks it (no NFC, no SIM, a maker's own rules); each page is a
 * list of intents from the most fitting (a `Settings.Panel` over the app, Android 10) to the
 * plainest, of which the first that the phone has opens.
 *
 * Changes go through the same API where an app may make them (the volumes, the ringer,
 * Bluetooth through the system's dialog), and through the settings the user granted kpui to
 * write: `WRITE_SETTINGS` for the system's table, Do not disturb access, and
 * `WRITE_SECURE_SETTINGS`, which only adb grants, for the secure and global ones. Whether a
 * grant is there is not asked in advance but found out: a write without it throws, which comes
 * back as [Change.Needs].
 */
internal class AndroidPhoneSettings(private val host: Context, private val asker: PlatformAsker) : PhoneSettings {
    private val context: Context = host.applicationContext

    // The status bar's service has no activity (StatusBarOverlay): what it starts gets a task of
    // its own, and the panels, which want to know who asked, are left out.
    private val activity: Activity? = host as? Activity

    override suspend fun state(): PhoneState {
        // The host's own resources know the theme now; the application's may lag behind.
        val night = host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return withContext(Dispatchers.Default) { read(night) }
    }

    private fun read(night: Int): PhoneState {
        val resolver = context.contentResolver
        val audio = quiet { context.getSystemService(AudioManager::class.java) }
        val battery = quiet { context.getSystemService(BatteryManager::class.java) }
        val storage = quiet { StatFs(Environment.getDataDirectory().path) }
        val locale = Locale.getDefault()
        // The last battery broadcast, which the system keeps: no receiver stays registered.
        val charge = quiet { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
        val filter = quiet { context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter }
        fun level(stream: Int): Int? = quiet {
            val most = audio?.getStreamMaxVolume(stream) ?: 0
            if (audio == null || most <= 0) null else (audio.getStreamVolume(stream) * 100f / most).roundToInt()
        }
        return PhoneState(
            wifi = quiet { context.getSystemService(WifiManager::class.java)?.isWifiEnabled },
            bluetooth = quiet { Settings.Global.getInt(resolver, Settings.Global.BLUETOOTH_ON) != 0 },
            mobileData = quiet {
                val telephony = context.getSystemService(TelephonyManager::class.java)
                if (Build.VERSION.SDK_INT < 26 || telephony == null || telephony.phoneType == TelephonyManager.PHONE_TYPE_NONE) null
                else telephony.isDataEnabled
            },
            airplaneMode = quiet { Settings.Global.getInt(resolver, Settings.Global.AIRPLANE_MODE_ON) != 0 },
            nfc = quiet { NfcAdapter.getDefaultAdapter(context)?.isEnabled },
            location = quiet {
                val manager = context.getSystemService(LocationManager::class.java)
                if (Build.VERSION.SDK_INT >= 28) manager?.isLocationEnabled
                else @Suppress("DEPRECATION") (Settings.Secure.getInt(resolver, Settings.Secure.LOCATION_MODE) != Settings.Secure.LOCATION_MODE_OFF)
            },
            volume = level(AudioManager.STREAM_RING),
            notificationVolume = level(AudioManager.STREAM_NOTIFICATION),
            mediaVolume = level(AudioManager.STREAM_MUSIC),
            alarmVolume = level(AudioManager.STREAM_ALARM),
            callVolume = level(AudioManager.STREAM_VOICE_CALL),
            ringer = quiet {
                when (audio?.ringerMode) {
                    AudioManager.RINGER_MODE_NORMAL -> RingerMode.Sound
                    AudioManager.RINGER_MODE_VIBRATE -> RingerMode.Vibrate
                    AudioManager.RINGER_MODE_SILENT -> RingerMode.Silent
                    else -> null
                }
            },
            doNotDisturb = when (filter) {
                null, NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> null
                NotificationManager.INTERRUPTION_FILTER_ALL -> false
                else -> true
            },
            quiet = when (filter) {
                NotificationManager.INTERRUPTION_FILTER_ALL -> Quiet.Off
                NotificationManager.INTERRUPTION_FILTER_PRIORITY -> Quiet.Priority
                NotificationManager.INTERRUPTION_FILTER_ALARMS -> Quiet.Alarms
                NotificationManager.INTERRUPTION_FILTER_NONE -> Quiet.Nothing
                else -> null
            },
            adaptiveBrightness = quiet {
                Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            },
            brightness = quiet { BrightnessCurve.toSlider(Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)) },
            screenTimeout = quiet { Settings.System.getLong(resolver, Settings.System.SCREEN_OFF_TIMEOUT) },
            autoRotate = quiet { Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION) != 0 },
            fontScale = quiet { Settings.System.getFloat(resolver, Settings.System.FONT_SCALE, 1f) },
            darkMode = when (night) {
                Configuration.UI_MODE_NIGHT_YES -> true
                Configuration.UI_MODE_NIGHT_NO -> false
                else -> null
            },
            battery = quiet { battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } },
            charging = charge?.let(::chargingOf),
            powerSaving = quiet { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode },
            batteryTemperature = charge?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE },
            batteryVoltage = charge?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 },
            batteryHealth = when (charge?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Worn out"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failing"
                else -> null
            },
            batteryCycles = if (Build.VERSION.SDK_INT >= 34) charge?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, 0)?.takeIf { it > 0 } else null,
            storageFree = storage?.let { quiet { it.availableBytes } },
            storageTotal = storage?.let { quiet { it.totalBytes } },
            language = locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }.ifEmpty { null },
            timeZone = TimeZone.getDefault().id,
            autoTime = quiet { Settings.Global.getInt(resolver, Settings.Global.AUTO_TIME) != 0 },
            autoTimeZone = quiet { Settings.Global.getInt(resolver, Settings.Global.AUTO_TIME_ZONE) != 0 },
            clock24 = quiet { DateFormat.is24HourFormat(context) },
            device = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { null },
            system = "Android ${Build.VERSION.RELEASE}",
            skin = oneUi,
            securityPatch = Build.VERSION.SECURITY_PATCH.ifEmpty { null },
            build = Build.DISPLAY.ifEmpty { null },
            lockLeft = LockShortcuts.current(context)?.let { LockShortcuts.read(it, left = true, context.packageName) },
            lockRight = LockShortcuts.current(context)?.let { LockShortcuts.read(it, left = false, context.packageName) },
            sideKeyStartsKpui = SideKeyStart.startsKpui(context),
        )
    }

    // Not BatteryManager.isCharging: it stays true on a charger that battery protection has stopped.
    private fun chargingOf(state: Intent): Charging? {
        val pluggedIn = state.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return when (state.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> Charging.Yes
            BatteryManager.BATTERY_STATUS_FULL -> if (pluggedIn) Charging.Full else Charging.No
            BatteryManager.BATTERY_STATUS_NOT_CHARGING, BatteryManager.BATTERY_STATUS_DISCHARGING ->
                if (pluggedIn) Charging.Paused else Charging.No
            else -> null
        }
    }

    // Samsung names its layer in a system property (90000 is One UI 9.0), which an app reads
    // through getprop: the property class itself is not public.
    // Asked once: it starts a process, and the state is read often.
    private val oneUi: String? by lazy {
        quiet {
            val process = ProcessBuilder("getprop", "ro.build.version.oneui").start()
            val number = process.inputStream.bufferedReader().use { it.readText() }.trim().toIntOrNull()
            process.waitFor()
            number?.takeIf { it > 0 }?.let { "One UI ${it / 10000}.${it % 10000 / 100}" }
        }
    }

    override fun grants(): Set<Grant> = buildSet {
        if (quiet { Settings.System.canWrite(context) } == true) add(Grant.WriteSettings)
        if (quiet { context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted } == true) add(Grant.DoNotDisturb)
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) add(Grant.SecureSettings)
        if (UsageAccess.allowed(context)) add(Grant.UsageAccess)
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) add(Grant.AllFiles)
        if (ShizukuShell.allowed()) add(Grant.Shell)
    }

    override fun offers(grant: Grant): Boolean = true

    override fun supports(knob: Knob): Boolean = when (knob) {
        Knob.BluetoothOn -> bluetooth() != null
        // Without Shizuku on the phone these rows keep opening Android's pages.
        Knob.WifiOn, Knob.MobileDataOn -> ShizukuShell.installed(context)
        // The commands came with Android 11 and 10.
        Knob.AirplaneModeOn -> Build.VERSION.SDK_INT >= 30 && ShizukuShell.installed(context)
        Knob.DarkModeOn -> Build.VERSION.SDK_INT >= 29 && ShizukuShell.installed(context)
        Knob.NfcOn -> quiet { NfcAdapter.getDefaultAdapter(context) } != null && ShizukuShell.installed(context)
        // Only Samsung's lock screen has them, and only a shell writes them.
        Knob.LockLeft, Knob.LockRight -> LockShortcuts.current(context) != null && ShizukuShell.installed(context)
        else -> true
    }

    private suspend fun shell(vararg command: String): Change = when {
        !ShizukuShell.allowed() -> Change.Needs(Grant.Shell)
        ShizukuShell.run(context, *command) == 0 -> Change.Done
        else -> Change.Failed
    }

    override suspend fun unlockSecureSettings(): Change =
        shell("pm", "grant", context.packageName, Manifest.permission.WRITE_SECURE_SETTINGS)

    /**
     * `svc nfc` calls itself the package "android", which One UI 9 on Android 17 does not believe
     * of the shell: it ends with a SecurityException. `cmd nfc` goes to the service itself, but
     * where it does not exist yet it says so and still ends with 0, so it comes second.
     */
    private suspend fun nfc(on: Boolean): Change {
        val change = shell("svc", "nfc", if (on) "enable" else "disable")
        if (change != Change.Failed) return change
        return if (on) shell("cmd", "nfc", "enable-nfc") else shell("cmd", "nfc", "disable-nfc", "persist")
    }

    private fun bluetooth(): BluetoothAdapter? = quiet { context.getSystemService(BluetoothManager::class.java)?.adapter }

    override suspend fun change(knob: Knob, value: Int): Change {
        val resolver = context.contentResolver
        val on = value != 0
        return try {
            when (knob) {
                Knob.WifiOn -> shell("svc", "wifi", if (on) "enable" else "disable")
                Knob.MobileDataOn -> shell("svc", "data", if (on) "enable" else "disable")
                Knob.AirplaneModeOn -> shell("cmd", "connectivity", "airplane-mode", if (on) "enable" else "disable")
                Knob.NfcOn -> nfc(on)
                Knob.DarkModeOn -> shell("cmd", "uimode", "night", if (on) "yes" else "no")
                Knob.BluetoothOn -> bluetooth(on)
                Knob.RingVolume -> volume(AudioManager.STREAM_RING, value)
                Knob.NotificationVolume -> volume(AudioManager.STREAM_NOTIFICATION, value)
                Knob.MediaVolume -> volume(AudioManager.STREAM_MUSIC, value)
                Knob.AlarmVolume -> volume(AudioManager.STREAM_ALARM, value)
                Knob.CallVolume -> volume(AudioManager.STREAM_VOICE_CALL, value)
                Knob.Ringer -> {
                    val audio = context.getSystemService(AudioManager::class.java) ?: return Change.Failed
                    val mode = when (RingerMode.entries.getOrNull(value)) {
                        RingerMode.Sound -> AudioManager.RINGER_MODE_NORMAL
                        RingerMode.Vibrate -> AudioManager.RINGER_MODE_VIBRATE
                        RingerMode.Silent -> AudioManager.RINGER_MODE_SILENT
                        null -> return Change.Failed
                    }
                    // Silent is a kind of Do not disturb, which wants its access.
                    if (mode == AudioManager.RINGER_MODE_SILENT && Grant.DoNotDisturb !in grants()) return Change.Needs(Grant.DoNotDisturb)
                    audio.ringerMode = mode
                    Change.Done
                }
                Knob.DoNotDisturb -> {
                    val notifications = context.getSystemService(NotificationManager::class.java) ?: return Change.Failed
                    if (!notifications.isNotificationPolicyAccessGranted) return Change.Needs(Grant.DoNotDisturb)
                    notifications.setInterruptionFilter(
                        when (Quiet.entries.getOrNull(value)) {
                            Quiet.Off -> NotificationManager.INTERRUPTION_FILTER_ALL
                            Quiet.Priority -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
                            Quiet.Alarms -> NotificationManager.INTERRUPTION_FILTER_ALARMS
                            Quiet.Nothing -> NotificationManager.INTERRUPTION_FILTER_NONE
                            null -> return Change.Failed
                        },
                    )
                    Change.Done
                }
                Knob.Brightness -> system { Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, BrightnessCurve.toSetting(value)) }
                Knob.AdaptiveBrightness -> system {
                    Settings.System.putInt(
                        resolver,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        if (on) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
                    )
                }
                Knob.ScreenTimeout -> system {
                    val millis = dev.kpui.examples.apps.settings.screenTimeouts.getOrNull(value) ?: return Change.Failed
                    Settings.System.putInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, millis.toInt())
                }
                Knob.AutoRotate -> system { Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 1 else 0) }
                // The system watches the setting and gives every app the new size.
                Knob.FontSize -> system { Settings.System.putFloat(resolver, Settings.System.FONT_SCALE, fontScales.getOrNull(value) ?: return Change.Failed) }
                Knob.Clock24 -> system { Settings.System.putString(resolver, Settings.System.TIME_12_24, if (on) "24" else "12") }
                // The secure and global tables: only with the grant adb gives, else a
                // SecurityException below. Writing the location mode makes the system turn
                // location on or off, as its own switch does.
                Knob.LocationOn -> secure {
                    @Suppress("DEPRECATION")
                    Settings.Secure.putInt(
                        resolver,
                        Settings.Secure.LOCATION_MODE,
                        if (on) Settings.Secure.LOCATION_MODE_HIGH_ACCURACY else Settings.Secure.LOCATION_MODE_OFF,
                    )
                }
                Knob.PowerSaving -> secure { Settings.Global.putInt(resolver, LOW_POWER, if (on) 1 else 0) }
                Knob.AutoTime -> secure { Settings.Global.putInt(resolver, Settings.Global.AUTO_TIME, if (on) 1 else 0) }
                Knob.AutoTimeZone -> secure { Settings.Global.putInt(resolver, Settings.Global.AUTO_TIME_ZONE, if (on) 1 else 0) }
                Knob.LockLeft, Knob.LockRight -> lockShortcut(left = knob == Knob.LockLeft, value)
            }
        } catch (e: SecurityException) {
            when {
                knob.needs != null -> Change.Needs(knob.needs!!)
                // A volume that Do not disturb holds at zero.
                else -> Change.Needs(Grant.DoNotDisturb)
            }
        } catch (e: Exception) {
            Change.Failed
        }
    }

    private suspend fun bluetooth(on: Boolean): Change {
        // The shell turns it either way, without a dialog.
        if (ShizukuShell.allowed()) return shell("svc", "bluetooth", if (on) "enable" else "disable")
        // An app may not turn Bluetooth off since Android 13; the system's page can.
        if (!on) return if (open(PhoneSetting.Bluetooth)) Change.Opened else Change.Failed
        if (Build.VERSION.SDK_INT >= 31) {
            val answer = asker.ask(PermissionRequest(listOf(Manifest.permission.BLUETOOTH_CONNECT)))
            if (!answer.allGranted) return if (open(PhoneSetting.Bluetooth)) Change.Opened else Change.Failed
        }
        // The system's small dialog over the app; the state arrives through watch.
        @Suppress("MissingPermission")
        asker.ask(ActivityResultRequest(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)))
        return Change.Asked
    }

    // The system table takes no key of One UI's from an app, with any grant: a shell writes it.
    private suspend fun lockShortcut(left: Boolean, place: Int): Change {
        if (place == LockShortcut.OTHER) return if (openFirst(LockShortcuts.pages())) Change.Opened else Change.Failed
        val value = LockShortcuts.with(LockShortcuts.current(context), left, place, context.packageName) ?: return Change.Failed
        return shell("settings", "put", "system", LockShortcuts.KEY, value)
    }

    private fun volume(stream: Int, value: Int): Change {
        val audio = context.getSystemService(AudioManager::class.java) ?: return Change.Failed
        val most = audio.getStreamMaxVolume(stream)
        if (most <= 0) return Change.Failed
        audio.setStreamVolume(stream, (value.coerceIn(0, 100) * most / 100f).roundToInt(), 0)
        return Change.Done
    }

    private inline fun system(write: () -> Boolean): Change =
        if (!Settings.System.canWrite(context)) Change.Needs(Grant.WriteSettings) else if (write()) Change.Done else Change.Failed

    private inline fun secure(write: () -> Boolean): Change = if (write()) Change.Done else Change.Failed

    override fun hasList(setting: PhoneSetting): Boolean = when (setting) {
        PhoneSetting.Wifi -> quiet { context.getSystemService(WifiManager::class.java) } != null
        PhoneSetting.Bluetooth -> bluetooth() != null
        PhoneSetting.Notifications -> Build.VERSION.SDK_INT >= 26
        // The storage lists its biggest apps once usage access is granted.
        PhoneSetting.Permissions, PhoneSetting.AllApps, PhoneSetting.Storage -> true
        // The apps that used the most data, and the longest today (usage access).
        PhoneSetting.MobileData, PhoneSetting.Battery -> Build.VERSION.SDK_INT >= 26
        // Its three sounds, each with the phone's list.
        PhoneSetting.Sound -> true
        // kpui's own schedules, kept as automatic rules that name the configuration activity.
        PhoneSetting.DoNotDisturb -> Build.VERSION.SDK_INT >= 29
        else -> false
    }

    private fun granted(permission: String): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override suspend fun wifiNetworks(scan: Boolean): WifiScan {
        val wifi = context.getSystemService(WifiManager::class.java) ?: return WifiScan.Off
        if (!wifi.isWifiEnabled) return WifiScan.Off
        // A scan's results still need the precise location on Android 13 and later.
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return WifiScan.NeedsLocation
        if (quiet { context.getSystemService(LocationManager::class.java)?.isLocationEnabled } == false) return WifiScan.LocationOff
        if (scan) awaitScan(wifi)
        return withContext(Dispatchers.Default) { WifiScan.Found(networks(wifi)) }
    }

    @Suppress("DEPRECATION")
    override suspend fun wifiDetails(): WifiDetails? = withContext(Dispatchers.Default) {
        val wifi = context.getSystemService(WifiManager::class.java) ?: return@withContext null
        if (!wifi.isWifiEnabled) return@withContext null
        val info: WifiInfo = quiet { wifi.connectionInfo } ?: return@withContext null
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        // The addresses come from the network that is Wi-Fi, whichever the phone uses for data.
        val network = quiet {
            connectivity?.allNetworks?.firstOrNull { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        } ?: return@withContext null
        val link = quiet { connectivity?.getLinkProperties(network) }
        val level = if (Build.VERSION.SDK_INT >= 30) {
            wifi.calculateSignalLevel(info.rssi) * 4 / wifi.maxSignalLevel.coerceAtLeast(1)
        } else {
            WifiManager.calculateSignalLevel(info.rssi, 5)
        }
        WifiDetails(
            name = info.ssid?.removeSurrounding("\"")?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" },
            level = level.coerceIn(0, 4),
            linkMbps = info.linkSpeed.takeIf { it > 0 },
            frequencyMhz = info.frequency.takeIf { it > 0 },
            security = if (Build.VERSION.SDK_INT >= 31) securityName(info.currentSecurityType) else null,
            ip = link?.linkAddresses?.firstOrNull { it.address is java.net.Inet4Address }?.address?.hostAddress,
            gateway = link?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway?.hostAddress,
            dns = link?.dnsServers.orEmpty().mapNotNull { it.hostAddress },
        )
    }

    private fun securityName(type: Int): String? = when (type) {
        WifiInfo.SECURITY_TYPE_OPEN -> "None"
        WifiInfo.SECURITY_TYPE_WEP -> "WEP"
        WifiInfo.SECURITY_TYPE_PSK -> "WPA2"
        WifiInfo.SECURITY_TYPE_SAE -> "WPA3"
        WifiInfo.SECURITY_TYPE_OWE -> "Enhanced open"
        WifiInfo.SECURITY_TYPE_EAP, WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE, WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT -> "Enterprise"
        else -> null
    }

    override suspend fun clearCaches(): Change {
        if (Build.VERSION.SDK_INT < 30) return Change.Failed
        if (!Environment.isExternalStorageManager()) return Change.Needs(Grant.AllFiles)
        // Android answers this only with a result, so it must come from an activity.
        val from = activity ?: return Change.Failed
        return try {
            from.startActivityForResult(Intent(android.os.storage.StorageManager.ACTION_CLEAR_APP_CACHE), CLEAR_CACHE_REQUEST)
            Change.Asked
        } catch (e: Exception) {
            Change.Failed
        }
    }

    // Asks for a scan and waits for its results, at most a few seconds: Android allows four
    // scans in two minutes to an app in front and answers the rest with the last results.
    private suspend fun awaitScan(wifi: WifiManager) {
        withTimeoutOrNull(SCAN_WAIT_MILLIS) {
            suspendCancellableCoroutine { going ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        quiet { context.unregisterReceiver(this) }
                        if (going.isActive) going.resume(Unit)
                    }
                }
                val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                else context.registerReceiver(receiver, filter)
                going.invokeOnCancellation { quiet { context.unregisterReceiver(receiver) } }
                @Suppress("DEPRECATION")
                if (quiet { wifi.startScan() } != true) {
                    quiet { context.unregisterReceiver(receiver) }
                    going.resume(Unit)
                }
            }
        }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun networks(wifi: WifiManager): List<WifiNetwork> {
        val current = quiet { wifi.connectionInfo?.ssid }?.removeSurrounding("\"")?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
        val results: List<ScanResult> = quiet { wifi.scanResults }.orEmpty()
        // One network often answers on several bands and access points: the strongest counts.
        return results
            .filter { it.SSID.isNotEmpty() }
            .groupBy { it.SSID }
            .map { (name, all) ->
                val best = all.maxBy { it.level }
                val level = if (Build.VERSION.SDK_INT >= 30) {
                    val most = wifi.maxSignalLevel.coerceAtLeast(1)
                    wifi.calculateSignalLevel(best.level) * 4 / most
                } else {
                    WifiManager.calculateSignalLevel(best.level, 5)
                }
                val secured = listOf("WPA", "WEP", "SAE", "EAP", "OWE").any { best.capabilities.contains(it) }
                WifiNetwork(name, level.coerceIn(0, 4), secured, connected = name == current)
            }
            .sortedWith(compareByDescending<WifiNetwork> { it.connected }.thenByDescending { it.level }.thenBy { it.name.lowercase() })
    }

    @Suppress("MissingPermission")
    override suspend fun pairedDevices(): Devices {
        val adapter = bluetooth() ?: return Devices.Found(emptyList())
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) return Devices.NeedsPermission
        val bonded = quiet { adapter.bondedDevices }.orEmpty()
        return Devices.Found(bonded.map { thing(it, paired = true) }.sortedBy { it.name.lowercase() })
    }

    @Suppress("MissingPermission")
    private fun thing(device: BluetoothDevice, paired: Boolean): BluetoothThing {
        val type = quiet { device.bluetoothClass }
        val kind = when (type?.majorDeviceClass) {
            BluetoothClass.Device.Major.AUDIO_VIDEO -> when (type.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> DeviceKind.Car
                BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO -> DeviceKind.Speaker
                else -> DeviceKind.Headphones
            }
            BluetoothClass.Device.Major.WEARABLE -> DeviceKind.Watch
            BluetoothClass.Device.Major.PHONE -> DeviceKind.Phone
            BluetoothClass.Device.Major.COMPUTER -> DeviceKind.Computer
            else -> DeviceKind.Other
        }
        return BluetoothThing(device.address, quiet { device.name } ?: device.address, kind, paired)
    }

    @Suppress("MissingPermission")
    override fun searchDevices(found: (BluetoothThing) -> Unit): (() -> Unit)? {
        val adapter = bluetooth() ?: return null
        if (!adapter.isEnabled) return null
        if (Build.VERSION.SDK_INT >= 31 && !(granted(Manifest.permission.BLUETOOTH_SCAN) && granted(Manifest.permission.BLUETOOTH_CONNECT))) return null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                // A device without a name is no one the user could pick.
                if (device != null && quiet { device.name } != null && device.bondState != BluetoothDevice.BOND_BONDED) found(thing(device, paired = false))
            }
        }
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED) else context.registerReceiver(receiver, filter)
        if (quiet { adapter.startDiscovery() } != true) {
            quiet { context.unregisterReceiver(receiver) }
            return null
        }
        return {
            quiet { adapter.cancelDiscovery() }
            quiet { context.unregisterReceiver(receiver) }
        }
    }

    @Suppress("MissingPermission")
    override fun pair(device: BluetoothThing): Boolean =
        quiet { bluetooth()?.getRemoteDevice(device.address)?.createBond() } == true

    override suspend fun notifications(): NotificationsState {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return NotificationsState(null, emptyList())
        if (Build.VERSION.SDK_INT < 26) return NotificationsState(manager.areNotificationsEnabled(), emptyList())
        val groups = quiet { manager.notificationChannelGroups.associate { it.id to it.name.toString() } }.orEmpty()
        val channels = quiet { manager.notificationChannels }.orEmpty().map { channel ->
            val state = when (channel.importance) {
                NotificationManager.IMPORTANCE_NONE -> ChannelState.Off
                NotificationManager.IMPORTANCE_MIN, NotificationManager.IMPORTANCE_LOW -> ChannelState.Silent
                else -> ChannelState.On
            }
            Channel(channel.id, channel.name.toString(), state, channel.group?.let(groups::get))
        }
        return NotificationsState(manager.areNotificationsEnabled(), channels.sortedWith(compareBy({ it.group ?: "" }, { it.name.lowercase() })))
    }

    override fun openChannel(channel: Channel): Boolean {
        if (Build.VERSION.SDK_INT < 26) return open(PhoneSetting.Notifications)
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channel.id)
        return start(intent)
    }

    // What this package asks for at all, and what is a runtime permission on this Android:
    // notifications from 13, nearby devices from 12, photos and videos by kind from 13, physical activity from 10.
    private val requested: Set<String> by lazy {
        quiet { context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.toSet() }.orEmpty()
    }

    override fun declared(group: PermissionGroup): List<String> = group.permissions.filter { name ->
        name in requested && when (name) {
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO -> Build.VERSION.SDK_INT >= 33
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN -> Build.VERSION.SDK_INT >= 31
            Manifest.permission.ACTIVITY_RECOGNITION -> Build.VERSION.SDK_INT >= 29
            else -> true
        }
    }

    override fun giveBack(permissions: List<String>): Boolean {
        if (Build.VERSION.SDK_INT < 33 || permissions.isEmpty()) return false
        return quiet { context.revokeSelfPermissionsOnKill(permissions); true } == true
    }

    private val icons = HashMap<String, Image>()

    override suspend fun apps(): List<InstalledApp> = withContext(Dispatchers.Default) {
        val launcher = context.getSystemService(LauncherApps::class.java) ?: return@withContext emptyList()
        val side = (48 * context.resources.displayMetrics.density).toInt()
        val dates = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        launcher.getActivityList(null, android.os.Process.myUserHandle())
            .distinctBy { it.componentName.packageName }
            .mapNotNull { activity ->
                val name = activity.componentName.packageName
                val info = quiet { context.packageManager.getPackageInfo(name, 0) } ?: return@mapNotNull null
                val system = (info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0
                InstalledApp(
                    id = name,
                    label = activity.applicationInfo.loadLabel(context.packageManager).toString(),
                    version = info.versionName,
                    installed = dates.format(java.util.Date(info.firstInstallTime)),
                    updated = dates.format(java.util.Date(info.lastUpdateTime)),
                    system = system,
                    icon = synchronized(icons) { icons[name] } ?: quiet { activity.getBadgedIcon(0).toImage(side) }?.also { synchronized(icons) { icons[name] = it } },
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    override fun launch(app: InstalledApp): Boolean =
        context.packageManager.getLaunchIntentForPackage(app.id)?.let(::start) ?: false

    override fun uninstall(app: InstalledApp): Boolean =
        start(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.id, null)))

    override fun openApp(app: InstalledApp): Boolean =
        start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.id, null)))

    private fun launch(intent: Intent) {
        if (activity != null) activity.startActivity(intent) else host.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override suspend fun usage(apps: List<InstalledApp>): Map<String, AppUsage> = withContext(Dispatchers.Default) {
        // StorageStatsManager came with Android 8.
        if (Build.VERSION.SDK_INT < 26 || !UsageAccess.allowed(context)) return@withContext emptyMap()
        val storage = context.getSystemService(StorageStatsManager::class.java)
        val usageStats = context.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val midnight = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val today = foreground(usageStats, midnight, now)
        val week = foreground(usageStats, now - WEEK_MILLIS, now)
        val from = now - DATA_DAYS * DAY_MILLIS
        val mobile = dataByUid(ConnectivityManager.TYPE_MOBILE, from, now)
        val wifiData = dataByUid(ConnectivityManager.TYPE_WIFI, from, now)
        val user = Process.myUserHandle()
        apps.mapNotNull { app ->
            val stats = quiet { storage?.queryStatsForPackage(StorageManager.UUID_DEFAULT, app.id, user) } ?: return@mapNotNull null
            // The data's bytes include the cache's: split them, so that the three add up.
            val cache = stats.cacheBytes
            val uid = quiet { context.packageManager.getApplicationInfo(app.id, 0).uid }
            app.id to AppUsage(
                stats.appBytes, (stats.dataBytes - cache).coerceAtLeast(0), cache, today[app.id] ?: 0L, week[app.id] ?: 0L,
                mobileBytes = uid?.let { mobile[it] } ?: 0L,
                wifiBytes = uid?.let { wifiData[it] } ?: 0L,
                // Android 12 tells the shared part apart; before, the whole cache is the nearest.
                sharedCacheBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stats.externalCacheBytes else cache,
            )
        }.toMap()
    }

    // What each app sent and received over [networkType] between [from] and [to], by its uid.
    // Usage access lets an app read it; a null subscriber counts every SIM (Android 10 and later).
    private fun dataByUid(networkType: Int, from: Long, to: Long): Map<Int, Long> {
        val manager = context.getSystemService(NetworkStatsManager::class.java) ?: return emptyMap()
        val stats = quiet { manager.querySummary(networkType, null, from, to) } ?: return emptyMap()
        val all = HashMap<Int, Long>()
        val bucket = NetworkStats.Bucket()
        try {
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket)
                all[bucket.uid] = (all[bucket.uid] ?: 0L) + bucket.rxBytes + bucket.txBytes
            }
        } finally {
            stats.close()
        }
        return all
    }

    // kpui's schedules are automatic rules of its own, switched by kpui (QuietSchedules).
    override suspend fun schedules(): List<QuietSchedule>? = withContext(Dispatchers.Default) { QuietSchedules.read(context) }

    override suspend fun saveSchedule(schedule: QuietSchedule): Change = withContext(Dispatchers.Default) {
        if (Build.VERSION.SDK_INT < 29) return@withContext Change.Failed
        val manager = context.getSystemService(NotificationManager::class.java) ?: return@withContext Change.Failed
        if (!manager.isNotificationPolicyAccessGranted) return@withContext Change.Needs(Grant.DoNotDisturb)
        val rule = QuietSchedules.ruleOf(context, schedule)
        val kept = try {
            if (schedule.id.isEmpty()) manager.addAutomaticZenRule(rule) != null else manager.updateAutomaticZenRule(schedule.id, rule)
        } catch (e: Exception) {
            // More rules than Android keeps for one app, or a rule it no longer knows.
            false
        }
        // A schedule that holds now starts at once, one switched off ends at once.
        if (kept) QuietSchedules.sync(context)
        if (kept) Change.Done else Change.Failed
    }

    override suspend fun removeSchedule(id: String): Change = withContext(Dispatchers.Default) {
        if (Build.VERSION.SDK_INT < 29) return@withContext Change.Failed
        val manager = context.getSystemService(NotificationManager::class.java) ?: return@withContext Change.Failed
        if (!manager.isNotificationPolicyAccessGranted) return@withContext Change.Needs(Grant.DoNotDisturb)
        val removed = quiet { manager.removeAutomaticZenRule(id) } == true
        if (removed) QuietSchedules.sync(context)
        if (removed) Change.Done else Change.Failed
    }

    override suspend fun storageParts(apps: List<InstalledApp>): StorageParts? = withContext(Dispatchers.Default) {
        // StorageStatsManager came with Android 8.
        if (Build.VERSION.SDK_INT < 26 || !UsageAccess.allowed(context)) return@withContext null
        val stats = context.getSystemService(StorageStatsManager::class.java) ?: return@withContext null
        val user = Process.myUserHandle()
        val shared = quiet { stats.queryExternalStatsForUser(StorageManager.UUID_DEFAULT, user) } ?: return@withContext null
        // An app's data includes its folders in the shared storage (Android/data), so they are
        // the apps' and not "other files".
        var appBytes = 0L
        for (app in apps) {
            quiet { stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, app.id, user) }?.let { appBytes += it.appBytes + it.dataBytes }
        }
        val other = (shared.totalBytes - shared.imageBytes - shared.videoBytes - shared.audioBytes - shared.appBytes).coerceAtLeast(0)
        // The same measure as the page's free space and total, so that the parts and the free
        // space fill the bar: what is left is Android, the apps without an icon, and what it keeps.
        val disk = quiet { StatFs(Environment.getDataDirectory().path) } ?: return@withContext null
        val used = disk.totalBytes - disk.availableBytes
        val system = (used - appBytes - shared.imageBytes - shared.videoBytes - shared.audioBytes - other).coerceAtLeast(0)
        StorageParts(appBytes, shared.imageBytes, shared.videoBytes, shared.audioBytes, other, system)
    }

    private fun ToneKind.type(): Int = when (this) {
        ToneKind.Ringtone -> RingtoneManager.TYPE_RINGTONE
        ToneKind.Notification -> RingtoneManager.TYPE_NOTIFICATION
        ToneKind.Alarm -> RingtoneManager.TYPE_ALARM
    }

    // A sound's URI without its query: the setting keeps "?title=...&canonical=1" after the
    // same sound the list gives bare.
    private fun Uri.toneId(): String = buildUpon().clearQuery().build().toString()

    override suspend fun tones(kind: ToneKind): List<Tone> = withContext(Dispatchers.Default) {
        val manager = RingtoneManager(context).apply { setType(kind.type()) }
        val cursor = quiet { manager.cursor } ?: return@withContext emptyList()
        val all = ArrayList<Tone>()
        while (cursor.moveToNext()) {
            val uri = quiet { manager.getRingtoneUri(cursor.position) } ?: continue
            all.add(Tone(uri.toneId(), cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: continue))
        }
        all.distinctBy { it.id }
    }

    override suspend fun tone(kind: ToneKind): Tone? = withContext(Dispatchers.Default) {
        val uri = quiet { RingtoneManager.getActualDefaultRingtoneUri(context, kind.type()) } ?: return@withContext Tone(Tone.SILENT, "Silent")
        val title = quiet { RingtoneManager.getRingtone(context, uri)?.getTitle(context) } ?: return@withContext null
        Tone(uri.toneId(), title)
    }

    private var playing: Ringtone? = null

    override fun preview(kind: ToneKind, tone: Tone?) {
        quiet { playing?.stop() }
        playing = null
        if (tone == null || tone.id == Tone.SILENT) return
        val usage = when (kind) {
            ToneKind.Ringtone -> AudioAttributes.USAGE_NOTIFICATION_RINGTONE
            ToneKind.Notification -> AudioAttributes.USAGE_NOTIFICATION
            ToneKind.Alarm -> AudioAttributes.USAGE_ALARM
        }
        // With the stream it rings on, so that it is as loud as the sound itself will be.
        playing = quiet {
            RingtoneManager.getRingtone(context, Uri.parse(tone.id))?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(usage).build()
                play()
            }
        }
    }

    override suspend fun setTone(kind: ToneKind, tone: Tone): Change = withContext(Dispatchers.Default) {
        if (!Settings.System.canWrite(context)) return@withContext Change.Needs(Grant.WriteSettings)
        val uri = if (tone.id == Tone.SILENT) null else Uri.parse(tone.id)
        if (quiet { RingtoneManager.setActualDefaultRingtoneUri(context, kind.type(), uri); true } == true) Change.Done else Change.Failed
    }

    // The time each package was in front between [from] and [to]. Android sums whole buckets
    // it keeps (days, weeks), so a day's figure is the system's own, as Digital Wellbeing shows.
    private fun foreground(stats: UsageStatsManager?, from: Long, to: Long): Map<String, Long> =
        quiet { stats?.queryAndAggregateUsageStats(from, to) }.orEmpty().mapValues { (_, it) ->
            if (Build.VERSION.SDK_INT >= 29) it.totalTimeVisible else it.totalTimeInForeground
        }

    private fun start(intent: Intent): Boolean = try {
        launch(intent)
        true
    } catch (e: android.content.ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

    override fun unlock(grant: Grant): Boolean {
        val own = Uri.parse("package:${context.packageName}")
        // The page for kpui alone where the phone has it, the list of apps otherwise. Tried, not
        // asked, as in open: the settings' activities are not visible to kpui from Android 11.
        val pages = when (grant) {
            Grant.WriteSettings -> listOf(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, own))
            // kpui's own page of the access has no public name; AOSP and One UI answer this one.
            Grant.DoNotDisturb -> listOf(
                Intent("android.settings.NOTIFICATION_POLICY_ACCESS_DETAIL_SETTINGS", own),
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
            )
            Grant.UsageAccess -> listOf(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, own), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            Grant.AllFiles -> if (Build.VERSION.SDK_INT < 30) return false else listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, own),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            Grant.SecureSettings -> return false
            Grant.Shell -> return ShizukuShell.ask(context)
        }
        for (page in pages) {
            try {
                launch(page)
                return true
            } catch (e: android.content.ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
        }
        return false
    }

    override fun watch(changed: () -> Unit): () -> Unit {
        val handler = Handler(Looper.getMainLooper())
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = changed()
        }
        val resolver = context.contentResolver
        for (table in listOf(Settings.System.CONTENT_URI, Settings.Global.CONTENT_URI, Settings.Secure.CONTENT_URI)) {
            quiet { resolver.registerContentObserver(table, true, observer) }
        }
        // What is not kept in a settings table, or changes without writing one.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = changed()
        }
        val actions = IntentFilter().apply {
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(VOLUME_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            // A device paired or forgotten, for the Bluetooth page's list.
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        // The system sends all of these; exported so that each arrives on every version.
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, actions, Context.RECEIVER_EXPORTED)
        else context.registerReceiver(receiver, actions)
        // Shizuku started, stopped, or answered whether kpui may.
        val shellGone = ShizukuShell.watch(changed)
        return {
            shellGone()
            quiet { resolver.unregisterContentObserver(observer) }
            quiet { context.unregisterReceiver(receiver) }
        }
    }

    override fun open(setting: PhoneSetting): Boolean = openFirst(pages(setting))

    override fun openSideKey(): Boolean = openFirst(SideKeyStart.pages())

    // The first of [intents] that some activity answers.
    private fun openFirst(intents: List<Intent>): Boolean {
        for (intent in intents) {
            // Tried, not asked: since Android 11 an app cannot see which other apps would
            // answer an intent, the settings among them.
            try {
                // A panel wants to know who asked, which only a start for a result tells it.
                if (intent.action?.startsWith(PANELS) != true) launch(intent)
                else if (activity != null) activity.startActivityForResult(intent, 0) else continue
                return true
            } catch (e: android.content.ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
        }
        return false
    }

    private fun pages(setting: PhoneSetting): List<Intent> {
        val own = Uri.parse("package:${context.packageName}")
        return when (setting) {
            PhoneSetting.Wifi -> listOfNotNull(panel(Settings.Panel.ACTION_WIFI), Intent(Settings.ACTION_WIFI_SETTINGS))
            PhoneSetting.Bluetooth -> listOf(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            PhoneSetting.MobileData -> listOfNotNull(
                panel(Settings.Panel.ACTION_INTERNET_CONNECTIVITY),
                Intent(Settings.ACTION_DATA_ROAMING_SETTINGS),
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
            )
            PhoneSetting.AirplaneMode -> listOf(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))
            PhoneSetting.Nfc -> listOfNotNull(panel(Settings.Panel.ACTION_NFC), Intent(Settings.ACTION_NFC_SETTINGS))
            PhoneSetting.Location -> listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            // The list of SIMs and eSIMs from Android 12, the operator's page before.
            PhoneSetting.Sim -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_MANAGE_ALL_SIM_PROFILES_SETTINGS) else null,
                Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS),
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
            )
            PhoneSetting.Accessibility -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            // Its name is old but was hidden until lately; phones that do not answer it have the
            // update on the page about the phone.
            PhoneSetting.SoftwareUpdate -> listOf(Intent("android.settings.SYSTEM_UPDATE_SETTINGS"), Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
            // Android names no page of the lock screen alone; security has it, on Samsung's too.
            PhoneSetting.LockScreen -> listOf(Intent(Settings.ACTION_SECURITY_SETTINGS))
            PhoneSetting.Privacy -> listOf(Intent(Settings.ACTION_PRIVACY_SETTINGS), Intent(Settings.ACTION_SECURITY_SETTINGS))
            PhoneSetting.Accounts -> listOf(Intent(Settings.ACTION_SYNC_SETTINGS))
            PhoneSetting.Volume -> listOfNotNull(panel(Settings.Panel.ACTION_VOLUME), Intent(Settings.ACTION_SOUND_SETTINGS))
            PhoneSetting.Sound -> listOf(Intent(Settings.ACTION_SOUND_SETTINGS))
            // The page itself has no public name, only its part about priorities has.
            PhoneSetting.DoNotDisturb -> listOfNotNull(
                Intent("android.settings.ZEN_MODE_SETTINGS"),
                if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS) else null,
                Intent(Settings.ACTION_SOUND_SETTINGS),
            )
            PhoneSetting.Brightness -> listOf(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            // No public name either; the display's page has the switch on every phone.
            PhoneSetting.DarkMode -> listOf(Intent("android.settings.DARK_THEME_SETTINGS"), Intent(Settings.ACTION_DISPLAY_SETTINGS))
            PhoneSetting.Battery -> listOf(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            PhoneSetting.Storage -> listOf(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            PhoneSetting.Language -> listOf(Intent(Settings.ACTION_LOCALE_SETTINGS))
            // kpui's keyboard's own settings (its app, examples/keyboard-android, has no network
            // permission and so is not part of this APK), else the system's list of keyboards.
            PhoneSetting.Keyboard -> listOf(
                Intent().setClassName("dev.kpui.keyboard", "dev.kpui.examples.keyboard.android.KeyboardSettingsActivity"),
                Intent(Settings.ACTION_INPUT_METHOD_SETTINGS),
            )
            PhoneSetting.DateAndTime -> listOf(Intent(Settings.ACTION_DATE_SETTINGS))
            PhoneSetting.About -> listOf(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
            PhoneSetting.DefaultApps -> listOf(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            PhoneSetting.Notifications -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 26) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                } else null,
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own),
            )
            PhoneSetting.Permissions -> listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own))
            PhoneSetting.AllApps -> listOf(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), Intent(Settings.ACTION_APPLICATION_SETTINGS))
            PhoneSetting.Everything -> listOf(Intent(Settings.ACTION_SETTINGS))
        }
    }

    // A panel slides over the app and leaves it in place; there are none before Android 10.
    // (Settings.Panel's actions are constants, so naming them loads no class there.)
    private fun panel(action: String): Intent? = if (Build.VERSION.SDK_INT >= 29) Intent(action) else null

    private inline fun <T> quiet(read: () -> T?): T? = try {
        read()
    } catch (e: Exception) {
        null
    }
}

private const val PANELS = "android.settings.panel."

// The seven days of the app page's weekly screen time.
private const val DAY_MILLIS = 24L * 60 * 60 * 1000
private const val WEEK_MILLIS = 7 * DAY_MILLIS

// The request code of the system's dialog that empties the caches; its answer is not needed,
// the page reads the sizes again when kpui comes back.
private const val CLEAR_CACHE_REQUEST = 41

// How long the Wi-Fi page waits for a scan it asked for.
private const val SCAN_WAIT_MILLIS = 8_000L

// Power saving's switch in the global table (`Settings.Global.LOW_POWER_MODE`, not public).
private const val LOW_POWER = "low_power"

// Sent by the audio service on every change of a volume; not public, but sent on every phone.
private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
