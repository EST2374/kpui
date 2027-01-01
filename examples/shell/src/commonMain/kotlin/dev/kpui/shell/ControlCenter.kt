package dev.kpui.shell

import dev.kpui.*

/** Everything about the machine on eleven pages, with their icons along the left edge. */
class ControlCenter(private val model: ShellModel, private val look: Themes) : View() {
    /** The Wi-Fi a password is being typed for. */
    private var asking by state<String?>(null)
    private var password by state("")
    /** What is typed as the code of a Bluetooth device. */
    private var pin by state("")

    /** The network (its name) or the device (its path) whose row asks whether to forget it. */
    private var forgetting by state<String?>(null)
    private var openField by state<String?>(null)
    private var place by state("")
    private var hourly by state(false)

    init {
        observe(model) {
            if (it.panel != Panel.Control) {
                if (asking != null) { asking = null; password = "" }
                if (forgetting != null) forgetting = null
                if (openField != null) openField = null
                if (pin.isNotEmpty()) pin = ""
            } else if (it.page == Page.Notifications) it.looked()
        }
    }

    override fun render(): Element = div {
        val palette = theme.palette
        // Takes the keyboard itself, or the first icon would look chosen.
        row(); w(640.px); h(476.px); autoFocus()
        div {
            id("pages"); col(); gap(2.px); p(8.px); bg(palette.surface); flexNone()
            for (page in Page.entries) {
                if (page == Page.Bluetooth && model.bluetooth == null || page == Page.Power && model.battery == null && model.profiles.isEmpty()) continue
                iconButton(pageIcon(page), page.title, selected = page == model.page) {
                    id("page-${page.name}"); size(38.px); p(10.px); drop(12f)
                    // Also under the pointer, which is on it right after the click that opened the page.
                    if (page == model.page) { bg(palette.accent); textColor(palette.onAccent); hover { bg(palette.accent) }; active { bg(palette.accent) } }
                    onClick { model.turnTo(page) }
                }
            }
        }
        div {
            col(); flex1(); minW(0.px)
            // Above the page and not on it: that may be scrolled down to the device.
            model.pairing?.let { question -> div { col(); p(14.px); pb(0.px); flexNone(); pairing(question) } }
            div {
                id("page-of-${model.page.name}"); col(); gap(10.px); p(14.px); flex1(); minH(0.px); overflowYScroll()
                when (model.page) {
                    Page.Home -> home()
                    Page.Media -> media()
                    Page.Audio -> audio()
                    Page.Display -> display()
                    Page.System -> system()
                    Page.Power -> power()
                    Page.Network -> network()
                    Page.Bluetooth -> bluetooth()
                    Page.Weather -> weather()
                    Page.Calendar -> calendar()
                    Page.Notifications -> notifications()
                }
            }
        }
    }

    private fun pageIcon(page: Page): String = when (page) {
        Page.Home -> ShellIcons.Home
        Page.Media -> ShellIcons.Disc
        Page.Audio -> ShellIcons.Volume
        Page.Display -> ShellIcons.Sun
        Page.System -> ShellIcons.Pulse
        Page.Power -> ShellIcons.Battery
        Page.Network -> ShellIcons.Wifi
        Page.Bluetooth -> ShellIcons.Bluetooth
        Page.Weather -> ShellIcons.Cloud
        Page.Calendar -> ShellIcons.Calendar
        Page.Notifications -> ShellIcons.Bell
    }

