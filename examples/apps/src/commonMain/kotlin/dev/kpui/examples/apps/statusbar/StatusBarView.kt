package dev.kpui.examples.apps.statusbar

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.settings.SettingsIcons
import kotlin.math.abs
import kotlin.math.hypot

/** How far a finger moves before it pulls the panel or swipes a notification. */
private const val SLOP = 8f

/** How far a notification is swiped, in parts of the width, to go. */
private const val SWIPE_AWAY = 0.33f

/** The same for a flick, in logical pixels a second. */
private const val SWIPE_FLING = 500f

/** Takes a card back that a finger swiped less far. */
private val CARD_SPRING = Spring(240)

/** The widest the song's pill gets, and how long it takes to come and go. */
private const val PILL_WIDTH = 104f

/** The widest a pill with a few letters gets: "12 stops" fits. */
private const val LIVE_WIDTH = 96f
private const val PILL_MILLIS = 220

/** How many notifications the bar has room for beside the clock; the rest are a dot. */
private const val BAR_GLYPHS = 4

/** The widest the panel's content gets: a phone on its side, a tablet. */
private const val PANEL_WIDTH = 560f

/**
 * How dark the shade behind white signs on the wallpaper is, at the screen's edge: as light as
 * the launcher's own below the system's bar.
 */
private const val SHADE = 0.2f

/** How long the bar takes to let the wallpaper through. */
private const val FADE_MILLIS = 180

/** The space between the screen's edge and the bar's first and last sign. */
private const val BAR_SIDE = 18f

/**
 * kpui's status bar: the time and the notifications' icons at the left, the network and the
 * battery at the right, on the colour of the app in front ([StatusBarModel.ground]), or on the
 * window colour where that is not known. It is opaque because the phone's own bar is still
 * there below it, but for the home screen, which hides that one: there the wallpaper shows
 * through, and the signs take the colour that can be read on it. A finger that pulls down on it
 * pulls the panel ([ShadePanelView]) after it, over whatever window the platform shows that in.
 */
class StatusBarView(val model: StatusBarModel, private val themes: Themes = kpuiThemes()) : View() {
    private var downY = 0f
    private var pulling = false

    // On a wallpaper and on an app's colour the signs follow that, not the phone's light or dark mode.
    private val onLight = kpuiThemes(ThemeMode.Light)
    private val onDark = kpuiThemes(ThemeMode.Dark)

    // The colour it had when it was last opaque.
    private var solid: Color? = null

    private fun themesNow(): Themes {
        val light = model.backdrop?.light ?: model.ground?.let { !it.dark } ?: return themes
        return if (light) onLight else onDark
    }

    override fun render(): Element = themed(themesNow()) {
        id("status-bar")
        row(); w(100.percent); h(model.barHeight.px); flexNone()
        // At once when the phone's own bar comes back below, and out of the same colour when
        // that one has gone.
        val clear = model.backdrop != null
        if (!clear) solid = model.ground?.color ?: theme.palette.window
        val window = solid ?: Color.Transparent
        val shade = if (model.backdrop?.uneven == true) SHADE else 0f
        animate(if (clear) 0f else 1f, if (clear) FADE_MILLIS else 0) { t ->
            // White signs get a shade behind them that fades out downwards: a dark wallpaper can
            // still have a bright sky.
            if (t > 0f) bg(window.withAlpha(t)) else bg(linearGradient(90f, Color.Black.withAlpha(shade), Color.Black.withAlpha(0f)))
        }
        textColor(theme.palette.text)
        if (model.backdrop?.light == false) textShadow(Color.Black.withAlpha(0.45f), 4.px, offsetY = 1.px)
        role(Role.Button); label("Status bar, ${model.status.time}")
        onAccessibilityAction(AccessibilityAction.Default) { model.openPanel() }
        onMouseDown { event -> downY = event.position.y; pulling = false }
        onMouseMove { event ->
            if (!event.isDragging) return@onMouseMove
            if (event.position.y - downY > SLOP) pulling = true
            // The edge is under the finger itself, not as far as it moved.
            if (pulling) model.pullTo(event.position.y)
        }
        onMouseUp { event ->
            // A flick can be over after a single move, or none: where it ended counts too.
            if (event.position.y - downY > SLOP) pulling = true
            if (pulling) {
                model.pullTo(event.position.y)
                model.release(event.velocityY)
            }
            pulling = false
        }
        onPressCancel {
            if (pulling) model.cancelPull()
            pulling = false
        }
        barSides(model) {
            text(model.status.time) { size(13.px); weight(FontWeight.Medium); flexNone() }
            livePill()
            pill()
            glyphs()
        }
    }

