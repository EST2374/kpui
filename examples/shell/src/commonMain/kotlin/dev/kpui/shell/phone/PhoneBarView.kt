package dev.kpui.shell.phone

import dev.kpui.*
import dev.kpui.shell.*
import kotlin.math.abs

/** How far a notification is swiped to go, in parts of the width, or how fast in pixels a second. */
private const val SWIPE_AWAY = 0.33f
private const val SWIPE_FLING = 500f
internal val CARD_SPRING = Spring(240)

/** The space between the screen's edge and the bar's first and last sign. */
private const val BAR_SIDE = 18f

/**
 * The status bar and what a finger pulls out of it: the panel with the quick settings and the
 * notifications. It fills the screen it is on and draws nothing below the bar while the panel is
 * away. A notification that comes meanwhile drops in below the bar.
 */
class PhoneBarView(private val phone: PhoneModel, private val look: Themes) : View() {
    private val shell = phone.shell
    private val content = PanelContent(phone)
    private var pulling = false
    private var closing: Boolean? = null

    override fun render(): Element = themed(look) {
        id("phone-bar-root")
        sizeFull(); relative(); overflowHidden(); textSize(14.px); textColor(theme.palette.text)
        bar()
        headsUp()
        if (phone.shade.showing) shade()
    }

    private fun Div.bar() = div {
        id("phone-bar")
        absolute(); left(0.px); right(0.px); top(0.px); h(PHONE_BAR.px)
        role(Role.Button); label("Status bar, ${shell.clock.time}")
        // On an app the bar is the page's colour; the home and the lock screen show their picture up to the edge.
        val clear = phone.locked || phone.home.showing
        if (!clear) bg(theme.palette.window)
        val height = windowSize().height
        onAccessibilityAction(AccessibilityAction.Default) { if (!phone.locked) phone.shade.show() }
        onDrag(DragAxis.Vertical) { drag ->
            // What notifications say is nobody's business who cannot open the phone.
            if (phone.locked) return@onDrag
            if (drag.phase == GesturePhase.Start) pulling = false
            if (drag.movedY > 0f) pulling = true
            if (!pulling) return@onDrag
            // The edge is under the finger itself, not as far as it moved.
            if (drag.cancelled) phone.shade.cancel() else phone.shade.hold(drag.position.y / height)
            if (drag.phase == GesturePhase.End && !drag.cancelled) phone.shade.letGo(drag.velocityY / height)
        }
        signs(clear) { text(shell.clock.time) { size(14.px); weight(FontWeight.Medium); flexNone() }; glyphs() }
    }

    /** One small picture for each app that has something to say. */
    private fun ParentElement.glyphs() {
        if (phone.locked) return
        val apps = shell.history.distinctBy { it.app }
        for (notice in apps.take(MOST_GLYPHS)) picture(shell.system, notice.icon, PictureKind.Passing, notice.app.ifEmpty { notice.title }, 15f)
        if (apps.size > MOST_GLYPHS) div { size(4.px); roundedFull(); flexNone(); bg(theme.palette.text) }
    }

    /** The bar's row: [start] at the left, the phone's signs at the right. */
    private fun ParentElement.signs(clear: Boolean, start: Div.() -> Unit) = barRow(shell, clear && shell.wallpaper != null, start)

    private fun Div.headsUp() {
        val peek = phone.peek
        val notice = phone.headsUp ?: return
        if (!peek.showing) return
        div {
            id("heads-up")
            absolute(); left(10.px); right(10.px); top((PHONE_BAR + 4).px)
            animate(peek.target, 220, Easing.EaseOut, from = 0f) { t -> translate(0.px, (-(1f - t) * 60f).px); opacity(t) }
            drop(20f); bg(theme.palette.window); border(1.px, if (notice.urgent) theme.palette.danger else theme.palette.border); shadowLg()
            onDrag(DragAxis.Vertical) { drag -> if (drag.phase == GesturePhase.End && drag.movedY < -12f) shell.leave(notice.id, CloseReason.Expired) }
            noticeRow(shell, notice) { shell.leave(notice.id, CloseReason.Dismissed) }
        }
    }

