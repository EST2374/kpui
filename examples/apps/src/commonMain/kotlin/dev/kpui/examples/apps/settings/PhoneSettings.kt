package dev.kpui.examples.apps.settings

import dev.kpui.examples.apps.files.formatSize
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How the phone announces a call. */
enum class RingerMode(val title: String) { Sound("Ring"), Vibrate("Vibrate"), Silent("Silent") }

/** What Do not disturb lets through: everything when it is off. */
enum class Quiet(val title: String) {
    Off("Off"),
    Priority("Priority only"),
    Alarms("Alarms only"),
    Nothing("Total silence"),
}

/**
 * What the battery does, in the words of its page ([title]) and of its row in the list ([note]).
 * A phone on its charger is not always charging: with battery protection it stops at 80 percent.
 */
enum class Charging(val title: String, val note: String?) {
    Yes("Yes", "charging"),
    No("No", null),
    Full("Full", "full"),
    Paused("Paused, though plugged in", "plugged in, not charging"),
}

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
    /** The other volumes, 0 to 100 like [volume]. */
    val notificationVolume: Int? = null,
    val mediaVolume: Int? = null,
    val alarmVolume: Int? = null,
    val callVolume: Int? = null,
    val ringer: RingerMode? = null,
    val doNotDisturb: Boolean? = null,
    /** What Do not disturb lets through; [doNotDisturb] is whether it is anything but [Quiet.Off]. */
    val quiet: Quiet? = null,
    /** Whether the screen sets its brightness by the light around it. */
    val adaptiveBrightness: Boolean? = null,
    /** The brightness as the system's slider shows it, 0 to 100 ([BrightnessCurve]). */
    val brightness: Int? = null,
    /** How long the screen stays on untouched, in milliseconds. */
    val screenTimeout: Long? = null,
    val autoRotate: Boolean? = null,
    /** How much larger than normal the text is drawn: 1 is the normal size. */
    val fontScale: Float? = null,
    val darkMode: Boolean? = null,
    /** The battery's charge, 0 to 100. */
    val battery: Int? = null,
    /** Whether the battery is filling up, which a phone on its charger need not do; `null` where nothing says. */
    val charging: Charging? = null,
    val powerSaving: Boolean? = null,
    /** The battery's temperature in tenths of a degree Celsius, as Android gives it. */
    val batteryTemperature: Int? = null,
    /** The battery's voltage in millivolts. */
    val batteryVoltage: Int? = null,
    /** The battery's health in a word or two: "Good", "Overheating". */
    val batteryHealth: String? = null,
    /** How many times the battery went through a full charge (Android 14); `null` on a phone that does not count. */
    val batteryCycles: Int? = null,
    /** Bytes free and in all on the phone's own storage. */
    val storageFree: Long? = null,
    val storageTotal: Long? = null,
    /** The language in its own words: "Deutsch (Österreich)". */
    val language: String? = null,
    /** The time zone's name: "Europe/Vienna". */
    val timeZone: String? = null,
    val autoTime: Boolean? = null,
    val autoTimeZone: Boolean? = null,
    val clock24: Boolean? = null,
    /** Maker and model: "samsung SM-S921B". */
    val device: String? = null,
    /** The system's version: "Android 16". */
    val system: String? = null,
    /** The maker's own layer over it: "One UI 9.0". */
    val skin: String? = null,
    /** The date of the last security patch: "2026-11-01". */
    val securityPatch: String? = null,
    /** The build's name: "S928BXXS6EZK1". */
    val build: String? = null,
    /** The maker's editor for the lock screen and its shortcuts; `null` where there is none kpui knows. */
    val lockEditor: LockEditor? = null,
    /**
     * Whether the side key, pressed twice, starts kpui's launcher, which then opens the
     * [SideKeyApp] chosen; `null` on a phone whose side key kpui cannot read (not Samsung's).
     */
    val sideKeyStartsKpui: Boolean? = null,
)

/** The headings the settings stand under. */
enum class SettingsGroup(val title: String) {
    Connections("Connections"),
    SoundAndDisplay("Sound and display"),
    Phone("Phone"),
    /** Android keeps these to itself: each row opens its page there. */
    Security("Security and privacy"),
    Apps("Apps"),
}

/**
 * The system's settings people change most, each a row of the list and, where kpui can show
 * more of it, a page of its own ([knobs], [PhoneState.facts]). [words] are what else people
 * call it, for the search: in English and, until the apps speak other languages, in German,
 * which is what the people who use them now type ("akku" found nothing).
 */
