package dev.kpui.examples.apps.settings

import dev.kpui.Image
import dev.kpui.PermissionState

/** A Wi-Fi network in reach. [level] is its signal in five steps, 0 (barely) to 4 (full). */
data class WifiNetwork(val name: String, val level: Int, val secured: Boolean, val connected: Boolean = false)

/** What the Wi-Fi page can show of the networks around. */
sealed interface WifiScan {
    /** Not looked at yet. */
    data object Unknown : WifiScan

    /** The Wi-Fi is off, so there is nothing to scan. */
    data object Off : WifiScan

    /** Android shows the networks around only to an app that may know where the phone is. */
    data object NeedsLocation : WifiScan

    /** The app may, but location is off on the phone, which Android also wants for a scan. */
    data object LocationOff : WifiScan

    /** The networks found, the one in use first, then by signal. */
    data class Found(val networks: List<WifiNetwork>) : WifiScan
}

/** What kind of thing a Bluetooth device is, as far as it says. */
enum class DeviceKind { Headphones, Speaker, Watch, Phone, Computer, Car, Other }

/** A Bluetooth device: one paired with the phone, or one a search found nearby. */
data class BluetoothThing(val address: String, val name: String, val kind: DeviceKind = DeviceKind.Other, val paired: Boolean = false)

/** What the Bluetooth page can show of the devices. */
sealed interface Devices {
    /** Not looked at yet. */
    data object Unknown : Devices

    /** Android shows them only to an app allowed to see "Nearby devices". */
    data object NeedsPermission : Devices

    /** The paired devices, and those a search found that are not paired yet. */
    data class Found(val paired: List<BluetoothThing>, val nearby: List<BluetoothThing> = emptyList()) : Devices
}

/** How loud one kind of the kpui apps' notifications is, as the user set it in the system. */
enum class ChannelState(val title: String) { On("On"), Silent("Silent"), Off("Off") }

/** One kind of notification the kpui apps post (an Android channel), such as "Messages". */
data class Channel(val id: String, val name: String, val state: ChannelState, val group: String? = null)

/** Whether the kpui apps may post notifications ([allowed], `null` when unknown), and their kinds. */
data class NotificationsState(val allowed: Boolean?, val channels: List<Channel>)

/**
 * An app on the phone, as the all-apps page lists it. [id] is the platform's name for it (the
 * package on Android); [installed] and [updated] are dates in words; a [system] app cannot be
 * uninstalled, only turned off in the system's page.
 */
data class InstalledApp(
    val id: String,
    val label: String,
    val version: String? = null,
    val installed: String? = null,
    val updated: String? = null,
    val system: Boolean = false,
    val icon: Image? = null,
)

/**
 * The permissions the kpui apps ask for, in the groups Android shows them in. [permissions] are
 * the platform's names; a group counts as granted when all of those the package declares are.
 */
