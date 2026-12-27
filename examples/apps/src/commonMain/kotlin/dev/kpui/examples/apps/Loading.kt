package dev.kpui.examples.apps

import dev.kpui.*

// The one placeholder of the apps for what is still on its way (docs/DESIGN-STANDARDS.md, section 9,
// "One skeleton"): grey bars and blocks in the layout of what comes, so that a list has the place of its
// rows before they are there and nothing below it jumps when they arrive.
//
// It stands still. A placeholder that pulses asks for a frame every 16 ms while the phone waits for a
// server, which is the one time it has nothing to draw; this one fades in once and costs nothing after.

/** How long the placeholder takes to appear: an answer that is there sooner is never seen waiting. */
const val LOADING_FADE_MILLIS: Int = 240

/** The grey of the placeholder's bars and blocks, over whatever they lie on, light or dark. */
private fun Theme.loadingGrey(): Color = palette.textMuted.withAlpha(0.18f)

/**
 * [rows] rows of what is loading, each laid out by [shape] as the rows that come are (its height, its
 * padding and its gap): a block of [lead] at its start where they have a picture or an icon there
 * ([round] for a portrait), and [lines] bars where they have lines of text. [says] is what a screen
 * reader hears instead, "Searching"; the element has the key `loading`.
 */
fun ParentElement.loadingRows(
    says: String,
    rows: Int = 3,
    lead: Px? = null,
    round: Boolean = false,
    lines: Int = 2,
    shape: Div.() -> Unit,
): Div {
    val grey = theme.loadingGrey()
    val box = Div()
    box.apply {
        id("loading"); col(); flexNone()
        role(Role.Image); label(says)
        animate(1f, LOADING_FADE_MILLIS, Easing.EaseOut, from = 0f) { t -> opacity(t) }
    }
    for (index in 0 until rows) {
        val one = Div()
        one.apply {
            row(); itemsCenter(); flexNone()
            shape()
        }
        if (lead != null) one.add(Div().apply { size(lead); flexNone(); if (round) roundedFull() else drop(lead.value * 0.3f); bg(grey) })
        val words = Div()
        words.apply { col(); flex1(); minW(0.px); gap(8.px) }
        for (line in 0 until lines) {
            // No two rows alike, and the second line shorter than the first, as names and what stands under them are.
            val width = if (line == 0) FIRST_LINE[index % FIRST_LINE.size] else SECOND_LINE[index % SECOND_LINE.size]
            words.add(Div().apply { w(Fraction(width)); h((if (line == 0) 12 else 10).px); roundedFull(); bg(grey) })
        }
        one.add(words)
        box.add(one)
    }
    add(box)
    return box
}

/**
 * A block of what is loading where a card or a picture will be; [style] gives it that one's size
 * and corners. For a row of cards, as the recent files are.
 */
fun ParentElement.loadingBlock(style: Div.() -> Unit): Div {
    val grey = theme.loadingGrey()
    val block = Div()
    block.apply {
        flexNone(); bg(grey)
        animate(1f, LOADING_FADE_MILLIS, Easing.EaseOut, from = 0f) { t -> opacity(t) }
        style()
    }
    add(block)
    return block
}

private val FIRST_LINE = floatArrayOf(0.52f, 0.38f, 0.46f)
private val SECOND_LINE = floatArrayOf(0.30f, 0.44f, 0.24f)
