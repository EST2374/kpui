package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.headColor
import dev.kpui.examples.apps.headGlow
import dev.kpui.examples.apps.heldSideways
import dev.kpui.examples.apps.pageColumn
import dev.kpui.examples.apps.pageHeight

/** The decline and hang-up red, the same in light and dark. */
private val hangUpRed = rgb(0xE5383B)

/** The answer green, as the dial pad's call button. */
private val answerGreen = rgb(0x1E9E50)

/** The call screen's background: dark in either theme, as phones show calls. */
private val callBackground = rgb(0x111827)

/** A phone standing: the call at the ear. */
private const val ICON_EARPIECE = "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM10.5 6h3"

/** Headphones on a cable. */
private const val ICON_HEADPHONES = "M4 14v-2a8 8 0 0 1 16 0v2M4 14h3v6H5.5A1.5 1.5 0 0 1 4 18.5zM20 14h-3v6h1.5a1.5 1.5 0 0 0 1.5-1.5z"

/** The Bluetooth rune. */
private const val ICON_BLUETOOTH = "M7 7.5l10 9-5 4.5V3l5 4.5-10 9"

/** Two lines that become one: two calls joined. */
private const val ICON_MERGE = "M6 4v3a6 6 0 0 0 6 6v7M18 4v3a6 6 0 0 1-6 6M8.5 16.5 12 20l3.5-3.5"

/** Two heads: a conference. */
private const val ICON_PEOPLE = "M9 5a3 3 0 1 1 0 6 3 3 0 0 1 0-6zM3 19a6 6 0 0 1 12 0M16 5.2a3 3 0 0 1 0 5.6M17.5 13.4A6 6 0 0 1 21 19"