    // What the pill of something going on says while it goes, once the model has none.
    private var goingOn: BarNotification? = null

    /**
     * What goes on right now, in the few letters it has for the bar, on a drop as the song's:
     * a journey's next departure. A tap opens it. It keeps its width: letters cut short would
     * say nothing.
     */
    private fun ParentElement.livePill() {
        val live = model.live
        val note = live?.also { goingOn = it } ?: goingOn ?: return
        div {
            id("live-pill")
            role(Role.Button); label("${note.app}, ${note.title}, ${note.live}")
            row(); itemsCenter(); h(100.percent); flexNone(); overflowHidden(); cursorPointer()
            animate(if (live != null) 1f else 0f, PILL_MILLIS, Easing.EaseOut, from = 0f) { t ->
                maxW((LIVE_WIDTH * t).px); opacity(t)
            }
            active { opacity(0.7f) }
            onClick { if (!pulling) model.live?.let(model::open) }
            pillBox {
                note.glyph?.let { img(it) { size(13.px); flexNone(); tint() } }
                text(note.live) { size(12.px); weight(FontWeight.Medium); flexNone() }
            }
        }
    }

    // What a pill's words stand on. White ones need something dark behind them on any wallpaper.
    private fun ParentElement.pillBox(content: Div.() -> Unit) {
        val palette = theme.palette
        val dark = model.backdrop?.light == false
        div {
            row(); itemsCenter(); gap(5.px); h(20.px); minW(0.px); shrink(); pl(3.px); pr(8.px)
            rounded(8.px, 2.px, 8.px, 8.px)
            bg(if (dark) Color.Black.withAlpha(0.42f) else palette.text.withAlpha(0.12f))
            content()
        }
    }

    // The song the pill shows while it goes, once the model has none.
    private var song: BarMedia? = null

    /**
     * The playing song beside the clock: its cover and its name on a drop, which a tap opens
     * into the player's card. It grows out of the clock and back into it.
     */
    private fun ParentElement.pill() {
        val media = model.media?.also { song = it } ?: song ?: return
        val palette = theme.palette
        div {
            id("media-pill")
            role(Role.Button); label("${media.title}, ${media.artist}")
            // As high as the bar, for the finger; what is seen is the drop in it.
            row(); itemsCenter(); h(100.percent); minW(0.px); shrink(); overflowHidden(); cursorPointer()
            animate(if (model.pill) 1f else 0f, PILL_MILLIS, Easing.EaseOut, from = 0f) { t ->
                maxW((PILL_WIDTH * t).px); opacity(t)
            }
            active { opacity(0.7f) }
            onClick { if (!pulling && model.pill) model.toggleMedia() }
            pillBox {
                val cover = media.cover
                if (cover != null) img(cover) { size(14.px); rounded(5.px, 1.px, 5.px, 5.px); fit(ObjectFit.Cover); flexNone() }
                else icon(NOTE) { size(13.px); stroke(2.2f); color(palette.text); flexNone() }
                // Beside something going on, only the cover has room: of the name a letter would be left.
                if (model.live != null) pr(3.px)
                else text(media.title) { size(12.px); weight(FontWeight.Medium); minW(0.px); ellipsis() }
            }
        }
    }

    private fun ParentElement.glyphs() {
        val live = model.live
        val withIcon = (if (model.pill) model.listed else model.notifications).filter { it.glyph != null && it !== live }.distinctBy { it.app }
        for (notification in withIcon.take(BAR_GLYPHS)) img(notification.glyph!!) { size(15.px); flexNone(); tint() }
        if (withIcon.size > BAR_GLYPHS) div { id("more-glyphs"); size(4.px); roundedFull(); bg(theme.palette.text); flexNone() }
    }
}

