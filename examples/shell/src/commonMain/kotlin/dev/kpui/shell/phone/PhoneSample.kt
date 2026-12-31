package dev.kpui.shell.phone

import dev.kpui.*
import dev.kpui.shell.*
import kotlinx.coroutines.delay

/** A system in which an app is a window with nothing in it, open a moment after it was started. */
open class SampleSystem : Entity(), ShellSystem {
    internal var shell: ShellModel? = null
    private var ids = 0
    override val tellsWindows get() = true

    override fun launch(app: App) {
        launch {
            delay(500)
            put(OpenWindow("${++ids}", app.name.lowercase(), app.name, 0, 0))
        }
    }

    override fun focusWindow(window: OpenWindow) = put(window)

    override fun closeWindow(window: OpenWindow) { shell?.run { windows = windows.filter { it.id != window.id } } }

    private fun put(window: OpenWindow) {
        val shell = shell ?: return
        val others = shell.windows.filter { it.id != window.id }.sortedBy { it.recent }
        shell.windows = listOf(window.copy(recent = 0, active = true)) + others.mapIndexed { at, it -> it.copy(recent = at + 1, active = false) }
    }
}

/** A phone with made-up apps and notifications, whose system does nothing: to try the shell in a window, and for the tests. */
fun samplePhone(system: ShellSystem = SampleSystem()): PhoneModel {
    val shell = ShellModel(system)
    (system as? SampleSystem)?.shell = shell
    with(shell) {
        clock = ClockTime(2026, 12, 30, 2, 13, 24)
        volume = 0.6f
        brightness = 0.45f
        battery = Battery(62, charging = false)
        network = Network(Network.Kind.Wifi, "Home")
        wifiOn = true
        wifis = listOf(Wifi("Home", "a", 82, true, true, "1"))
        bluetooth = Bluetooth(true, false, false, listOf(BluetoothDevice("/1", "Headphones", "audio-headset", true, true, 80)))
        profiles = listOf("power-saver", "balanced", "performance")
        profile = "balanced"
        media = Media("org.mpris.MediaPlayer2.sample", "Clair de Lune", "Claude Debussy", playing = true, album = "Suite bergamasque", length = 305f, position = 92f)
        weather = Weather("Vienna", 3, false, 6, 4, 8, 310, 0.4f, 216, "07:42", "16:03", emptyList(), emptyList())
        apps = listOf(
            "Phone", "Messages", "Browser", "Camera", "Calendar", "Clock", "Maps", "Music", "Notes", "Photos", "Settings", "Weather",
            "Calculator", "Contacts", "Files", "Mail", "Podcasts", "Terminal", "Text Editor", "Tuner",
        ).map { App(it, "", it.lowercase()) }
        kept = listOf("Phone", "Messages", "Browser", "Camera")
        // Quiet meanwhile, or they would all drop in at the start.
        quiet = true
        for (notice in listOf(
            Notice(3, "Calendar", "Dentist", "Tomorrow at 09:30"),
            Notice(2, "Messages", "Anna", "Are you coming tonight? We meet at eight, and Ben brings the cake.", actions = listOf("default" to "Open", "reply" to "Reply", "read" to "Mark as read")),
            Notice(1, "Mail", "Your parcel is on its way", "It arrives between 10 and 12."),
        )) notify(notice)
        quiet = false
    }
    return PhoneModel(shell)
}
