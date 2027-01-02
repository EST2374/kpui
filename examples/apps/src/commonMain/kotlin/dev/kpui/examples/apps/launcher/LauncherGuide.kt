package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.drop
import kotlin.math.min
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** What the launcher's guide explains, in order; each step is one card over the home screen. */
enum class GuideStep {
    /** What this is. */
    Welcome,

    /** The app drawer, up and down. */
    AllApps,

    /** The menu of an app, and dragging it. */
    AppMenu,

    /** The edit mode. */
    EditMode,

    /** The gestures that need no trying: the notifications, the clock, folders. */
    More,

    /** Which app does what: kpui's or the ones the phone had ([AppChoices]). */
    Apps,

    /** What only the user can turn on: the home role and the badges. */
    Finish,
}

/**
 * The guide of the launcher's first start (LAUNCHER-ROADMAP.md, H14). It lies over the real
 * home screen and leaves it usable: a step about a gesture moves on by itself once the user has
 * made it and come back, "Next" skips the trying, and "Skip" ends the guide on any step.
 *
 * [changed] is called when it starts or ends, for the launcher to save whether it is still due.
 */
class LauncherGuide internal constructor(
    due: Boolean,
    private val hasChoices: () -> Boolean = { false },
    private val changed: () -> Unit,
) : Entity() {
    /** The steps of this phone's guide: without kpui's apps there is nothing to choose between. */
    val steps: List<GuideStep> get() = GuideStep.entries.filter { it != GuideStep.Apps || hasChoices() }

    /** The step whose card is shown, `null` while there is no guide. */
    var step by state(if (due) GuideStep.Welcome else null)
        private set

    /** Whether the user is in the middle of what the step is about: the drawer, a menu, the edit mode. */
    var trying by state(false)
        private set

    /** Whether the guide is over and only its card is still on its way out. */
    var leaving by state(false)
        private set

    /** Whether the guide still has to be gone through: what the launcher saves. */
    val due: Boolean get() = step != null && !leaving

    private var leaveJob: Job? = null

    /** Shows the guide from its first step, from the settings. */
    fun start() {
        leaveJob?.cancel()
        leaving = false
        trying = false
        step = GuideStep.Welcome
        changed()
    }

    /** Goes to the next step, or ends the guide after the last. */
    fun next() {
        val now = step ?: return
        trying = false
        val following = steps.getOrNull(steps.indexOf(now) + 1)
        if (following == null) finish() else step = following
    }

    /** Goes back a step; `false` on the first one and without a guide, where Back means something else. */
    fun back(): Boolean {
        val now = step ?: return false
        val at = steps.indexOf(now)
        if (leaving || at <= 0) return false
        trying = false
        step = steps[at - 1]
        return true
    }

    /** Ends the guide, by "Done" or by "Skip": either way it does not come back by itself. */
    fun finish() {
        if (!due) return
        leaving = true
        changed()
        leaveJob?.cancel()
        leaveJob = launch {
            delay(FADE_MILLIS.toLong())
            step = null
            leaving = false
        }
    }

    /** Told what is open on the launcher, after every change of it: doing what a step explains moves on. */
    internal fun look(drawerOpen: Boolean, appHeld: Boolean, editing: Boolean, choosing: Boolean) {
        if (!due) return
        val doing = when (step) {
            GuideStep.AllApps -> drawerOpen
            GuideStep.AppMenu -> appHeld
            GuideStep.EditMode -> editing
            GuideStep.Apps -> choosing
            else -> return
        }
        if (doing) trying = true else if (trying) next()
    }

    internal companion object {
        /** How long the card takes to come or go. */
        const val FADE_MILLIS = 220
    }
}

/** How wide the guide's card gets at most, on a tablet or a phone on its side. */
private const val CARD_WIDTH = 420f

/** How long a gesture's picture takes to show it once, and how often it does before it rests. */
private const val GESTURE_MILLIS = 1800
private const val GESTURE_TIMES = 4

/**
 * The guide's card, [bottom] above the window's lower edge. It fades out while [visible] is
 * false, for what the user opened to have the screen to itself. [asControl] marks it as something
 * that is no free place of the home screen.
 */