/** The bar's row: [start] at the left, the phone's signs at the right, neither in the cutout. */
private fun ParentElement.barSides(model: StatusBarModel, start: Div.() -> Unit) {
    val hole = model.cutout
    div {
        row(); itemsCenter(); gap(7.px); pl(BAR_SIDE.px); overflowHidden(); minW(0.px)
        if (hole != null) { w(hole.left.px); flexNone() } else flex1()
        start()
    }
    if (hole != null) div { w((hole.right - hole.left).px); flexNone() }
    div {
        row(); itemsCenter(); justifyEnd(); gap(6.px); pr(BAR_SIDE.px); flex1(); minW(0.px)
        signs(model.status)
    }
}

/** The phone's signs, from the quietest to the battery. */
private fun ParentElement.signs(status: BarStatus) {
    val ink = theme.palette.text
    if (status.doNotDisturb) icon(SettingsIcons.DoNotDisturb) { size(14.px); stroke(2.2f); color(ink) }
    if (status.muted) icon(SettingsIcons.Vibration) { size(14.px); stroke(2.2f); color(ink) }
    if (status.airplane) icon(SettingsIcons.Airplane) { size(14.px); color(ink) }
    status.wifi?.let { wifi(it) }
    if (!status.airplane) status.mobile?.let { mobile(it, if (status.wifi == null) status.mobileKind else null) }
    status.battery?.let { battery(it, status.charging) }
}

/** The arcs of the Wi-Fi's strength, the ones it does not reach faint. */
private fun ParentElement.wifi(level: Int) = div {
    size(16.px); relative(); flexNone()
    label("Wi-Fi, $level of 4")
    val ink = theme.palette.text
    WIFI_PARTS.forEachIndexed { i, part ->
        icon(part) { absolute(); inset(0.px); size(16.px); stroke(2.6f); color(if (level > i) ink else ink.withAlpha(0.28f)) }
    }
}

/** The mobile network as four steps, each a small drop. */
private fun ParentElement.mobile(level: Int, kind: String?) = div {
    row(); itemsEnd(); gap(1.5f.px); h(12.px); flexNone()
    label("Mobile network, $level of 4")
    val ink = theme.palette.text
    if (kind != null) text(kind) { size(10.px); weight(FontWeight.Medium); mr(2.px) }
    for (step in 1..4) div {
        w(3.px); h((3f + step * 2f).px); rounded(1.5f.px, 0.px, 1.5f.px, 1.5f.px); flexNone()
        bg(if (level >= step) ink else ink.withAlpha(0.28f))
    }
}

/** The battery as a drop that fills, with its charge written in it. */
private fun ParentElement.battery(charge: Int, charging: Boolean) = div {
    val palette = theme.palette
    id("battery")
    relative(); row(); center(); w(30.px); h(15.px); flexNone(); overflowHidden()
    rounded(6.px, 2.px, 6.px, 6.px); bg(palette.text.withAlpha(0.14f))
    label(if (charging) "Battery $charge percent, charging" else "Battery $charge percent")
    div {
        absolute(); left(0.px); top(0.px); bottom(0.px); w((charge.coerceIn(0, 100) * 0.3f).px)
        bg(
            when {
                charging -> palette.accent.withAlpha(0.55f)
                charge <= LOW_BATTERY -> palette.danger.withAlpha(0.6f)
                else -> palette.text.withAlpha(0.22f)
            },
        )
    }
    text(charge.toString()) { size(10.5f.px); weight(FontWeight.Medium) }
}

private const val LOW_BATTERY = 15

// From the dot up, so that a part's place in the list is the strength it takes.
private val WIFI_PARTS = listOf(
    "M11.5 19.5a.5.5 0 1 0 1 0 .5.5 0 1 0-1 0z",
    "M8.5 16a5 5 0 0 1 7 0",
    "M5.5 12.5a9.5 9.5 0 0 1 13 0",
    "M2.5 9a14 14 0 0 1 19 0",
)

/**
 * The panel under the bar: the time, a few quick settings, and the notifications, which a swipe
 * to the side takes away. It unrolls from the top edge under the finger; a finger that moves up
 * where nothing scrolls, the handle at the bottom, or back closes it.
 */