    private fun Div.shade() {
        val shade = phone.shade
        val height = windowSize().height
        div {
            id("shade")
            absolute(); inset(0.px); overflowHidden()
            onBack { shade.hide() }
            onKey("escape") { shade.hide() }
            // The list inside scrolls as long as it can, and a card takes the finger that goes sideways; what is left comes here.
            onDrag { drag ->
                when (drag.phase) {
                    GesturePhase.Start -> closing = null
                    GesturePhase.Move -> {
                        val pushes = closing ?: (drag.movedY < -abs(drag.movedX)).also { closing = it }
                        if (pushes) shade.hold(1f + drag.movedY / height)
                    }
                    GesturePhase.End -> if (closing == true) { if (drag.cancelled) shade.cancel() else shade.letGo(drag.velocityY / height) }
                }
            }
            div {
                absolute(); inset(0.px)
                animate(shade.target, PULL_SPRING, shade.held, shade.speed, from = 0f) { t -> bg(Color.Black.withAlpha(0.45f * t.coerceIn(0f, 1f))) }
            }
            // A blind: the box slides down and what is in it slides up by as much, so that the
            // content stands still while the edge passes over it. Nothing is laid out again.
            div {
                absolute(); inset(0.px); overflowHidden(); drop(28f)
                animate(shade.target, PULL_SPRING, shade.held, shade.speed, from = 0f) { t -> translate(0.px, (-(1f - t) * height).px) }
                div {
                    absolute(); inset(0.px); col(); bg(theme.palette.window)
                    animate(shade.target, PULL_SPRING, shade.held, shade.speed, from = 0f) { t -> translate(0.px, ((1f - t) * height).px) }
                    child(content)
                }
            }
        }
    }

    private companion object {
        const val MOST_GLYPHS = 4
    }
}

/** The status bar's row. White signs with a shadow can be read on any picture, the theme's on its own colours. */
internal fun ParentElement.barRow(shell: ShellModel, onPicture: Boolean, start: Div.() -> Unit) = div {
    row(); itemsCenter(); h(PHONE_BAR.px); wFull(); px(BAR_SIDE.px); gap(7.px); flexNone()
    if (onPicture) { textColor(Color.White); textShadow(Color.Black.withAlpha(0.5f), 4.px, offsetY = 1.px) }
    val ink = if (onPicture) Color.White else theme.palette.text
    div { row(); itemsCenter(); gap(7.px); flex1(); minW(0.px); overflowHidden(); start() }
    if (shell.quiet) icon(ShellIcons.Quiet) { size(15.px); stroke(2f); color(ink); flexNone() }
    if (shell.muted) icon(ShellIcons.Muted) { size(15.px); stroke(2f); color(ink); flexNone() }
    if (shell.bluetooth?.devices?.any { it.connected } == true) icon(ShellIcons.Bluetooth) { size(14.px); stroke(2f); color(ink); flexNone() }
    network(shell, ink)
    shell.battery?.let { battery(it, ink) }
}

/** The arcs of the Wi-Fi's strength, those it does not reach faint. */
private fun ParentElement.network(shell: ShellModel, ink: Color) {
    if (shell.network.kind != Network.Kind.Wifi) {
        icon(networkIcon(shell.network)) { size(15.px); stroke(2f); color(ink); flexNone() }
        return
    }
    val strength = shell.wifis.find { it.active }?.strength ?: 100
    div {
        size(16.px); relative(); flexNone(); label("Wi-Fi, $strength percent")
        WIFI_PARTS.forEachIndexed { i, part ->
            icon(part) { absolute(); inset(0.px); size(16.px); stroke(2.6f); color(if (strength > i * 25) ink else ink.withAlpha(0.28f)) }
        }
    }
}

/** The battery as a drop that fills, with its charge written in it. */
private fun ParentElement.battery(battery: Battery, ink: Color) = div {
    val palette = theme.palette
    id("phone-battery")
    relative(); row(); center(); w(30.px); h(16.px); flexNone(); overflowHidden(); smallDrop(6f); bg(ink.withAlpha(0.16f))
    label("Battery ${battery.percent} percent" + if (battery.charging) ", charging" else "")
    div {
        absolute(); left(0.px); top(0.px); bottom(0.px); w((battery.percent.coerceIn(0, 100) * 0.3f).px)
        bg(if (battery.charging) palette.accent.withAlpha(0.6f) else if (battery.percent <= 15) palette.danger.withAlpha(0.7f) else ink.withAlpha(0.24f))
    }
    text(battery.percent.toString()) { size(11.px); weight(FontWeight.Medium); color(ink) }
}

