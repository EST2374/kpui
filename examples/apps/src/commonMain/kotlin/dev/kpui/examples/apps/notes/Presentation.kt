package dev.kpui.examples.apps.notes

import dev.kpui.*
import dev.kpui.examples.apps.notes.markdown.*
import kotlin.math.abs

/**
 * A note presented as slides ([Slides]): one at a time on the whole screen, always dark, in large
 * type. A tap on the right two thirds or a swipe to the left shows the next slide, a tap on the
 * left third or a swipe to the right the one before; on a keyboard the arrows, space and the page
 * keys do the same, and Escape ends it, as back does.
 */
class PresentationView(private val model: NotesModel, private val themes: Themes) : View() {
    private var downX = 0f
    private var downY = 0f
    // A press that turned a slide by a swipe: its release is no tap.
    private var swiped = false

    // Which toggle lists a slide has folded; a change renders the slide again.
    private val toggles = MdToggles { notify() }

    override fun render(): Element = div {
        val palette = themes.dark.palette
        val size = windowSize()
        val wide = size.width >= 640f
        // On a phone held upright the type is a little larger than the reading view's; on a
        // wide screen, a room's, larger still.
        val scale = if (wide) 1.7f else 1.25f
        id("presentation"); col(); flex1(); minH(0.px); bg(rgb(0x0E0E0E)); autoFocus()
        label("Presentation")
        onKey(Keys.Right) { model.turn(1) }
        onKey(Keys.Space) { model.turn(1) }
        onKey(Keys.PageDown) { model.turn(1) }
        onKey(Keys.Left) { model.turn(-1) }
        onKey(Keys.PageUp) { model.turn(-1) }
        onKey(Keys.Escape) { model.endPresentation() }
        onMouseDown {
            downX = it.position.x
            downY = it.position.y
            swiped = false
            it.propagate()
        }
        onMouseUp {
            val dx = it.position.x - downX
            val dy = it.position.y - downY
            if (abs(dx) > SWIPE && abs(dx) > abs(dy) * 1.5f) {
                swiped = true
                model.turn(if (dx < 0) 1 else -1)
            }
            it.propagate()
        }
        onClick {
            if (swiped) return@onClick
            model.turn(if (it.position.x - it.bounds.left < it.bounds.width / 3f) -1 else 1)
        }
        val slides = model.slides
        val index = model.slide.coerceIn(0, (slides.size - 1).coerceAtLeast(0))
        div {
            row(); itemsCenter(); h(56.px); px(12.px); flexNone()
            text("${index + 1} / ${slides.size}") { flex1(); pl(8.px); size(14.px); color(palette.textMuted) }
            div {
                id("end-presentation"); size(48.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
                label("End presentation")
                active { bg(rgba(255, 255, 255, 0.12f)) }
                onClick { model.endPresentation() }
                icon("M7 7l10 10M17 7 7 17") { size(24.px); stroke(1.8f); color(palette.text) }
            }
        }
        div {
            // A slide taller than the screen scrolls; one that fits stands in the middle.
            id("slide"); col(); flex1(); minH(0.px); overflowYScroll(); px(if (wide) 64.px else 24.px)
            div {
                col(); flexNone(); wFull(); maxW(1000.px); selfCenter(); py(24.px); myAuto()
                val blocks = slides.getOrNull(index).orEmpty()
                // The first heading is the slide's title, larger than in the note.
                val first = blocks.firstOrNull() as? MdBlock.Heading
                if (first != null) {
                    inline(first.text, MdLook(palette, scale), ((if (first.level == 1) 34f else 28f) * scale).px, FontWeight.Medium, palette.text)
                    div { h((18f * scale).px) }
                }
                markdown(if (first != null) blocks.drop(1) else blocks, MdLook(palette, scale, onLink = model::openLink, image = model::image, keys = "slide", toggles = toggles))
            }
        }
        // How far into the slides: a thin bar along the bottom.
        div {
            h(3.px); flexNone(); bg(rgba(255, 255, 255, 0.08f))
            div { h(3.px); bg(palette.accent); w((size.width * (index + 1) / slides.size.coerceAtLeast(1)).px) }
        }
    }

    private companion object {
        /** How far a finger moves sideways before it turns the slide. */
        const val SWIPE = 60f
    }
}