class ShadePanelView(val model: StatusBarModel, private val themes: Themes = kpuiThemes()) : View() {
    private val content = Content()

    // The press in progress. The rows only say which notifications it started on; what it becomes
    // is decided here, where it arrives last.
    private var downX = 0f
    private var downY = 0f
    private var width = 0f
    private var pressed: NoteStack? = null
    private var gesture = Gesture.None

    // A finger that dragged and lifts over the button it started on did not tap it.
    private var dragged = false

    private enum class Gesture { None, Close, Swipe, Ignored }

    override fun render(): Element = themed(themes) {
        id("shade")
        // Filling whatever holds it: a window of its own on a phone, a box in a preview.
        absolute(); inset(0.px); overflowHidden()
        val height = model.screenHeight
        width = windowSize().width
        textColor(theme.palette.text)
        onBack { model.close() }
        onKey("escape") { model.close() }
        onMouseDown { event -> begin(event) }
        onMouseMove { event -> if (event.isDragging) move(event) }
        onMouseUp { event -> end(event.velocityX, event.velocityY) }
        onPressCancel { cancel() }
        val target = if (model.pull >= 0f) model.pull else if (model.open) 1f else 0f
        val held = model.pull >= 0f
        // What is below the panel's edge: dimmed, as under a sheet.
        div {
            id("shade-scrim")
            absolute(); inset(0.px)
            animate(target, StatusBarModel.SPRING, held, model.speed, from = 0f) { t -> bg(Color.Black.withAlpha(0.45f * t)) }
        }
        // A blind: the box slides down and what is in it slides up by as much, so that the
        // content stands still while the edge passes over it. Nothing is laid out again.
        div {
            id("shade-blind")
            absolute(); inset(0.px); overflowHidden(); drop(28f)
            animate(target, StatusBarModel.SPRING, held, model.speed, from = 0f) { t -> translate(0.px, (-(1f - t) * height).px) }
            div {
                absolute(); inset(0.px); col(); bg(theme.palette.window)
                animate(target, StatusBarModel.SPRING, held, model.speed, from = 0f) { t -> translate(0.px, ((1f - t) * height).px) }
                child(content)
            }
        }
    }

    private fun begin(event: MouseEvent) {
        downX = event.position.x
        downY = event.position.y
        gesture = Gesture.None
        dragged = false
    }

    private fun move(event: MouseEvent) {
        val dx = event.position.x - downX
        val dy = event.position.y - downY
        if (gesture == Gesture.None) {
            if (hypot(dx, dy) <= SLOP) return
            dragged = true
            gesture = when {
                abs(dx) > abs(dy) -> if (pressed?.clearable == true) Gesture.Swipe else Gesture.Ignored
                dy < 0f -> Gesture.Close
                else -> Gesture.Ignored
            }
            // From here on it is this gesture, even where the list below could scroll.
            if (gesture != Gesture.Ignored) event.window.holdPress()
        }
        when (gesture) {
            Gesture.Close -> model.pullBy(dy)
            Gesture.Swipe -> { content.swiped = pressed?.key; content.swipe = dx }
            else -> {}
        }
    }

    private fun end(velocityX: Float, velocityY: Float) {
        when (gesture) {
            Gesture.Close -> model.release(velocityY)
            Gesture.Swipe -> {
                val far = abs(content.swipe) > width * SWIPE_AWAY || abs(velocityX) > SWIPE_FLING
                if (far) pressed?.let { model.dismiss(it) }
                content.swipeSpeed = velocityX
                content.swiped = null
                content.swipe = 0f
            }
            else -> {}
        }
        forget()
    }

    private fun cancel() {
        if (gesture == Gesture.Close) model.cancelPull()
        content.swiped = null
        content.swipe = 0f
        // A scroll took the finger: what it started on was not tapped.
        forget()
    }

    private fun forget() {
        gesture = Gesture.None
        pressed = null
    }