    private fun Div.home() {
        val palette = theme.palette
        val now = model.clock
        title("Home") {
            iconButton(if (theme.isDark) ShellIcons.Moon else ShellIcons.Sun, "Light or dark") {
                id("appearance")
                onClick { val dark = look.mode == ThemeMode.Dark || look.mode == ThemeMode.System && SystemAppearance.isDark; model.chooseMode(if (dark) ThemeMode.Light else ThemeMode.Dark, look) }
            }
            iconButton(ShellIcons.Gear, "Settings") { id("to settings"); onClick { model.open(Panel.Settings) } }
            iconButton(ShellIcons.Power, "Session") { id("to session"); onClick { model.open(Panel.Session) } }
        }
        div {
            row(); gap(10.px)
            box {
                flex1(); row(); itemsCenter(); gap(14.px)
                div {
                    size(52.px); flexNone(); row(); center(); drop(17f); bg(palette.accent); textColor(palette.onAccent)
                    text(model.facts.user.take(1).uppercase()) { size(24.px); weight(FontWeight.Medium) }
                }
                div {
                    col(); gap(1.px); minW(0.px)
                    text(model.facts.user) { size(16.px); weight(FontWeight.Medium); ellipsis() }
                    muted("${model.facts.user}@${model.facts.host}") { ellipsis() }
                    muted("Up ${model.facts.uptime}")
                }
            }
            box {
                flex1(); cursorPointer(); hover { bg(palette.surfaceHover) }
                text(now.time) { size(30.px); weight(FontWeight.Light); lineHeight(1.1f) }
                muted("${WEEKDAYS[now.weekday]}, ${now.day} ${MONTHS[now.month - 1]}")
                model.weather?.let { muted("${it.temperature} °C · ${weatherText(it.code)}") }
                onClick { model.turnTo(Page.Calendar) }
            }
        }
        div {
            row(); gap(8.px)
            model.wifiOn?.let { toggle("toggle-wifi", ShellIcons.Wifi, "Wi-Fi", it) { model.toggleWifi() } }
            model.bluetooth?.let { toggle("toggle-bluetooth", ShellIcons.Bluetooth, "Bluetooth", it.on) { model.toggleBluetooth() } }
            toggle("caffeine", ShellIcons.Coffee, "Caffeine", model.caffeine) { model.toggleCaffeine() }
            toggle("night light", ShellIcons.Moon, "Night light", model.nightLight) { model.toggleNightLight() }
            toggle("quiet", ShellIcons.Quiet, "Do not disturb", model.quiet) { model.toggleQuiet() }
            if (model.profiles.isNotEmpty()) toggle("profile", ShellIcons.Gauge, profileName(model.profile), model.profile != "balanced") { model.nextProfile() }
        }
        box {
            volumeLevel()
            model.brightness?.let { level(ShellIcons.Sun, "Brightness", it, onChange = model::changeBrightness) }
        }
        box { player(small = true) }
    }

    private fun ParentElement.volumeLevel() {
        model.volume?.let { level(if (model.muted) ShellIcons.Muted else ShellIcons.Volume, "Volume", it, onIcon = model::toggleMuted, onChange = model::changeVolume) }
    }

    private fun Div.player(small: Boolean) {
        val palette = theme.palette
        val media = model.media
        if (media == null) {
            if (!small) return run { nothing(ShellIcons.Disc, "Nothing playing") }
            div { row(); itemsCenter(); gap(12.px); icon(ShellIcons.Disc) { size(22.px); stroke(1.6f); color(palette.textMuted) }; muted("Nothing playing") }
            return
        }
        val side = if (small) 48f else 190f
        div {
            if (small) { row(); itemsCenter(); gap(12.px) } else { col(); itemsCenter(); gap(14.px) }
            val art = if (media.art.isEmpty()) null else model.system.picture(media.art, PictureKind.Cover)
            if (art != null) img(art) { size(side.px); flexNone(); drop(side / 5f); overflowHidden(); bg(palette.surfaceHover) }
            else div { size(side.px); flexNone(); row(); center(); drop(side / 5f); bg(palette.surfaceHover); icon(ShellIcons.Disc) { size((side / 2.4f).px); stroke(1.3f); color(palette.textMuted) } }
            div {
                col(); minW(0.px); if (small) flex1() else { itemsCenter(); wFull() }
                text(media.title) { ellipsis(); weight(FontWeight.Medium); if (!small) size(16.px) }
                muted(listOf(media.artist, media.album).filter { it.isNotEmpty() }.joinToString(" · ")) { ellipsis() }
            }
            if (!small && media.length > 0f) div {
                row(); itemsCenter(); gap(8.px); wFull()
                muted(songTime(media.position)) { w(40.px); textEnd() }
                slider(media.position.coerceIn(0f, media.length), 0f..media.length, style = { id("position"); flex1(); label("Position") }) { model.seek(it) }
                muted(songTime(media.length)) { w(40.px) }
            }
            div {
                row(); itemsCenter(); gap(4.px); flexNone()
                if (!small) iconButton(ShellIcons.Shuffle, "Shuffle", selected = media.shuffle) { id("shuffle"); onClick { model.toggleShuffle() } }
                iconButton(ShellIcons.Previous, "Previous", filled = true) { id("previous song"); onClick { model.media(MediaCommand.Previous) } }
                iconButton(if (media.playing) ShellIcons.Pause else ShellIcons.Play, if (media.playing) "Pause" else "Play", filled = true) {
                    id("play or pause"); if (!small) { size(48.px); p(14.px); drop(16f); bg(palette.accent); textColor(palette.onAccent) }
                    onClick { model.media(MediaCommand.PlayPause) }
                }
                iconButton(ShellIcons.Next, "Next", filled = true) { id("next song"); onClick { model.media(MediaCommand.Next) } }
                if (!small) iconButton(ShellIcons.Loop, "Repeat", selected = media.loop != Media.Loop.None) { id("loop"); onClick { model.nextLoop() } }
            }
            if (!small && media.loop == Media.Loop.Track) muted("Repeats this title")
        }
    }

