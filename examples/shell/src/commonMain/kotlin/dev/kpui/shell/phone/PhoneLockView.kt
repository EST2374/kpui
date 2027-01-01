package dev.kpui.shell.phone

import dev.kpui.*
import dev.kpui.shell.*

/** How many notifications the lock screen counts by name; it never says what is in them. */
private const val MOST_APPS = 3

/**
 * The phone's lock screen: the time, what plays, and which apps have something to say, but not
 * what. A swipe up brings the keypad, or opens the phone where nothing [secures][PhoneModel.secured] it.
 */
class PhoneLockView(private val phone: PhoneModel, private val look: Themes, private val screen: String = "") : View() {
    private val shell = phone.shell
    private val wallpaper = WallpaperView(shell, look, screen)

    override fun render(): Element = themed(look) {
        val pad = phone.keypad
        val height = windowSize().height
        id("phone-lock-screen")
        sizeFull(); relative(); overflowHidden(); textSize(14.px); textColor(theme.palette.text)
        onDrag(DragAxis.Vertical) { drag ->
            val moved = if (pad.open) 1f - drag.movedY / (height * WAY) else -drag.movedY / (height * WAY)
            if (drag.cancelled) pad.cancel() else pad.hold(moved)
            if (drag.phase != GesturePhase.End || drag.cancelled) return@onDrag
            pad.letGo(-drag.velocityY / (height * WAY))
            if (pad.open) opened()
        }
        onKey("escape") { pad.hide() }
        div { absolute(); inset(0.px); child(wallpaper) }
        div {
            absolute(); inset(0.px); bg(theme.palette.window)
            animate(pad.target, PULL_SPRING, pad.held, pad.speed) { t -> opacity((0.25f + 0.65f * t).coerceIn(0f, 1f)) }
        }
        div {
            id("lock-face")
            absolute(); inset(0.px); col(); px(20.px); pt((PHONE_BAR + 56).px); pb(36.px); gap(20.px)
            animate(pad.target, PULL_SPRING, pad.held, pad.speed) { t ->
                translate(0.px, (-t * 120f).px); opacity((1f - 1.6f * t).coerceIn(0f, 1f))
            }
            face()
        }
        if (pad.showing && phone.secured) div {
            id("lock-pad")
            absolute(); inset(0.px); col(); itemsCenter(); gap(18.px)
            // The field stands high enough for the keyboard on the screen, the keypad low enough for a thumb.
            if (phone.showsField) pt((PHONE_BAR + height * 0.16f).px) else { justifyEnd(); pb(44.px) }
            animate(pad.target, PULL_SPRING, pad.held, pad.speed, from = 0f) { t -> translate(0.px, ((1f - t) * 160f).px); opacity(t.coerceIn(0f, 1f)) }
            keys()
        }
        div { absolute(); left(0.px); right(0.px); top(0.px); barRow(shell, onPicture = false) {} }
    }

    /** The keypad came up; where there is nothing to ask, that was all. */
    private fun opened() { if (!phone.secured) phone.unlock() }

    private fun Div.face() {
        val now = shell.clock
        div {
            col(); itemsCenter()
            text(now.time) { size(88.px); weight(FontWeight.Light); lineHeight(1.05f) }
            text("${WEEKDAYS[now.weekday]}, ${now.day} ${MONTHS[now.month - 1]}") { size(17.px) }
        }
        shell.media?.let { player(shell, it) }
        val waiting = shell.history.groupBy { it.app.ifEmpty { "Other" } }.entries
        for ((app, notices) in waiting.take(MOST_APPS)) div {
            id("waiting-$app"); row(); itemsCenter(); gap(12.px); p(12.px); drop(18f); bg(theme.palette.surface)
            picture(shell.system, notices.first().icon, PictureKind.Passing, app, 32f)
            text(app) { weight(FontWeight.Medium); flex1(); ellipsis() }
            muted(if (notices.size == 1) "1 notification" else "${notices.size} notifications") { flexNone() }
        }
        if (waiting.size > MOST_APPS) muted("and ${waiting.size - MOST_APPS} more apps") { textCenter() }
        div { flex1() }
        div {
            id("lock-open"); role(Role.Button); label("Unlock")
            col(); itemsCenter(); gap(6.px); py(8.px)
            icon(if (!phone.secured) ShellIcons.Up else ShellIcons.Lock) { size(20.px); stroke(1.8f) }
            text("Swipe up to open") { size(13.px) }
            // For a pointer and for a screen reader, which do not swipe.
            onClick { phone.keypad.show(); opened() }
        }
    }