    /** What the panel shows, a view of its own: a finger pulling the panel moves it unrendered. */
    private inner class Content : View() {
        private val player = MediaCard(model) { dragged }

        /** The card under a sideways finger, by its stack's key, and how far it is. */
        var swiped: String? by state(null)
        var swipe: Float by state(0f)

        // How fast the finger let go of the card, in pixels a second.
        var swipeSpeed: Float by state(0f)

        override fun render(): Element = div {
            id("shade-content")
            col(); flex1(); minH(0.px)
            // The same signs where the bar has them, so that they stand still as the panel
            // comes over the bar; the date takes the clock's place, which grows below.
            div {
                row(); h(model.barHeight.px); flexNone()
                barSides(model) { text(model.status.date) { size(13.px); color(theme.palette.textMuted); ellipsis() } }
            }
            div {
                id("shade-list")
                col(); flex1(); minH(0.px); itemsCenter(); overflowYScroll()
                div {
                    col(); gap(12.px); w(100.percent); maxW(PANEL_WIDTH.px); px(16.px); pt(8.px); pb(12.px); flexNone()
                    head()
                    brightness()
                    tiles()
                    if (model.media != null) child(player)
                    notifications()
                }
            }
            handle()
        }

        private fun ParentElement.head() = div {
            row(); itemsCenter(); gap(8.px); flexNone()
            text(model.status.time) { size(44.px); weight(FontWeight.Light); flex1() }
            round("system-panel", "Android's own panel", SettingsIcons.Tiles) { model.openSystemPanel() }
            round("shade-settings", "Settings", SettingsIcons.Sliders) { model.openSettings() }
        }

        private fun ParentElement.round(key: String, name: String, glyph: String, tap: () -> Unit) = div {
            id(key); label(name)
            size(44.px); row(); center(); flexNone(); drop(theme.palette.surface, 16f); cursorPointer()
            active { opacity(0.6f) }
            onClick { if (!dragged) tap() }
            icon(glyph) { size(20.px); stroke(1.8f); color(theme.palette.text) }
        }

        private fun ParentElement.brightness() {
            val level = model.settings.brightness ?: return
            div {
                row(); itemsCenter(); gap(12.px); h(48.px); px(16.px); drop(theme.palette.surface, 18f); flexNone()
                icon(SettingsIcons.Brightness) { size(20.px); stroke(1.8f); color(theme.palette.textMuted); flexNone() }
                slider(level.toFloat(), 0f..100f, step = 1f, style = { id("brightness"); flex1(); label("Brightness") }) {
                    model.setBrightness(it.toInt())
                }
            }
        }

        private fun ParentElement.tiles() = div {
            id("tiles")
            col(); gap(8.px); flexNone()
            for (pair in QuickTile.entries.chunked(2)) div {
                row(); gap(8.px); flexNone()
                for (tile in pair) tile(tile)
            }
        }

        private fun ParentElement.tile(tile: QuickTile) = div {
            val palette = theme.palette
            val on = model.isOn(tile)
            val ink = if (on) palette.onAccent else palette.text
            id("tile-${tile.name}")
            label("${tile.title}, ${model.detail(tile)}")
            if (model.leaves(tile)) role(Role.Button) else { role(Role.Switch); checked(on) }
            flex1(); minW(0.px); row(); itemsCenter(); gap(12.px); h(60.px); px(14.px); cursorPointer()
            drop(if (on) palette.accent else palette.surface, 18f)
            active { opacity(0.7f) }
            onClick { if (!dragged) model.tap(tile) }
            icon(iconOf(tile)) { size(20.px); stroke(1.8f); color(ink); flexNone() }
            div {
                col(); flex1(); minW(0.px)
                text(tile.title) { size(14.px); weight(FontWeight.Medium); color(ink); ellipsis() }
                text(model.detail(tile)) { size(12.px); color(if (on) ink else palette.textMuted); ellipsis() }
            }
            // It leaves for the system's page, and says so before it does.
            if (model.leaves(tile)) icon(SettingsIcons.Chevron) { size(14.px); stroke(2f); color(ink); opacity(0.7f); flexNone() }
        }

        private fun ParentElement.notifications() {
            val palette = theme.palette
            if (!model.notificationAccess) {
                div {
                    id("allow-shade")
                    p(16.px); drop(palette.surface, 18f); cursorPointer(); flexNone(); active { opacity(0.7f) }
                    onClick { if (!dragged) model.requestNotificationAccess() }
                    text("kpui may not read your notifications yet. Allow it…") { size(14.px) }
                }
                return
            }
            val all = model.listed
            div {
                row(); itemsCenter(); h(36.px); mt(4.px); flexNone()
                text(if (all.isEmpty()) "No notifications" else "Notifications") { size(14.px); color(palette.textMuted); flex1() }
                if (all.any { it.clearable }) div {
                    id("clear-all")
                    h(36.px); px(14.px); row(); itemsCenter(); drop(palette.surface, 14f); cursorPointer(); active { opacity(0.6f) }
                    onClick { if (!dragged) model.clearAll() }
                    text("Clear all") { size(13.px) }
                }
            }
            for (stack in model.stacks) {
                when {
                    stack.notes.size == 1 -> note(stack.notes[0])
                    stack.key in model.unfolded -> unfolded(stack)
                    else -> folded(stack)
                }
            }
        }

        /** Several of a kind as one card: who they are from and how each begins. */
        private fun ParentElement.folded(stack: NoteStack) = div {
            val palette = theme.palette
            val first = stack.notes[0]
            id("stack-${stack.key}")
            role(Role.Button); label("${first.app}, ${stack.notes.size} notifications")
            row(); gap(12.px); p(14.px); drop(palette.surface, 18f); flexNone(); cursorPointer()
            slides(stack.key)
            onMouseDown { event -> pressed = stack; event.propagate() }
            onClick { if (!dragged) model.unfold(stack) }
            disc(first)
            div {
                col(); gap(3.px); flex1(); minW(0.px)
                text(listOf(first.app, stack.notes.size.toString(), first.age).filter { it.isNotEmpty() }.joinToString(" · ")) {
                    size(12.px); color(palette.textMuted); ellipsis()
                }
                for (note in stack.notes.take(FOLDED_LINES)) div {
                    row(); gap(8.px); minW(0.px)
                    if (note.title.isNotEmpty()) text(note.title) { size(14.px); weight(FontWeight.Medium); maxW(FOLDED_NAME.px); flexNone(); ellipsis() }
                    text(note.text) { size(14.px); color(palette.textMuted); flex1(); minW(0.px); ellipsis() }
                }
                val more = stack.notes.size - FOLDED_LINES
                if (more > 0) text("+ $more more") { size(12.px); color(palette.textMuted) }
            }
            icon(CHEVRON_DOWN) { size(16.px); stroke(2f); color(palette.textMuted); flexNone(); mt(8.px) }
        }

        /** The same group, each of it a card of its own, under a line that folds it again. */
        private fun ParentElement.unfolded(stack: NoteStack) = div {
            val palette = theme.palette
            id("unfolded-${stack.key}")
            col(); gap(12.px); flexNone()
            animate(1f, UNFOLD_MILLIS, Easing.EaseOut, from = 0f) { t -> opacity(t) }
            div {
                row(); itemsCenter(); h(32.px); pl(4.px); flexNone()
                text("${stack.notes[0].app} · ${stack.notes.size}") { size(13.px); color(palette.textMuted); flex1(); ellipsis() }
                div {
                    id("fold-${stack.key}")
                    role(Role.Button)
                    h(32.px); px(12.px); row(); itemsCenter(); gap(4.px); drop(palette.surface, 12f); cursorPointer(); active { opacity(0.6f) }
                    onClick { if (!dragged) model.fold(stack) }
                    text("Show less") { size(13.px) }
                    icon(CHEVRON_UP) { size(14.px); stroke(2f); color(palette.text) }
                }
            }
            for (notification in stack.notes) note(notification)
        }

        /** A card follows the finger that swipes it, and fades as it goes. */
        private fun Div.slides(key: String) {
            val moved = swiped == key
            animate(if (moved) swipe else 0f, CARD_SPRING, held = moved, velocity = swipeSpeed) { x ->
                translate(x.px, 0.px)
                if (x != 0f) opacity((1f - abs(x) / width.coerceAtLeast(1f)).coerceIn(0f, 1f))
            }
        }

        /** Whose notification it is: the app's small icon on a disc. */
        private fun ParentElement.disc(notification: BarNotification) = div {
            val palette = theme.palette
            size(32.px); roundedFull(); row(); center(); flexNone(); bg(palette.text.withAlpha(0.08f))
            val glyph = notification.glyph
            if (glyph != null) img(glyph) { size(18.px); tint() }
            else icon(SettingsIcons.Bell) { size(18.px); stroke(1.8f); color(palette.text) }
        }

        private fun ParentElement.note(notification: BarNotification) = div {
            val palette = theme.palette
            id("note-${notification.key}")
            col(); gap(10.px); p(14.px); drop(palette.surface, 18f); flexNone(); cursorPointer()
            slides(notification.key)
            onMouseDown { event -> pressed = NoteStack(notification.key, listOf(notification)); event.propagate() }
            onClick { if (!dragged) model.open(notification) }
            div {
                row(); gap(12.px)
                disc(notification)
                div {
                    col(); gap(2.px); flex1(); minW(0.px)
                    text(listOf(notification.app, notification.age).filter { it.isNotEmpty() }.joinToString(" · ")) {
                        size(12.px); color(palette.textMuted); ellipsis()
                    }
                    if (notification.title.isNotEmpty()) text(notification.title) { size(15.px); weight(FontWeight.Medium); ellipsis() }
                    if (notification.text.isNotEmpty()) text(notification.text) { size(14.px); color(palette.textMuted); maxLines(3) }
                }
                notification.picture?.let { img(it) { size(40.px); drop(12f); flexNone() } }
            }
            if (notification.actions.isNotEmpty()) div {
                row(); gap(8.px); pl(44.px)
                // A player's buttons are pictures, as its app drew them: five words do not fit
                // side by side, and "Previous" cut off says nothing.
                val pictures = notification.hasPictureButtons
                notification.actions.take(if (pictures) MOST_PICTURES else MOST_ACTIONS).forEachIndexed { i, name ->
                    div {
                        id("act-$i")
                        role(Role.Button); label(name)
                        active { opacity(0.6f) }
                        onClick { if (!dragged) model.act(notification, i) }
                        if (pictures) {
                            size(40.px); row(); center(); flexNone(); roundedFull(); bg(palette.text.withAlpha(0.08f))
                            img(notification.actionGlyphs[i]!!) { size(20.px); tint() }
                        } else {
                            h(36.px); px(12.px); row(); itemsCenter(); minW(0.px); drop(palette.accent.withAlpha(0.14f), 12f)
                            text(name) { size(13.px); color(palette.accent); ellipsis() }
                        }
                    }
                }
            }
        }

        private fun ParentElement.handle() = div {
            id("shade-handle"); label("Close")
            row(); center(); flexNone(); h((36f + model.bottomInset).px); pb(model.bottomInset.px)
            cursorPointer()
            onClick { if (!dragged) model.close() }
            div { w(36.px); h(4.px); roundedFull(); bg(theme.palette.borderStrong) }
        }
    }