    private fun Div.media() {
        title("Media")
        box { flex1(); justifyCenter(); p(20.px); player(small = false) }
    }

    private fun Div.audio() {
        val audio = model.audio
        title("Audio")
        box("Output") {
            volumeLevel()
            device("output", audio.outputs, audio.output, model::chooseOutput)
        }
        box("Input") {
            model.microphone?.let { level(if (model.microphoneMuted) ShellIcons.MicrophoneOff else ShellIcons.Microphone, "Microphone", it, onIcon = model::toggleMicrophone, onChange = model::changeMicrophone) }
            device("input", audio.inputs, audio.input, model::chooseInput)
        }
        box("Applications") {
            if (audio.streams.isEmpty()) muted("No application plays anything")
            for (stream in audio.streams) div {
                id("stream-${stream.id}"); col(); gap(2.px)
                text(stream.app) { size(12.px); ellipsis() }
                level(if (stream.muted) ShellIcons.Muted else ShellIcons.Volume, stream.app, stream.volume, onIcon = { model.toggleStream(stream.id) }) { model.changeStream(stream.id, it) }
            }
        }
    }

    private fun Div.device(field: String, all: List<AudioDevice>, chosen: String, onChoose: (String) -> Unit) {
        if (all.isEmpty()) return
        select(all, all.find { it.id == chosen }, open = openField == field, onOpenChange = { openField = if (it) field else null }, label = { it.name }, name = field, style = { wFull() }) { onChoose(it.id) }
    }

    private fun Div.display() {
        title("Display")
        box("Brightness") {
            model.brightness?.let { level(ShellIcons.Sun, "Brightness", it, onChange = model::changeBrightness) }
            model.keyLight?.let { level(ShellIcons.Keyboard, "Keyboard light", it, onChange = model::changeKeyLight) }
            if (model.brightness == null && model.keyLight == null) muted("Nothing here has a brightness to set")
        }
        box {
            switchRow("night", "Night light", model.nightLight) { model.toggleNightLight() }
            switchRow("awake", "Caffeine", model.caffeine) { model.toggleCaffeine() }
            muted("The machine does not go to sleep by itself.")
        }
        box {
            row(); itemsCenter()
            text("Resolution, scale and position") { flex1() }
            button("Monitors") { id("to monitors"); onClick { model.open(Panel.Monitors) } }
        }
    }

    private fun Div.system() {
        val palette = theme.palette
        title("System")
        div {
            row(); gap(10.px)
            box {
                flex1()
                fact("Processor", listOfNotNull(percent(model.cpu.lastOrNull() ?: 0f), model.temperature?.let { "$it °C" }).joinToString(" · "))
                sparkline(model.cpu, 44f, palette.accent)
            }
            box {
                flex1()
                fact("Memory", percent(model.memory.lastOrNull() ?: 0f))
                sparkline(model.memory, 44f, palette.accent)
            }
        }
        box {
            fact("Network", "↓ ${speed(model.download.lastOrNull() ?: 0f)}   ↑ ${speed(model.upload.lastOrNull() ?: 0f)}")
            // Against the fastest shown, but not so that a few bytes look like a storm.
            val most = maxOf(100_000f, (model.download + model.upload).maxOrNull() ?: 0f)
            sparkline(model.download, 44f, palette.accent, most, second = model.upload)
        }
        div {
            row(); gap(10.px); itemsStart()
            box { flex1(); for ((name, value) in model.facts.system) fact(name, value) }
            box { flex1(); for ((name, value) in model.facts.resources) fact(name, value) }
        }
    }

