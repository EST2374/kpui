package dev.kpui.examples.apps.settings

import dev.kpui.examples.apps.files.formatSize

/** How the phone announces a call. */
enum class RingerMode { Sound, Vibrate, Silent }

/**
 * What the phone says about itself, as far as the platform lets an app read it. `null` is
 * "cannot be read here": the row then shows its title alone, never a guess.
 */
data class PhoneState(
    val wifi: Boolean? = null,
    val bluetooth: Boolean? = null,
    val mobileData: Boolean? = null,
    val airplaneMode: Boolean? = null,
    val nfc: Boolean? = null,
    val location: Boolean? = null,
    /** The ring volume, 0 to 100. */
    val volume: Int? = null,
    val ringer: RingerMode? = null,
    val doNotDisturb: Boolean? = null,
    /** Whether the screen sets its brightness by the light around it. */
    val adaptiveBrightness: Boolean? = null,
    val darkMode: Boolean? = null,
    /** The battery's charge, 0 to 100. */
    val battery: Int? = null,
    val charging: Boolean? = null,
    val powerSaving: Boolean? = null,
    /** Bytes free and in all on the phone's own storage. */
    val storageFree: Long? = null,
    val storageTotal: Long? = null,
    /** The language in its own words: "Deutsch (Österreich)". */
    val language: String? = null,
    /** The time zone's name: "Europe/Vienna". */
    val timeZone: String? = null,
    /** Maker and model: "samsung SM-S921B". */
    val device: String? = null,
    /** The system's version: "Android 16". */
    val system: String? = null,
)

/** The headings the settings stand under. */
enum class SettingsGroup(val title: String) {
    Connections("Connections"),
    SoundAndDisplay("Sound and display"),
    Phone("Phone"),
    Apps("Apps"),
}

/**
 * The system's settings people change most, each a page (or a panel) of the system that a tap
 * opens. [words] are what else people call it, for the search.
 */
enum class PhoneSetting(val title: String, val group: SettingsGroup, val words: String) {
    Wifi("Wi-Fi", SettingsGroup.Connections, "wlan wifi internet network"),
    Bluetooth("Bluetooth", SettingsGroup.Connections, "headphones speaker pair"),
    MobileData("Mobile data", SettingsGroup.Connections, "internet cellular roaming sim"),
    AirplaneMode("Airplane mode", SettingsGroup.Connections, "flight offline"),
    Nfc("NFC", SettingsGroup.Connections, "contactless pay"),
    Location("Location", SettingsGroup.Connections, "gps position"),
    Volume("Volume", SettingsGroup.SoundAndDisplay, "loud quiet ring media"),
    Sound("Sound and vibration", SettingsGroup.SoundAndDisplay, "ringtone silent mute"),
    DoNotDisturb("Do not disturb", SettingsGroup.SoundAndDisplay, "quiet focus silence"),
    Brightness("Brightness", SettingsGroup.SoundAndDisplay, "display screen adaptive"),
    DarkMode("Dark mode", SettingsGroup.SoundAndDisplay, "theme night display"),
    Battery("Battery", SettingsGroup.Phone, "power saving charge"),
    Storage("Storage", SettingsGroup.Phone, "space memory"),
    Language("Language", SettingsGroup.Phone, "locale region"),
    DateAndTime("Date and time", SettingsGroup.Phone, "clock zone"),
    About("About phone", SettingsGroup.Phone, "version model update"),
    DefaultApps("Default apps", SettingsGroup.Apps, "browser home launcher sms phone role"),
    Notifications("Notifications", SettingsGroup.Apps, "alerts kpui"),
    Permissions("Permissions", SettingsGroup.Apps, "access allow kpui"),
    AllApps("All apps", SettingsGroup.Apps, "installed uninstall"),
    Everything("All settings", SettingsGroup.Apps, "system android"),
}

/**
 * The phone's settings as an app meets them: it may read some of them and may change none, so
 * [open] shows the system's own page for one. Android's is in `examples/android`
 * (`AndroidPhoneSettings`); the desktop and the tests use [SamplePhoneSettings].
 */