// From the dot up, so that a part's place in the list is the strength it takes.
private val WIFI_PARTS = listOf(
    "M11.5 19.5a.5.5 0 1 0 1 0 .5.5 0 1 0-1 0z",
    "M8.5 16a5 5 0 0 1 7 0",
    "M5.5 12.5a9.5 9.5 0 0 1 13 0",
    "M2.5 9a14 14 0 0 1 19 0",
)

/** What the panel shows, a view of its own: a finger that pulls the panel moves it without rendering it again. */
private class PanelContent(private val phone: PhoneModel) : View() {
    private val shell = phone.shell
    private var power by state(false)

    /** The card under a sideways finger and how far it is, and how fast the finger let go of it. */
    private var swiped by state<Int?>(null)
    private var swipe by state(0f)
    private var swipeSpeed by state(0f)

    override fun render(): Element = div {
        id("shade-content"); col(); flex1(); minH(0.px)
        // The signs stay where the bar has them; the date takes the clock's place, which grows below.
        barRow(shell, onPicture = false) { text("${WEEKDAYS[shell.clock.weekday]}, ${shell.clock.day} ${MONTHS[shell.clock.month - 1]}") { size(13.px); color(theme.palette.textMuted); ellipsis() } }
        div {
            id("shade-list"); col(); flex1(); minH(0.px); itemsCenter(); overflowYScroll()
            div {
                col(); gap(12.px); wFull(); maxW(560.px); px(16.px); pt(6.px); pb(12.px); flexNone()
                head()
                tiles()
                levels()
                shell.media?.let { playing(it) }
                notices()
            }
        }
        div {
            id("shade-handle"); role(Role.Button); label("Close")
            row(); center(); h(32.px); flexNone(); onClick { phone.shade.hide() }
            div { w(36.px); h(4.px); roundedFull(); bg(theme.palette.borderStrong) }
        }
    }

    private fun Div.head() {
        div {
            row(); itemsCenter(); gap(8.px)
            text(shell.clock.time) { size(44.px); weight(FontWeight.Light); lineHeight(1.1f); flex1() }
            round("phone-lock", "Lock", ShellIcons.Lock) { phone.lockNow() }
            round("phone-power", "Power", ShellIcons.Power, power) { power = !power }
        }
        if (power) div {
            id("power-menu"); row(); gap(8.px)
            animate(1f, 180, Easing.EaseOut, from = 0f) { opacity(it) }
            for (action in listOf(SessionAction.Suspend, SessionAction.Reboot, SessionAction.ShutDown)) div {
                id("power-${action.name}"); role(Role.Button)
                flex1(); minW(0.px); h(44.px); row(); center(); drop(16f); bg(theme.palette.surface); active { opacity(0.6f) }
                if (action.sure) textColor(theme.palette.danger)
                text(action.label) { size(13.px); weight(FontWeight.Medium); ellipsis() }
                onClick { power = false; phone.shade.hide(); shell.session(action) }
            }
        }
    }

    private fun ParentElement.round(key: String, name: String, path: String, on: Boolean = false, tap: () -> Unit) = div {
        val palette = theme.palette
        id(key); role(Role.Button); label(name)
        size(44.px); row(); center(); flexNone(); drop(16f); bg(if (on) palette.accent else palette.surface); active { opacity(0.6f) }
        icon(path) { size(20.px); stroke(1.8f); color(if (on) palette.onAccent else palette.text) }
        onClick { tap() }
    }

    private fun ParentElement.tiles() = div {
        id("tiles"); col(); gap(8.px)
        for (pair in phone.tiles.chunked(2)) div {
            row(); gap(8.px)
            for (tile in pair) tile(tile)
            if (pair.size == 1) div { flex1() }
        }
    }

