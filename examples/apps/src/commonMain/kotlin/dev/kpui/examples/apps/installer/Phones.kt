package dev.kpui.examples.apps.installer

import dev.kpui.examples.apps.SaidException
import java.io.File

/** How far a phone that `adb` sees is from taking an install. */
enum class PhoneState {
    /** Allowed this computer: apps can be installed. */
    Ready,

    /** Plugged in with USB debugging on, but the phone has not allowed this computer yet. */
    NotAllowed,

    /** Seen, but not answering (still starting, or a cable that only charges). */
    Offline,

    /** Linux sees the phone but does not let this user talk to it (no udev rule). */
    NoPermission,

    /** Another program on this computer holds the phone, which only one can: the `adb` server, for a web page. */
    InUse,

    /** Anything else `adb` says: the recovery, the bootloader, sideload. */
    Other,
}

/** A phone as `adb devices -l` lists it; [serial] names it to every later `adb -s`. */
data class Phone(
    val serial: String,
    val state: PhoneState,
    /** What the phone calls itself (`SM_S928B` comes as "SM S928B"); `null` before it is allowed. */
    val model: String?,
    /** Reached over Wi-Fi (wireless debugging) instead of the cable. */
    val wireless: Boolean,
) {
    /** How the page names it. */
    val title: String get() = model ?: if (serial.startsWith("emulator-")) "Emulator" else "Phone"

    val emulator: Boolean get() = serial.startsWith("emulator-")
}

/** What [PhoneBridge.about] learns of a phone that is [PhoneState.Ready]. */
data class PhoneInfo(val maker: String, val android: String)

/** How an `adb install` ended. */
sealed class InstallOutcome {
    data object Installed : InstallOutcome()

    /** [code] is Android's (`INSTALL_FAILED_...`), [words] what the page says about it. */
    data class Failed(val code: String?, val words: String) : InstallOutcome()
}

/**
 * The way to the phones: the `adb` program on the desktop (`AdbBridge`), WebUSB in the browser
 * (`WebUsbBridge` of examples/isle-web), a stand-in in the tests. A call may block, so the model
 * makes them on its worker thread; one that cannot run at all throws a
 * [dev.kpui.examples.apps.SaidException] that says why.
 */
interface PhoneBridge {
    /** Whether this is a browser's way, where the user [pick]s a phone before the page sees it, and no `adb` is needed. */
    val inBrowser: Boolean get() = false

    /** Has the user pick a phone in the browser's own list; nothing happens where they pick none. */
    suspend fun pick() {}

    /** Lets go of the phones, so that another program can have them. */
    fun close() {}

    /** The phones plugged in or paired, in the order `adb` lists them. */
    suspend fun phones(): List<Phone>

    suspend fun about(serial: String): PhoneInfo

    /** The version codes of the packages installed for the phone's user, by package. */
    suspend fun installedVersions(serial: String): Map<String, Long>

    /** Whether a call is ringing or going on, during which nothing is replaced (rule 2 of the updates roadmap). */
    suspend fun inCall(serial: String): Boolean

    /** Installs [apk] over what is there (`adb install -r`), never a lower version, never after an uninstall. */
    suspend fun install(serial: String, apk: File): InstallOutcome

    /** Opens the phone's own page for choosing the home app, which no program can set for the user. */
    suspend fun openHomeSettings(serial: String)
}

/** Reads `adb devices -l`; the header and empty lines are left out. */
fun parseDevices(output: String): List<Phone> = output.lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("List of devices") && !it.startsWith("*") }
    .mapNotNull { line ->
        val serial = line.substringBefore(' ').substringBefore('\t')
        val rest = line.removePrefix(serial).trim()
        if (serial.isEmpty() || rest.isEmpty()) return@mapNotNull null
        val state = when {
            rest.startsWith("device") -> PhoneState.Ready
            rest.startsWith("unauthorized") -> PhoneState.NotAllowed
            rest.startsWith("offline") -> PhoneState.Offline
            rest.startsWith("no permissions") -> PhoneState.NoPermission
            else -> PhoneState.Other
        }
        val model = Regex("""\bmodel:(\S+)""").find(rest)?.groupValues?.get(1)?.replace('_', ' ')
        // Wireless debugging lists the phone by its address or by its mDNS name.
        val wireless = serial.contains(':') || serial.contains("._adb-tls-connect.")
        Phone(serial, state, model, wireless)
    }
    .toList()