interface PhoneSettings {
    /** What can be read now. Called each time the app comes to the front. */
    suspend fun state(): PhoneState

    /** Shows the system's page for [setting]; `false` when this phone has none. */
    fun open(setting: PhoneSetting): Boolean
}

/**
 * Whether [setting] is on, where it is a switch and its state can be read; `null` for the rest
 * (a volume, a language) and for what cannot be read.
 */
fun PhoneState.isOn(setting: PhoneSetting): Boolean? = when (setting) {
    PhoneSetting.Wifi -> wifi
    PhoneSetting.Bluetooth -> bluetooth
    PhoneSetting.MobileData -> mobileData
    PhoneSetting.AirplaneMode -> airplaneMode
    PhoneSetting.Nfc -> nfc
    PhoneSetting.Location -> location
    PhoneSetting.DoNotDisturb -> doNotDisturb
    PhoneSetting.DarkMode -> darkMode
    else -> null
}

/**
 * The line under [setting]'s title: its state in a few words, or for the pages that have none
 * what is found there. `null` when the state cannot be read.
 */
fun PhoneState.describe(setting: PhoneSetting): String? = when (setting) {
    PhoneSetting.Volume -> volume?.let { "Ring $it %" }
    PhoneSetting.Sound -> when (ringer) {
        RingerMode.Sound -> "Rings"
        RingerMode.Vibrate -> "Vibrates"
        RingerMode.Silent -> "Silent"
        null -> null
    }
    PhoneSetting.Brightness -> adaptiveBrightness?.let { if (it) "Adapts to the light" else "Set by hand" }
    PhoneSetting.Battery -> battery?.let { charge ->
        listOfNotNull("$charge %", "charging".takeIf { charging == true }, "power saving".takeIf { powerSaving == true })
            .joinToString(" · ")
    }
    PhoneSetting.Storage -> {
        val free = storageFree
        val total = storageTotal
        if (free == null || total == null) null else "${formatSize(free)} free of ${formatSize(total)}"
    }
    PhoneSetting.Language -> language
    PhoneSetting.DateAndTime -> timeZone
    PhoneSetting.About -> listOfNotNull(device, system).joinToString(" · ").ifEmpty { null }
    PhoneSetting.DefaultApps -> "Browser, assistant and the rest"
    PhoneSetting.Notifications -> "What the kpui apps may show"
    PhoneSetting.Permissions -> "What the kpui apps may use"
    PhoneSetting.AllApps -> "Everything installed"
    PhoneSetting.Everything -> "Android's own settings"
    else -> isOn(setting)?.let { if (it) "On" else "Off" }
}

/**
 * Made-up settings for the desktop, the screenshots and the tests: [now] is what [state]
 * answers, [opened] the pages asked for, and a page in [missing] is one this phone lacks.
 */
class SamplePhoneSettings(
    var now: PhoneState = sample,
    val missing: Set<PhoneSetting> = emptySet(),
) : PhoneSettings {
    val opened = ArrayList<PhoneSetting>()

    override suspend fun state(): PhoneState = now

    override fun open(setting: PhoneSetting): Boolean {
        if (setting in missing) return false
        opened.add(setting)
        return true
    }

    companion object {
        /** A phone in the evening: on the Wi-Fi at home, the screen dark, the battery charging. */
        val sample = PhoneState(
            wifi = true,
            bluetooth = false,
            mobileData = true,
            airplaneMode = false,
            nfc = true,
            location = true,
            volume = 60,
            ringer = RingerMode.Vibrate,
            doNotDisturb = false,
            adaptiveBrightness = true,
            darkMode = false,
            battery = 82,
            charging = true,
            powerSaving = false,
            storageFree = 41_300_000_000L,
            storageTotal = 128_000_000_000L,
            language = "English (United Kingdom)",
            timeZone = "Europe/Vienna",
            device = "samsung SM-S921B",
            system = "Android 16",
        )
    }
}
