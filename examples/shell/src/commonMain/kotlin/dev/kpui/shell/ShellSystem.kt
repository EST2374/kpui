package dev.kpui.shell

import dev.kpui.*

/**
 * [screen] is the name of the monitor it is on, empty while nobody knows. [id] is what the
 * compositor focuses it by, [shown] the number the bar shows, which differ where workspaces are
 * numbered anew on each monitor (niri) or have a name in place of a number ([named], in
 * Hyprland); those have an [id] below zero, as the hidden ones (scratchpads) do.
 */
data class Workspace(
    val id: Int, val windows: Int, val urgent: Boolean = false, val screen: String = "", val shown: Int = id, val named: Boolean = false,
) {
    /** Whether it is one to go to, and so in the bar. */
    val listed: Boolean get() = id > 0 || named
}

/** A monitor by its connector's name, with the workspace it shows and the title of the window last used there. */
data class ScreenState(val name: String, val workspace: Int, val title: String = "")

/** A window; [app] is what it calls its application (its class), [recent] counts up from 0 for the one used last. */
data class OpenWindow(val id: String, val app: String, val title: String, val workspace: Int, val recent: Int, val active: Boolean = false)

/** An application in the dock: [kept] there or only running. */
data class DockItem(val name: String, val app: App?, val windows: List<OpenWindow>, val kept: Boolean)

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

/**
 * What has to be said before the device [path] is paired or may connect. [code] is what both sides
 * show, or what is to be typed on the device, which may tell how many of its keys were [typed].
 */
data class Pairing(val path: String, val name: String, val kind: Kind, val code: String = "", val typed: Int = 0) {
    enum class Kind {
        /** Whether the device shows the same code. */
        Compare,
        /** Nothing to answer: the code is typed on the device. */
        Show,
        /** The device's PIN: up to sixteen letters and digits. */
        Pin,
        /** The up to six digits the device shows. */
        Number,
        /** Whether it may be paired; there is no code. */
        Allow,
        /** Whether a device that is paired may connect. */
        Connect,
    }

    /** The [code] as it is read aloud: six digits in two halves. */
    val spoken: String get() = if (code.length == 6) code.take(3) + " " + code.drop(3) else code

    /** Whether [answer] can be one. */
    fun takes(answer: String): Boolean = when (kind) {
        Kind.Pin -> answer.length in 1..16
        Kind.Number -> answer.length in 1..6 && answer.all { it in '0'..'9' }
        else -> true
    }
}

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
    /** What its windows say they belong to, where its file tells. */
    val windowClass: String = "",
    /** The name of its .desktop file without the ending. */
    val file: String = "",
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
    /** How long it shows, in milliseconds; 0 until it is closed, null for as long as was set for all. */
    val millis: Long? = null,
)

/** Where on the screen notifications come up. */
enum class ToastCorner(val title: String, val side: BarSide, val bottom: Boolean) {
    TopLeft("Top left", BarSide.Start, false),
    TopRight("Top right", BarSide.End, false),
    BottomLeft("Bottom left", BarSide.Start, true),
    BottomRight("Bottom right", BarSide.End, true),
}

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

/** A folder somebody looks into: the names of those in it, and how many pictures it holds. */
data class Folder(val path: String, val folders: List<String>, val pictures: Int) {
    val above: String? get() = if (path == "/") null else path.substringBeforeLast('/').ifEmpty { "/" }
    fun inside(name: String): String = path.trimEnd('/') + "/" + name
}

/** What about the machine stays the same or changes slowly, a name and a value each. */
data class Facts(val user: String = "", val host: String = "", val uptime: String = "", val system: List<Pair<String, String>> = emptyList(), val resources: List<Pair<String, String>> = emptyList())

enum class MediaCommand { PlayPause, Next, Previous }

enum class SessionAction(val label: String, val sure: Boolean) {
    Lock("Lock", false), LogOut("Log out", true), Suspend("Suspend", false), Reboot("Restart", true), ShutDown("Shut down", true),
}

/** All of the screen, a part that is dragged out, such a part only copied and kept nowhere, or all of it to draw on first. */
enum class Screenshot { Screen, Region, Copy, Annotate }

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

/**
 * Where a picture comes from, which only the view that shows it knows: a path alone does not tell
 * a wallpaper from a photo somebody was sent.
 */
enum class PictureKind {
    /** An application's icon or a wallpaper: what is made of it for the screen stays on the disk for the next time. */
    Kept,