enum class PhoneSetting(val title: String, val group: SettingsGroup, val words: String) {
    Wifi("Wi-Fi", SettingsGroup.Connections, "wlan wifi internet network netzwerk"),
    Bluetooth("Bluetooth", SettingsGroup.Connections, "headphones speaker pair kopfhörer lautsprecher koppeln"),
    MobileData("Mobile data", SettingsGroup.Connections, "internet cellular roaming sim mobile daten mobilfunk"),
    AirplaneMode("Airplane mode", SettingsGroup.Connections, "flight offline flugmodus flugzeug"),
    Nfc("NFC", SettingsGroup.Connections, "contactless pay kontaktlos bezahlen"),
    Location("Location", SettingsGroup.Connections, "gps position standort ort"),
    Sim("SIM cards", SettingsGroup.Connections, "esim operator carrier network apn anbieter netz karte"),
    Volume("Volume", SettingsGroup.SoundAndDisplay, "loud quiet ring media alarm lautstärke laut leise klingeln wecker"),
    Sound("Sound and vibration", SettingsGroup.SoundAndDisplay, "ringtone silent mute vibrate notification alarm tone ton töne klingelton stumm vibration vibrieren"),
    DoNotDisturb("Do not disturb", SettingsGroup.SoundAndDisplay, "quiet focus silence schedule night nicht stören ruhe nacht zeitplan"),
    Brightness("Brightness", SettingsGroup.SoundAndDisplay, "display screen adaptive timeout rotate font text size helligkeit bildschirm anzeige drehen schrift schriftgröße"),
    DarkMode("Dark mode", SettingsGroup.SoundAndDisplay, "theme night display dunkel dunkelmodus nachtmodus"),
    Battery("Battery", SettingsGroup.Phone, "power saving charge akku batterie strom energie sparen laden"),
    Storage("Storage", SettingsGroup.Phone, "space memory pictures videos files speicher platz bilder dateien"),
    Language("Language", SettingsGroup.Phone, "locale region sprache"),
    Keyboard("Keyboard", SettingsGroup.Phone, "typing input words suggestions learned height ime tastatur tippen eingabe wörter vorschläge"),
    DateAndTime("Date and time", SettingsGroup.Phone, "clock zone 24 datum uhrzeit zeit zeitzone"),
    Accessibility("Accessibility", SettingsGroup.Phone, "talkback screen reader magnify zoom contrast captions hearing bedienungshilfen barrierefreiheit vorlesen lupe kontrast untertitel hören"),
    About("About phone", SettingsGroup.Phone, "version model patch build über telefon handy gerät modell"),
    SoftwareUpdate("Software update", SettingsGroup.Phone, "system update patch firmware aktualisierung aktualisieren"),
    LockScreen("Lock screen and biometrics", SettingsGroup.Security, "security password pin pattern fingerprint face unlock sperrbildschirm sperre sicherheit passwort muster fingerabdruck gesicht entsperren"),
    Privacy("Privacy", SettingsGroup.Security, "check tracking ads advertising diagnostics scanning private dns telemetry microphone camera dashboard datenschutz privatsphäre prüfen werbung diagnose standort mikrofon kamera"),
    Accounts("Accounts", SettingsGroup.Security, "google sync backup sign email konto konten sicherung anmelden"),
    DefaultApps("Default apps", SettingsGroup.Apps, "browser home launcher sms phone role standard apps startbildschirm telefon"),
    Notifications("Notifications", SettingsGroup.Apps, "alerts kpui benachrichtigungen mitteilungen"),
    Permissions("Permissions", SettingsGroup.Apps, "access allow kpui berechtigungen zugriff erlauben"),
    AllApps("All apps", SettingsGroup.Apps, "installed uninstall alle installiert deinstallieren löschen"),
    Everything("All settings", SettingsGroup.Apps, "system android einstellungen alle"),
    ;

    /** What can be changed on this setting's page, in the order shown. */
    val knobs: List<Knob> get() = Knob.entries.filter { it.page == this }

    /** The knob a switch in this setting's row changes, where the row has one. */
    val main: Knob? get() = when (this) {
        Wifi -> Knob.WifiOn
        Bluetooth -> Knob.BluetoothOn
        MobileData -> Knob.MobileDataOn
        AirplaneMode -> Knob.AirplaneModeOn
        Nfc -> Knob.NfcOn
        DarkMode -> Knob.DarkModeOn
        Location -> Knob.LocationOn
        DoNotDisturb -> Knob.DoNotDisturb
        else -> null
    }
}

/**
 * What an ordinary app is not allowed but may be granted once (SETTINGS-ROADMAP.md, tiers B1 and
 * B2). [why] is what kpui Settings says before it asks.
 */
enum class Grant(val title: String, val why: String) {
    WriteSettings(
        "Modify system settings",
        "Lets kpui Settings change the brightness, the screen timeout, auto-rotate, the font size, the ringtone " +
            "and the other sounds, and the 24-hour clock. " +
            "Android grants it on a page of its own; switch it on there for kpui and come back.",
    ),
    DoNotDisturb(
        "Do not disturb access",
        "Lets kpui Settings turn Do not disturb on and off, keep schedules for it and put the phone on silent. " +
            "Android grants it on a page of its own; switch it on there for kpui and come back.",
    ),
    UsageAccess(
        "Usage access",
        "Lets kpui Settings show how much space each app takes, how long it was used today and this week, " +
            "and how much data it used. " +
            "Android grants it on a page of its own; switch it on there for kpui and come back.",
    ),
    AllFiles(
        "All files access",
        "Lets kpui Settings ask Android to empty every app's cache, which Android offers only to an app that " +
            "manages the files. kpui Files asks for the same. " +
            "Android grants it on a page of its own; switch it on there for kpui and come back.",
    ),
    SecureSettings(
        "Unlock from a computer",
        "Lets kpui Settings switch location, power saving and the automatic time. Android grants this only " +
            "through a computer with adb, once; it stays until kpui is uninstalled. Connect the phone with " +
            "USB debugging on and run:",
    ),

    /** The shell's rights through Shizuku; gone after each restart until Shizuku runs again. */
    Shell(
        "Shizuku",
        "Lets kpui Settings switch Wi-Fi, mobile data, airplane mode, NFC and dark mode, and turn Bluetooth off. " +
            "Shizuku gives an app the rights a computer has over adb, more than Android gives any app; kpui uses " +
            "them only for what you change here. Shizuku has to be started again each time the phone restarts. " +
            "Start it, then allow kpui.",
    ),
}

/** The kind of control a [Knob] is shown as. */
enum class KnobKind { Switch, Level, Choice }

/**
 * The maker's editor for the lock screen, where the two shortcuts at the bottom are chosen. kpui
 * only shows the way there: the lock screen draws them from a store of its own that no other app
 * reads or writes, so what they open is not said either.
 *
 * @param name what the phone calls the app the editor belongs to
 * @param on whether that app is turned on; without it there is no editor
 */
data class LockEditor(val name: String, val on: Boolean)

/** The screen timeouts offered, in milliseconds: what the system's own list offers. */
val screenTimeouts: List<Long> = listOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L, 600_000L)

private fun timeoutTitle(millis: Long): String =
    if (millis < 60_000L) "${millis / 1000} seconds" else if (millis == 60_000L) "1 minute" else "${millis / 60_000} minutes"

/**
 * One thing on a setting's [page] that kpui can change itself. Its value is a number: a switch
 * is 0 or 1, a level 0 to 100, a choice the index into [choices]. [needs] is what Android wants
 * an app to be granted first, `null` for what any app may do.
 */