internal fun ParentElement.guideCard(model: LauncherModel, visible: Boolean, bottom: Float, asControl: Div.() -> Unit) = div {
    val guide = model.guide
    val step = guide.step ?: GuideStep.Welcome
    id("guide")
    // The full width, to centre the card in; it takes no touches beside the card.
    absolute(); left(0.px); right(0.px); bottom(bottom.px); row(); justifyCenter(); px(16.px)
    animate(if (visible && guide.due) 1f else 0f, LauncherGuide.FADE_MILLIS, Easing.EaseOut, from = 0f) { t ->
        // Fully transparent it is hidden, and takes no taps.
        if (t <= 0f) hidden() else opacity(t)
        translate(0.px, ((1f - t) * 16f).px)
    }
    div {
        id("guide-card")
        flex1(); maxW(CARD_WIDTH.px); minW(0.px); col(); gap(14.px); p(18.px); drop(LauncherShape.Panel)
        bg(LauncherColors.Sheet); textColor(LauncherColors.OnSheet)
        shadow(Color.Black.withAlpha(0.45f), 24.px)
        asControl()
        val drawerOpen = step == GuideStep.AllApps && guide.trying
        div {
            row(); gap(16.px); itemsCenter()
            gesturePicture(step, drawerOpen)
            div {
                flex1(); minW(0.px); col(); gap(6.px)
                text(titleOf(step, drawerOpen)) { size(18.px); weight(FontWeight.Medium) }
                text(textOf(step, drawerOpen, model)) { size(14.px); lineHeight(1.4f); color(LauncherColors.OnSheet.withAlpha(0.78f)) }
            }
        }
        if (step == GuideStep.Finish) offers(model)
        if (step == GuideStep.Apps) offer("guide-apps", "Which app does what", "Choose…") { model.showChoices() }
        div {
            row(); itemsCenter(); gap(8.px)
            dots(step, guide.steps)
            spacer()
            if (step != GuideStep.Finish) guideButton("guide-skip", "Skip", primary = false) { guide.finish() }
            guideButton("guide-next", if (step == GuideStep.Finish) "Done" else if (step == GuideStep.Welcome) "Show me" else "Next", primary = true) { guide.next() }
        }
    }
}

private fun titleOf(step: GuideStep, drawerOpen: Boolean): String = when (step) {
    GuideStep.Welcome -> "Your new home screen"
    GuideStep.AllApps -> if (drawerOpen) "All your apps" else "Swipe up for all apps"
    GuideStep.AppMenu -> "Hold an app"
    GuideStep.EditMode -> "Hold a free place"
    GuideStep.More -> "Good to know"
    GuideStep.Apps -> "Your apps or kpui's"
    GuideStep.Finish -> "Make it yours"
}

private fun textOf(step: GuideStep, drawerOpen: Boolean, model: LauncherModel): String = when (step) {
    GuideStep.Welcome -> "A minute to see how it works. Try each gesture right away, on this screen."
    GuideStep.AllApps ->
        if (drawerOpen) "Type to search them. Swipe down to come back." else "Start anywhere on the home screen."
    GuideStep.AppMenu -> "Its menu opens. Keep holding and move it to put it elsewhere, onto another app for a folder."
    GuideStep.EditMode -> "There you add widgets and pages, change the wallpaper and find the settings."
    GuideStep.More -> "Swipe down for your notifications. Tap the time for the clock, the date for the calendar."
    GuideStep.Apps -> "Keep the clock, the phone and the rest as you have them, or let kpui take over, one by one."
    GuideStep.Finish -> when {
        model.isHomeApp && (model.notificationAccess || !model.settings.badges) -> "All is set. The settings show this guide again."
        else -> "Both can wait. The settings show this guide again."
    }
}

/** What only the user can allow, each until it is. */
private fun ParentElement.offers(model: LauncherModel) {
    if (!model.isHomeApp) offer("guide-home", "Open it with the home button", "Choose…") { model.requestHomeApp() }
    if (model.settings.badges && !model.notificationAccess) {
        offer("guide-badges", "Show on the icons what is new", "Allow…") { model.requestNotificationAccess() }
    }
}

private fun ParentElement.offer(key: String, label: String, action: String, act: () -> Unit) = div {
    id(key)
    row(); itemsCenter(); gap(10.px); p(12.px, 14.px); minH(48.px); drop(LauncherShape.Card); cursorPointer(); flexNone()
    bg(LauncherColors.Accent.withAlpha(0.18f)); active { opacity(0.6f) }
    onClick { act() }
    text(label) { size(14.px); flex1() }
    text(action) { size(14.px); color(LauncherColors.Accent); weight(FontWeight.Medium) }
}

