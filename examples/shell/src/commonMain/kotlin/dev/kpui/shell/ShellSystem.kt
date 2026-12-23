package dev.kpui.shell

import dev.kpui.*

/** [screen] is the name of the monitor it is on, empty while nobody knows. */
data class Workspace(val id: Int, val windows: Int, val urgent: Boolean = false, val screen: String = "")

/** A monitor by its connector's name, with the workspace it shows and the title of the window last used there. */
data class ScreenState(val name: String, val workspace: Int, val title: String = "")

/** [seconds] until it is empty or full, 0 while nobody knows; [limited] is null where charging cannot be limited. */
data class Battery(
    val percent: Int,
    val charging: Boolean,
    val seconds: Long = 0,
    val watts: Float = 0f,
    /** What a full charge still holds of what it held when new, 0 to 1. */
    val health: Float? = null,
    val cycles: Int = 0,
    val limited: Boolean? = null,
)

/** What the machine is connected with; [name] is the Wi-Fi's or the cable's. */
data class Network(val kind: Kind, val name: String, val address: String = "", val device: String = "") {
    enum class Kind { Offline, Wifi, Cable }
}

/** A Wi-Fi in reach; [saved] is the id of the connection the system keeps for it, null for a new one. */
data class Wifi(val name: String, val address: String, val strength: Int, val secured: Boolean, val active: Boolean, val saved: String?)

data class Bluetooth(val on: Boolean, val discoverable: Boolean, val searching: Boolean, val devices: List<BluetoothDevice>)

data class BluetoothDevice(val path: String, val name: String, val kind: String, val paired: Boolean, val connected: Boolean, val battery: Int?)

/** A speaker or a microphone the sound can go to or come from. */
data class AudioDevice(val id: String, val name: String)

/** What one application plays. */
data class AudioStream(val id: Int, val app: String, val volume: Float, val muted: Boolean)

data class Audio(
    val outputs: List<AudioDevice> = emptyList(),
    val inputs: List<AudioDevice> = emptyList(),
    val output: String = "",
    val input: String = "",
    val streams: List<AudioStream> = emptyList(),
)

/** What a media player plays; [player] is its name on the session bus. Times are in seconds. */
data class Media(
    val player: String,
    val title: String,
    val artist: String,
    val playing: Boolean,
    val album: String = "",
    val art: String = "",
    val length: Float = 0f,
    val position: Float = 0f,
    val shuffle: Boolean = false,
    val loop: Loop = Loop.None,
) {
    enum class Loop { None, Track, Playlist }
}

/** An application of the launcher, from its .desktop file. */
data class App(
    val name: String,
    val comment: String,
    val command: String,
    val icon: String = "",
    val category: String = "",
)

/** A notification as an application sent it. [actions] are keys and labels; the key `default` is a click on it. */
data class Notice(
    val id: Int,
    val app: String,
    val title: String,
    val body: String,
    val icon: String = "",
    val urgent: Boolean = false,
    val actions: List<Pair<String, String>> = emptyList(),
    val time: String = "",
    /** How long it shows, in milliseconds; 0 until it is closed. */
    val millis: Long = 5_000,
)

/** Why a notification closed, as the desktop's specification numbers it. */
enum class CloseReason(val code: Int) { Expired(1), Dismissed(2), ClosedByApp(3) }

/** Something that was copied: a text, or a picture in a file. */
data class Clip(val text: String, val picture: String? = null)

/** An application's icon in the tray. [icon] names a picture; [menu] is where its menu is, if it has one. */
data class TrayItem(val id: String, val title: String, val icon: String, val menu: String? = null, val attention: Boolean = false)

data class TrayEntry(val id: Int, val label: String, val enabled: Boolean, val checked: Boolean, val separator: Boolean, val children: List<TrayEntry> = emptyList())

/** A picture for the desktop's background. */
data class Wallpaper(val path: String) {
    val name: String get() = path.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ')
}

/** What about the machine stays the same or changes slowly, a name and a value each. */
data class Facts(val user: String = "", val host: String = "", val uptime: String = "", val system: List<Pair<String, String>> = emptyList(), val resources: List<Pair<String, String>> = emptyList())

enum class MediaCommand { PlayPause, Next, Previous }

