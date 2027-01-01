package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.HeadlessWindow
import dev.kpui.native.writePng
import dev.kpui.shell.phone.*
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.*
import kotlinx.cinterop.toKString

/**
 * The short films of the shell for the project's site, on a made-up system: no desktop is asked for
 * anything. They are tests because those can be drawn without a screen, and do nothing unless
 * `KPUI_FILMS` names the folder for the frames; `examples/shell/scripts/films.sh` runs them and has
 * the videos made. With `KPUI_FILM_AT=3,8.5` only the frames at those seconds are written, with
 * `KPUI_FILM_PART=2/8` only the third eighth of them: the CPU draws these, which takes a while.
 */
class ShellFilms {
    @AfterTest
    fun systemMode() { SystemAppearance.isDark = false }

    private class Hand(at: Point) : Entity() {
        var at by state(at)
        var pressed by state(false)
        /** How much of it shows, and how many seconds ago it pressed. */
        var shown by state(1f)
        var since by state(9f)
    }

    /** The hand: a dot that gives under a press and sends out a ring. */
    private class HandView(private val hand: Hand, private val radius: Float) : View() {
        override fun render() = div {
            sizeFull(); relative()
            fun dot(size: Float, look: Div.() -> Unit) = div {
                absolute(); left((hand.at.x - size).px); top((hand.at.y - size).px); size((size * 2).px); roundedFull(); look()
            }
            val spread = hand.since / 0.45f
            if (spread < 1f) dot(radius + 18f * (1f - (1f - spread) * (1f - spread))) { border(2.px, BLUE.withAlpha(0.7f * (1f - spread))) }
            if (hand.shown > 0f) dot(if (hand.pressed) radius * 0.85f else radius) {
                bg(Color.White.withAlpha((if (hand.pressed) 0.8f else 0.62f) * hand.shown)); border(1.5f.px, BLUE.withAlpha(0.9f * hand.shown)); shadowSm()
            }
        }
    }

    /** [inner] with the [hand] over it, a view of its own: what is filmed must not be rendered again for every step of the hand. */
    private class Filmed(private val inner: View, private val hand: View) : View() {
        override fun render() = div {
            sizeFull(); relative()
            div { absolute(); inset(0.px); child(inner) }
            div { absolute(); inset(0.px); child(hand) }
        }
    }

    /** A window that is filmed, in which time passes by frames only; the JVM's films have the same (`FilmStage.kt`). */
    private class Stage(private val name: String, width: Int, height: Int, scale: Float, private val rate: Int, private val seconds: Int, private val touch: Boolean, view: () -> View) {
        private val folder = platform.posix.getenv("KPUI_FILMS")!!.toKString() + "/$name"
        private val at = platform.posix.getenv("KPUI_FILM_AT")?.toKString()?.split(',')?.map { (it.toFloat() * rate).toInt() }
        private val part = platform.posix.getenv("KPUI_FILM_PART")?.toKString()?.split('/')?.map { it.toInt() }
        private val hand = Hand(Point(width * 0.55f, height * 0.6f)).also { if (touch) it.shown = 0f }
        private val frames = seconds * rate
        private var frame = 0
        val window = HeadlessWindow(width, height, scale, clock = VirtualClock()) { Filmed(view(), HandView(hand, if (touch) 17f else 9f)) }

        init {
            platform.posix.mkdir(folder, 0x1FFu)
            // What a new window still has to get done is not part of the film.
            window.settle()
            window.advance(1_000)
            window.settle()
        }

        private fun wanted(frame: Int) = at?.contains(frame) ?: part?.let { (which, of) -> frame * of / frames == which } ?: true

        private fun frame() {
            check(frame < frames) { "$name is longer than its $seconds s" }
            val step = 1f / rate
            hand.since += step
            if (touch) hand.shown = (hand.shown + if (hand.pressed) step / 0.05f else -step / 0.35f).coerceIn(0f, 1f)
            window.advance((frame + 1) * 1000L / rate - frame * 1000L / rate)
            if (wanted(frame)) {
                window.renderFrame()
                check(writePng("$folder/${frame.toString().padStart(4, '0')}.png", window.pixels))
            } else window.window.draw(window.width.toFloat(), window.height.toFloat(), window.scale, window.timeNanos)
            frame++
        }

