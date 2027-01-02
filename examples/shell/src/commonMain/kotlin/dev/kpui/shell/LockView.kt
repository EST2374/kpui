package dev.kpui.shell

import dev.kpui.*

/** What came of asking whether a password is right; [said] is what the system had to say about it. */
class Verdict(val right: Boolean, val said: String = "")

/** One way to lock the session; [lock] tells whether the session is locked now. */
class LockWay(val name: String, val lock: suspend () -> Boolean)

/**
 * Locks with the first of [ways] that works and tells whether one did. A way that cannot lock
 * must say so: what comes after it is tried only then, and the user is told only when none did.
 */
suspend fun lockWith(ways: List<LockWay>): Boolean {
    for (way in ways) if (way.lock()) return true
    return false
}

/**
 * Starts the first of [lockers] that is [installed] and still [running] after [settle] has passed,
 * and tells whether one is. A lock program stays for as long as the session is locked, so one that
 * ended at once (no compositor it knows, a broken configuration) has not locked, and the next is
 * tried.
 */
suspend fun lockWithProgram(
    lockers: List<String>,
    installed: (String) -> Boolean,
    start: (String) -> Unit,
    running: (String) -> Boolean,
    settle: suspend () -> Unit,
): Boolean {
    for (locker in lockers) {
        if (!installed(locker)) continue
        start(locker)
        settle()
        if (running(locker)) return true
    }
    return false
}

/**
 * What the lock screen is asked and shows. There is one for all the monitors, so what is typed on
 * one shows on the others. [check] asks the system, and [open] unlocks: it is called only once
 * [check] said that the password is right.
 */
class LockModel(val user: String, private val check: suspend (String) -> Verdict, private val open: () -> Unit) : Entity() {
    var password by state("")
        private set
    var checking by state(false)
        private set
    /** What went wrong last. */
    var trouble by state("")
        private set
    /** The action of the machine that was pressed once and waits for a second time. */
    var sure by state<SessionAction?>(null)
        private set

    fun type(text: String) {
        // Whoever goes on typing while the last one is looked at would have it cleared under them.
        if (checking) return
        password = text
        if (text.isNotEmpty()) { trouble = ""; sure = null }
    }

    fun submit() {
        // An empty one is never asked about: it counts as a wrong try, and a few of those lock the account.
        if (checking || password.isEmpty()) return
        checking = true
        trouble = ""
        val asked = password
        launch {
            val verdict = check(asked)
            password = ""
            checking = false
            if (verdict.right) open() else trouble = verdict.said.ifEmpty { "Wrong password" }
        }
    }

    /** Whether [action] was pressed for the second time, if it takes one. */
    fun press(action: SessionAction): Boolean {
        if (!action.sure || sure == action) { sure = null; return true }
        sure = action
        return false
    }
}

/** The lock screen on one monitor: the time, what plays, and the field for the password. */
class LockView(private val model: ShellModel, private val lock: LockModel, private val look: Themes, private val screen: String = "") : View() {
    private val wallpaper = WallpaperView(model, look, screen)

    override fun render(): Element = themed(look) {
        val palette = theme.palette
        val now = model.clock
        sizeFull(); relative(); textColor(palette.text); textSize(14.px)
        div { absolute(); inset(0.px); child(wallpaper) }
        // So that the text can be read on any picture.
        div { absolute(); inset(0.px); bg(palette.window.withAlpha(0.45f)) }
        div {
            absolute(); inset(0.px); col(); itemsCenter(); justifyCenter(); gap(28.px)
            div {
                col(); itemsCenter()
                text(now.time) { size(112.px); weight(FontWeight.Light); lineHeight(1.05f) }
                text("${WEEKDAYS[now.weekday]}, ${now.day} ${MONTHS[now.month - 1]}") { size(20.px) }
            }
            entry()
        }
        div {
            absolute(); left(28.px); right(28.px); bottom(28.px); row(); itemsEnd(); justifyBetween(); gap(20.px)
            div { flex1(); minW(0.px); row(); model.media?.let { playing(it) } }
            div { row(); itemsCenter(); gap(14.px); flexNone(); around() }
        }
    }

    private fun Div.entry() = div {
        val palette = theme.palette
        col(); itemsCenter(); gap(12.px); w(320.px); p(18.px); drop(20f); bg(palette.window); border(1.px, palette.border); shadowLg()
        div {
            row(); itemsCenter(); gap(8.px)
            icon(ShellIcons.Lock) { size(16.px); stroke(1.8f); color(palette.accent) }
            text(lock.user) { weight(FontWeight.Medium) }
        }
        textField(lock.password, placeholder = "Password", style = {
            id("unlock"); wFull(); password(); autoFocus(); label("Password"); onSubmit { lock.submit() }
        }) { lock.type(it) }
        // It keeps its place, so that nothing moves when something goes wrong.
        val message = if (lock.checking) "Checking…" else lock.trouble
        text(message.ifEmpty { "Enter unlocks" }) {
            size(12.px); textCenter(); maxLines(3)
            color(if (lock.trouble.isNotEmpty() && !lock.checking) palette.danger else palette.textMuted)
        }
    }

    private fun Div.playing(media: Media) = div {
        val palette = theme.palette
        id("playing"); row(); itemsCenter(); gap(10.px); p(10.px); w(340.px); minW(0.px); drop(16f); bg(palette.window); border(1.px, palette.border)
        picture(model.system, media.art, PictureKind.Cover, media.title, 44f)
        div {
            col(); flex1(); minW(0.px)
            text(media.title) { ellipsis(); weight(FontWeight.Medium) }
            muted(media.artist) { ellipsis() }
        }
        iconButton(ShellIcons.Previous, "Previous", filled = true) { id("previous song"); onClick { model.media(MediaCommand.Previous) } }
        iconButton(if (media.playing) ShellIcons.Pause else ShellIcons.Play, if (media.playing) "Pause" else "Play", filled = true) { id("play or pause"); onClick { model.media(MediaCommand.PlayPause) } }
        iconButton(ShellIcons.Next, "Next", filled = true) { id("next song"); onClick { model.media(MediaCommand.Next) } }
    }

    private fun Div.around() {
        val palette = theme.palette
        model.weather?.let { weather ->
            icon(weatherIcon(weather.code, weather.day)) { size(18.px); stroke(1.6f) }
            text("${weather.temperature}°")
        }
        model.battery?.let { battery ->
            if (battery.charging) icon(ShellIcons.Bolt) { size(12.px); color(palette.accent) }
            text("${battery.percent}%") { color(if (battery.percent <= 15 && !battery.charging) palette.danger else palette.text) }
        }
        lock.sure?.let { text("Again to ${it.label.lowercase()}") { size(12.px); color(palette.danger) } }
        div {
            row(); gap(4.px); p(4.px); drop(14f); bg(palette.window); border(1.px, palette.border)
            for ((action, path) in ACTIONS) iconButton(path, action.label, selected = lock.sure == action) { id("lock ${action.name}"); onClick { if (lock.press(action)) model.system.session(action) } }
        }
    }

    private companion object {
        val ACTIONS = listOf(SessionAction.Suspend to ShellIcons.Moon, SessionAction.Reboot to ShellIcons.Restart, SessionAction.ShutDown to ShellIcons.Power)
    }
}