private fun ParentElement.dots(step: GuideStep, steps: List<GuideStep>) = div {
    row(); itemsCenter(); gap(5.px)
    // One thing to a screen reader, not six.
    role(Role.Image); label("Step ${steps.indexOf(step) + 1} of ${steps.size}")
    for (each in steps) div {
        id("guide-dot-${each.ordinal}"); h(6.px); roundedFull()
        bg(LauncherColors.OnSheet.withAlpha(if (each == step) 0.95f else 0.3f))
        animate(if (each == step) 1f else 0f, 200, Easing.EaseOut) { t -> w((6f + 12f * t).px) }
    }
}

private fun ParentElement.guideButton(key: String, label: String, primary: Boolean, act: () -> Unit) = div {
    id(key)
    row(); center(); h(44.px); px(if (primary) 20.px else 14.px); roundedFull(); cursorPointer(); flexNone()
    if (primary) bg(LauncherColors.Accent)
    active { opacity(0.6f) }
    onClick { act() }
    text(label) { size(14.px); weight(FontWeight.Medium); color(if (primary) LauncherColors.OnAccent else LauncherColors.OnSheet.withAlpha(0.85f)) }
}

/**
 * A small phone that shows the step's gesture: a finger's dot on its way up or down, or resting
 * while a ring grows about it. It plays a few times and then rests, so that a guide left open
 * does not keep the screen drawing.
 */
private fun ParentElement.gesturePicture(step: GuideStep, drawerOpen: Boolean) = div {
    // Keyed by what it shows, so that each picture plays from its start.
    id("guide-picture-${step.name}-$drawerOpen"); flexNone(); w(64.px); h(112.px)
    val moves = step != GuideStep.Welcome && step != GuideStep.Apps && step != GuideStep.Finish
    var phase = 0f
    if (moves) {
        animate(GESTURE_TIMES.toFloat(), GESTURE_MILLIS * GESTURE_TIMES, Easing.Linear, from = 0f) { t -> phase = if (t >= GESTURE_TIMES) 1f else t % 1f }
    }
    canvas({ w(64.px); h(112.px) }) {
        quad(Rect(0f, 0f, width, height), LauncherColors.Badge, radius = 13f, borderWidth = 1.5f, borderColor = Color.White.withAlpha(0.35f))
        val full = step == GuideStep.AllApps && drawerOpen
        val held = step == GuideStep.AppMenu
        // The clock, and the apps as the home screen has them: the drawer's grid has more.
        if (!full) quad(Rect(10f, 12f, 26f, 6f), Color.White.withAlpha(if (step == GuideStep.More) 0.9f else 0.5f), radius = 3f)
        val firstRow = if (full) 0 else 3
        for (row in firstRow until 6) for (col in 0 until 3) {
            if (!full && row in 4..4) continue
            val lit = held && row == 3 && col == 1
            quad(
                Rect(10f + col * 16f, 12f + row * 15.5f, 11f, 11f),
                if (lit) LauncherColors.Accent else Color.White.withAlpha(if (row == 5 && !full) 0.45f else 0.28f), radius = 3.5f,
            )
        }
        if (!moves) return@canvas
        val ink = LauncherColors.Accent
        when {
            // Up into the drawer, down out of it, down for the notifications.
            step == GuideStep.AllApps || step == GuideStep.More -> {
                val up = step == GuideStep.AllApps && !drawerOpen
                // It waits a moment before the first move and after the last.
                val t = Easing.EaseInOut.transform(((phase - 0.15f) / 0.55f).coerceIn(0f, 1f))
                val from = if (up) height - 26f else 34f
                val to = if (up) 34f else height - 26f
                val y = from + (to - from) * t
                val fade = min(1f, (1f - phase) / 0.2f).coerceAtLeast(if (phase >= 1f) 1f else 0f)
                val top = min(from, y)
                quad(Rect(width / 2f - 3f, top, 6f, kotlin.math.abs(y - from)), ink.withAlpha(0.35f * fade), radius = 3f)
                dot(width / 2f, y, 8f, ink.withAlpha(fade))
            }
            else -> {
                val x = 10f + 16f + 5.5f
                val y = if (held) 12f + 3 * 15.5f + 5.5f else 39f
                val t = (phase / 0.7f).coerceIn(0f, 1f)
                val ring = 9f + 9f * t
                quad(
                    Rect(x - ring, y - ring, 2f * ring, 2f * ring), null, radius = ring,
                    borderWidth = 2f, borderColor = ink.withAlpha(0.2f + 0.7f * t),
                )
                dot(x, y, 7f, ink)
            }
        }
    }
}

private fun PaintScope.dot(x: Float, y: Float, radius: Float, color: Color) =
    quad(Rect(x - radius, y - radius, 2f * radius, 2f * radius), color, radius = radius)