enum class PermissionGroup(val title: String, val detail: String, val permissions: List<String>) {
    Contacts("Contacts", "Phone, Messages, the launcher's search", listOf("android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS")),
    Phone("Phone", "Calls and the call log", listOf("android.permission.CALL_PHONE", "android.permission.READ_PHONE_STATE", "android.permission.READ_CALL_LOG")),
    Sms("SMS", "Messages", listOf("android.permission.READ_SMS", "android.permission.SEND_SMS", "android.permission.RECEIVE_SMS", "android.permission.RECEIVE_MMS")),
    Photos("Photos and videos", "Photos, Files", listOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO")),
    Camera("Camera", "The Camera app", listOf("android.permission.CAMERA")),
    Microphone("Microphone", "Camera's videos", listOf("android.permission.RECORD_AUDIO")),
    Location("Location", "Weather, Maps, the Wi-Fi networks here", listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION")),
    Nearby("Nearby devices", "Bluetooth here", listOf("android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN")),
    Activity("Physical activity", "Health", listOf("android.permission.ACTIVITY_RECOGNITION")),
    Notifications("Notifications", "Every kpui app", listOf(POST_NOTIFICATIONS)),
}

/** Android's name of the permission to post notifications (Android 13). */
const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

/** Where a [PermissionGroup] stands, from the state of each of its permissions. */
fun groupState(states: Collection<PermissionState>): PermissionState = when {
    states.isEmpty() -> PermissionState.Denied
    states.all { it == PermissionState.Granted } -> PermissionState.Granted
    states.any { it == PermissionState.DeniedForGood } -> PermissionState.DeniedForGood
    else -> PermissionState.Denied
}

/**
 * What an app takes and how long it was used, read with usage access (SE3): its code, its
 * data and its cache in bytes, the time it was in front today and in the last seven days, and
 * what it sent and received over mobile data and Wi-Fi in the last [DATA_DAYS] days.
 * [sharedCacheBytes] is the part of the cache in shared storage, the only one Android lets
 * another app have emptied.
 */
data class AppUsage(
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val todayMillis: Long,
    val weekMillis: Long,
    val mobileBytes: Long = 0,
    val wifiBytes: Long = 0,
    val sharedCacheBytes: Long = 0,
) {
    /** Everything the app takes on the storage. */
    val totalBytes: Long get() = appBytes + dataBytes + cacheBytes
}

/** How the all-apps page orders the apps. */
enum class AppOrder(val title: String) {
    Name("Name"),
    Size("Size"),
    ScreenTime("Screen time"),
}

/** [millis] of use as people say it: "2 h 05 min", "12 min", "under a minute", "not used". */
fun formatUse(millis: Long): String {
    val minutes = millis / 60_000
    return when {
        millis <= 0 -> "Not used"
        minutes == 0L -> "Under a minute"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')} min"
    }
}

/** The three sounds the phone plays by itself, each chosen on a page of its own. */
enum class ToneKind(val title: String) {
    Ringtone("Ringtone"),
    Notification("Notification sound"),
    Alarm("Alarm sound"),
}

/**
 * A sound the phone offers for a [ToneKind]: [id] is what the platform knows it by (a content
 * URI on Android), [SILENT] for none.
 */
data class Tone(val id: String, val title: String) {
    companion object {
        /** The id of "no sound at all". */
        const val SILENT = ""
    }
}

/**
 * What the phone's own storage holds, in bytes, by kind (read with usage access): the apps
 * with their data, pictures, videos, audio, and the rest of what the user's files take.
 * [system] is what is in use beyond all of them: Android itself and what it keeps.
 */
data class StorageParts(
    val apps: Long,
    val images: Long,
    val videos: Long,
    val audio: Long,
    val otherFiles: Long,
    val system: Long,
) {
    /** The parts with their names, in the order the page shows them. */
    val named: List<Pair<String, Long>> get() = listOf(
        "Apps" to apps,
        "Pictures" to images,
        "Videos" to videos,
        "Audio" to audio,
        "Other files" to otherFiles,
        "System" to system,
    )
}

/** The font sizes offered, as factors of the normal one: what the system's own slider offers. */
val fontScales: List<Float> = listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f)

/** The names of [fontScales]. */
val fontScaleTitles: List<String> = listOf("Small", "Default", "Large", "Larger", "Largest")

/** How many days back the data used per app is counted, as the system's own page counts a month. */
const val DATA_DAYS = 30

/**
 * The Wi-Fi network the phone is on, as far as Android tells an app: [name] needs location as a
 * scan does, [level] is 0 to 4 like [WifiNetwork.level], the rest `null` where it is not known.
 */
data class WifiDetails(
    val name: String?,
    val level: Int,
    val linkMbps: Int?,
    val frequencyMhz: Int?,
    val security: String?,
    val ip: String?,
    val gateway: String?,
    val dns: List<String> = emptyList(),
) {
    /** The details as the page lists them, name and value, leaving out what is not known. */
    val facts: List<Pair<String, String>> get() = buildList {
        name?.let { add("Name" to it) }
        add("Signal" to signalWords[level.coerceIn(0, 4)])
        linkMbps?.takeIf { it > 0 }?.let { add("Speed" to "$it Mbps") }
        frequencyMhz?.let(::band)?.let { add("Band" to it) }
        security?.let { add("Security" to it) }
        ip?.let { add("IP address" to it) }
        gateway?.let { add("Router" to it) }
        if (dns.isNotEmpty()) add("DNS" to dns.joinToString(", "))
    }

    private companion object {
        val signalWords = listOf("Weak", "Weak", "Fair", "Good", "Excellent")

        fun band(mhz: Int): String? = when (mhz) {
            in 2400..2500 -> "2.4 GHz"
            in 4900..5900 -> "5 GHz"
            in 5925..7125 -> "6 GHz"
            else -> null
        }
    }
}

/**
 * A time of Do not disturb that kpui keeps on its own: from [start] to [end] (minutes after
 * midnight; an [end] at or before [start] is on the next day) on [days], a bit per day from
 * Monday (bit 0) to Sunday (bit 6), letting through what [quiet] says. Android keeps it as one
 * of kpui's automatic rules, so its own Do not disturb page lists it too. A new one has an
 * empty [id] until it is saved.
 */
data class QuietSchedule(
    val id: String = "",
    val name: String = "Quiet hours",
    val days: Int = EVERY_DAY,
    val start: Int = 22 * 60,
    val end: Int = 7 * 60,
    val quiet: Quiet = Quiet.Priority,
    val enabled: Boolean = true,
) {
    init {
        require(days in 0..EVERY_DAY) { "Days are seven bits: $days" }
        require(start in 0 until DAY_MINUTES && end in 0 until DAY_MINUTES) { "Times are minutes of a day: $start, $end" }
        require(quiet != Quiet.Off) { "A schedule is a kind of quiet" }
    }

    /** Whether it is on during [day], 0 for Monday to 6 for Sunday. */
    fun on(day: Int): Boolean = days and (1 shl day) != 0

    /** Whether it ends on the day after it starts; one that ends when it starts lasts a whole day. */
    val overnight: Boolean get() = end <= start

    /**
     * Whether it is quiet at [minute] of [day] (0 for Monday to 6 for Sunday): it started that
     * day and is not over, or started the day before and runs past midnight. Off when it is
     * not [enabled].
     */
    fun activeAt(day: Int, minute: Int): Boolean {
        if (!enabled) return false
        if (!overnight) return on(day) && minute >= start && minute < end
        val before = (day + 6) % 7
        return (on(day) && minute >= start) || (on(before) && minute < end)
    }

    /**
     * Minutes from [minute] of [day] until it next starts or ends, `null` when it never does
     * (switched off, or on no day). The platform wakes then to switch it.
     */
    fun minutesToChange(day: Int, minute: Int): Int? {
        if (!enabled || days == 0) return null
        var soonest: Int? = null
        // A week and a day ahead covers every start and every end that follows one.
        for (ahead in 0..7) {
            if (!on((day + ahead) % 7)) continue
            val starts = ahead * DAY_MINUTES + start - minute
            val ends = ahead * DAY_MINUTES + end + (if (overnight) DAY_MINUTES else 0) - minute
            for (change in intArrayOf(starts, ends)) {
                if (change > 0 && (soonest == null || change < soonest)) soonest = change
            }
        }
        return soonest
    }

    /** The days in words: "Every day", "Weekdays", "Mon, Wed, Fri", "No day". */
    val daysText: String get() = when (days) {
        0 -> "No day"
        EVERY_DAY -> "Every day"
        WEEKDAYS -> "Weekdays"
        WEEKEND -> "Weekends"
        else -> (0..6).filter(::on).joinToString(", ") { WEEKDAY_NAMES[it] }
    }

    /** When it is on, in a line: "Every day · 22:00 to 07:00 the next day". */
    val summary: String get() = "$daysText · ${clockTime(start)} to ${clockTime(end)}${if (overnight) " the next day" else ""}"

    companion object {
        const val WEEKDAYS = 0b0011111
        const val WEEKEND = 0b1100000
        const val EVERY_DAY = 0b1111111
        const val DAY_MINUTES = 24 * 60

        /** Monday to Sunday, short. The clock has the same, but this file is also built for the browser. */
        val WEEKDAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

        /** Monday to Sunday, one letter each, as the day buttons show them. */
        val WEEKDAY_LETTERS = listOf("M", "T", "W", "T", "F", "S", "S")

        /** [minutes] after midnight as a 24-hour clock shows it: "07:05". */
        fun clockTime(minutes: Int): String {
            val hour = minutes / 60
            val minute = minutes % 60
            return "${if (hour < 10) "0" else ""}$hour:${if (minute < 10) "0" else ""}$minute"
        }
    }
}
