package dev.kpui.shell.phone

import dev.kpui.*
import dev.kpui.shell.*

/** A phone with made-up apps and notifications, whose system does nothing: to try the shell in a window, and for the tests. */
fun samplePhone(system: ShellSystem = object : ShellSystem {}): PhoneModel {
    val shell = ShellModel(system)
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
