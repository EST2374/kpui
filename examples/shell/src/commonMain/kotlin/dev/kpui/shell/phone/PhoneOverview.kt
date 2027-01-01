package dev.kpui.shell.phone

import dev.kpui.*
import dev.kpui.shell.*
import kotlinx.coroutines.delay

/**
 * The apps that run, side by side as cards with a picture of each, the one used last first. A
 * tap goes to one, a swipe up closes it, and a tap beside them leads back to the home screen.
 */
internal class OverviewView(private val phone: PhoneModel) : View() {
    /** The card under a finger that goes up or down, how far it is, and how fast the finger let go of it. */
    private var pulled by state<String?>(null)
    private var pull by state(0f)
    private var pullSpeed by state(0f)

    /** The cards on their way out. */
    private var leaving by state(emptySet<String>())

    override fun render(): Element = div {
        val palette = theme.palette
        val (width, height) = windowSize()
        id("overview"); sizeFull(); col(); bg(palette.window.withAlpha(0.7f)); pt((PHONE_BAR + 8).px); pb((PHONE_STRIP + 12).px)
        onBack { phone.overview.hide() }
        onClick { phone.overview.hide() }
        val windows = phone.cards
        if (windows.isEmpty()) {
            nothing(ShellIcons.Grid, "No apps are open")
            return@div
        }
        // A card has the shape an app has between the status bar and the strip.
        val shape = (height - PHONE_BAR - PHONE_STRIP) / width.coerceAtLeast(1f)
        val cardHeight = minOf(width * CARD * shape, height - PHONE_BAR - PHONE_STRIP - HEAD - FOOT).coerceAtLeast(80f)
        val card = cardHeight / shape
        div {
            id("overview-cards"); row(); itemsCenter(); flex1(); minH(0.px); overflowXScroll(); px(((width - card - GAP) / 2f).coerceAtLeast(0f).px)
            val twice = windows.groupBy { phone.appOf(it)?.name ?: it.app }.filterValues { it.size > 1 }.keys
            for (window in windows) {
                val goes = window.id in leaving
                div {
                    id("place-${window.id}"); flexNone(); row(); justifyCenter()
                    // The others close the gap.
                    animate(if (goes) 0f else 1f, LEAVE_MILLIS, Easing.EaseInOut) { t -> w(((card + GAP) * t).px) }
                    card(window, card, cardHeight, goes, twice)
                }
            }
        }
        div {
            row(); justifyCenter(); flexNone(); h((FOOT - 24f).px); itemsCenter()
            div {
                id("close-apps"); role(Role.Button); row(); center(); h(44.px); px(20.px); drop(16f); bg(palette.surface); active { opacity(0.6f) }
                text("Close all") { size(14.px) }
                onClick { windows.forEach(::leave) }
            }
        }
    }

    private fun ParentElement.card(window: OpenWindow, width: Float, height: Float, goes: Boolean, twice: Set<String>) = div {
        val palette = theme.palette
        val app = phone.appOf(window)
        val name = app?.name ?: window.app.ifEmpty { window.title }
        val away = -(height + HEAD + PHONE_BAR)
        id("card-${window.id}"); role(Role.Button); label(name); col(); w(width.px); flexNone()
        onClick { if (!goes) phone.show(window) }
        onDrag(DragAxis.Vertical) { drag ->
            if (goes) return@onDrag
            if (drag.phase != GesturePhase.End) {
                pulled = window.id
                // Down it gives a little only: there is nothing.
                pull = if (drag.movedY < 0f) drag.movedY else drag.movedY * 0.15f
                return@onDrag
            }
            pullSpeed = drag.velocityY
            pulled = null
            pull = 0f
            if (!drag.cancelled && (drag.movedY < -height * CLOSE_WAY || drag.velocityY < -CLOSE_FLING)) leave(window)
        }
        val held = pulled == window.id
        animate(if (held) pull else if (goes) away else 0f, CARD_SPRING, held, pullSpeed) { y ->
            translate(0.px, y.px)
            if (y < 0f) opacity(1f - y / away)
        }
        div {
            row(); itemsCenter(); gap(10.px); h(HEAD.px); flexNone(); pl(4.px)
            picture(phone.shell.system, app?.icon.orEmpty(), PictureKind.Kept, name, 28f)
            div {
                col(); flex1(); minW(0.px)
                text(name) { size(15.px); weight(FontWeight.Medium); ellipsis() }
                if (name in twice && window.title.isNotEmpty()) muted(window.title) { size(12.px); ellipsis() }
            }
            div {
                id("close-${window.id}"); role(Role.Button); label("Close $name"); size(40.px); row(); center(); flexNone(); active { opacity(0.6f) }
                icon(Icons.Close) { size(18.px); stroke(1.8f); color(palette.textMuted) }
                onClick { leave(window) }
            }
        }
        div {
            relative(); w(width.px); h(height.px); flexNone(); overflowHidden(); drop(26f); bg(palette.surface); border(1.px, palette.border)
            div { absolute(); inset(0.px); row(); center(); picture(phone.shell.system, app?.icon.orEmpty(), PictureKind.Kept, name, 64f) }
            phone.previews[window.id]?.let { image ->
                // Its top, where it is not as high as the card, as with a keyboard below it.
                img(image) {
                    absolute(); left(0.px); top(0.px); w(width.px); h((width * image.height / image.width).px); fit(ObjectFit.Fill)
                }
            }
        }
    }

    private fun leave(window: OpenWindow) {
        if (window.id in leaving) return
        leaving = leaving + window.id
        launch {
            delay(LEAVE_MILLIS.toLong())
            phone.close(window)
            leaving = leaving - window.id
        }
    }

    private companion object {
        /** How much of the screen's width a card takes, so that the next one looks out beside it. */
        const val CARD = 0.66f
        const val GAP = 16f

        /** The line with the app's name over a card, and what is below the cards. */
        const val HEAD = 48f
        const val FOOT = 80f

        /** How far up a slow swipe has to go to close, in parts of the card's height, and how fast a flick, in pixels a second. */
        const val CLOSE_WAY = 0.3f
        const val CLOSE_FLING = 600f
        const val LEAVE_MILLIS = 240
    }
}