enum class Knob(
    val page: PhoneSetting,
    val title: String,
    val kind: KnobKind,
    val needs: Grant? = null,
    val choices: List<String> = emptyList(),
) {
    // The switches Android keeps from every app: only a shell turns them (Grant.Shell).
    WifiOn(PhoneSetting.Wifi, "Wi-Fi", KnobKind.Switch, Grant.Shell),
    MobileDataOn(PhoneSetting.MobileData, "Mobile data", KnobKind.Switch, Grant.Shell),
    AirplaneModeOn(PhoneSetting.AirplaneMode, "Airplane mode", KnobKind.Switch, Grant.Shell),
    NfcOn(PhoneSetting.Nfc, "NFC", KnobKind.Switch, Grant.Shell),
    DarkModeOn(PhoneSetting.DarkMode, "Dark mode", KnobKind.Switch, Grant.Shell),
    BluetoothOn(PhoneSetting.Bluetooth, "Bluetooth", KnobKind.Switch),
    LocationOn(PhoneSetting.Location, "Use location", KnobKind.Switch, Grant.SecureSettings),
    RingVolume(PhoneSetting.Volume, "Ring", KnobKind.Level),
    NotificationVolume(PhoneSetting.Volume, "Notifications", KnobKind.Level),
    MediaVolume(PhoneSetting.Volume, "Media", KnobKind.Level),
    AlarmVolume(PhoneSetting.Volume, "Alarms", KnobKind.Level),
    CallVolume(PhoneSetting.Volume, "Calls", KnobKind.Level),
    // Ring and vibrate need nothing; silent turns on a kind of Do not disturb and so needs its
    // access, which the platform answers with Change.Needs.
    Ringer(PhoneSetting.Sound, "When a call comes", KnobKind.Choice, choices = RingerMode.entries.map { it.title }),
    DoNotDisturb(PhoneSetting.DoNotDisturb, "Do not disturb", KnobKind.Choice, Grant.DoNotDisturb, Quiet.entries.map { it.title }),
    Brightness(PhoneSetting.Brightness, "Brightness", KnobKind.Level, Grant.WriteSettings),
    AdaptiveBrightness(PhoneSetting.Brightness, "Adaptive brightness", KnobKind.Switch, Grant.WriteSettings),
    ScreenTimeout(PhoneSetting.Brightness, "Screen timeout", KnobKind.Choice, Grant.WriteSettings, screenTimeouts.map(::timeoutTitle)),
    AutoRotate(PhoneSetting.Brightness, "Auto-rotate", KnobKind.Switch, Grant.WriteSettings),
    FontSize(PhoneSetting.Brightness, "Font size", KnobKind.Choice, Grant.WriteSettings, fontScaleTitles),
    PowerSaving(PhoneSetting.Battery, "Power saving", KnobKind.Switch, Grant.SecureSettings),
    AutoTime(PhoneSetting.DateAndTime, "Set time automatically", KnobKind.Switch, Grant.SecureSettings),
    AutoTimeZone(PhoneSetting.DateAndTime, "Set time zone automatically", KnobKind.Switch, Grant.SecureSettings),
    Clock24(PhoneSetting.DateAndTime, "24-hour clock", KnobKind.Switch, Grant.WriteSettings),
}

/** How kpui can change a [Knob] now, as [SettingsModel.control] tells the view. */
sealed interface Control {
    /** Right here. */
    data object Here : Control

    /** Here, once [grant] is given. */
    data class After(val grant: Grant) : Control

    /** Only in the system's own page. */
    data object Elsewhere : Control
}

/** What became of a change the platform was asked for. */
sealed interface Change {
    /** It is changed. */
    data object Done : Change

    /** The system shows a dialog about it over the app (Bluetooth's "turn on?"). */
    data object Asked : Change

    /** It could not be done here, so the system's page for it opened. */
    data object Opened : Change

    /** It needs [grant] first (silent needs Do not disturb access). */
    data class Needs(val grant: Grant) : Change

    /** The system refused it. */
    data object Failed : Change
}

/**
 * The phone's settings as an app meets them: it may read most of them, change some, others
 * only after a [Grant], and opens the system's page for the rest. Android's is in
 * `examples/android` (`AndroidPhoneSettings`); the desktop and the tests use
 * [SamplePhoneSettings].
 */
interface PhoneSettings {
    /** What can be read now. Called each time the app comes to the front. */
    suspend fun state(): PhoneState

    /** Shows the system's page for [setting]; `false` when this phone has none. */
    fun open(setting: PhoneSetting): Boolean

    /**
     * Shows the maker's page that leads to its [LockEditor], or where the editor's app is turned
     * on again while it is off; `false` without one.
     */
    fun openLockEditor(): Boolean = false

    /** Shows the maker's page for what the side key does pressed twice; `false` without one. */
    fun openSideKey(): Boolean = false

    /** What has been granted so far. */
    fun grants(): Set<Grant> = emptySet()

    /** Whether this phone lets [knob] be changed at all, with whatever grant it [Knob.needs]. */
    fun supports(knob: Knob): Boolean = false

    /** Sets [knob] to [value] (0 or 1, 0 to 100, an index; see [Knob]). */
    suspend fun change(knob: Knob, value: Int): Change = Change.Failed

    /**
     * Shows the system's page that gives [grant]; `false` where there is none, as for
     * [Grant.SecureSettings], which only a computer gives.
     */
    fun unlock(grant: Grant): Boolean = false

    /**
     * Gives kpui [Grant.SecureSettings] through the shell ([Grant.Shell]) in place of a
     * computer; [Change.Needs] without the shell.
     */
    suspend fun unlockSecureSettings(): Change = Change.Needs(Grant.Shell)

    /**
     * Calls [changed] whenever a setting changes elsewhere (the quick settings, the volume
     * keys) while the app is shown, until the returned function is called.
     */
    fun watch(changed: () -> Unit): () -> Unit = {}

    /**
     * Whether [setting]'s page has a list this phone can fill: the Wi-Fi networks, the
     * Bluetooth devices, the notifications' kinds, the permissions, the apps.
     */
    fun hasList(setting: PhoneSetting): Boolean = false

    /** The Wi-Fi networks in reach; with [scan], after asking the radio to look again. */
    suspend fun wifiNetworks(scan: Boolean): WifiScan = WifiScan.Off

    /** The network the phone is on over Wi-Fi, `null` when it is on none. */
    suspend fun wifiDetails(): WifiDetails? = null