    /** The cover of what plays: the one kind that may be an address in the web. Nothing of it gets onto the disk. */
    Cover,

    /**
     * What another program shows, or somebody copied: a notification's picture (a message's photo, a
     * screenshot), a tray icon, the clipboard's. Nothing of it gets onto the disk, and nothing is fetched for it.
     */
    Passing,
}

/** What the shell asks of the system. [ShellModel] is told what came of it. */
interface ShellSystem {
    fun focusWorkspace(id: Int) {}
    fun launch(app: App) {}
    fun focusWindow(window: OpenWindow) {}
    fun closeWindow(window: OpenWindow) {}

    /** Whether [ShellModel.windows] can be known at all, which some compositors do not tell. */
    val tellsWindows: Boolean get() = false

    /** Gives a picture of [window] as it is now, at most [width] by [height] pixels, to [then]; never where there is none to be had. */
    fun pictureWindow(window: OpenWindow, width: Int, height: Int, then: (Image) -> Unit) {}
    /** Brings [ShellModel.windows] up to date, which costs too much to do all the time while nothing shows them, and then does [then]. */
    fun readWindows(then: () -> Unit) = then()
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
    /** White then has the colour of a black body of [kelvin]. */
    fun setNightLight(on: Boolean, kelvin: Int) {}
    /** Locks, and switches the screens off, after so many minutes without a key or the pointer; 0 is never. */
    fun setIdle(lock: Int, off: Int) {}
    /** Says in [ShellModel.away] and [ShellModel.gone] whether somebody is there, or stops looking. */
    fun watchAway(on: Boolean) {}
    /**
     * Listens to what the speakers play and gives it to [ShellModel.hear] as the heights of
     * [Spectrum.BARS] bars, some thirty times a second while there is something to hear; or stops that.
     */
    fun listen(on: Boolean) {}
    /** Tells the applications too whether the desktop is dark; null leaves that as it is. */
    fun setDark(dark: Boolean?) {}
    fun nextLayout() {}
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
    /** The answer to [pairing]: yes, with the [code] where one was asked for, or null for no. */
    fun answer(pairing: Pairing, code: String?) {}
    fun forget(device: BluetoothDevice) {}

    fun closed(notice: Notice, reason: CloseReason) {}
    fun invoke(notice: Notice, action: String) {}

    fun copy(clip: Clip) {}
    fun dropped(clip: Clip) {}

    fun activate(item: TrayItem) {}
    fun openMenu(item: TrayItem) {}
    fun choose(item: TrayItem, entry: TrayEntry) {}

    /** Another month of the calendar shows: [ShellModel.entries] are read for its [ShellModel.monthDays]. */
    fun readCalendar() {}

    fun findPlace(name: String) {}
    fun readMonitors() {}
    fun applyMonitors(rules: List<MonitorRule>) {}
    fun keepMonitors(keep: Boolean) {}

    /** Takes a picture of the screen, keeps it as a file and copies it. */
    fun screenshot(kind: Screenshot) {}
    /** Copies the colour of the point that is clicked next. */
    fun pickColor() {}

    /** A panel or one of its pages opened: what only it shows is read now, not all the time. */
    fun opened(panel: Panel, page: Page) {}

    /** The open panel closed. */
    fun closedPanel() {}

    /** The picture [source] names, a file, an icon's name or, for a player's cover, an address; [kind] says what may be done for it. Null where there can be none. */
    fun picture(source: String, kind: PictureKind): ImageRequest? = null

    /** The wallpaper at [path], for a whole screen or as the small one to choose it by; null where there is none. */
    fun wallpaper(path: String): ImageRequest? = picture(path, PictureKind.Kept)

    /** Has the wallpapers ready for a screen of [width] by [height] pixels before anybody chooses one. */
    fun prepareWallpapers(width: Int, height: Int) {}

    /** Reads the wallpapers again, from the folder saved as `wallpaperFolder` or else the usual one. */
    fun readWallpapers() {}

    /** Looks into the folder [path], which may begin with `~`, and gives it to [then]; null where there is none that can be read. */
    fun readFolder(path: String, then: (Folder?) -> Unit) {}

    /** Reads the Lottie [name] from the model's `animationFolder` and gives it to [then], null where it cannot be read. */
    fun readAnimation(name: String, then: (Lottie?) -> Unit) {}

    /** Looks for the [mainColor] of [wallpaper] and gives it to [then], which is not called where the picture cannot be read. */
    fun findColor(wallpaper: Wallpaper, then: (Color) -> Unit) {}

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