// What the installer asks a phone's shell, the same through `adb` and without it.
internal const val ABOUT_COMMAND = "getprop ro.product.manufacturer; getprop ro.build.version.release"
internal const val PACKAGES_COMMAND = "pm list packages --show-versioncode"
internal const val CALLS_COMMAND = "dumpsys telephony.registry"
internal const val HOME_COMMAND = "am start -a android.settings.HOME_SETTINGS"

/** Reads what [ABOUT_COMMAND] printed. */
internal fun parseAbout(output: String): PhoneInfo {
    val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
    return PhoneInfo(maker = lines.getOrNull(0)?.replaceFirstChar { it.uppercase() } ?: "", android = lines.getOrNull(1) ?: "")
}

/** Throws where [HOME_COMMAND] opened nothing: `am` ends well also when no page answers, and says so in words. */
internal fun checkHomeOpened(output: String, exitCode: Int = 0) {
    if (exitCode != 0 || output.contains("Error")) throw SaidException("The phone did not open the page. It is in its settings, under the default apps")
}

/** Reads `pm list packages --show-versioncode`: `package:dev.kpui.clock versionCode:1000`. */
fun parsePackages(output: String): Map<String, Long> = buildMap {
    for (line in output.lineSequence()) {
        val match = Regex("""^package:(\S+)\s+versionCode:(\d+)""").find(line.trim()) ?: continue
        put(match.groupValues[1], match.groupValues[2].toLong())
    }
}

/** Reads `dumpsys telephony.registry`: one `mCallState=` per SIM, 0 when idle. */
fun parseInCall(output: String): Boolean =
    Regex("""mCallState=(\d+)""").findAll(output).any { it.groupValues[1] != "0" }

/** Reads what `adb install` printed, on either stream, into what the page says. */
fun parseInstall(output: String, exitCode: Int): InstallOutcome {
    val code = Regex("""\b(INSTALL_[A-Z_]+)\b""").find(output)?.groupValues?.get(1)
    if (code == null && exitCode == 0 && output.lineSequence().any { it.trim() == "Success" }) return InstallOutcome.Installed
    return InstallOutcome.Failed(code, explainInstall(code, output))
}

/**
 * What a failed install means for somebody who never heard of `INSTALL_FAILED_...`, and what
 * now. None of them leads to uninstalling: that would delete what the app holds.
 */
internal fun explainInstall(code: String?, output: String): String = when (code) {
    "INSTALL_FAILED_UPDATE_INCOMPATIBLE" ->
        "The phone has this app from another source, signed by someone else. Android installs over it only after it is removed, which deletes what it holds, so this program leaves it as it is."
    "INSTALL_FAILED_VERSION_DOWNGRADE" ->
        "The phone already has a newer version of this app."
    "INSTALL_FAILED_INSUFFICIENT_STORAGE" ->
        "The phone has too little free space. Free some, then try again."
    "INSTALL_FAILED_USER_RESTRICTED" ->
        "The phone refused to install over the cable. On some phones (Xiaomi, among others) that needs \"Install via USB\" in the developer options; on others, confirm it on the phone's screen."
    "INSTALL_FAILED_OLDER_SDK" ->
        "This app needs a newer Android than the phone has."
    "INSTALL_FAILED_NO_MATCHING_ABIS" ->
        "This app does not run on this phone's processor."
    "INSTALL_PARSE_FAILED_NO_CERTIFICATES", "INSTALL_PARSE_FAILED_NOT_APK" ->
        "The file is not a complete, signed app. Try again; if it stays, the download is broken."
    null -> when {
        output.contains("device offline") || output.contains("not found") ->
            "The phone was gone before the install ended. Plug it in again and try again."
        else -> "The phone did not take the app" + (output.lineSequence().lastOrNull { it.isNotBlank() }?.trim()?.let { " ($it)" } ?: "") + "."
    }
    else -> "The phone did not take the app ($code)."
}

/**
 * The version name of a version code made by the rule of the updates roadmap (R1):
 * `major * 1000000 + minor * 1000 + patch * 10`, the last digit for betas.
 */
fun versionNameOf(code: Long): String {
    val major = code / 1_000_000
    val minor = code / 1_000 % 1_000
    val patch = code / 10 % 100
    val beta = code % 10
    return "$major.$minor.$patch" + if (beta > 0) " beta $beta" else ""
}