    private fun ParentElement.tile(tile: PhoneTile) = div {
        val palette = theme.palette
        val ink = if (tile.on) palette.onAccent else palette.text
        id("tile-${tile.id}"); role(Role.Switch); checked(tile.on); label("${tile.title}, ${tile.detail}")
        flex1(); minW(0.px); row(); itemsCenter(); gap(12.px); h(60.px); px(14.px); drop(18f); active { opacity(0.7f) }
        bg(if (tile.on) palette.accent else palette.surface)
        icon(tile.icon) { size(20.px); stroke(1.8f); color(ink); flexNone() }
        div {
            col(); flex1(); minW(0.px)
            text(tile.title) { size(14.px); weight(FontWeight.Medium); color(ink); ellipsis() }
            text(tile.detail) { size(12.px); color(if (tile.on) ink else palette.textMuted); ellipsis() }
        }
        onClick { tile.tap() }
    }

    private fun ParentElement.levels() {
        if (shell.brightness == null && shell.volume == null) return
        div {
            col(); gap(4.px); px(10.px); py(8.px); drop(18f); bg(theme.palette.surface)
            shell.brightness?.let { level(ShellIcons.Sun, "Brightness", it) { to -> shell.changeBrightness(to) } }
            shell.volume?.let { level(ShellIcons.Volume, "Volume", if (shell.muted) 0f else it) { to -> shell.changeVolume(to) } }
        }
    }

    private fun ParentElement.playing(media: Media) = player(shell, media)

    private fun ParentElement.notices() {
        val palette = theme.palette
        val all = shell.history
        div {
            row(); itemsCenter(); h(36.px); mt(4.px)
            text(if (all.isEmpty()) "No notifications" else "Notifications") { size(14.px); color(palette.textMuted); flex1() }
            if (all.isNotEmpty()) div {
                id("clear-all"); role(Role.Button)
                h(36.px); px(14.px); row(); itemsCenter(); drop(14f); bg(palette.surface); active { opacity(0.6f) }
                text("Clear all") { size(13.px) }
                onClick { shell.clearNotices() }
            }
        }
        for (notice in all) div {
            id("note-${notice.id}"); drop(18f); bg(palette.surface)
            val width = windowSize().width.coerceAtLeast(1f)
            onDrag(DragAxis.Horizontal) { drag ->
                if (drag.phase != GesturePhase.End) {
                    swiped = notice.id
                    swipe = drag.movedX
                    return@onDrag
                }
                if (!drag.cancelled && (abs(drag.movedX) > width * SWIPE_AWAY || abs(drag.velocityX) > SWIPE_FLING)) shell.forget(notice)
                swipeSpeed = drag.velocityX
                swiped = null
                swipe = 0f
            }
            val moved = swiped == notice.id
            animate(if (moved) swipe else 0f, CARD_SPRING, held = moved, velocity = swipeSpeed) { x ->
                translate(x.px, 0.px)
                if (x != 0f) opacity((1f - abs(x) / width).coerceIn(0f, 1f))
            }
            noticeRow(shell, notice) { shell.forget(notice) }
        }
    }
}

/** What plays, with its buttons; on the panel and on the lock screen. */
internal fun ParentElement.player(shell: ShellModel, media: Media): Div = div {
    val palette = theme.palette
    id("phone-player"); row(); itemsCenter(); gap(12.px); p(12.px); drop(18f); bg(palette.surface); minW(0.px)
    picture(shell.system, media.art, PictureKind.Cover, media.title, 48f)
    div {
        col(); flex1(); minW(0.px)
        text(media.title) { weight(FontWeight.Medium); ellipsis() }
        muted(media.artist) { ellipsis() }
    }
    div {
        row(); flexNone()
        for ((path, name, command) in listOf(
            Triple(ShellIcons.Previous, "Previous", MediaCommand.Previous),
            Triple(if (media.playing) ShellIcons.Pause else ShellIcons.Play, if (media.playing) "Pause" else "Play", MediaCommand.PlayPause),
            Triple(ShellIcons.Next, "Next", MediaCommand.Next),
        )) div {
            id("player-${command.name}"); role(Role.Button); label(name)
            size(38.px); row(); center(); flexNone(); roundedFull(); active { bg(palette.text.withAlpha(0.1f)) }
            icon(path) { size(20.px); color(palette.text) }
            onClick { shell.media(command) }
        }
    }
}
