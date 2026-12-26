package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.PictureFile
import dev.kpui.editor.model.PictureHeader
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.fileSize
import dev.kpui.editor.model.PathText
import dev.kpui.editor.svg.VectorPicture
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A picture of the project, ready to be shown: one that stands [still], one that [moves], or one that is [drawn] from shapes. */
internal class Picture private constructor(
    private val still: Image?, private val moves: AnimatedImage?, private val drawn: VectorPicture?, private val bytes: Int, private val mark: Int,
) {
    val width: Float = drawn?.width ?: (still?.width ?: moves!!.width).toFloat()
    val height: Float = drawn?.height ?: (still?.height ?: moves!!.height).toFloat()

    /** Whether it is as sharp in any size, so that a small one may be shown larger than it says. */
    val isDrawn: Boolean get() = drawn != null

    private val drawing = drawn?.let(::VectorDrawing)

    /** Whether hardly anything of it would be seen on [ground], as of a white icon on white. */
    fun hidesOn(ground: Color): Boolean = drawn?.hidesOn(ground) == true

    /** Its size in pixels. */
    val size: String get() = "${plain(width)} × ${plain(height)}"

    /**
     * Its size and that of its file, how many frames it has if there is more than one, and what
     * is missing of one that is drawn.
     */
    val facts: String
        get() = buildString {
            append(size).append(" · ").append(fileSize(bytes.toLong()))
            moves?.frameCount?.takeIf { it > 1 }?.let { append(" · ").append(it).append(" frames") }
            drawn?.leftOut?.takeIf { it.isNotEmpty() }?.joinTo(this, prefix = " · shown without ")
        }

    private fun plain(length: Float): String = if (length == length.roundToInt().toFloat()) "${length.roundToInt()}" else "${(length * 100f).roundToInt() / 100f}"

    /** Whether [other] was read from a file with the same in it. */
    fun isSameAs(other: Picture): Boolean = bytes == other.bytes && mark == other.mark

    /** Adds the picture to [box], in the size [width] × [height] and playing if it moves. */
    fun addTo(box: Div, width: Float, height: Float) {
        if (drawing != null) box.div {
            // What lies beside the picture's own edges is no part of it.
            w(width.px); h(height.px); overflowHidden()
            canvas({ sizeFull() }) { if (inSight) drawing.draw(this, width, height) }
        } else if (still != null) box.img(still) { w(width.px); h(height.px); fit(ObjectFit.Fill) }
        else box.img(moves!!) { w(width.px); h(height.px); fit(ObjectFit.Fill) }
    }

    companion object {
        /**
         * Reads the picture at [path]; `null` when the file is text in spite of its name, as
         * one is that Git LFS has not fetched. Throws with what the user is told for a picture
         * that is damaged or too large.
         */
        suspend fun read(files: ProjectFs, path: String): Picture? {
            if (VectorPicture.canRead(PathText.name(path))) {
                return of(files.readBytes(path, VectorPicture.MAX_BYTES).decodeToString()) ?: throw IllegalStateException("This is no picture that the editor can show")
            }
            return of(files.readBytes(path, PictureFile.MAX_BYTES))
        }

        /** The same for the [bytes] of a PNG, JPEG, WebP or GIF file. */
        fun of(bytes: ByteArray): Picture? {
            val header = PictureFile.header(bytes)
            if (header == null) {
                if (0.toByte() in bytes) throw IllegalStateException("This is no picture that the editor can show")
                return null
            }
            PictureFile.refused(header)?.let { throw IllegalStateException(it) }
            return try {
                of(header, bytes)
            } catch (failure: IllegalArgumentException) {
                throw IllegalStateException("The picture cannot be shown: ${failure.message}", failure)
            }
        }

        /** The picture that the text of an SVG file describes, or `null` when it is none. */
        fun of(svg: String): Picture? = drawn(VectorPicture.read(svg), svg, svg.hashCode())

        /** The same for one of Android's vector drawables, with the [colors] that its project has names for. */
        fun ofDrawable(xml: String, colors: Map<String, String>): Picture? = drawn(VectorPicture.readDrawable(xml, colors), xml, 31 * xml.hashCode() + colors.hashCode())

        private fun drawn(drawing: VectorPicture?, text: String, mark: Int): Picture? =
            drawing?.let { Picture(null, null, it, text.encodeToByteArray().size, mark) }

        private fun of(header: PictureHeader, bytes: ByteArray): Picture {
            val moves = if (header.moves) AnimatedImage.read(bytes) else null
            return Picture(if (moves == null) decodeImage(bytes) else null, moves, null, bytes.size, bytes.contentHashCode())
        }
    }
}

