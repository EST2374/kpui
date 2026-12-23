package dev.kpui.shell

import dev.kpui.*

/** The icons of the bar, as SVG path data on a 24-unit grid; outlines unless they say filled. */
object ShellIcons {
    /** Filled: kpui's drop, three round corners and a sharp one. */
    const val Drop = "M10.5 4H20v9.5a6.5 6.5 0 0 1-6.5 6.5h-3A6.5 6.5 0 0 1 4 13.5v-3A6.5 6.5 0 0 1 10.5 4z"
    const val Wifi = "M2.5 9.5a14 14 0 0 1 19 0M6 13.2a9 9 0 0 1 12 0M9.3 16.8a4 4 0 0 1 5.4 0M12 20v.1"
    const val Cable = "M4 5h16v11h-4v3H8v-3H4zM8 5v4M12 5v4M16 5v4"
    const val Offline = "M12 4a8 8 0 1 1 0 16 8 8 0 0 1 0-16zM6.5 6.5l11 11"
    const val Volume = "M4 9h4l5-4.5v15L8 15H4zM16.5 8.5a5 5 0 0 1 0 7"
    const val Muted = "M4 9h4l5-4.5v15L8 15H4zM16.5 9.5l5 5M21.5 9.5l-5 5"
    const val Sun = "M12 8a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M18.7 5.3l-1.4 1.4M6.7 17.3l-1.4 1.4"
    const val Moon = "M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z"
    const val Back = "M14.5 6l-6 6 6 6"
    const val Forward = "M9.5 6l6 6-6 6"