        fun during(seconds: Float, each: (Float) -> Unit) {
            val count = (seconds * rate).roundToInt().coerceAtLeast(1)
            for (i in 1..count) { each(i / count.toFloat()); frame() }
        }

        fun wait(seconds: Float) = repeat((seconds * rate).roundToInt()) { frame() }

        fun end() {
            println("$name: the script ends at ${frame / rate.toFloat()} s")
            while (frame < frames) frame()
            window.dispose()
        }

        private fun smooth(t: Float) = t * t * (3f - 2f * t)
        private fun millis() = 1_000_000L + window.timeNanos / 1_000_000L

        fun move(to: Point, seconds: Float = (0.25f + hypot(to.x - hand.at.x, to.y - hand.at.y) / 1400f).coerceAtMost(0.7f)) {
            val from = hand.at
            if (touch && hand.shown == 0f) { hand.at = to; return }
            during(seconds) { t ->
                hand.at = Point(from.x + (to.x - from.x) * smooth(t), from.y + (to.y - from.y) * smooth(t))
                if (!touch) window.window.mouseMove(hand.at.x, hand.at.y)
            }
        }

        private fun down() {
            hand.pressed = true
            hand.since = 0f
            if (touch) window.window.touchDown(1, hand.at.x, hand.at.y, millis()) else window.window.mouseDown(hand.at.x, hand.at.y)
        }

        private fun up() {
            hand.pressed = false
            if (touch) window.window.touchUp(1, hand.at.x, hand.at.y, millis()) else window.window.mouseUp(hand.at.x, hand.at.y)
        }

        fun tap(at: Point) {
            move(at)
            if (touch) wait(0.08f)
            down()
            wait(0.09f)
            up()
            wait(1f / rate)
        }

        fun tap(key: Any) = tap(at(key))

        /** The first that was given `id(key)`, or reads [key]. */
        fun at(key: Any): Point = checkNotNull(window.window.find { it.isVisible && (it.key == key || it.text == key) }.firstOrNull()) {
            "$name at ${frame / rate.toFloat()} s: no $key among ${window.window.find { it.isVisible }.map { it.text ?: it.key }}"
        }.center

        /** From [from] to [to] with the hand down; a rest of [rest] before it lets go makes a slow pull of a flick. */
        fun drag(from: Point, to: Point, seconds: Float, rest: Float = 0f) {
            move(from)
            if (touch) wait(0.08f)
            down()
            during(seconds) { t ->
                val way = if (rest > 0f) smooth(t) else t
                hand.at = Point(from.x + (to.x - from.x) * way, from.y + (to.y - from.y) * way)
                if (touch) window.window.touchMove(1, hand.at.x, hand.at.y, millis()) else window.window.mouseMove(hand.at.x, hand.at.y)
            }
            wait(rest)
            up()
        }
    }

    /** A drawn landscape in the colours of [name]: a sky, a sun and three rows of hills. */
    private class Landscape(private val name: String) : ImageRequest() {
        override val key: Any get() = "landscape $name"

        override suspend fun load(width: Int, height: Int): Image {
            val colors = LANDSCAPES.getValue(name)
            val pixels = ByteArray(width * height * 4)
            for (x in 0 until width) {
                val u = x / width.toFloat()
                val hills = FloatArray(3) { 0.56f + it * 0.14f + (0.07f - it * 0.012f) * (sin((u * (1.6f + it * 0.7f) + it * 0.37f) * 2f * PI.toFloat()) + 0.4f * sin((u * 5f + it) * PI.toFloat())) }
                for (y in 0 until height) {
                    val v = y / height.toFloat()
                    var color = colors[0].mix(colors[1], (v / 0.62f).coerceIn(0f, 1f))
                    val sun = hypot((u - 0.68f) * width, (v - 0.36f) * height) / height
                    color = color.mix(rgb(0xFFF3D0), ((0.066f - sun) * height).coerceIn(0f, 1f) * 0.9f + (0.3f * (1f - sun / 0.42f)).coerceIn(0f, 0.3f))
                    for (i in hills.indices) color = color.mix(colors[1].mix(colors[2], 0.35f + 0.325f * i), ((v - hills[i]) * height).coerceIn(0f, 1f))
                    val at = (y * width + x) * 4
                    pixels[at] = color.red.toByte(); pixels[at + 1] = color.green.toByte(); pixels[at + 2] = color.blue.toByte(); pixels[at + 3] = -1
                }
            }
            return Image(width, height, pixels)
        }
    }