/**
 * A picture in place of a file's code: as large as it is, or as much smaller as it takes to be
 * seen whole, over squares that show where it can be seen through. The buttons over it, Ctrl
 * with the wheel, two fingers and the keys `+`, `-`, `0` and `1` make it larger and smaller; a
 * large one is scrolled, or pulled along with the mouse. One that is not to [takeFocus] leaves
 * the keyboard where it is, and has no keys.
 */
internal class PictureView(private val takeFocus: Boolean = true) : View() {
    /** What stands before the size and the like, where more than one picture shows. */
    var heading: String? by state(null)

    private var picture: Picture? by state(null)
    private var name: String by state("")
    private var problem: String? by state(null)

    // How large a pixel of the picture is, or null for as large as lets all of it be seen.
    private var chosen: Float? by state(null)
    private var area: Size by state(Size(0f, 0f))
    private val scroll = ScrollHandle()

    // Where it is to be scrolled to with the next paint: a wheel can turn more than once before.
    private var going: Point? = null

    // The squares, for as long as the view is as large.
    private var squares = Path()
    private var squaresWidth = 0f
    private var squaresHeight = 0f

    /** Whether the keyboard is in the picture, and what puts it there. */
    val focus = FocusHandle()

    /** Called when it comes there. */
    var onFocus: (() -> Unit)? = null

    /** Shows [next], the file [name]. What is made anew in the same size stays where it was looked at. */
    fun show(next: Picture, name: String) {
        val before = picture
        if (before == null || before.width != next.width || before.height != next.height) chosen = null
        picture = next
        problem = null
        this.name = name
    }

    /** Says [what] in place of a picture, until there is one. */
    fun showProblem(what: String) {
        picture = null
        problem = what
    }

    /** How large a pixel of the picture is shown, 1 for one of the window's. */
    val zoom: Float get() = chosen ?: whole()

    private fun whole(): Float {
        val shown = picture ?: return 1f
        // Something drawn of a few units, an icon say, is looked at closer.
        val largest = if (shown.isDrawn) max(1f, CLOSER / max(shown.width, shown.height)) else 1f
        return min(largest, min((area.width - 2 * MARGIN) / shown.width, (area.height - 2 * MARGIN) / shown.height)).coerceAtLeast(LEAST)
    }

    /**
     * Shows the picture [to] times as large as it is, and keeps the point of it that is at
     * ([x], [y]) in the view there; the one that was at [before] goes there for fingers that moved.
     */
    private fun zoomTo(to: Float, x: Float = area.width / 2f, y: Float = area.height / 2f, before: Point = Point(x, y)) {
        val shown = picture ?: return
        val from = zoom
        val next = to.coerceIn(min(LEAST, from), max(most(), from))
        fun moved(old: Float, at: Float, scrolled: Float, room: Float, pixels: Float): Float {
            val beside = max(0f, (room - pixels * from) / 2f)
            val besideNext = max(0f, (room - pixels * next) / 2f)
            return (old + scrolled - beside) / from * next + besideNext - at
        }
        val there = going ?: Point(scroll.scrollX, scroll.scrollY)
        go(moved(before.x, x, there.x, area.width, shown.width), moved(before.y, y, there.y, area.height, shown.height))
        chosen = next
    }

    // Where the mouse was that pulls the picture along.
    private var pulledFrom = Point(0f, 0f)

    private fun go(x: Float, y: Float) {
        going = Point(x, y)
        scroll.scrollTo(x, y)
    }

