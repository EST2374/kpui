package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.*
import dev.kpui.android.setKpuiContent
import kotlin.math.roundToInt

/**
 * A check for the framework's pager (K11) and zoom (K9) on a phone, with no icon of its own:
 * `adb shell am start -n dev.kpui.examples.gallery/dev.kpui.examples.android.PagerZoomActivity`.
 * Thirty pages of tiles, each a view of its own inside a zoom, so that a page kept in its
 * view's cache has to follow the pager's row and the zoom.
 */
class PagerZoomActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { PagerZoomDemo() }
    }
}

private const val PAGES = 30

/** A picture made of tiles: a hue per page, lighter towards the bottom right, a dark frame. */
private class TilePicture(private val index: Int) : View() {
    override fun render(): Element = div {
        col(); flex1(); gap(2.px); p(2.px); bg(rgb(0x000000))
        for (r in 0 until 8) {
            div {
                row(); flex1(); gap(2.px)
                for (c in 0 until 6) {
                    val light = 0.35f + 0.5f * (r + c) / 12f
                    div { flex1(); bg(hsla((index * 47) % 360f, 0.6f, light)) }
                }
            }
        }
    }
}

/** The pager with a zoom on every page, the page and the zoom below, and buttons that jump. */
private class PagerZoomDemo : View() {
    private var page by state(0)
    private var zoom by state(1f)
    private var pressed by state(false)
    private val pictures = HashMap<Int, TilePicture>()

    override fun render(): Element = div {
        val safe = SystemAppearance.safeArea
        col(); sizeFull(); bg(rgb(0x111111))
        pt(safe.top.px); pb(safe.bottom.px)
        pager(count = PAGES, page = page, onPageChange = { page = it }, block = { flex1() }) { index ->
            // A page and a zoom are plain boxes: a column lets what is inside fill them.
            col()
            zoomPan(onZoomChange = { zoom = it }, block = { flex1(); col() }) {
                child(pictures.getOrPut(index) { TilePicture(index) })
            }
        }
        div {
            row(); itemsCenter(); justifyBetween(); gap(12.px); p(12.px)
            button("Back") { onClick { page = (page - 1).coerceAtLeast(0) } }
            text("${page + 1} / $PAGES  ·  ${(zoom * 10).roundToInt() / 10f}×") { color(rgb(0xEEEEEE)) }
            // translate(): pressed, the button sinks two pixels.
            button("Next") {
                if (pressed) translate(0.px, 2.px)
                onMouseDown { event -> pressed = true; event.propagate() }
                onMouseUp { event -> pressed = false; event.propagate() }
                onClick { page = (page + 1).coerceAtMost(PAGES - 1) }
            }
        }
    }
}