    /**
     * Asks the system to empty every app's cache, which it does with a dialog of its own
     * ([Change.Asked]); Android wants [Grant.AllFiles] for it.
     */
    suspend fun clearCaches(): Change = Change.Failed

    /** The paired Bluetooth devices, or [Devices.NeedsPermission]. */
    suspend fun pairedDevices(): Devices = Devices.NeedsPermission

    /**
     * Searches for Bluetooth devices nearby and calls [found] for each, until the returned
     * function is called; `null` when no search can start.
     */
    fun searchDevices(found: (BluetoothThing) -> Unit): (() -> Unit)? = null

    /** Asks to pair with [device], which the system confirms in a dialog of its own. */
    fun pair(device: BluetoothThing): Boolean = false

    /** Whether the kpui apps may post notifications, and the kinds they post. */
    suspend fun notifications(): NotificationsState = NotificationsState(null, emptyList())

    /** Shows the system's page for one kind of notification, the narrowest there is. */
    fun openChannel(channel: Channel): Boolean = false

    /** The permissions of [group] this package declares; the others are not asked for. */
    fun declared(group: PermissionGroup): List<String> = group.permissions

    /**
     * Gives [permissions] back. Android lets an app do this only for itself and only once its
     * process ends (an update, a restart of the phone); until then they stay granted.
     */
    fun giveBack(permissions: List<String>): Boolean = false

    /** The apps on the phone that can be started, by label. */
    suspend fun apps(): List<InstalledApp> = emptyList()

    /** Starts [app]. */
    fun launch(app: InstalledApp): Boolean = false

    /** Asks the system to uninstall [app]; it asks the user first. */
    fun uninstall(app: InstalledApp): Boolean = false

    /** Shows the system's page about [app]: its storage, permissions, turning it off. */
    fun openApp(app: InstalledApp): Boolean = false

    /**
     * What each of [apps] takes and how long it was used, by [InstalledApp.id]; empty without
     * [Grant.UsageAccess].
     */
    suspend fun usage(apps: List<InstalledApp>): Map<String, AppUsage> = emptyMap()

    /**
     * Whether this phone has [grant] to give at all. Usage access is offered only where
     * [usage] reads it, so a phone that cannot does not ask for it.
     */
    fun offers(grant: Grant): Boolean = grant != Grant.UsageAccess && grant != Grant.AllFiles

    /** The sounds the phone offers for [kind], [Tone.SILENT] not among them. */
    suspend fun tones(kind: ToneKind): List<Tone> = emptyList()

    /** The sound set for [kind]: a [Tone] with [Tone.SILENT] for none, `null` where it cannot be read. */
    suspend fun tone(kind: ToneKind): Tone? = null

    /**
     * Plays [tone] once as [kind] plays it, stopping what played before; `null` only stops.
     * Silent plays nothing.
     */
    fun preview(kind: ToneKind, tone: Tone?) {}

    /** Sets [tone] for [kind]; Android wants "Modify system settings" for it. */
    suspend fun setTone(kind: ToneKind, tone: Tone): Change = Change.Failed

    /**
     * What the phone's storage holds by kind, the apps' part being what [apps] take; `null`
     * without [Grant.UsageAccess] or where it cannot be read.
     */
    suspend fun storageParts(apps: List<InstalledApp>): StorageParts? = null

    /**
     * kpui's own Do not disturb schedules; `null` where they cannot be read, which on Android
     * is without [Grant.DoNotDisturb].
     */
    suspend fun schedules(): List<QuietSchedule>? = null

    /**
     * Keeps [schedule]: a new one (an empty [QuietSchedule.id]) is added, another replaces the
     * one with its id. Android wants [Grant.DoNotDisturb] for it.
     */
    suspend fun saveSchedule(schedule: QuietSchedule): Change = Change.Failed

    /** Removes the schedule with [id]. */
    suspend fun removeSchedule(id: String): Change = Change.Failed

    /**
     * How each [PrivacyCheck] this phone has stands; those it has not (no Google services, an
     * old Android) are left out. Read only while the page shows, with no permission of its own.
     */
    suspend fun privacy(): List<PrivacyReading> = emptyList()

    /** Shows the page where [check] is switched off, the narrowest there is; `false` without one. */
    fun openPrivacy(check: PrivacyCheck): Boolean = false

    /** Which of [apps] is allowed what, by label as [apps] are. */
    suspend fun access(apps: List<InstalledApp>): Map<AccessKind, List<AppAccess>> = emptyMap()
}

/**
 * Converts between a brightness setting (Android's 1 to 255) and the place of the system's
 * slider (0 to 100). The slider is not linear: half way is far less than half the light, the
 * way the eye sees it. This is AOSP's curve (`BrightnessUtils`, a hybrid log-gamma); a maker may
 * use another one, which SE0 of SETTINGS-ROADMAP.md measures.
 */
object BrightnessCurve {
    private const val R = 0.5
    private const val A = 0.17883277
    private const val B = 0.28466892
    private const val C = 0.55991073
    private const val MIN = 1.0
    private const val MAX = 255.0

    /** The slider's place, 0 to 100, for [setting]. */
    fun toSlider(setting: Int): Int {
        val normal = ((setting - MIN) / (MAX - MIN)).coerceIn(0.0, 1.0) * 12
        val gamma = if (normal <= 1) sqrt(normal) * R else A * ln(normal - B) + C
        return (gamma * 100).roundToInt().coerceIn(0, 100)
    }