    // About the point where [event] is, whose element is what is scrolled.
    private fun zoomAt(event: InputEvent, position: Point, times: Float, panX: Float = 0f, panY: Float = 0f) {
        val x = position.x - event.bounds.x - scroll.scrollX
        val y = position.y - event.bounds.y - scroll.scrollY
        zoomTo(zoom * times, x, y, Point(x - panX, y - panY))
    }

    // The renderers on the graphics card keep every shape as pixels, in the size it is shown in.
    private fun most(): Float {
        val shown = picture?.takeIf { it.isDrawn } ?: return MOST
        return (LARGEST / max(shown.width, shown.height)).coerceIn(1f, 2 * MOST)
    }

    // The next of the steps the buttons take.
    private fun step(larger: Boolean) {
        val now = zoom
        zoomTo(if (larger) STEPS.firstOrNull { it > now * 1.01f } ?: most() else STEPS.lastOrNull { it < now * 0.99f } ?: LEAST)
    }

    override fun render(): Element {
        val palette = theme.palette
        val shown = picture ?: return div {
            col(); flex1(); minH(0.px); minW(0.px)
            heading?.let { bar(this) { text(it) { medium() } } }
            div { flex1(); center(); p(16.px); problem?.let { text(it) { textCenter(); textColor(palette.textMuted) } } }
        }
        val size = area
        val at = zoom
        val width = shown.width * at
        val height = shown.height * at
        return div {
            col(); flex1(); minH(0.px); minW(0.px)
            if (takeFocus) trackFocus(focus) else keepFocus()
            onFocusChange { if (it) onFocus?.invoke() }
            if (takeFocus) onKeyDown { event ->
                val m = event.modifiers
                when (event.key.takeIf { !m.primary && !m.alt }) {
                    "+", "=" -> step(larger = true)
                    "-" -> step(larger = false)
                    "0" -> chosen = null
                    "1" -> zoomTo(1f)
                    else -> event.propagate()
                }
            }
            bar(this, shown)
            div {
                relative(); flex1(); minH(0.px); overflowHidden(); bg(palette.window)
                onSizeChange { area = it }
                // The first frame does not know yet how much room there is.
                if (size.width <= 0f || size.height <= 0f) return@div
                // They stand still while the picture is scrolled, and are always as many as fill
                // the view, cut to the picture and at whole pixels: a renderer on the graphics
                // card keeps a path as pixels, and would make these anew for every step of a zoom.
                val seenWidth = min(width, size.width)
                val seenHeight = min(height, size.height)
                val left = (size.width - seenWidth) / 2f
                val top = (size.height - seenHeight) / 2f
                val hides = picture?.hidesOn(palette.surface) == true
                div {
                    absolute(); left(left.px); top(top.px); w(seenWidth.px); h(seenHeight.px); overflowHidden(); bg(if (hides) palette.text else palette.surface)
                    canvas({ absolute(); left((floor(left) - left).px); top((floor(top) - top).px); w((size.width + 1f).px); h((size.height + 1f).px) }) {
                        going = null
                        path(squares(size.width + 1f, size.height + 1f), fill = (if (hides) palette.surface else palette.text).withAlpha(0.1f))
                    }
                }
                div {
                    id("pictureScroll")
                    absolute(); inset(0.px); overflowScroll(); trackScroll(scroll)
                    div {
                        id("pictureArea")
                        // A box inside a scrolled one is as large as it says.
                        shrink0(); w(max(width, size.width).px); h(max(height, size.height).px); center()
                        onScrollWheel(fingers = false) { event ->
                            if (event.modifiers.primary) zoomAt(event, event.position, WHEEL.pow(-event.deltaY))
                            else event.propagate()
                        }
                        onPinch { event ->
                            if (event.phase == GesturePhase.Move) zoomAt(event, event.position, event.scale, event.panX, event.panY)
                        }
                        // Not with `onDrag`: that one would take a finger's too, which scrolls and
                        // goes on after it was lifted.
                        onMouseDown { event ->
                            if (takeFocus) focus.focus()
                            if (event.pointer == PointerKind.Touch) return@onMouseDown event.propagate()
                            pulledFrom = event.position
                        }
                        onMouseMove { event ->
                            if (!event.isDragging || event.pointer == PointerKind.Touch) return@onMouseMove event.propagate()
                            val there = going ?: Point(scroll.scrollX, scroll.scrollY)
                            go(there.x - event.position.x + pulledFrom.x, there.y - event.position.y + pulledFrom.y)
                            pulledFrom = event.position
                        }
                        div {
                            id("pictureItself"); role(Role.Image); label("${heading?.let { "$it: " }.orEmpty()}$name, ${shown.size.replace("×", "by")} pixels"); shrink0()
                            shown.addTo(this, width, height)
                        }
                    }
                }
            }
        }
    }