/**
 * The call screen (APPS-ROADMAP.md, T3 and T5): who it is, what the call does, and its buttons.
 * A ringing call offers answer and decline; a call that goes on offers mute, the keys for
 * tones, where it is heard, one more call and hold above the red button that ends it. A second
 * call the phone has is a row under the name, and the last two buttons then change between the
 * two calls and join them.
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
                // Beside two rows of buttons there is no height for a large picture and more calls.
                val rows = model.others.size + model.people.size
                caller(portrait = if (rows == 0) 72f else 48f)
                // With the keys open, what ends the call or the keys is here, and they get the height.
                if (showsKeys) keysEnd() else parties()
            }
            div { col(); flex1(); minW(0.px); hFull(); justifyCenter(); buttons(sideways = true) }
        } else {
            // Two rows of buttons and a second call's row need the height that a short phone,
            // or a tall one with its bars, does not have beside wide edges and a large picture.
            val rows = if (showsKeys) 0 else model.others.size + model.people.size
            val tight = pageHeight() < (if (rows == 0) TIGHT_BELOW else TIGHT_BELOW_WITH_ROWS + (rows - 1) * ROW_HIGH)
            col(); itemsCenter(); px(24.px); pageColumn(480f)
            if (tight) { pt(32.px); pb(48.px) } else { pt(72.px); pb(112.px) }
            caller(portrait = if (tight) 72f else 96f)
            if (!showsKeys) parties()
            div { flex1(); minH(16.px) }
            buttons(sideways = false, tight)
        }
        routeSheet()
    }

    private val showsKeys: Boolean get() = model.keypadOpen && model.phase != CallPhase.Ringing && model.phase != CallPhase.Ended

    /** Who it is, and what the call does. */
    private fun ParentElement.caller(portrait: Float) {
        val who = model.who
        div {
            relative()
            headGlow(headColor(null, hueOf(who)), size = portrait, middle = portrait / 2f)
            if (model.conference) {
                div {
                    size(portrait.px); roundedFull(); flexNone(); row(); center(); bg(hsla(hueOf(who), 0.45f, 0.52f))
                    icon(ICON_PEOPLE) { size((portrait * 0.5f).px); color(Color.White); stroke(2f) }
                }
            } else {
                avatar(who, hueOf(who), portrait.px)
            }
        }
        text(who) { pt((portrait / 4f).px); size(30.px); color(Color.White); textCenter(); ellipsis() }
        if (!model.conference && model.name != null && model.number.isNotEmpty()) {
            text(model.number) { pt(6.px); size(16.px); color(muted) }
        }
        text(model.status) { pt(10.px); size(16.px); color(muted); tabularNums() }
        model.answerHint?.let { hint -> text(hint) { pt(6.px); size(13.px); color(muted); textCenter() } }
    }

    /**
     * The people beside the name at the top: those of a conference, and the phone's other
     * call. The other call's row takes it up when it waits on hold; each row's red button
     * ends that one call.
     */
    private fun ParentElement.parties() {
        if (model.people.isEmpty() && model.others.isEmpty()) return
        div {
            // More rows than the page has room for scroll, and never push a button off it.
            id("call-parties"); col(); gap(8.px); wFull(); maxW(360.px); mt(20.px); shrink(); minH(0.px); overflowYScroll()
            model.people.forEachIndexed { index, person -> party("call-person-$index", person, null) }
            model.others.forEachIndexed { index, other ->
                val waits = other === model.held
                party("call-other-$index", other, if (other.phase == CallPhase.Holding) "On hold" else "Call goes on", if (waits) model::swap else null)
            }
        }
    }

    private fun ParentElement.party(key: String, party: CallParty, says: String?, onTap: (() -> Unit)? = null) = div {
        id(key); row(); itemsCenter(); gap(12.px); pl(10.px); pr(8.px); h(56.px); flexNone(); rounded(18.px)
        bg(Color.White.withAlpha(0.08f))
        if (onTap != null) {
            cursorPointer(); active { bg(Color.White.withAlpha(0.15f)) }
            onClick { onTap() }
            label("${party.who}, on hold. Switch to this call")
        }
        avatar(party.who, hueOf(party.who), 36.px)
        div {
            col(); flex1(); minW(0.px)
            text(party.who) { size(16.px); color(Color.White); ellipsis() }
            if (says != null) text(says) { size(13.px); color(muted) }
        }
        if (party.control != null) div {
            id("$key-end"); w(40.px); h(40.px); flexNone(); roundedFull(); row(); center(); cursorPointer(); bg(hangUpRed)
            active { opacity(0.8f) }
            onClick { model.end(party) }
            label("End the call with ${party.who}")
            icon(AppIcons.HangUp) { size(20.px); color(Color.White) }
        }
    }

    private fun ParentElement.buttons(sideways: Boolean, tight: Boolean = sideways) {
        when {
            model.phase == CallPhase.Ringing -> ringingButtons()
            model.phase == CallPhase.Ended -> {}
            showsKeys -> toneKeys(sideways)
            else -> callButtons(tight)
        }
    }

    private val muted = Color.White.withAlpha(0.65f)

    private fun hueOf(text: String): Float = (text.hashCode().mod(360)).toFloat()

    private fun ParentElement.ringingButtons() = div {
        row(); wFull(); justifyBetween(); px(24.px)
        roundButton("call-decline", AppIcons.HangUp, "Decline", hangUpRed) { model.decline() }
        roundButton("call-answer", AppIcons.Call, "Answer", answerGreen) { model.answer() }
    }

    private fun ParentElement.callButtons(tight: Boolean) = div {
        // Sideways both rows and the red button share the screen's short side.
        col(); itemsCenter(); gap(if (tight) 10.px else 24.px); wFull()
        div {
            row(); wFull(); justifyBetween()
            toggle("call-mute", if (model.muted) AppIcons.MicOff else AppIcons.Mic, "Mute", model.muted) { model.toggleMute() }
            toggle("call-keypad", AppIcons.Keypad, "Keypad", false, filled = true) { model.keypadOpen = true }
            val route = model.route
            if (model.choosesRoute && route != null) {
                // Lit while the call is anywhere but at the ear, as the speaker's button is.
                toggle("call-speaker", iconOf(route), route.label, route.kind != AudioRouteKind.Earpiece, spoken = "Heard on ${route.label}. Change") { model.toggleSpeaker() }
            } else {
                toggle("call-speaker", AppIcons.Volume, "Speaker", model.speaker) { model.toggleSpeaker() }
            }
        }
        div {
            // Two under the three above, each under a gap of theirs, however wide the row is.
            row(); wFull(); px((TOGGLE_WIDE / 2f).px)
            div { flexWeight(1f) }
            // The same two places whatever the phone has: one more call or the two joined, and
            // this call held or the other one taken up.
            if (model.canMerge) {
                toggle("call-merge", ICON_MERGE, "Merge", false) { model.merge() }
            } else {
                toggle("call-add", AppIcons.Plus, "Add call", false, enabled = model.canAdd) { model.addCall() }
            }
            div { flexWeight(2f) }
            if (model.held != null) {
                toggle("call-swap", AppIcons.Convert, "Swap", false) { model.swap() }
            } else {
                toggle("call-hold", AppIcons.Pause, "Hold", model.phase == CallPhase.Holding, filled = true) { model.toggleHold() }
            }
            div { flexWeight(1f) }
        }
        roundButton("call-hang-up", AppIcons.HangUp, null, hangUpRed) { model.hangUp() }
    }

    private fun iconOf(route: AudioRoute): String = when (route.kind) {
        AudioRouteKind.Earpiece -> ICON_EARPIECE
        AudioRouteKind.Speaker -> AppIcons.Volume
        AudioRouteKind.Wired -> ICON_HEADPHONES
        AudioRouteKind.Bluetooth -> ICON_BLUETOOTH
        AudioRouteKind.Other -> AppIcons.Volume
    }

    /** Where the call can be heard, when headphones or a car make that more than two places. */
    private fun ParentElement.routeSheet() = sheet(model.routesOpen, onClose = { model.routesOpen = false }) {
        id("call-routes")
        text("Hear the call on") { size(13.px); color(theme.palette.textMuted); px(8.px) }
        div {
            col()
            for (route in model.routes) div {
                id("call-route-${route.id}")
                row(); itemsCenter(); gap(14.px); h(52.px); px(8.px); rounded(12.px); cursorPointer()
                active { bg(theme.palette.surfacePressed) }
                onClick { model.choose(route) }
                selected(route == model.route)
                icon(iconOf(route)) { size(22.px); stroke(2f); flexNone() }
                text(route.label) { flex1(); minW(0.px); size(16.px); ellipsis() }
                if (route == model.route) icon(AppIcons.Check) { size(20.px); stroke(2f); color(theme.palette.accent); flexNone() }
            }
        }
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

    /**
     * A button that stays lit while [on]: mute, speaker, hold. All are as wide, so that a long
     * name under one (a pair of headphones) moves no other. One that is not [enabled] stays in
     * its place, pale, and does nothing: what it offers will be back.
     */
    private fun ParentElement.toggle(
        key: String,
        path: String,
        label: String,
        on: Boolean,
        filled: Boolean = false,
        enabled: Boolean = true,
        spoken: String? = null,
        action: () -> Unit,
    ) = div {
        id(key); col(); itemsCenter(); gap(8.px); w(TOGGLE_WIDE.px); flexNone()
        if (enabled) {
            cursorPointer()
            onClick { action() }
        } else {
            opacity(0.35f)
        }
        if (spoken != null) label(spoken)
        div {
            w(64.px); h(64.px); roundedFull(); row(); center()
            bg(if (on) Color.White else Color.White.withAlpha(0.12f))
            if (enabled) active { opacity(0.8f) }
            icon(path) {
                size(26.px); color(if (on) callBackground else Color.White)
                if (!filled) stroke(2f)
            }
        }
        text(label) { size(13.px); color(muted); maxW(TOGGLE_WIDE.px); ellipsis() }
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

    private companion object {
        /** A button with the word under it. */
        const val TOGGLE_WIDE = 96f

        /** Pages lower than this hold a call's buttons only with narrow edges and a small picture. */
        const val TIGHT_BELOW = 700f

        /** The same with the row of a second call. */
        const val TIGHT_BELOW_WITH_ROWS = 790f

        /** What each further row needs: a conference's people, one under the other. */
        const val ROW_HIGH = 64f
    }
}
