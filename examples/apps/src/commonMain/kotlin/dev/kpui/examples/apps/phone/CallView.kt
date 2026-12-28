package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.headColor
import dev.kpui.examples.apps.headGlow
import dev.kpui.examples.apps.heldSideways
import dev.kpui.examples.apps.pageColumn

/** The decline and hang-up red, the same in light and dark. */
private val hangUpRed = rgb(0xE5383B)

/** The answer green, as the dial pad's call button. */
private val answerGreen = rgb(0x1E9E50)

/** The call screen's background: dark in either theme, as phones show calls. */
private val callBackground = rgb(0x111827)

/**
 * The call screen (APPS-ROADMAP.md, T3): who it is, what the call does, and its buttons. A
 * ringing call offers answer and decline; a call that goes on offers mute, the keys for tones,
 * speaker and hold above the red button that ends it.
 */
class CallView(val model: CallModel, val themes: Themes = phoneThemes(ThemeMode.Dark)) : View() {
    override fun render(): Element = surface(themes) {
        id("call-screen"); bg(callBackground)
        if (heldSideways()) {
            // Who it is beside the buttons: under it they lay below the screen's end.
            row(); itemsCenter(); gap(24.px); p(12.px, 24.px)
            // On top of what the bars and the camera take, which is at the sides now.
            style.padding = style.padding + SystemAppearance.safeArea
            div {
                col(); flex1(); minW(0.px); itemsCenter()
                caller(portrait = 72f)
                // With the keys open, what ends the call or the keys is here, and they get the height.
                if (showsKeys) keysEnd()
            }
            div { col(); flex1(); minW(0.px); hFull(); justifyCenter(); buttons(sideways = true) }
        } else {
            col(); itemsCenter(); pt(72.px); pb(112.px); px(24.px); pageColumn(480f)
            caller(portrait = 96f)
            div { flex1() }
            buttons(sideways = false)
        }
    }

    private val showsKeys: Boolean get() = model.keypadOpen && model.phase != CallPhase.Ringing && model.phase != CallPhase.Ended

    /** Who it is, and what the call does. */
    private fun ParentElement.caller(portrait: Float) {
        val who = model.name ?: model.number.ifEmpty { "Unknown number" }
        div {
            relative()
            headGlow(headColor(null, hueOf(who)), size = portrait, middle = portrait / 2f)
            avatar(who, hueOf(who), portrait.px)
        }
        text(who) { pt((portrait / 4f).px); size(30.px); color(Color.White); textCenter(); ellipsis() }
        if (model.name != null && model.number.isNotEmpty()) {
            text(model.number) { pt(6.px); size(16.px); color(muted) }
        }
        text(model.status) { pt(10.px); size(16.px); color(muted); tabularNums() }
        if (model.others > 0) {
            text(if (model.others == 1) "1 other call" else "${model.others} other calls") {
                pt(6.px); size(13.px); color(muted)
            }
        }
    }

    private fun ParentElement.buttons(sideways: Boolean) {
        when {
            model.phase == CallPhase.Ringing -> ringingButtons()
            model.phase == CallPhase.Ended -> {}
            showsKeys -> toneKeys(sideways)
            else -> callButtons()
        }
    }

    private val muted = Color.White.withAlpha(0.65f)

    private fun hueOf(text: String): Float = (text.hashCode().mod(360)).toFloat()

    private fun ParentElement.ringingButtons() = div {
        row(); wFull(); justifyBetween(); px(24.px)
        roundButton("call-decline", AppIcons.HangUp, "Decline", hangUpRed) { model.decline() }
        roundButton("call-answer", AppIcons.Call, "Answer", answerGreen) { model.answer() }
    }

    private fun ParentElement.callButtons() = div {
        col(); itemsCenter(); gap(36.px); wFull()
        div {
            row(); wFull(); justifyBetween()
            toggle("call-mute", if (model.muted) AppIcons.MicOff else AppIcons.Mic, "Mute", model.muted) { model.toggleMute() }
            toggle("call-keypad", AppIcons.Keypad, "Keypad", false, filled = true) { model.keypadOpen = true }
            toggle("call-speaker", AppIcons.Volume, "Speaker", model.speaker) { model.toggleSpeaker() }
            toggle("call-hold", AppIcons.Pause, "Hold", model.phase == CallPhase.Holding, filled = true) { model.toggleHold() }
        }
        roundButton("call-hang-up", AppIcons.HangUp, null, hangUpRed) { model.hangUp() }
    }

    private fun ParentElement.toneKeys(sideways: Boolean) = div {
        col(); itemsCenter(); gap(8.px); wFull()
        if (sideways) { flex1(); minH(0.px) }
        text(model.tones.ifEmpty { " " }) { size(28.px); color(Color.White); pb(8.px); ellipsis() }
        for (keys in listOf("123", "456", "789", "*0#")) {
            div {
                row(); gap(10.px); wFull()
                if (sideways) { flex1(); minH(0.px) }
                for (key in keys) {
                    div {
                        id("tone-$key"); flex1(); if (!sideways) h(60.px); row(); center(); roundedFull(); cursorPointer()
                        active { bg(Color.White.withAlpha(0.15f)) }
                        onMouseDown { model.tone(key) }
                        // It acts as the finger goes down, so a screen reader is told that it is a button.
                        role(Role.Button)
                        label(when (key) { '*' -> "Star"; '#' -> "Hash"; else -> key.toString() })
                        onAccessibilityAction(AccessibilityAction.Default) { model.tone(key) }
                        text(key.toString()) { size(28.px); color(Color.White) }
                    }
                }
            }
        }
        if (!sideways) keysEnd()
    }

    /** What hides the keys, beside the red button. */
    private fun ParentElement.keysEnd() = div {
        row(); wFull(); itemsCenter(); pt(16.px)
        div {
            flex1(); row(); center()
            div {
                id("call-keypad-close"); px(16.px); h(44.px); row(); center(); roundedFull(); cursorPointer()
                active { bg(Color.White.withAlpha(0.15f)) }
                onClick { model.keypadOpen = false }
                text("Hide") { size(15.px); color(Color.White) }
            }
        }
        roundButton("call-hang-up", AppIcons.HangUp, null, hangUpRed) { model.hangUp() }
        div { flex1() }
    }

    /** A button that stays lit while [on]: mute, speaker, hold. */
    private fun ParentElement.toggle(key: String, path: String, label: String, on: Boolean, filled: Boolean = false, action: () -> Unit) = div {
        id(key); col(); itemsCenter(); gap(8.px); cursorPointer()
        onClick { action() }
        div {
            w(64.px); h(64.px); roundedFull(); row(); center()
            bg(if (on) Color.White else Color.White.withAlpha(0.12f))
            active { opacity(0.8f) }
            icon(path) {
                size(26.px); color(if (on) callBackground else Color.White)
                if (!filled) stroke(2f)
            }
        }
        text(label) { size(13.px); color(muted) }
    }

    private fun ParentElement.roundButton(key: String, path: String, label: String?, fill: Color, action: () -> Unit) = div {
        id(key); col(); itemsCenter(); gap(8.px); cursorPointer()
        onClick { action() }
        div {
            w(76.px); h(76.px); roundedFull(); row(); center(); bg(fill)
            active { opacity(0.8f) }
            icon(path) { size(34.px); color(Color.White) }
        }
        // The red button has no word under it: everybody knows it, a screen reader has to be told.
        if (label != null) text(label) { size(13.px); color(muted) } else label("End the call")
    }
}