    private fun bar(box: Div, content: Div.() -> Unit) {
        val palette = theme.palette
        val height = if (windowSizeClass() == SizeClass.Compact) 48.px else 32.px
        box.div {
            id("pictureBar")
            row(); itemsCenter(); gap(2.px); h(height); pl(12.px); pr(6.px); shrink0()
            bg(palette.surface); borderB(1.px); borderColor(palette.border); textSize(12.px)
            content()
        }
    }

    private fun bar(box: Div, shown: Picture) {
        val palette = theme.palette
        val phone = windowSizeClass() == SizeClass.Compact
        val name = heading
        val all = chosen == null
        val percent = zoom * 100f
        bar(box) {
            if (name != null) text(name) { medium(); shrink0(); mr(6.px) }
            text(shown.facts) { flex1(); minW(0.px); maxLines(1); ellipsis(); textColor(palette.textMuted) }
            fun act(key: String, name: String, says: String, on: Boolean = false, press: () -> Unit) = button(name, ButtonVariant.Ghost) {
                id(key); h(if (phone) 44.px else 24.px); minW(if (phone) 44.px else 28.px); px(8.px); shrink0(); label(says); tooltip(says); keepFocus()
                if (on) bg(palette.selection)
                onClick { press() }
            }
            act("smaller", "−", "Smaller") { step(larger = false) }
            text(if (percent < 10f) "${(percent * 10f).roundToInt() / 10f}%" else "${percent.roundToInt()}%") { w(44.px); shrink0(); textCenter() }
            act("larger", "+", "Larger") { step(larger = true) }
            act("actual", "1:1", "As large as it is") { zoomTo(1f) }
            act("whole", "Fit", "All of it", on = all) { chosen = null }
        }
    }

    // Every other square of a grid, in as many rectangles as it has rows and columns: bars one
    // way round and bars across them the other way round leave out where two of them meet.
    private fun squares(width: Float, height: Float): Path {
        if (squaresWidth == width && squaresHeight == height) return squares
        val made = Path()
        fun box(left: Float, top: Float, right: Float, bottom: Float, clockwise: Boolean) {
            made.moveTo(left, top)
            if (clockwise) made.lineTo(right, top).lineTo(right, bottom).lineTo(left, bottom)
            else made.lineTo(left, bottom).lineTo(right, bottom).lineTo(right, top)
            made.close()
        }
        for (i in 0..floor(width / SQUARE).toInt() step 2) box(i * SQUARE, 0f, min(width, (i + 1) * SQUARE), height, clockwise = true)
        for (i in 0..floor(height / SQUARE).toInt() step 2) box(0f, i * SQUARE, width, min(height, (i + 1) * SQUARE), clockwise = false)
        squares = made
        squaresWidth = width
        squaresHeight = height
        return made
    }

    private companion object {
        const val MARGIN = 12f
        const val SQUARE = 8f

        /** How small and how large a pixel gets. */
        const val LEAST = 0.01f
        const val MOST = 32f

        /** How large something drawn is shown at first, if it is smaller. */
        const val CLOSER = 480f

        /** How large the larger side of something drawn gets. */
        const val LARGEST = 6000f
        val STEPS = floatArrayOf(0.01f, 0.02f, 0.05f, 0.1f, 0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f, 6f, 8f, 12f, 16f, 24f, 32f)

        /** How much larger a pixel of the wheel's way makes the picture; a notch is about a fifth. */
        const val WHEEL = 1.002f
    }
}