    private fun Div.power() {
        title("Power")
        model.battery?.let { battery ->
            box("Battery") {
                val state = when {
                    battery.charging && battery.seconds > 0 -> "full in ${duration(battery.seconds)}"
                    battery.charging -> "plugged in"
                    battery.seconds > 0 -> "${duration(battery.seconds)} left"
                    else -> "discharging"
                }
                div { row(); itemsBaseline(); gap(8.px); text("${battery.percent}%") { size(26.px); weight(FontWeight.Light) }; muted(state) }
                progressBar(battery.percent / 100f)
                if (battery.watts > 0f) fact(if (battery.charging) "Charging with" else "Drawing", "${(battery.watts * 10).toInt() / 10f} W")
                battery.health?.let { fact("Health", percent(it)) }
                if (battery.cycles > 0) fact("Charge cycles", "${battery.cycles}")
            }
        }
        if (model.profiles.isNotEmpty()) box("Power profile") {
            segmentedButton(model.profiles, model.profile, label = ::profileName, style = { wFull() }) { model.chooseProfile(it) }
        }
        model.battery?.limited?.let { limited ->
            box {
                switchRow("charge limit", "Spare the battery", limited) { model.toggleChargeLimit() }
                muted("Stops charging before it is full.")
            }
        }
    }

    private fun profileName(name: String): String = when (name) {
        "power-saver" -> "Power saver"
        else -> name.replaceFirstChar { it.uppercase() }
    }

    private fun Div.network() {
        val palette = theme.palette
        val now = model.network
        title("Network")
        box {
            row(); itemsCenter(); gap(12.px)
            icon(networkIcon(now)) { size(20.px); stroke(1.8f); color(if (now.kind == Network.Kind.Offline) palette.textMuted else palette.accent) }
            div {
                col(); flex1(); minW(0.px)
                text(now.name.ifEmpty { "Not connected" }) { weight(FontWeight.Medium); ellipsis() }
                if (now.address.isNotEmpty()) muted("${now.address} · ${now.device}")
            }
            if (now.kind != Network.Kind.Offline) button("Disconnect") { id("disconnect"); onClick { model.system.disconnect(now) } }
        }
        trouble()
        val on = model.wifiOn ?: return
        box {
            div {
                row(); itemsCenter(); gap(8.px)
                text("Wi-Fi") { weight(FontWeight.Medium); flex1() }
                if (model.scanning) muted("Searching…")
                iconButton(ShellIcons.Restart, "Search", enabled = on && !model.scanning) { id("scan"); onClick { model.system.scanWifi() } }
                switch(on, style = { id("wifi"); label("Wi-Fi") }) { model.toggleWifi() }
            }
            if (on && model.wifis.isEmpty()) muted("No Wi-Fi in reach")
            for (wifi in model.wifis) wifi(wifi)
        }
    }

    private fun Div.trouble() {
        if (model.trouble.isNotEmpty()) text(model.trouble) { size(12.px); color(theme.palette.danger); maxLines(3) }
    }

