package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.cover
import dev.kpui.examples.apps.drop

/**
 * An app asks to put one of its shortcuts on the home screen, as Chrome's "Add to home screen"
 * does: [shortcut] is what would be pinned (its id is not yet known to the catalog), [appLabel]
 * the name of the app that asks.
 */
data class PinRequest(val shortcut: LauncherApp, val appLabel: String)

/**
 * Asks the user whether [request]'s shortcut goes on the home screen: a card over a dimmed screen
 * with the shortcut's icon, its name and the app it comes from. [onAnswer] is called once, with
 * `true` for "Add"; a tap beside the card or back says no. Where it lands is the launcher's
 * business ([LauncherModel.refreshPins]): the first free cell, as Android's launchers do.
 */
class PinRequestView(
    private val request: PinRequest,
    private val onAnswer: (Boolean) -> Unit,
) : View() {
    private var answered = false
    private val themes = launcherThemes()

    private fun answer(add: Boolean) {
        if (answered) return
        answered = true
        onAnswer(add)
    }

    override fun render(): Element = surface(themes) {
        id("pin-request")
        bg(Color.Transparent)
        reportContentBehindBars(dark = true, color = Color.Transparent)
        flex1(); col(); itemsCenter(); justifyCenter(); p(24.px)
        onBack { answer(false) }
        div {
            id("pin-scrim")
            absolute(); top(0.px); left(0.px); right(0.px); bottom(0.px)
            bg(Color.Black.withAlpha(0.45f))
            animate(1f, 160, Easing.EaseOut, from = 0f) { t -> opacity(t) }
            onClick { answer(false) }
        }
        div {
            id("pin-card"); modal()
            col(); gap(18.px); p(22.px); w(Fraction(1f)); maxW(340.px)
            drop(LauncherShape.Panel); bg(LauncherColors.Sheet); textColor(Color.White)
            shadow(Color.Black.withAlpha(0.5f), 24.px)
            onClick {}
            role(Role.Dialog)
            text("Add to home screen?") { size(18.px); weight(FontWeight.Medium) }
            div {
                row(); itemsCenter(); gap(14.px)
                val shortcut = request.shortcut
                val icon = shortcut.icon
                if (icon != null) {
                    img(icon) { size(48.px); flexNone() }
                } else {
                    cover(shortcut.label, shortcut.hue, shortcut.hue + 40f, 48.px, radius = 14.px)
                }
                div {
                    col(); gap(2.px); flex1(); minW(0.px)
                    text(shortcut.label) { size(16.px); ellipsis() }
                    text("From ${request.appLabel}") { size(13.px); color(Color.White.withAlpha(0.7f)); ellipsis() }
                }
            }
            div {
                row(); gap(8.px); justifyEnd()
                dialogButton("pin-cancel", "Cancel", primary = false) { answer(false) }
                dialogButton("pin-add", "Add", primary = true) { answer(true) }
            }
        }
    }
}

/** A button of the launcher's dialogs: [primary] for the answer that goes ahead. */
internal fun ParentElement.dialogButton(key: String, label: String, primary: Boolean, action: () -> Unit) = div {
    id(key)
    px(18.px); py(10.px); roundedFull(); cursorPointer()
    bg(if (primary) LauncherColors.Accent else LauncherColors.OnSheet.withAlpha(0.12f))
    active { opacity(0.6f) }
    onClick { action() }
    text(label) { size(15.px); weight(FontWeight.Medium); color(if (primary) LauncherColors.OnAccent else LauncherColors.OnSheet) }
}