    private class FilmSystem : ShellSystem {
        override fun wallpaper(path: String): ImageRequest = Landscape(path)
        override fun findColor(wallpaper: Wallpaper, then: (Color) -> Unit) = then(LANDSCAPES.getValue(wallpaper.path)[3])
    }

    private fun madeUp() = ShellModel(FilmSystem()).apply {
        clock = ClockTime(2026, 12, 2, 2, 9, 41)
        workspaces = listOf(Workspace(1, 1), Workspace(2, 2), Workspace(3, 1))
        activeWorkspace = 2
        windowTitle = ""
        volume = 0.35f
        microphone = 0.8f
        audio = Audio(listOf(AudioDevice("speaker", "Speaker")), listOf(AudioDevice("mic", "Microphone")), "speaker", "mic", emptyList())
        brightness = 0.6f
        battery = Battery(82, charging = false, seconds = 15_600, watts = 7.4f)
        profiles = listOf("power-saver", "balanced", "performance")
        profile = "balanced"
        network = Network(Network.Kind.Wifi, "Home")
        wifiOn = true
        wifis = listOf(Wifi("Home", "a", 82, true, true, "1"))
        bluetooth = Bluetooth(true, false, false, listOf(BluetoothDevice("/1", "Headphones", "audio-headset", true, true, 80)))
        media = Media("org.mpris.MediaPlayer2.sample", "Clair de Lune", "Claude Debussy", playing = true, album = "Suite bergamasque", length = 305f, position = 92f)
        facts = Facts("anna", "laptop", "1 h 14 min")
        weather = Weather("Vienna", 3, true, 8, 4, 12, 310, 0.4f, 216, "07:42", "16:03", emptyList(), emptyList())
        apps = listOf(App("Files", "", "files"), App("Firefox", "", "firefox"), App("Terminal", "", "terminal"), App("Text Editor", "", "editor"), App("Music", "", "music"))
        kept = listOf("Files", "Firefox", "Terminal", "Text Editor", "Music")
        windows = listOf(OpenWindow("a", "firefox", "Firefox", 2, 0), OpenWindow("b", "files", "Files", 1, 1))
        dock = true
        fun minute(day: Int, hour: Int, minute: Int = 0) = (epochDay(2026, 12, 1) + day - 1) * 1440L + hour * 60 + minute
        entries = listOf(
            CalendarEntry("English", minute(2, 11), minute(2, 12, 40), place = "Room 210", color = 0x4C8DF5),
            CalendarEntry("Study group", minute(2, 14), minute(2, 16), place = "Library", color = 0x2E8B57),
            CalendarEntry("Choir", minute(3, 19), minute(3, 20, 30), place = "Music school", color = 0xD9822B),
            CalendarEntry("Skiing", minute(5, 0), minute(7, 0), allDay = true, color = 0xB3475E),
        )
        wallpapers = LANDSCAPES.keys.map(::Wallpaper)
        wallpaperFolder = "Pictures"
        wallpaper = wallpapers.first()
    }