    private fun Div.wifi(wifi: Wifi) = div {
        val palette = theme.palette
        id("wifi-${wifi.name}"); col(); gap(6.px); py(4.px)
        div {
            row(); itemsCenter(); gap(8.px)
            icon(ShellIcons.Wifi) { size(16.px); stroke(1.8f); opacity(0.35f + wifi.strength / 100f * 0.65f); if (wifi.active) color(palette.accent) }
            div {
                col(); flex1(); minW(0.px)
                text(wifi.name) { ellipsis() }
                muted(
                    if (forgetting == wifi.name) if (wifi.secured) "You need its password to connect again" else "It no longer connects by itself"
                    else listOfNotNull(if (wifi.active) "Connected" else if (wifi.saved != null) "Saved" else null, "${wifi.strength}%").joinToString(" · "),
                ) { size(11.px) }
            }
            if (forgetting == wifi.name) {
                askToForget { model.system.forget(wifi) }
                return@div
            }
            if (wifi.secured) icon(ShellIcons.Lock) { size(13.px); stroke(1.8f); color(palette.textMuted) }
            if (wifi.saved != null) iconButton(ShellIcons.Trash, "Forget") { id("forget wifi"); onClick { forgetting = wifi.name } }
            when {
                model.connecting == wifi.name -> muted("Connecting…")
                wifi.active -> button("Disconnect") { id("leave"); onClick { model.system.disconnect(model.network) } }
                else -> button("Connect") {
                    id("connect")
                    onClick { if (wifi.secured && wifi.saved == null) { password = ""; asking = if (asking == wifi.name) null else wifi.name } else model.connect(wifi) }
                }
            }
        }
        if (asking == wifi.name) div {
            row(); gap(8.px)
            val send = { if (password.length >= 8) { model.connect(wifi, password); asking = null; password = "" } }
            textField(password, placeholder = "Password", style = { id("password"); flex1(); password(); autoFocus(); onSubmit { send() } }) { password = it }
            button("Join", ButtonVariant.Primary, enabled = password.length >= 8) { id("join"); onClick { send() } }
        }
    }

    /** In the place of a row's buttons, once its trash was clicked: a stray click there forgets nothing. */
    private fun Div.askToForget(forget: () -> Unit) {
        button("Keep") { id("keep"); onClick { forgetting = null } }
        button("Forget", ButtonVariant.Danger) { id("forget for good"); onClick { forgetting = null; forget() } }
    }

    private fun Div.bluetooth() {
        val bluetooth = model.bluetooth ?: return
        title("Bluetooth")
        box {
            switchRow("bluetooth on", "Bluetooth", bluetooth.on) { model.toggleBluetooth() }
            if (bluetooth.on) switchRow("discoverable", "Others can find this machine", bluetooth.discoverable) { model.system.setDiscoverable(!bluetooth.discoverable) }
        }
        trouble()
        if (!bluetooth.on) return
        box("My devices") {
            val paired = bluetooth.devices.filter { it.paired }
            if (paired.isEmpty()) muted("None yet")
            for (device in paired) device(device)
        }
        box {
            div {
                row(); itemsCenter()
                text("In reach") { weight(FontWeight.Medium); flex1() }
                button(if (bluetooth.searching) "Stop" else "Search") { id("search bluetooth"); onClick { model.system.searchBluetooth(!bluetooth.searching) } }
            }
            val others = bluetooth.devices.filter { !it.paired }
            if (others.isEmpty()) muted(if (bluetooth.searching) "Searching…" else "Search to find new devices")
            for (device in others) device(device)
        }
    }