enum class SessionAction(val label: String, val sure: Boolean) {
    Lock("Lock", false), LogOut("Log out", true), Suspend("Suspend", false), Reboot("Restart", true), ShutDown("Shut down", true),
}

/** All of the screen, a part that is dragged out, or all of it to draw on first. */
enum class Screenshot { Screen, Region, Annotate }

/**
 * The folder the user's `user-dirs.dirs` ([text], from `~/.config`) gives for [name], such as
 * `PICTURES`: `XDG_PICTURES_DIR="$HOME/Bilder"`. Null where it names none.
 */
fun userDirectory(text: String, name: String, home: String): String? {
    val line = text.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("XDG_${name}_DIR=") } ?: return null
    val value = line.substringAfter('=').trim().removeSurrounding("\"")
    val path = if (value.startsWith("\$HOME")) home + value.removePrefix("\$HOME") else value
    // A folder that is the home folder itself means that there is none of that kind.
    return path.trimEnd('/').takeIf { it.startsWith("/") && it != home.trimEnd('/') }
}

/** What the shell asks of the system. [ShellModel] is told what came of it. */
interface ShellSystem {
    fun focusWorkspace(id: Int) {}
    fun launch(app: App) {}
    fun session(action: SessionAction) {}

    fun setVolume(volume: Float) {}
    fun setMuted(muted: Boolean) {}
    fun setMicrophone(volume: Float) {}
    fun setMicrophoneMuted(muted: Boolean) {}
    fun chooseOutput(id: String) {}
    fun chooseInput(id: String) {}
    fun setStream(id: Int, volume: Float) {}
    fun muteStream(id: Int, muted: Boolean) {}

    fun media(player: String, command: MediaCommand) {}
    fun seek(player: String, seconds: Float) {}
    fun setShuffle(player: String, on: Boolean) {}
    fun setLoop(player: String, loop: Media.Loop) {}

    fun setBrightness(brightness: Float) {}
    fun setKeyLight(brightness: Float) {}
    fun setNightLight(on: Boolean) {}
    fun setCaffeine(on: Boolean) {}
    fun setProfile(name: String) {}
    fun limitCharging(on: Boolean) {}

    fun setWifi(on: Boolean) {}
    fun scanWifi() {}
    fun connect(wifi: Wifi, password: String?) {}
    fun disconnect(network: Network) {}
    fun forget(wifi: Wifi) {}

    fun setBluetooth(on: Boolean) {}
    fun setDiscoverable(on: Boolean) {}
    fun searchBluetooth(on: Boolean) {}
    fun connect(device: BluetoothDevice, on: Boolean) {}
    fun pair(device: BluetoothDevice) {}
    fun forget(device: BluetoothDevice) {}

    fun closed(notice: Notice, reason: CloseReason) {}
    fun invoke(notice: Notice, action: String) {}

    fun copy(clip: Clip) {}
    fun dropped(clip: Clip) {}

    fun activate(item: TrayItem) {}
    fun openMenu(item: TrayItem) {}
    fun choose(item: TrayItem, entry: TrayEntry) {}

    fun findPlace(name: String) {}
    fun readMonitors() {}
    fun applyMonitors(rules: List<MonitorRule>) {}
    fun keepMonitors(keep: Boolean) {}

    /** Takes a picture of the screen, keeps it as a file and copies it. */
    fun screenshot(kind: Screenshot) {}

    /** A panel or one of its pages opened: what only it shows is read now, not all the time. */
    fun opened(panel: Panel, page: Page) {}

    /** The open panel closed. */
    fun closedPanel() {}

    /** The picture [source] names, a file, a URL or an icon's name; null where there can be none. */
    fun picture(source: String): ImageRequest? = null

    /** What is kept until the next start. */
    fun save(key: String, value: String) {}
}

/**
 * How many seconds to wait before a program that is followed, and that ended after [ran]
 * milliseconds, is started again; [before] is the pause before that. One that ran a while lost
 * what it talks to and mostly finds it again at once. One that ends right away is asked ever more
 * rarely, but often enough to notice within half a minute that the sound server is back. Only
 * a program that is not [installed] can wait much longer.
 */
internal fun pause(before: Int, ran: Long, installed: Boolean): Int =
    if (ran >= 10_000) 1 else (before * 2).coerceIn(1, if (installed) 30 else 600)
