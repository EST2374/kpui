package dev.kpui.examples.android

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.telephony.TelephonyManager
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.PhoneSettings
import dev.kpui.examples.apps.settings.PhoneState
import dev.kpui.examples.apps.settings.RingerMode
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.TimeZone

/**
 * The settings of APPS-ROADMAP.md (W9): the phone's settings as far as an app may read them,
 * the system's pages a tap away, and the kpui apps' roles and own switches. Every app of this
 * package keeps its settings in a preferences file of its name, which is how this one reaches
 * them.
 */
class SettingsActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy {
        SettingsModel(AndroidPhoneSettings(this), AndroidAsker(this) { view }, { name -> Kpui.settings(name) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { SettingsView(model) }
    }

    // Each time it comes to the front: the user was in the system's page, or anywhere.
    override fun onResume() {
        super.onResume()
        model.resume()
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
 */
internal class AndroidPhoneSettings(private val activity: Activity) : PhoneSettings {
    private val context: Context = activity.applicationContext

    override suspend fun state(): PhoneState {
        // The activity's own resources know the theme now; the application's may lag behind.
        val night = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return withContext(Dispatchers.Default) { read(night) }
    }

    private fun read(night: Int): PhoneState {
        val resolver = context.contentResolver
        val audio = quiet { context.getSystemService(AudioManager::class.java) }
        val battery = quiet { context.getSystemService(BatteryManager::class.java) }
        val storage = quiet { StatFs(Environment.getDataDirectory().path) }
        val locale = Locale.getDefault()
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
            volume = quiet {
                val most = audio?.getStreamMaxVolume(AudioManager.STREAM_RING) ?: 0
                if (audio == null || most <= 0) null else audio.getStreamVolume(AudioManager.STREAM_RING) * 100 / most
            },
            ringer = quiet {
                when (audio?.ringerMode) {
                    AudioManager.RINGER_MODE_NORMAL -> RingerMode.Sound
                    AudioManager.RINGER_MODE_VIBRATE -> RingerMode.Vibrate
                    AudioManager.RINGER_MODE_SILENT -> RingerMode.Silent
                    else -> null
                }
            },
            doNotDisturb = quiet {
                when (context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter) {
                    null, NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> null
                    NotificationManager.INTERRUPTION_FILTER_ALL -> false
                    else -> true
                }
            },
            adaptiveBrightness = quiet {
                Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            },
            darkMode = when (night) {
                Configuration.UI_MODE_NIGHT_YES -> true
                Configuration.UI_MODE_NIGHT_NO -> false
                else -> null
            },
            battery = quiet { battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } },
            charging = quiet { battery?.isCharging },
            powerSaving = quiet { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode },
            storageFree = storage?.let { quiet { it.availableBytes } },
            storageTotal = storage?.let { quiet { it.totalBytes } },
            language = locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }.ifEmpty { null },
            timeZone = TimeZone.getDefault().id,
            device = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { null },
            system = "Android ${Build.VERSION.RELEASE}",
        )
    }

    override fun open(setting: PhoneSetting): Boolean {
        for (intent in pages(setting)) {
            // Tried, not asked: since Android 11 an app cannot see which other apps would
            // answer an intent, the settings among them.
            try {
                // A panel wants to know who asked, which only a start for a result tells it.
                if (intent.action?.startsWith(PANELS) == true) activity.startActivityForResult(intent, 0) else activity.startActivity(intent)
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