    private fun Div.pairing(question: Pairing) = box {
        val palette = theme.palette
        id("pairing"); flexNone(); border(1.px, palette.accent); p(14.px); gap(10.px)
        val kind = question.kind
        div {
            row(); gap(10.px)
            icon(ShellIcons.Bluetooth) { size(17.px); stroke(1.8f); color(palette.accent); mt(1.px) }
            text(
                when (kind) {
                    Pairing.Kind.Compare -> "Does “${question.name}” show this code?"
                    Pairing.Kind.Show -> "Type this code on “${question.name}”, then press Enter there"
                    Pairing.Kind.Pin -> "“${question.name}” asks for its code"
                    Pairing.Kind.Number -> "Type the code that “${question.name}” shows"
                    Pairing.Kind.Allow -> "“${question.name}” wants to pair with this computer"
                    Pairing.Kind.Connect -> "“${question.name}” wants to connect to this computer"
                },
            ) { weight(FontWeight.Medium); flex1(); minW(0.px) }
        }
        if (question.code.isNotEmpty()) div {
            row(); justifyCenter(); gap(4.px); label(question.spoken)
            // One by one, so that those typed already can be told from the rest.
            for ((index, char) in question.code.withIndex()) text("$char") {
                size(34.px); weight(FontWeight.Light); lineHeight(1.1f); tabularNums()
                if (question.code.length == 6 && index == 3) ml(12.px)
                if (kind == Pairing.Kind.Show && index < question.typed) color(palette.accentText)
            }
        }
        val typed = kind == Pairing.Kind.Pin || kind == Pairing.Kind.Number
        val send = { if (question.takes(pin)) { val code = pin; pin = ""; model.answerPairing(code) } }
        if (typed) textField(pin, placeholder = if (kind == Pairing.Kind.Pin) "Code" else "Six digits", style = { id("pin"); autoFocus(); onSubmit { send() } }) { pin = it }
        if (kind == Pairing.Kind.Pin) muted("It is in the device's manual, often 0000 or 1234")
        if (kind == Pairing.Kind.Connect) muted("If you allow it, it connects without asking from now on")
        div {
            row(); justifyEnd(); gap(8.px)
            button(if (kind == Pairing.Kind.Show) "Cancel" else if (kind == Pairing.Kind.Compare) "No" else if (typed) "Cancel" else "Refuse") { id("pairing no"); onClick { pin = ""; model.answerPairing(null) } }
            if (typed) button("Pair", ButtonVariant.Primary, enabled = question.takes(pin)) { id("pairing yes"); onClick { send() } }
            else if (kind != Pairing.Kind.Show) button(
                when (kind) { Pairing.Kind.Compare -> "Yes, pair"; Pairing.Kind.Allow -> "Pair"; else -> "Allow" }, ButtonVariant.Primary,
            ) { id("pairing yes"); onClick { model.answerPairing("") } }
        }
    }

    private fun Div.device(device: BluetoothDevice) = div {
        id(device.path); row(); itemsCenter(); gap(10.px)
        icon(if (device.kind.startsWith("audio")) ShellIcons.Headset else ShellIcons.Bluetooth) { size(17.px); stroke(1.8f); if (device.connected) color(theme.palette.accent) }
        div {
            col(); flex1(); minW(0.px)
            text(device.name) { ellipsis() }
            if (forgetting == device.path) muted("You have to pair it again to use it") { size(11.px) }
            else if (device.connected) muted(listOfNotNull("Connected", device.battery?.let { "$it% battery" }).joinToString(" · ")) { size(11.px) }
        }
        if (forgetting == device.path) {
            askToForget { model.system.forget(device) }
            return@div
        }
        if (device.paired) iconButton(ShellIcons.Trash, "Forget") { id("forget device"); onClick { forgetting = device.path } }
        if (model.connecting == device.path) muted("Connecting…")
        else button(if (!device.paired) "Pair" else if (device.connected) "Disconnect" else "Connect") { id("connect device"); onClick { model.connect(device) } }
    }

    private fun Div.weather() {
        val palette = theme.palette
        title("Weather")
        div {
            row(); gap(8.px)
            val send = { if (place.isNotBlank()) { model.system.findPlace(place.trim()); place = "" } }
            textField(place, placeholder = "Another place", style = { id("place"); flex1(); onSubmit { send() } }) { place = it }
            button("Show", enabled = place.isNotBlank()) { id("show place"); onClick { send() } }
        }
        if (model.weatherTrouble.isNotEmpty()) text(model.weatherTrouble) { size(12.px); color(palette.danger) }
        val weather = model.weather ?: return run { nothing(ShellIcons.Cloud, "No weather yet") }
        div {
            row(); gap(10.px)
            div {
                col(); gap(10.px); flex1(); minW(0.px)
                box {
                    row(); itemsCenter(); gap(16.px)
                    icon(weatherIcon(weather.code, weather.day)) { size(54.px); stroke(1.3f); color(palette.accent) }
                    div {
                        col(); minW(0.px)
                        text("${weather.temperature} °C") { size(28.px); weight(FontWeight.Light); lineHeight(1.1f) }
                        text(weatherText(weather.code))
                        muted(weather.place) { ellipsis() }
                    }
                }
                box {
                    fact("Feels like", "${weather.feels} °C")
                    weather.days.firstOrNull()?.let { fact("Low and high", "${it.low} / ${it.high} °C") }
                    fact("Wind", "${weather.wind} km/h ${compass(weather.windFrom)}")
                    fact("Sunrise", weather.sunrise)
                    fact("Sunset", weather.sunset)
                    fact("UV index", "${weather.uv}")
                    fact("Elevation", "${weather.elevation} m")
                }
            }
            box {
                w(216.px); flexNone()
                segmentedButton(listOf("Daily", "Hourly"), if (hourly) "Hourly" else "Daily", style = { wFull() }) { hourly = it == "Hourly" }
                div {
                    id(if (hourly) "hours" else "days"); col(); gap(6.px); h(250.px); overflowYScroll()
                    if (hourly) for (hour in weather.hours) forecast(hour.time, hour.code, "${hour.temperature}°")
                    else for (day in weather.days) forecast(WEEKDAYS[day.weekday].take(2), day.code, "${day.low}° / ${day.high}°")
                }
            }
        }
    }