    private fun iconOf(tile: QuickTile): String = when (tile) {
        QuickTile.Wifi -> SettingsIcons.Wifi
        QuickTile.Bluetooth -> SettingsIcons.Bluetooth
        QuickTile.Torch -> TORCH
        QuickTile.Quiet -> SettingsIcons.DoNotDisturb
        QuickTile.Sound -> if (model.isOn(tile)) AppIcons.Volume else SettingsIcons.Vibration
        QuickTile.Rotate -> ROTATE
    }

    private companion object {
        const val MOST_ACTIONS = 3

        /** A player has up to five: Android's own panel shows as many. */
        const val MOST_PICTURES = 5

        /** How many of a folded group are named; the rest are a number. */
        const val FOLDED_LINES = 3

        /** The widest a sender's name gets in a folded group, so that what was written shows too. */
        const val FOLDED_NAME = 120f
        const val UNFOLD_MILLIS = 180
        const val CHEVRON_DOWN = "M5 9l7 7 7-7"
        const val CHEVRON_UP = "M5 15l7-7 7 7"
        const val TORCH = "M7 3h10v3l-2.5 4v11h-5V10L7 6zM7 6h10M12 13v2"
        const val ROTATE = "M4 12a8 8 0 0 1 13.7-5.6L20 8.5M20 4v4.5h-4.5M20 12a8 8 0 0 1-13.7 5.6L4 15.5M4 20v-4.5h4.5"
    }
}