    /** The bar and its panels, the dock and a notification, over a wallpaper that gives them their colours. */
    @Test
    fun desktop() {
        if (platform.posix.getenv("KPUI_FILMS") == null) return
        val look = shellThemes(ThemeMode.Dark)
        val model = madeUp()
        class Whole : View() {
            private val wallpaper = WallpaperView(model, look)
            private val bar = BarView(model, look)
            private val dock = DockView(model, look)
            private val toasts = ToastView(model, look)
            override fun render() = div {
                sizeFull(); relative()
                div { absolute(); inset(0.px); child(wallpaper) }
                div { absolute(); left(0.px); right(0.px); bottom(0.px); h(DOCK_SURFACE.px); child(dock) }
                div { absolute(); inset(0.px); child(bar) }
                if (model.shownToasts.isNotEmpty()) div { absolute(); right(4.px); top(48.px); child(toasts) }
            }
        }
        Stage("shell", 1120, 630, 10f / 7f, rate = 30, seconds = 17, touch = false) { model.chooseScheme(WALLPAPER_SCHEME, look); Whole() }.run {
            wait(0.5f)
            tap("clock")
            wait(1.2f)
            tap("control")
            wait(0.8f)
            val volume = window.window.find { it.isVisible && (it.key as? String)?.lowercase() == "volume slider" }.first().bounds
            drag(Point(volume.x + volume.width * 0.35f, volume.center.y), Point(volume.x + volume.width * 0.7f, volume.center.y), 0.6f, rest = 0.1f)
            wait(0.4f)
            tap("wallpapers")
            wait(0.7f)
            tap("Dunes")
            wait(1.2f)
            tap("Dusk")
            wait(1.2f)
            model.open(Panel.Settings)
            wait(0.6f)
            tap("shape-Leaf")
            wait(0.7f)
            tap("shape-Pill")
            wait(0.7f)
            tap(Point(360f, 400f))
            wait(0.2f)
            model.notify(Notice(1, "Chat", "Anna", "Are you coming tonight? Ben brings the cake.", actions = listOf("default" to "Open", "reply" to "Reply")))
            wait(0.5f)
            move(at("dock-Terminal"))
            end()
        }
    }

    /** The phone's shell: a PIN, the panel under the status bar, two apps, and the cards of what runs. */
    @Test
    fun phone() {
        if (platform.posix.getenv("KPUI_FILMS") == null) return
        val phone = samplePhone()
        phone.pin = LockModel("demo", check = { Verdict(it == "1234") }, open = phone::unlock)
        phone.lockNow()
        Stage("phone-shell", 360, 774, 10f / 9f, rate = 60, seconds = 13, touch = true) { PhoneScreen(phone, shellThemes(ThemeMode.Dark)) }.run {
            val foot = Point(180f, 768f)
            wait(0.5f)
            drag(Point(180f, 690f), Point(180f, 380f), 0.2f)
            wait(0.45f)
            for (digit in "1234") tap("key-$digit")
            tap("enter")
            wait(0.5f)
            drag(Point(120f, 8f), Point(120f, 480f), 0.35f, rest = 0.05f)
            wait(0.5f)
            tap("tile-bluetooth")
            wait(0.3f)
            drag(Point(180f, 764f), Point(180f, 330f), 0.16f)
            // The panel takes the finger until it is out of sight.
            wait(0.75f)
            tap("app-Messages")
            wait(1f)
            drag(foot, Point(180f, 420f), 0.16f)
            wait(0.8f)
            tap("app-Camera")
            wait(1f)
            drag(foot, Point(180f, 540f), 0.3f, rest = 0.45f)
            wait(0.5f)
            end()
        }
    }

    private companion object {
        val BLUE = rgb(0x2F6FEB)

        /** The sky above and at the horizon, the hills, and the colour that the picture gives the shell. */
        val LANDSCAPES = linkedMapOf(
            "Forest" to listOf(rgb(0x16302B), rgb(0x8FBF9F), rgb(0x0E2A20), rgb(0x3FA56F)),
            "Dunes" to listOf(rgb(0x3A2A3E), rgb(0xF0A868), rgb(0x5A2F22), rgb(0xE08A3C)),
            "Dusk" to listOf(rgb(0x171A3D), rgb(0xC08BC8), rgb(0x1B1638), rgb(0x8F6BE0)),
        )
    }
}