    private fun Div.forecast(time: String, code: Int, value: String) = div {
        row(); itemsCenter(); gap(8.px); flexNone(); h(30.px)
        text(time) { w(40.px); size(12.px) }
        icon(weatherIcon(code)) { size(18.px); stroke(1.6f); color(theme.palette.accent) }
        text(value) { size(12.px); flex1(); textEnd() }
    }

    private fun Div.calendar() {
        val now = model.clock
        div {
            col()
            text(now.time) { size(44.px); weight(FontWeight.Light); lineHeight(1.1f) }
            text("${WEEKDAYS[now.weekday]}, ${now.day} ${MONTHS[now.month - 1]} ${now.year}") { color(theme.palette.textMuted) }
        }
        val entries = model.entries
        if (entries == null) month(emptyList())
        else div {
            row(); gap(10.px); grow(); minH(0.px)
            month(entries).apply { flex1() }
            agenda(entries)
        }
    }

    /** The month, with a dot in a calendar's colour below each day that it has something on. */
    private fun ParentElement.month(entries: List<CalendarEntry>) = box {
        val palette = theme.palette
        val (year, month) = model.month
        div {
            row(); itemsCenter()
            text("${MONTHS[month - 1]} $year") { size(14.px); weight(FontWeight.Medium); flex1() }
            if (model.monthsAway != 0) button("Today") { id("today"); h(26.px); onClick { model.showThisMonth() } }
            iconButton(ShellIcons.Back, "Previous month") { id("previous"); onClick { model.turnMonths(-1) } }
            iconButton(ShellIcons.Forward, "Next month") { id("next"); onClick { model.turnMonths(1) } }
        }
        div {
            grid(); gridCols(8); gapY(2.px)
            onScrollWheel { model.turnMonths(if (it.deltaY > 0f) 1 else -1) }
            fun cell(content: String, color: Color, block: Div.() -> Unit = {}) = div {
                h(32.px); row(); center(); drop(10f)
                text(content) { size(12.px); color(color) }
                block()
            }
            cell("", palette.textMuted)
            for (day in WEEKDAYS) cell(day.take(2), palette.textMuted)
            val first = weekdayOf(year, month, 1)
            val days = daysIn(year, month)
            val before = model.monthDays.first - 1
            // Always six weeks, so the panel keeps its height from month to month.
            for (week in 0 until 6) {
                val monday = week * 7 + 1 - first
                val shown = monday <= days
                cell(if (shown) "${isoWeek(year, month, monday.coerceAtLeast(1))}" else "", palette.textMuted.withAlpha(0.5f))
                for (day in monday until monday + 7) {
                    if (day !in 1..days) { cell("", palette.text); continue }
                    val today = model.monthsAway == 0 && day == model.clock.day
                    cell("$day", if (today) palette.onAccent else palette.text) {
                        if (today) bg(palette.accent)
                        if (model.entries == null) return@cell
                        id("day-$day"); relative(); cursorPointer()
                        role(Role.Button); label("$day ${MONTHS[month - 1]}")
                        if (before + day == model.listedDay) { selected(true); if (!today) bg(palette.accent.withAlpha(0.2f)) }
                        if (!today) hover { bg(palette.surfaceHover) }
                        onClick { model.chooseDay(before + day) }
                        val colors = entries.filter { !it.done && before + day in it.firstDay..it.lastDay }.map { it.color }.distinct().take(3)
                        if (colors.isNotEmpty()) div {
                            absolute(); left(0.px); right(0.px); bottom(3.px); row(); justifyCenter(); gap(2.px)
                            for (color in colors) div { size(4.px); roundedFull(); bg(if (today) palette.onAccent else rgb(color)) }
                        }
                    }
                }
            }
        }
    }

