package dev.kpui.shell

import dev.kpui.*
import kotlin.math.roundToInt

// What the panels are made of.

/** The corners of the shell's surfaces: kpui's drop, every corner rounded but the top right one, or the [ShellShape] chosen instead. */
fun <S : Styled> S.drop(radius: Float): S = corners(radius.px)

/**
 * [drop] for something small, such as the battery's gauge. The theme cuts its sharp corner to
 * [Metrics.dropCorner] at most, which is as round as the others at a few pixels; here it is
 * half of [radius], as the gauge was drawn before the shapes, so that a drop or a leaf still reads as one.
 */
fun <S : Styled> S.smallDrop(radius: Float): S {
    val round = radius.px
    val sharp = (radius / 2f).px
    return when (theme.metrics.cornerStyle) {
        CornerStyle.Drop -> rounded(round, sharp, round, round)
        CornerStyle.Leaf -> rounded(round, sharp, round, sharp)
        else -> corners(round)
    }
}

/** A box on a panel for what belongs together. */
fun ParentElement.box(title: String? = null, block: Div.() -> Unit): Div = div {
    col(); gap(8.px); p(12.px); drop(14f); bg(theme.palette.surface); minW(0.px)
    if (title != null) text(title) { weight(FontWeight.Medium) }
    block()
}

fun ParentElement.muted(content: String, block: Text.() -> Unit = {}): Text =
    text(content) { size(12.px); color(theme.palette.textMuted); block() }

/** A small button in the shell's shape that can be on. */
fun ParentElement.toggle(id: String, path: String, title: String, on: Boolean, block: Div.() -> Unit = {}, onClick: () -> Unit): Div = div {
    val palette = theme.palette
    id(id); col(); center(); gap(5.px); h(62.px); flex1(); minW(0.px); px(4.px); drop(14f); cursorPointer()
    role(Role.Button); label(title); selected(on)
    if (on) { bg(palette.accent); textColor(palette.onAccent) } else { bg(palette.surface); hover { bg(palette.surfaceHover) } }
    icon(path) { size(18.px); stroke(1.8f) }
    text(title) { size(11.px); ellipsis() }
    onClick { onClick() }
    block()
}

/** An icon, a slider and its value. The icon is a button where [onIcon] says what it does. */
fun ParentElement.level(path: String, name: String, value: Float, enabled: Boolean = true, onIcon: (() -> Unit)? = null, onChange: (Float) -> Unit): Div = div {
    // The value as far from the end as the sign, in the middle of its button, is from the start.
    row(); itemsCenter(); gap(8.px); pr(((theme.metrics.controlHeight.value - 20f) / 2f).px)
    if (onIcon != null) iconButton(path, name) { id(name); onClick { onIcon() } }
    else div { size(theme.metrics.controlHeight); flexNone(); row(); center(); icon(path) { size(20.px); stroke(1.8f) } }
    slider(value.coerceIn(0f, 1f), enabled = enabled, style = { id("$name slider"); flex1(); label(name) }, onChange = onChange)
    muted(percent(value)) { w(38.px); textEnd() }
}

/** A name on the left, its value on the right. */
fun ParentElement.fact(name: String, value: String): Div = div {
    row(); itemsCenter(); gap(10.px)
    muted(name) { flexNone() }
    text(value) { size(12.px); ellipsis(); flex1(); textEnd() }
}

/** A row with a name and a switch. The whole row takes the click; the switch keeps its own for the keyboard. */
fun ParentElement.switchRow(id: String, name: String, on: Boolean, enabled: Boolean = true, onChange: () -> Unit): Div = div {
    id("$id row"); row(); itemsCenter(); gap(10.px)
    if (enabled) { cursorPointer(); onClick { onChange() } }
    text(name) { flex1() }
    switch(on, enabled = enabled, style = { id(id); label(name) }) { onChange() }
}

/** What is shown where a list has nothing. */
fun ParentElement.nothing(path: String, content: String): Div = div {
    // It fills a box that has a height, and keeps its own in a panel that is as high as what is in it.
    col(); center(); gap(10.px); py(36.px); grow()
    icon(path) { size(30.px); stroke(1.4f); color(theme.palette.textMuted.withAlpha(0.6f)) }
    muted(content)
}

/** The course of values up to [most] as a filled line over the box's width, the newest at its right end; [second] goes over it as a line. */
fun ParentElement.sparkline(values: List<Float>, height: Float, color: Color, most: Float = 1f, second: List<Float> = emptyList()): Canvas {
    val secondColor = theme.palette.textMuted
    return canvas({ h(height.px) }) {
        // The ground it stands on, which also shows where the history has not begun yet.
        quad(Rect(0f, this.height - 1f, this.width, 1f), color.withAlpha(0.35f))
        val step = this.width / (ShellModel.HISTORY - 1)
        fun x(index: Int, count: Int) = this.width - (count - 1 - index) * step
        fun course(of: List<Float>, path: Path): Path {
            // A line's width stays free above and below.
            for ((index, value) in of.withIndex()) {
                val y = 1f + (1f - (value / most).coerceIn(0f, 1f)) * (this.height - 2f)
                if (index == 0) path.moveTo(x(0, of.size), y) else path.lineTo(x(index, of.size), y)
            }
            return path
        }
        if (values.size > 1) {
            path(course(values, Path()).lineTo(this.width, this.height).lineTo(x(0, values.size), this.height).close(), fill = color.withAlpha(0.22f))
            path(course(values, Path()), stroke = color, strokeWidth = 1.5f)
        }
        if (second.size > 1) path(course(second, Path()), stroke = secondColor, strokeWidth = 1.5f)
    }
}

/** The picture [source] names, which is of that [kind], or [name]'s first letter on a colour of its own where there is none. */
fun ParentElement.picture(system: ShellSystem, source: String, kind: PictureKind, name: String, side: Float): Div {
    val request = if (source.isEmpty()) null else system.picture(source, kind)
    if (request != null) return img(request) { size(side.px); flexNone(); fit(ObjectFit.Contain) }
    return div {
        size(side.px); flexNone(); row(); center(); drop(side / 3f)
        val hue = (name.fold(7) { hash, char -> hash * 31 + char.code }).mod(360).toFloat()
        bg(hsla(hue, 0.32f, if (theme.isDark) 0.30f else 0.86f))
        text(name.take(1).uppercase()) { size((side * 0.45f).px); weight(FontWeight.Medium); color(hsla(hue, 0.45f, if (theme.isDark) 0.84f else 0.28f)) }
    }
}

fun percent(share: Float): String = "${(share * 100).roundToInt()}%"

/** "1.4 MB/s" */
fun speed(bytes: Float): String = when {
    bytes >= 1e6f -> "${(bytes / 1e5f).roundToInt() / 10f} MB/s"
    bytes >= 1e3f -> "${(bytes / 1e2f).roundToInt() / 10f} kB/s"
    else -> "${bytes.roundToInt()} B/s"
}

/** "1 h 51 min" */
fun duration(seconds: Long): String {
    val minutes = seconds / 60
    val hours = minutes / 60
    return when {
        hours >= 24 -> "${hours / 24} d ${hours % 24} h"
        hours > 0 -> "$hours h ${minutes % 60} min"
        else -> "$minutes min"
    }
}

/** "3:07" */
fun songTime(seconds: Float): String = "${seconds.toInt() / 60}:${(seconds.toInt() % 60).toString().padStart(2, '0')}"