    private fun Div.keys() {
        val byPassword = phone.asksPassword || phone.pin == null
        val lock = (if (byPassword) phone.password else phone.pin) ?: return
        val letters = phone.showsField
        val palette = theme.palette
        val message = if (lock.checking) "Checking…" else lock.trouble.ifEmpty { if (byPassword) "Enter your password" else "Enter your PIN" }
        text(message) { size(15.px); px(24.px); textCenter(); maxLines(3); if (lock.trouble.isNotEmpty() && !lock.checking) color(palette.danger) }
        if (letters) {
            div {
                px(24.px); wFull(); maxW(360.px)
                textField(lock.password, placeholder = "Password", style = {
                    id("phone-password"); wFull(); h(48.px); password(); autoFocus(); label("Password"); onSubmit { lock.submit() }
                }) { lock.type(it) }
            }
        } else {
            div {
                id("pin-dots"); label("${lock.password.length} digits typed")
                row(); center(); gap(10.px); h(20.px)
                repeat(lock.password.length.coerceAtMost(MOST_DOTS)) { div { size(11.px); smallDrop(4f); bg(palette.text) } }
            }
            div {
                col(); gap(12.px)
                for (line in listOf("123", "456", "789")) div { row(); gap(18.px); for (digit in line) digit(lock, digit) }
                div {
                    row(); gap(18.px)
                    key("delete", "Delete", quiet = true, tap = { lock.type(lock.password.dropLast(1)) }) { icon(ShellIcons.Back) { size(24.px); stroke(1.8f) } }
                    digit(lock, '0')
                    key("enter", "Unlock", quiet = false, tap = { lock.submit() }) { icon(Icons.Check) { size(24.px); stroke(2f) } }
                }
            }
        }
        div {
            row(); gap(8.px)
            if (byPassword) other("lock-letters", if (letters) "Use the keypad" else "Use letters") { phone.letters = !letters }
            if (phone.pin != null && phone.password != null) other("lock-other", if (byPassword) "Use the PIN" else "Use the password") {
                lock.type("")
                phone.asksPassword = !byPassword
            }
        }
    }

    private fun ParentElement.other(id: String, name: String, tap: () -> Unit) = div {
        id(id); role(Role.Button)
        h(40.px); px(18.px); row(); itemsCenter(); drop(14f); active { opacity(0.6f) }
        text(name) { size(13.px); color(theme.palette.accent) }
        onClick { tap() }
    }

    private fun ParentElement.digit(lock: LockModel, digit: Char) = key("key-$digit", "$digit", quiet = false, tap = { lock.type(lock.password + digit) }) {
        text("$digit") { size(28.px); weight(FontWeight.Light) }
    }

    private fun ParentElement.key(id: String, name: String, quiet: Boolean, tap: () -> Unit, content: Div.() -> Unit) = div {
        id(id); role(Role.Button); label(name)
        size(74.px); row(); center(); drop(24f); active { bg(theme.palette.surfacePressed) }
        if (!quiet) bg(theme.palette.surface)
        onClick { tap() }
        content()
    }

    private companion object {
        /** How much of the screen a finger crosses to bring the keypad all the way. */
        const val WAY = 0.5f
        const val MOST_DOTS = 16
    }
}