    const val Search = Icons.Search
    const val Picture = "M4 5h16v14H4zM4 16l5-5 4 4 2.5-2.500L20 17M15 8.500v.1"
    const val Monitor = "M3.5 5h17v11h-17zM8.5 20h7M12 16v4"
    const val Bell = "M6 16.500V11a6 6 0 0 1 12 0v5.500l1.5 1.500h-15zM10 20.500a2.2 2.2 0 0 0 4 0"
    const val Quiet = "M6 16.500V11a6 6 0 0 1 1-3.300M10 5.300A6 6 0 0 1 18 11v4M4.5 18H17M10 20.500a2.2 2.2 0 0 0 4 0M4 4l16 16"
    const val Clipboard = "M8 5H5.500v15.500h13V5H16M8.5 3.500h7v3.500h-7zM9 12h6M9 16h4"
    const val Bluetooth = "M7 7.500l10 9-5 4.500V3l5 4.5-10 9"
    const val BluetoothOff = "M12 8V3l5 4.5-2.5 2.200M7 16.500l5-4.500v9l3.5-3.200M4 4l16 16"
    const val Power = "M12 3.500v8M7 6.500a7.5 7.5 0 1 0 10 0"
    const val Home = "M4 11l8-7 8 7v9h-5.500v-5.500h-5V20H4z"
    const val Disc = "M12 3.500a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM12 9.500a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5z"
    const val Pulse = "M3 12h4l2.5-7 5 14 2.5-7h4"
    const val Battery = "M3.5 7.500h14.500v9H3.500zM21 10.500v3M6.5 10.500v3M9.5 10.500v3"
    const val Calendar = "M4 6h16v14H4zM4 10.500h16M8 3.500V7M16 3.500V7"
    const val Cloud = "M7.5 18.500a4.3 4.3 0 0 1-.4-8.6 5.6 5.6 0 0 1 10.8 1.3 3.7 3.7 0 0 1-.4 7.300z"
    const val Rain = "M7.5 14.500a4 4 0 0 1-.4-8 5.6 5.6 0 0 1 10.8 1.2 3.5 3.5 0 0 1-.4 6.800zM8.5 17.500l-1 3M12.5 17.500l-1 3M16.5 17.500l-1 3"
    const val Snow = "M7.5 14.500a4 4 0 0 1-.4-8 5.6 5.6 0 0 1 10.8 1.2 3.5 3.5 0 0 1-.4 6.800zM8 18v.1M12 18v.1M16 18v.1M10 21v.1M14 21v.1"
    const val Storm = "M7.5 14a4 4 0 0 1-.4-8 5.6 5.6 0 0 1 10.8 1.2 3.5 3.5 0 0 1-.4 6.800M13 11l-3 5h4l-3 5"
    const val Fog = "M7.5 12.500a4 4 0 0 1 0-7 5.6 5.6 0 0 1 10.4 1.5 3 3 0 0 1 .6 5.500M4 16h16M6.5 19.500h11"
    const val Coffee = "M5 9h12v6a5 5 0 0 1-5 5h-2a5 5 0 0 1-5-5zM17 10.500h1.500a2.5 2.5 0 0 1 0 5H17M9 3v3M13 3v3"
    const val Gauge = "M4.5 18a9 9 0 1 1 15 0M12 14l4-5"
    const val Microphone = "M12 3.500a3 3 0 0 1 3 3V11a3 3 0 0 1-6 0V6.500a3 3 0 0 1 3-3zM6 11a6 6 0 0 0 12 0M12 17v3.5"
    const val MicrophoneOff = "M15 9V6.500a3 3 0 0 0-5.7-1.300M9 9v2a3 3 0 0 0 4.5 2.600M6 11a6 6 0 0 0 9.5 4.900M18 11a6 6 0 0 1-.4 2.200M12 17v3.500M4 4l16 16"
    const val Keyboard = "M3 7h18v10H3zM7 10.500v.1M10.3 10.500v.1M13.7 10.500v.1M17 10.500v.1M8 14h8"
    const val Lock = "M6 11h12v9.500H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3"
    const val LogOut = "M10 4H5v16h5M9.5 12H20M16 8l4 4-4 4"
    const val Restart = "M19.5 12a7.5 7.5 0 1 1-2.2-5.300L20 9.500M20 4.500v5h-5"
    const val Trash = "M5 7h14M9 7V4.500h6V7M7 7l1 13h8l1-13M10.5 11v5M13.5 11v5"
    const val Shuffle = "M4 7h3.500l8 10H20M4 17h3.500l2-2.500M13.5 9.500l2-2.500H20M17.5 4.500L20 7l-2.5 2.500M17.5 14.500L20 17l-2.5 2.5"
    const val Loop = "M6 15V9.500A2.5 2.5 0 0 1 8.5 7H19M16 4l3 3-3 3M18 9v5.500a2.5 2.5 0 0 1-2.5 2.500H5M8 14l-3 3 3 3"
    const val Headset = "M4.5 15v-3a7.5 7.5 0 0 1 15 0v3M4.5 14h3v6h-3zM16.5 14h3v6h-3z"
    const val Sliders = "M4 7h9M17 7h3M4 17h3M11 17h9M15 5a2 2 0 1 1 0 4 2 2 0 0 1 0-4zM9 15a2 2 0 1 1 0 4 2 2 0 0 1 0-4z"

    /** Filled: a charging battery's bolt. */
    const val Bolt = "M13.5 2 5 13.5h5.5L9.5 22 19 9.5h-6z"

    /** Filled. */
    const val Play = "M8.2 4.5v15l12.6-7.5z"

    /** Filled. */
    const val Pause = "M6 4h4v16H6zM14 4h4v16h-4z"

    /** Filled. */
    const val Next = "M5 5v14l10-7zM17 5h2v14h-2z"

    /** Filled. */
    const val Previous = "M19 5v14L9 12zM5 5h2v14H5z"
}

/** kpui's look (docs/LOOK.md): neutral surfaces and one calm green. */
fun shellThemes(mode: ThemeMode = ThemeMode.System): Themes {
    val light = Theme.light().withAccent(rgb(0x246F45), Color.White)
    val dark = Theme.dark().withAccent(rgb(0x4CB87A), rgb(0x0A1F14))
    return Themes(
        light = light.copy(palette = light.palette.copy(window = rgb(0xF4F4F2), surface = Color.White, surfaceHover = rgb(0xEAEAE7), surfacePressed = rgb(0xDEDEDA), text = rgb(0x111111))),
        dark = dark.copy(palette = dark.palette.copy(window = rgb(0x111111), surface = rgb(0x1F1F1F), surfaceHover = rgb(0x2B2B2B), surfacePressed = rgb(0x383838), border = rgb(0x363636), track = rgb(0x383838))),
        mode = mode,
    )
}
