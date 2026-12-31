package dev.kpui.examples.apps.settings

/**
 * One thing a stock phone shares unless it is told not to (ROADMAP.md, X5). An app cannot stop
 * Android, Google or the phone's maker from sending; it can say what is sent and open the page
 * where that is switched off.
 *
 * @param what what goes out, and to whom
 * @param without what changes once it is off, so that nobody finds out later
 * @param where what to do on the page that opens
 */
enum class PrivacyCheck(val title: String, val what: String, val without: String, val where: String) {
    AdvertisingId(
        "Advertising ID",
        "A number by which apps recognise this phone, so that ads can follow you from one app to the next.",
        "Ads stay, but are matched to you less. Nothing else changes.",
        "Choose Delete advertising ID, or opt out of personalised ads where the page has only that.",
    ),
    Diagnostics(
        "Usage and diagnostics",
        "Android tells Google how the phone and its apps are used, and what went wrong.",
        "Nothing stops working.",
        "Choose Usage & diagnostics there and switch it off.",
    ),
    SamsungDiagnostics(
        "Samsung's diagnostics",
        "The phone tells Samsung how it and its apps are used, and what went wrong.",
        "Nothing stops working.",
        "Switch it off there.",
    ),
    SamsungCustomization(
        "Samsung's customization service",
        "Samsung builds a picture of you from how you use the phone and its apps, for suggestions and ads that fit you.",
        "Samsung's apps suggest less. Nothing else changes.",
        "Switch it off there, and the ads made for you with it.",
    ),
    LocationAccuracy(
        "Google's location accuracy",
        "To find its place sooner, the phone sends Google which Wi-Fi networks and cell towers are around it.",
        "The place comes from satellites alone: it takes longer to find, and indoors it may not be found.",
        "Switch it off at the top.",
    ),
    WifiScanning(
        "Wi-Fi scanning",
        "Apps and services may look for Wi-Fi networks even while Wi-Fi is off, and tell by them where the phone is.",
        "The place is a little less exact while Wi-Fi is off.",
        "Choose Wi-Fi scanning there and switch it off.",
    ),
    BluetoothScanning(
        "Bluetooth scanning",
        "Apps and services may look for devices nearby even while Bluetooth is off, and tell by them where the phone is.",
        "The place is a little less exact while Bluetooth is off.",
        "Choose Bluetooth scanning there and switch it off.",
    ),
    Backup(
        "Backup to the cloud",
        "Android copies the apps' data, the settings and more to an account with Google or the phone's maker.",
        "A new phone can no longer be set up from it. Make a backup of your own first.",
        "Switch the backup off there.",
    ),
    PrivateDns(
        "Private DNS",
        "Whatever an app opens on the internet, the phone asks a server for its address first. Unless that is " +
            "encrypted, the network you are in can read along; whoever answers always can.",
        "With a server of your choice, only that one sees what is asked. Where a network blocks it, as some guest " +
            "Wi-Fi does, nothing opens until it is set to Automatic again.",
        "Choose Private DNS there, then the provider hostname, and paste one of these:",
    ),
}

/** How a [PrivacyCheck] stands. */
enum class PrivacyVerdict {
    /** Something is shared that need not be. */
    Open,

    /** It is off, or goes where the user chose. */
    Closed,

    /** Android does not tell apps. Never a guess, and never a reason to ask for more rights. */
    Unsaid,
}

/** What the phone answers about [check]: the [verdict], and in a word or two [says] why. */
data class PrivacyReading(val check: PrivacyCheck, val verdict: PrivacyVerdict, val says: String) {
    companion object {
        /** The reading of a switch that shares while it is [on]; `null` where it cannot be read. */
        fun switch(check: PrivacyCheck, on: Boolean?): PrivacyReading = when (on) {
            true -> PrivacyReading(check, PrivacyVerdict.Open, "On")
            false -> PrivacyReading(check, PrivacyVerdict.Closed, "Off")
            null -> PrivacyReading(check, PrivacyVerdict.Unsaid, "Not told to apps")
        }

        /**
         * The reading of Android's private DNS: its [mode] ("off", "opportunistic", "hostname",
         * `null` while nobody chose) and the [host] chosen.
         */
        fun privateDns(mode: String?, host: String?): PrivacyReading {
            val chosen = host?.trim()?.trimEnd('.')?.lowercase().orEmpty()
            return when {
                mode == "off" -> PrivacyReading(PrivacyCheck.PrivateDns, PrivacyVerdict.Open, "Off")
                // Encrypted only where the network's own server can, and that server still answers.
                mode != "hostname" || chosen.isEmpty() -> PrivacyReading(PrivacyCheck.PrivateDns, PrivacyVerdict.Open, "Automatic")
                else -> PrivacyReading(
                    PrivacyCheck.PrivateDns,
                    if (chosen in advertisers) PrivacyVerdict.Open else PrivacyVerdict.Closed,
                    chosen,
                )
            }
        }

        // Encrypted, but it is Google again that reads what is asked.
        private val advertisers = setOf("dns.google", "dns64.dns.google")
    }
}

/** A server for private DNS that needs no account; [host] is what Android's dialog wants. */
data class DnsProvider(val name: String, val host: String, val detail: String) {
    companion object {
        /** European ones; each answered on port 853 with a valid certificate on 2026-12-29. */
        val european = listOf(
            DnsProvider("DNS4EU", "protective.joindns4.eu", "An EU project; blocks harmful pages"),
            DnsProvider("DNS4EU, no ads", "noads.joindns4.eu", "The same, and blocks ads"),
            DnsProvider("Quad9", "dns.quad9.net", "A Swiss foundation; blocks harmful pages"),
        )
    }
}

/** What apps are allowed that says the most about a person, each with Android's [permissions] for it. */
enum class AccessKind(val title: String, val permissions: List<String>) {
    Location("Location", listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION")),
    Microphone("Microphone", listOf("android.permission.RECORD_AUDIO")),
    Camera("Camera", listOf("android.permission.CAMERA")),
    Contacts("Contacts", listOf("android.permission.READ_CONTACTS")),
}

/** Android's permission for the location while the app is not on the screen (Android 10). */
const val BACKGROUND_LOCATION = "android.permission.ACCESS_BACKGROUND_LOCATION"

/** An [app] that is allowed an [AccessKind]; [always] also while it is not on the screen. */
data class AppAccess(val app: InstalledApp, val always: Boolean = false)

/**
 * Which of [AccessKind] an app with the [granted] permissions has, and whether always. Android
 * keeps the grants of an app apart from what it merely asks for; only the first belong here.
 */
fun accessOf(app: InstalledApp, granted: Set<String>): Map<AccessKind, AppAccess> =
    AccessKind.entries.filter { kind -> kind.permissions.any { it in granted } }
        .associateWith { AppAccess(app, always = it == AccessKind.Location && BACKGROUND_LOCATION in granted) }