    /** The setting for the slider's place [slider], 0 to 100. */
    fun toSetting(slider: Int): Int {
        val gamma = slider.coerceIn(0, 100) / 100.0
        val linear = if (gamma <= R) (gamma / R) * (gamma / R) else exp((gamma - C) / A) + B
        return (MIN + (MAX - MIN) * (linear / 12)).roundToInt().coerceIn(MIN.toInt(), MAX.toInt())
    }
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

/** [knob]'s value as [Knob] describes it, `null` when it cannot be read. */
fun PhoneState.value(knob: Knob): Int? {
    fun Boolean?.bit() = this?.let { if (it) 1 else 0 }
    return when (knob) {
        Knob.WifiOn -> wifi.bit()
        Knob.MobileDataOn -> mobileData.bit()
        Knob.AirplaneModeOn -> airplaneMode.bit()
        Knob.NfcOn -> nfc.bit()
        Knob.DarkModeOn -> darkMode.bit()
        Knob.BluetoothOn -> bluetooth.bit()
        Knob.LocationOn -> location.bit()
        Knob.RingVolume -> volume
        Knob.NotificationVolume -> notificationVolume
        Knob.MediaVolume -> mediaVolume
        Knob.AlarmVolume -> alarmVolume
        Knob.CallVolume -> callVolume
        Knob.Ringer -> ringer?.ordinal
        Knob.DoNotDisturb -> quiet?.ordinal ?: doNotDisturb?.let { if (it) Quiet.Priority.ordinal else Quiet.Off.ordinal }
        Knob.Brightness -> brightness
        Knob.AdaptiveBrightness -> adaptiveBrightness.bit()
        // The nearest of the offered ones: a maker may offer others.
        Knob.ScreenTimeout -> screenTimeout?.let { now -> screenTimeouts.indices.minBy { kotlin.math.abs(screenTimeouts[it] - now) } }
        Knob.AutoRotate -> autoRotate.bit()
        // The nearest of the offered ones, as for the timeout.
        Knob.FontSize -> fontScale?.let { now -> fontScales.indices.minBy { kotlin.math.abs(fontScales[it] - now) } }
        Knob.PowerSaving -> powerSaving.bit()
        Knob.AutoTime -> autoTime.bit()
        Knob.AutoTimeZone -> autoTimeZone.bit()
        Knob.Clock24 -> clock24.bit()
    }
}

/** This state with [knob] set to [value]: what the screen shows while the platform makes it so. */
fun PhoneState.with(knob: Knob, value: Int): PhoneState {
    val on = value != 0
    return when (knob) {
        Knob.WifiOn -> copy(wifi = on)
        Knob.MobileDataOn -> copy(mobileData = on)
        Knob.AirplaneModeOn -> copy(airplaneMode = on)
        Knob.NfcOn -> copy(nfc = on)
        Knob.DarkModeOn -> copy(darkMode = on)
        Knob.BluetoothOn -> copy(bluetooth = on)
        Knob.LocationOn -> copy(location = on)
        Knob.RingVolume -> copy(volume = value)
        Knob.NotificationVolume -> copy(notificationVolume = value)
        Knob.MediaVolume -> copy(mediaVolume = value)
        Knob.AlarmVolume -> copy(alarmVolume = value)
        Knob.CallVolume -> copy(callVolume = value)
        Knob.Ringer -> copy(ringer = RingerMode.entries.getOrNull(value) ?: ringer)
        Knob.DoNotDisturb -> Quiet.entries.getOrNull(value)?.let { copy(quiet = it, doNotDisturb = it != Quiet.Off) } ?: this
        Knob.Brightness -> copy(brightness = value)
        Knob.AdaptiveBrightness -> copy(adaptiveBrightness = on)
        Knob.ScreenTimeout -> copy(screenTimeout = screenTimeouts.getOrNull(value) ?: screenTimeout)
        Knob.AutoRotate -> copy(autoRotate = on)
        Knob.FontSize -> copy(fontScale = fontScales.getOrNull(value) ?: fontScale)
        Knob.PowerSaving -> copy(powerSaving = on)
        Knob.AutoTime -> copy(autoTime = on)
        Knob.AutoTimeZone -> copy(autoTimeZone = on)
        Knob.Clock24 -> copy(clock24 = on)
    }
}

/**
 * The line under [setting]'s title: its state in a few words, or for the pages that have none
 * what is found there. `null` when the state cannot be read.
 */
fun PhoneState.describe(setting: PhoneSetting): String? = when (setting) {
    PhoneSetting.Volume -> volume?.let { "Ring $it%" }
    PhoneSetting.Sound -> when (ringer) {
        RingerMode.Sound -> "Rings"
        RingerMode.Vibrate -> "Vibrates"
        RingerMode.Silent -> "Silent"
        null -> null
    }
    PhoneSetting.DoNotDisturb -> quiet?.let { if (it == Quiet.Off) "Off" else it.title } ?: isOn(setting)?.let { if (it) "On" else "Off" }
    PhoneSetting.Brightness -> adaptiveBrightness?.let { if (it) "Adapts to the light" else "Set by hand" }
    PhoneSetting.Battery -> battery?.let { charge ->
        listOfNotNull("$charge%", charging?.note, "power saving".takeIf { powerSaving == true })
            .joinToString(" · ")
    }
    PhoneSetting.Storage -> {
        val free = storageFree
        val total = storageTotal
        if (free == null || total == null) null else "${formatSize(free)} free of ${formatSize(total)}"
    }
    PhoneSetting.Language -> language
    PhoneSetting.Keyboard -> "Height, learned words"
    PhoneSetting.DateAndTime -> timeZone
    PhoneSetting.About -> listOfNotNull(device, system).joinToString(" · ").ifEmpty { null }
    PhoneSetting.DefaultApps -> "Browser, assistant and the rest"
    PhoneSetting.Notifications -> "What the kpui apps may show"
    PhoneSetting.Permissions -> "What the kpui apps may use"
    PhoneSetting.Sim -> "Operators and eSIMs"
    PhoneSetting.Accessibility -> "Screen reader, zoom, contrast"
    PhoneSetting.SoftwareUpdate -> "Android's updates and patches"
    PhoneSetting.LockScreen -> if (lockEditor != null) "Password, fingerprint, shortcuts" else "Password, fingerprint, face"
    PhoneSetting.Privacy -> "What the phone shares, and with whom"
    PhoneSetting.Accounts -> "Sign-ins and what they sync"
    PhoneSetting.AllApps -> "Everything installed"
    PhoneSetting.Everything -> "Android's own settings"
    else -> isOn(setting)?.let { if (it) "On" else "Off" }
}

/**
 * What [setting]'s page shows besides its knobs: facts that can be read but not changed, each
 * a name and its value; those that cannot be read are left out.
 */
fun PhoneState.facts(setting: PhoneSetting): List<Pair<String, String>> {
    val all: List<Pair<String, String?>> = when (setting) {
        PhoneSetting.Battery -> listOf(
            "Charge" to battery?.let { "$it%" },
            "Charging" to charging?.title,
            "Temperature" to batteryTemperature?.let { "${it / 10}.${kotlin.math.abs(it % 10)} °C" },
            "Health" to batteryHealth,
            "Voltage" to batteryVoltage?.let { "${it / 1000}.${(it % 1000 / 10).toString().padStart(2, '0')} V" },
            "Charge cycles" to batteryCycles?.toString(),
        )
        PhoneSetting.Storage -> {
            val free = storageFree
            val total = storageTotal
            listOf(
                "Free" to free?.let(::formatSize),
                "Used" to if (free != null && total != null) formatSize(total - free) else null,
                "In all" to total?.let(::formatSize),
            )
        }
        PhoneSetting.Language -> listOf("Language" to language)
        PhoneSetting.DateAndTime -> listOf("Time zone" to timeZone)
        PhoneSetting.About -> listOf(
            "Model" to device,
            "System" to system,
            "Maker's layer" to skin,
            "Security patch" to securityPatch,
            "Build" to build,
        )
        else -> emptyList()
    }
    return all.mapNotNull { (name, value) -> value?.let { name to it } }
}

/**
 * Made-up settings for the desktop, the screenshots and the tests: [now] is what [state]
 * answers, [opened] the pages asked for, a page in [missing] is one this phone lacks, [granted]
 * what the user allowed so far and [unlocked] the grant pages asked for. Changes follow
 * Android's rules: a knob that [Knob.needs] a grant that is not in [granted] is refused, silent
 * needs Do not disturb access, and Bluetooth only turns on here (off opens the system's page).
 */
class SamplePhoneSettings(
    var now: PhoneState = sample,
    val missing: Set<PhoneSetting> = emptySet(),
    val granted: MutableSet<Grant> = mutableSetOf(),
    /** Whether Shizuku is installed: only then are the knobs that need a shell offered. */
    val shizuku: Boolean = false,
    /** The knobs this phone lets an app change; all that it can offer unless told otherwise. */
    val knobs: Set<Knob> = Knob.entries.filterTo(HashSet()) { shizuku || it.needs != Grant.Shell },
) : PhoneSettings {
    val opened = ArrayList<PhoneSetting>()
    val unlocked = ArrayList<Grant>()

    // What watch was given, to call when a test changes something "elsewhere".
    private var watcher: (() -> Unit)? = null

    override suspend fun state(): PhoneState = now

    override fun open(setting: PhoneSetting): Boolean {
        if (setting in missing) return false
        opened.add(setting)
        return true
    }

    /** How often the way to the lock screen's editor was asked for. */
    var lockEditorOpened = 0

    override fun openLockEditor(): Boolean {
        lockEditorOpened++
        return true
    }

    /** How often the side key's page was asked for. */
    var sideKeyOpened = 0

    override fun openSideKey(): Boolean {
        sideKeyOpened++
        return true
    }

    override fun grants(): Set<Grant> = granted.toSet()

    override fun supports(knob: Knob): Boolean = knob in knobs

    override suspend fun change(knob: Knob, value: Int): Change {
        val needs = knob.needs
        if (needs != null && needs !in granted) return Change.Needs(needs)
        if (knob == Knob.Ringer && value == RingerMode.Silent.ordinal && Grant.DoNotDisturb !in granted) {
            return Change.Needs(Grant.DoNotDisturb)
        }
        if (knob == Knob.BluetoothOn && value == 0 && Grant.Shell !in granted) {
            opened.add(PhoneSetting.Bluetooth)
            return Change.Opened
        }
        now = now.with(knob, value)
        return Change.Done
    }

    override fun unlock(grant: Grant): Boolean {
        if (grant == Grant.SecureSettings) return false
        unlocked.add(grant)
        return true
    }

    override suspend fun unlockSecureSettings(): Change {
        if (Grant.Shell !in granted) return Change.Needs(Grant.Shell)
        granted.add(Grant.SecureSettings)
        return Change.Done
    }

    override fun watch(changed: () -> Unit): () -> Unit {
        watcher = changed
        return { if (watcher === changed) watcher = null }
    }

    /** Sets [state] as if the user changed it elsewhere, and tells whoever watches. */
    fun changeElsewhere(state: PhoneState) {
        now = state
        watcher?.invoke()
    }

    /** Whether someone watches now. */
    val watched: Boolean get() = watcher != null

    /** The networks [wifiNetworks] answers, and whether location may and can be used. */
    var networks: List<WifiNetwork> = sampleNetworks
    var locationAllowed: Boolean = true

    /** The paired devices, those a search finds, and whether "Nearby devices" is allowed. */
    var paired: List<BluetoothThing> = samplePaired
    var nearby: List<BluetoothThing> = sampleNearby
    var nearbyAllowed: Boolean = true
    val pairing = ArrayList<BluetoothThing>()

    /** Whether a search for devices runs. */
    var searching: Boolean = false
        private set

    var notifying: NotificationsState = NotificationsState(true, sampleChannels)
    val openedChannels = ArrayList<Channel>()
    val givenBack = ArrayList<String>()

    var installed: List<InstalledApp> = sampleApps
    val launched = ArrayList<InstalledApp>()
    val uninstalled = ArrayList<InstalledApp>()
    val openedApps = ArrayList<InstalledApp>()

    override fun hasList(setting: PhoneSetting): Boolean = setting in listed

    override suspend fun wifiNetworks(scan: Boolean): WifiScan = when {
        now.wifi != true -> WifiScan.Off
        !locationAllowed -> WifiScan.NeedsLocation
        now.location != true -> WifiScan.LocationOff
        else -> WifiScan.Found(networks)
    }

    override suspend fun wifiDetails(): WifiDetails? = if (now.wifi != true) null else WifiDetails(
        // Android names the network only to an app that may know where the phone is, while it may.
        name = networks.firstOrNull { it.connected }?.name?.takeIf { locationAllowed && now.location == true },
        level = 3, linkMbps = 866, frequencyMhz = 5180, security = "WPA3",
        ip = "192.168.1.23", gateway = "192.168.1.1", dns = listOf("192.168.1.1"),
    )

    /** How often [clearCaches] was asked, and with what. */
    var cachesCleared = 0

    override suspend fun clearCaches(): Change {
        if (Grant.AllFiles !in granted) return Change.Needs(Grant.AllFiles)
        cachesCleared++
        return Change.Asked
    }

    override suspend fun pairedDevices(): Devices = if (nearbyAllowed) Devices.Found(paired) else Devices.NeedsPermission

    override fun searchDevices(found: (BluetoothThing) -> Unit): (() -> Unit)? {
        if (!nearbyAllowed || now.bluetooth != true) return null
        searching = true
        for (device in nearby) found(device)
        return { searching = false }
    }

    override fun pair(device: BluetoothThing): Boolean {
        pairing.add(device)
        return true
    }

    override suspend fun notifications(): NotificationsState = notifying

    override fun openChannel(channel: Channel): Boolean {
        openedChannels.add(channel)
        return true
    }

    override fun giveBack(permissions: List<String>): Boolean {
        givenBack.addAll(permissions)
        return true
    }

    override suspend fun apps(): List<InstalledApp> = installed.sortedBy { it.label.lowercase() }

    override fun launch(app: InstalledApp): Boolean = launched.add(app)

    override fun uninstall(app: InstalledApp): Boolean = !app.system && uninstalled.add(app)

    override fun openApp(app: InstalledApp): Boolean = openedApps.add(app)

    /** What [usage] answers once usage access is granted. */
    var used: Map<String, AppUsage> = sampleUsage

    override fun offers(grant: Grant): Boolean = true

    /** The sound set for each kind, what was played as a preview (`null` for a stop) and what was set. */
    val tonesSet: MutableMap<ToneKind, Tone> = ToneKind.entries.associateWith { sampleTones.getValue(it).first() }.toMutableMap()
    val previewed = ArrayList<Tone?>()

    override suspend fun tones(kind: ToneKind): List<Tone> = sampleTones.getValue(kind)

    override suspend fun tone(kind: ToneKind): Tone? = tonesSet[kind]

    override fun preview(kind: ToneKind, tone: Tone?) {
        previewed.add(tone)
    }

    override suspend fun setTone(kind: ToneKind, tone: Tone): Change {
        if (Grant.WriteSettings !in granted) return Change.Needs(Grant.WriteSettings)
        tonesSet[kind] = tone
        return Change.Done
    }

    /** What [storageParts] answers once usage access is granted. */
    var parts: StorageParts = sampleParts

    override suspend fun storageParts(apps: List<InstalledApp>): StorageParts? = if (Grant.UsageAccess in granted) parts else null

    override suspend fun usage(apps: List<InstalledApp>): Map<String, AppUsage> =
        if (Grant.UsageAccess in granted) used.filterKeys { id -> apps.any { it.id == id } } else emptyMap()

    /** The schedules kept, as Android would keep kpui's rules. */
    val schedulesKept: MutableList<QuietSchedule> = sampleSchedules.toMutableList()
    private var lastScheduleId = schedulesKept.size

    override suspend fun schedules(): List<QuietSchedule>? = if (Grant.DoNotDisturb in granted) schedulesKept.toList() else null

    override suspend fun saveSchedule(schedule: QuietSchedule): Change {
        if (Grant.DoNotDisturb !in granted) return Change.Needs(Grant.DoNotDisturb)
        val at = schedulesKept.indexOfFirst { it.id == schedule.id }
        when {
            schedule.id.isEmpty() -> schedulesKept.add(schedule.copy(id = "rule-${++lastScheduleId}"))
            at >= 0 -> schedulesKept[at] = schedule
            else -> return Change.Failed
        }
        return Change.Done
    }

    override suspend fun removeSchedule(id: String): Change {
        if (Grant.DoNotDisturb !in granted) return Change.Needs(Grant.DoNotDisturb)
        return if (schedulesKept.removeAll { it.id == id }) Change.Done else Change.Failed
    }

    /** What [privacy] answers, the pages asked for, and what each app is allowed. */
    var shared: List<PrivacyReading> = samplePrivacy
    val openedChecks = ArrayList<PrivacyCheck>()
    var allowed: Map<String, Set<String>> = sampleAllowed

    override suspend fun privacy(): List<PrivacyReading> = shared

    override fun openPrivacy(check: PrivacyCheck): Boolean = openedChecks.add(check)

    override suspend fun access(apps: List<InstalledApp>): Map<AccessKind, List<AppAccess>> {
        val all = apps.map { accessOf(it, allowed[it.id].orEmpty()) }
        return AccessKind.entries.associateWith { kind -> all.mapNotNull { it[kind] } }
    }

    companion object {
        /** A phone as it comes: most of it shared, and one thing no app is told. */
        val samplePrivacy = listOf(
            PrivacyReading(PrivacyCheck.AdvertisingId, PrivacyVerdict.Unsaid, "Not told to apps"),
            PrivacyReading.switch(PrivacyCheck.Diagnostics, true),
            PrivacyReading.switch(PrivacyCheck.LocationAccuracy, true),
            PrivacyReading.switch(PrivacyCheck.WifiScanning, true),
            PrivacyReading.switch(PrivacyCheck.BluetoothScanning, false),
            PrivacyReading.switch(PrivacyCheck.Backup, false),
            PrivacyReading.privateDns("opportunistic", null),
        )

        val sampleAllowed = mapOf(
            "com.example.maps" to setOf("android.permission.ACCESS_FINE_LOCATION", BACKGROUND_LOCATION),
            "com.whatsapp" to setOf("android.permission.RECORD_AUDIO", "android.permission.CAMERA", "android.permission.READ_CONTACTS"),
            "de.bahn.navigator" to setOf("android.permission.ACCESS_COARSE_LOCATION"),
            "dev.kpui.examples.gallery" to setOf("android.permission.CAMERA", "android.permission.READ_CONTACTS"),
        )

        /** The pages with lists on the made-up phone: all of them. */
        private val listed = setOf(
            PhoneSetting.Wifi, PhoneSetting.Bluetooth, PhoneSetting.Notifications, PhoneSetting.Permissions,
            PhoneSetting.AllApps, PhoneSetting.Storage, PhoneSetting.Sound, PhoneSetting.MobileData,
            PhoneSetting.Battery, PhoneSetting.DoNotDisturb, PhoneSetting.Privacy,
        )

        /** A night every day, and mornings of work that are kept but switched off. */
        val sampleSchedules = listOf(
            QuietSchedule("rule-1", "Night", QuietSchedule.EVERY_DAY, 22 * 60 + 30, 6 * 60 + 45, Quiet.Priority),
            QuietSchedule("rule-2", "Focus", QuietSchedule.WEEKDAYS, 9 * 60, 11 * 60 + 30, Quiet.Alarms, enabled = false),
        )

        // In the storage's own unit, so that the parts add up to what [sample] says is used.
        private const val GB = 1_000_000_000L

        val sampleParts = StorageParts(
            apps = 31 * GB, images = 18 * GB, videos = 12 * GB, audio = 3 * GB, otherFiles = 7_700_000_000L, system = 15 * GB,
        )

        val sampleTones: Map<ToneKind, List<Tone>> = mapOf(
            ToneKind.Ringtone to listOf("Over the Horizon", "Atomic Bell", "Beep Once", "Dreams", "Galaxy Bells", "Pixel Bounce")
                .map { Tone("ring/$it", it) },
            ToneKind.Notification to listOf("Skyline", "Bubble", "Chime", "Drop", "Hello").map { Tone("note/$it", it) },
            ToneKind.Alarm to listOf("Morning Flower", "Daybreak", "Rooster", "Sunrise").map { Tone("alarm/$it", it) },
        )

        private const val MB = 1024L * 1024L

        val sampleUsage = mapOf(
            "com.example.maps" to AppUsage(310 * MB, 95 * MB, 140 * MB, 25 * 60_000L, 3 * 3_600_000L, mobileBytes = 640 * MB, wifiBytes = 210 * MB, sharedCacheBytes = 60 * MB),
            "org.mozilla.firefox" to AppUsage(260 * MB, 820 * MB, 410 * MB, 95 * 60_000L, 11 * 3_600_000L, mobileBytes = 1_900 * MB, wifiBytes = 7_400 * MB, sharedCacheBytes = 180 * MB),
            "dev.kpui.examples.gallery" to AppUsage(48 * MB, 36 * MB, 12 * MB, 3 * 3_600_000L + 40 * 60_000L, 26 * 3_600_000L),
            "com.whatsapp" to AppUsage(150 * MB, 3_900 * MB, 230 * MB, 50 * 60_000L, 6 * 3_600_000L, mobileBytes = 880 * MB, wifiBytes = 2_300 * MB, sharedCacheBytes = 95 * MB),
            "de.bahn.navigator" to AppUsage(120 * MB, 40 * MB, 30 * MB, 0, 20 * 60_000L, mobileBytes = 35 * MB),
        )

        val sampleNetworks = listOf(
            WifiNetwork("Home", 4, secured = true, connected = true),
            WifiNetwork("Bakery guests", 3, secured = false),
            WifiNetwork("FRITZ!Box 7590 KQ", 2, secured = true),
            WifiNetwork("Linz AG WLAN", 1, secured = false),
        )

        val samplePaired = listOf(
            BluetoothThing("00:11:22:33:44:01", "Galaxy Buds3 Pro", DeviceKind.Headphones, paired = true),
            BluetoothThing("00:11:22:33:44:02", "Car audio", DeviceKind.Car, paired = true),
        )

        val sampleNearby = listOf(
            BluetoothThing("00:11:22:33:44:10", "JBL Flip 6", DeviceKind.Speaker),
            BluetoothThing("00:11:22:33:44:11", "Pixel Watch", DeviceKind.Watch),
        )

        val sampleChannels = listOf(
            Channel("messages", "Messages", ChannelState.On, "Messages"),
            Channel("calls", "Incoming calls", ChannelState.On, "Phone"),
            Channel("missed", "Missed calls", ChannelState.Silent, "Phone"),
            Channel("alarms", "Alarms", ChannelState.On, "Clock"),
            Channel("weather", "Weather warnings", ChannelState.Off, "Weather"),
        )

        val sampleApps = listOf(
            InstalledApp("com.example.maps", "Maps", "11.140", "2025-03-02", "2026-12-18", system = true),
            InstalledApp("org.mozilla.firefox", "Firefox", "146.0", "2024-11-20", "2026-12-15"),
            InstalledApp("dev.kpui.examples.gallery", "kpui", "0.9.0", "2026-11-28", "2026-12-21"),
            InstalledApp("com.whatsapp", "WhatsApp", "2.26.24", "2024-06-01", "2026-12-19"),
            InstalledApp("de.bahn.navigator", "DB Navigator", "25.12", "2025-08-14", "2026-12-10"),
        )

        /** A phone in the evening: on the Wi-Fi at home, the screen dark, the battery charging. */
        val sample = PhoneState(
            wifi = true,
            bluetooth = false,
            mobileData = true,
            airplaneMode = false,
            nfc = true,
            location = true,
            volume = 60,
            notificationVolume = 50,
            mediaVolume = 35,
            alarmVolume = 80,
            callVolume = 70,
            ringer = RingerMode.Vibrate,
            doNotDisturb = false,
            quiet = Quiet.Off,
            adaptiveBrightness = true,
            brightness = 64,
            screenTimeout = 30_000L,
            fontScale = 1f,
            autoRotate = false,
            darkMode = false,
            battery = 82,
            charging = Charging.Yes,
            powerSaving = false,
            batteryTemperature = 315,
            batteryVoltage = 4210,
            batteryHealth = "Good",
            batteryCycles = 212,
            storageFree = 41_300_000_000L,
            storageTotal = 128_000_000_000L,
            language = "English (United Kingdom)",
            timeZone = "Europe/Vienna",
            autoTime = true,
            autoTimeZone = true,
            clock24 = true,
            device = "samsung SM-S921B",
            system = "Android 16",
            skin = "One UI 8.0",
            securityPatch = "2026-11-01",
            build = "S921BXXU5BYK1",
        )
    }
}
