package dev.kpui.examples.apps.chat

import dev.kpui.*

/** The dialog in which two people, or two devices of one, compare seven pictures: [ChatModel.comparing]. */
internal fun Div.compareDialog(model: ChatModel) {
    val now = model.comparing
    val with = now?.with
    val title = when {
        now == null -> ""
        with != null -> "Is this really ${with.firstName}?"
        now.step == Comparing.Step.Asked -> "Let in a new device?"
        else -> "Your other device"
    }
    dialog(now != null, onClose = { model.stopComparing() }, title = title, style = { w(360.px) }) {
        id("compare")
        val palette = theme.palette
        fun Div.line(words: String) = text(words) { size(15.px); lineHeight(1.4f); color(palette.textMuted) }
        fun Div.buttons(block: Div.() -> Unit) = div { row(); justifyEnd(); gap(8.px); block() }
        when (val step = now?.step) {
            null -> Unit
            Comparing.Step.Asked -> {
                line(
                    if (with == null) "Another device wants to read your messages. Go on only if it is yours and you have it in front of you."
                    else "${with.firstName} wants to make sure that nobody is in between. Meet or call, then compare seven pictures.",
                )
                buttons {
                    button("Not now") { id("compare-later"); onClick { model.stopComparing() } }
                    button("Compare", ButtonVariant.Primary) { id("compare-start"); onClick { model.acceptComparing() } }
                }
            }
            Comparing.Step.Waiting, Comparing.Step.Making, Comparing.Step.Checking -> {
                val checking = step == Comparing.Step.Checking
                line(
                    when {
                        step == Comparing.Step.Making -> "Getting the pictures…"
                        checking && with == null -> "Say on the other device too that they match."
                        checking -> "Waiting for ${with?.firstName} to say the same…"
                        with == null -> "Open the app on your other device and say yes there."
                        else -> "Waiting for ${with.firstName} to say yes. It is easiest while you talk."
                    },
                )
                buttons { button("Cancel") { id("compare-later"); onClick { model.stopComparing() } } }
            }
            is Comparing.Step.Compare -> {
                line(if (with == null) "Your other device shows the same seven pictures." else "Meet or call ${with.firstName} and compare. Their screen shows the same seven pictures.")
                div {
                    row(); wrap(); justifyCenter(); gap(10.px); py(8.px)
                    for (emoji in step.emoji) {
                        div { col(); itemsCenter(); gap(4.px); w(64.px); text(emoji.sign) { size(28.px) }; text(emoji.word) { size(12.px); color(palette.textMuted); textCenter() } }
                    }
                }
                buttons {
                    button("They differ") { id("compare-no"); onClick { model.emojiMatch(false) } }
                    button("They match", ButtonVariant.Primary) { id("compare-yes"); onClick { model.emojiMatch(true) } }
                }
            }
            is Comparing.Step.Failed -> {
                line(step.why)
                buttons { button("Close", ButtonVariant.Primary) { id("compare-later"); onClick { model.stopComparing() } } }
            }
        }
    }
}

/** What the user reads after saying that the emoji differ. */
const val NOT_THE_SAME = "The pictures were not the same, so somebody may be in between. Write nothing here that only the two of you should know, and try again when you meet."

/** What the sample backend has people compare. */
internal val COMPARED = listOf(
    "🐶" to "Dog", "🎩" to "Hat", "🌵" to "Cactus", "🚀" to "Rocket", "🎸" to "Guitar", "🍎" to "Apple", "⚓" to "Anchor",
).map { (sign, word) -> Comparing.Emoji(sign, word) }
