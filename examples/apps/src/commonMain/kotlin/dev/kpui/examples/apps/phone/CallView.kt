package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.headColor
import dev.kpui.examples.apps.headGlow
import dev.kpui.examples.apps.heldSideways
import dev.kpui.examples.apps.pageColumn
import dev.kpui.examples.apps.pageHeight
import dev.kpui.skin.*

/** Two heads: a conference. */
private const val ICON_PEOPLE = "M9 5a3 3 0 1 1 0 6 3 3 0 0 1 0-6zM3 19a6 6 0 0 1 12 0M16 5.2a3 3 0 0 1 0 5.6M17.5 13.4A6 6 0 0 1 21 19"

/** The call screen's themes: dark in either mode, as phones show calls, and darker than the app. */
fun callThemes(): Themes {
    val app = phoneThemes(ThemeMode.Dark)
    fun Theme.call() = copy(palette = palette.copy(window = rgb(0x111827), surface = rgb(0x2E3441), text = Color.White, textMuted = rgb(0xACAEB3)))
    return Themes(app.light.call(), app.dark.call(), ThemeMode.Dark)
}

/**
 * The call screen (APPS-ROADMAP.md, T3 and T5): who it is, what the call does, and its buttons.
 * A ringing call offers answer and decline; a call that goes on offers mute, the keys for
 * tones, where it is heard, one more call and hold above the red button that ends it. A second
 * call the phone has is a row under the name, and the last two buttons then change between the
 * two calls and join them. Where all of it lies is the skin's to say ([PhoneContract]).
 */