    /** What is on the day chosen, and what comes after it. */
    private fun Div.agenda(entries: List<CalendarEntry>) = box {
        val palette = theme.palette
        val from = model.listedDay
        val today = epochDay(model.clock.year, model.clock.month, model.clock.day).toLong()
        val now = today * 1440 + model.clock.hour * 60 + model.clock.minute
        w(206.px); flexNone(); minH(0.px)
        div {
            row(); itemsCenter(); h(26.px); flexNone()
            text(dayName(from, today)) { size(14.px); weight(FontWeight.Medium); maxLines(1); flex1() }
            if (model.calendarApp != null) iconButton(ShellIcons.Calendar, "Open the calendar") { id("open calendar"); onClick { model.openCalendar() } }
        }
        div {
            // Its own place in the list for every day, or another one would open scrolled down.
            id("agenda-$from"); col(); gap(10.px); grow(); minH(0.px); h(0.px); overflowYScroll()
            val listed = entries.sortedWith(compareBy({ !it.allDay }, { it.start }, { it.title }))
            for (day in from..model.monthDays.last) {
                // What takes several days is there once: where it begins, or on the day chosen.
                val here = listed.filter { if (day == from) day in it.firstDay..it.lastDay else day == it.firstDay }
                if (here.isEmpty()) {
                    if (day == from) muted("Nothing planned")
                    continue
                }
                if (day != from) muted(dayName(day, today)) { pt(4.px) }
                for ((index, entry) in here.withIndex()) entryRow(entry, day, "entry-$day-$index", over = entry.done || !entry.task && maxOf(entry.end, entry.start + 1) <= now)
            }
        }
    }

    private fun Div.entryRow(entry: CalendarEntry, day: Long, id: String, over: Boolean) = div {
        val palette = theme.palette
        id(id); row(); gap(8.px); flexNone()
        if (model.calendarApp != null) { cursorPointer(); role(Role.Button); label(entry.title); onClick { model.openCalendar(entry) } }
        if (over) opacity(0.5f)
        div { w(3.px); flexNone(); roundedFull(); bg(rgb(entry.color)) }
        div {
            col(); gap(1.px); flex1(); minW(0.px)
            text(entry.title.ifEmpty { "No title" }) { size(13.px); maxLines(2); if (entry.done) lineThrough() }
            val hours = entry.hours(day)
            muted(if (entry.task) (if (entry.allDay) "Task" else "Task, $hours") else hours) { size(11.px) }
            if (entry.place.isNotEmpty()) muted(entry.place.replace('\n', ' ')) { size(11.px); maxLines(1) }
        }
    }

    private fun dayName(day: Long, today: Long): String = when (day - today) {
        0L -> "Today"
        1L -> "Tomorrow"
        else -> CalendarDate.ofEpochDay(day).let { "${WEEKDAYS[it.dayOfWeek - 1].take(2)} ${it.day} ${MONTHS[it.month - 1]}" }
    }

    private fun Div.notifications() {
        title("Notifications") {
            iconButton(if (model.quiet) ShellIcons.Quiet else ShellIcons.Bell, "Do not disturb", selected = model.quiet) { id("quiet"); onClick { model.toggleQuiet() } }
            if (model.history.isNotEmpty()) iconButton(ShellIcons.Trash, "Clear") { id("clear notifications"); onClick { model.clearNotices() } }
        }
        if (model.history.isEmpty()) nothing(ShellIcons.Bell, if (model.quiet) "Nothing, and nothing will disturb you" else "No notifications")
        for (notice in model.history) box {
            id("notice-${notice.id}"); p(0.px); flexNone()
            noticeRow(model, notice) { model.forget(notice) }
        }
    }
}