class CallView(
    val model: CallModel,
    val themes: Themes = callThemes(),
    /** How it looks and is arranged, the same as the dial pad's. */
    val skins: SkinHost = phoneSkins(),
) : View() {
    private val look = SkinThemes(skins, themes)

    private val isOver: Boolean get() = model.phase == CallPhase.Ended
    private val showsKeys: Boolean get() = model.keypadOpen && model.phase != CallPhase.Ringing && !isOver

    private val incoming = PhoneContract.incoming.bind {
        caller()
        with(PhoneContract) {
            hint shows { model.answerHint.orEmpty() }
            otherCalls()
            decline does { model.decline() }
            accept does { model.answer() }
        }
    }

    private val ongoing = PhoneContract.ongoing.bind {
        caller()
        otherCalls()
        with(PhoneContract) {
            mute does { model.toggleMute() }
            mute isOnWhen { model.muted }
            mute looksLike { if (model.muted) "on" else null }
            keypad does { model.keypadOpen = true }
            audio does { model.toggleSpeaker() }
            // Lit while the call is anywhere but at the ear, as the speaker's button is.
            audio isOnWhen { chosenRoute?.let { it.kind != AudioRouteKind.Earpiece } ?: model.speaker }
            audio says { chosenRoute?.label ?: "Speaker" }
            audio isSpokenAs { chosenRoute?.let { "Heard on ${it.label}. Change" } ?: "Speaker" }
            audio looksLike {
                when (chosenRoute?.kind) {
                    AudioRouteKind.Earpiece -> "ear"
                    AudioRouteKind.Wired -> "headphones"
                    AudioRouteKind.Bluetooth -> "bluetooth"
                    else -> null
                }
            }
            // The same two places whatever the phone has: one more call or the two joined, and
            // this call held or the other one taken up.
            add does { model.addCall() }
            add isEnabledWhen { model.canAdd }
            merge does { model.merge() }
            merge isThereWhen { model.canMerge && !isOver }
            hold does { model.toggleHold() }
            hold isOnWhen { model.phase == CallPhase.Holding }
            swap does { model.swap() }
            swap isThereWhen { model.held != null && !isOver }
            end does { model.hangUp() }
            // A call that has ended leaves who it was, and nothing to press.
            for (slot in listOf(mute, keypad, audio, add, hold, end)) slot isThereWhen { !isOver }
        }
    }

    private val toneKeys = PhoneContract.toneKeys.bind {
        caller()
        with(PhoneContract) {
            typed shows { model.tones }
            for (key in tones) key.slot.acts { model.tone(key.key) }
            closeKeypad does { model.keypadOpen = false }
            end does { model.hangUp() }
        }
    }

    /** Where the call is heard, once there is more to choose from than the ear and the loudspeaker. */
    private val chosenRoute: AudioRoute? get() = model.route?.takeIf { model.choosesRoute }

    override fun render(): Element = surface(look) {
        id("call-screen"); bg(theme.palette.window); col()
        val sideways = heldSideways()
        val rows = if (showsKeys) 0 else model.others.size + model.people.size
        val size = when {
            // Who it is beside the buttons: under it they lay below the screen's end.
            sideways -> SizeRule.Wide
            // Two rows of buttons and a second call's row need the height that a short phone, or a
            // tall one with its bars, does not have beside wide edges and a large picture.
            pageHeight() < (if (rows == 0) SizeRule.SHORT_BELOW else SizeRule.SHORT_WITH_MORE + (rows - 1) * ROW_HIGH) -> SizeRule.Short
            else -> null
        }
        skinned(if (model.phase == CallPhase.Ringing) incoming else if (showsKeys) toneKeys else ongoing, look.worn, size) {
            if (!sideways) pageColumn(480f)
        }
        routeSheet()
    }

    /** Who it is, and what the call does. */
    private fun Bindings.caller() = with(PhoneContract) {
        portrait draws { look -> picture(look.room?.let { minOf(it.width, it.height) } ?: 48f) }
        name shows { model.who }
        callNumber shows { if (!model.conference && model.name != null) model.number else "" }
        status shows { model.status }
    }

    private fun Bindings.otherCalls() = with(PhoneContract) {
        parties draws { look -> otherCalls(look) }
        parties isThereWhen { model.people.isNotEmpty() || model.others.isNotEmpty() }
    }

    private fun Div.picture(size: Float) {
        val who = model.who
        relative()
        headGlow(headColor(null, hueOf(who)), size = size, middle = size / 2f)
        if (model.conference) {
            div {
                size(size.px); roundedFull(); flexNone(); row(); center(); bg(hsla(hueOf(who), 0.45f, 0.52f))
                icon(ICON_PEOPLE) { size((size * 0.5f).px); color(Color.White); stroke(2f) }
            }
        } else {
            avatar(who, hueOf(who), size.px)
        }
    }

    /**
     * The people beside the name at the top: those of a conference, and the phone's other
     * call. The other call's row takes it up when it waits on hold; each row's red button
     * ends that one call.
     */
    private fun Div.otherCalls(look: SlotLook) {
        row(); justifyCenter()
        div {
            // More rows than the page has room for scroll, and never push a button off it.
            id("call-parties"); col(); gap(8.px); flex1(); minW(0.px); maxW(360.px); minH(0.px); overflowYScroll()
            model.people.forEachIndexed { index, person -> party("call-person-$index", person, null, look) }
            model.others.forEachIndexed { index, other ->
                val waits = other === model.held
                party("call-other-$index", other, if (other.phase == CallPhase.Holding) "On hold" else "Call goes on", look, if (waits) model::swap else null)
            }
        }
    }

    private fun ParentElement.party(key: String, party: CallParty, says: String?, look: SlotLook, onTap: (() -> Unit)? = null) = div {
        id(key); row(); itemsCenter(); gap(12.px); pl(10.px); pr(8.px); h(56.px); flexNone(); rounded(18.px)
        bg(look.text.withAlpha(0.08f))
        if (onTap != null) {
            cursorPointer(); active { bg(look.text.withAlpha(0.15f)) }
            onClick { onTap() }
            label("${party.who}, on hold. Switch to this call")
        }
        avatar(party.who, hueOf(party.who), 36.px)
        div {
            col(); flex1(); minW(0.px)
            text(party.who) { size(look.size.px); color(look.text); ellipsis() }
            if (says != null) text(says) { size((look.size - 3f).px); color(quiet(look)); ellipsis() }
        }
        if (party.control != null) div {
            id("$key-end"); w(40.px); h(40.px); flexNone(); roundedFull(); row(); center(); cursorPointer(); bg(PhoneContract.end.fixed!!.fill)
            active { opacity(0.8f) }
            onClick { model.end(party) }
            label("End the call with ${party.who}")
            icon(AppIcons.HangUp) { size(20.px); color(Color.White) }
        }
    }

    private fun hueOf(text: String): Float = (text.hashCode().mod(360)).toFloat()

    /** Where the call can be heard, when headphones or a car make that more than two places. */
    private fun ParentElement.routeSheet() = themed(if (look.worn.skin.isDefault) sheetThemes.current else look.worn.theme) { routes() }

    // The apps' own, on the call's darker page.
    private val sheetThemes = phoneThemes(ThemeMode.Dark)

    private fun ParentElement.routes() = sheet(model.routesOpen, onClose = { model.routesOpen = false }) {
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
                icon(iconOf(route.kind)) { size(22.px); stroke(2f); flexNone() }
                text(route.label) { flex1(); minW(0.px); size(16.px); ellipsis() }
                if (route == model.route) icon(AppIcons.Check) { size(20.px); stroke(2f); color(theme.palette.accent); flexNone() }
            }
        }
    }

    private companion object {
        /** What each further row needs: a conference's people, one under the other. */
        const val ROW_HIGH = 64f
    }
}

/** The colour of less important words in a part with this [look]: the theme's, where the skin gives the part no colour of its own. */
internal fun quiet(look: SlotLook): Color = if (look.text == theme.palette.text) theme.palette.textMuted else look.text
