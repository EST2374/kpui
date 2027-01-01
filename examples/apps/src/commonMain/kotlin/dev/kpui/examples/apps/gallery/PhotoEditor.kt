package dev.kpui.examples.apps.gallery

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.Point
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.withContext

/**
 * The editor's panels, as Samsung's has them: turn and crop, the filters, light and colour, taking
 * things out, drawing, words and stickers; for a video, which part of it and how fast ([Film]).
 */
enum class EditTool { Trim, Crop, Filters, Adjust, Remove, Draw, Text }

/** The smallest side a drag leaves the crop box, as a fraction of the picture's. */
private const val MIN_CROP = 0.08f

/** A corner of the crop box, clockwise from the top left. */
enum class Corner { TopLeft, TopRight, BottomRight, BottomLeft }

/**
 * The editor of one photo or video (APPS-ROADMAP.md, G9): the [edit] so far with undo, a preview
 * of it, and saving it as a copy. A video's pictures are edited as a photo is, by the one it
 * stands at; its [film] plays it. The preview is the picture at about the screen's size, edited on
 * [work] (a background thread in the app, the test's own thread in tests).
 */
class PhotoEditor(
    val item: MediaItem,
    private val source: MediaSource,
    private val work: CoroutineContext,
    /** The longest side of the preview's pixels. */
    private val previewSide: Int = 1440,
    /** The longest side of a saved copy: a 200 MP photo would not fit in the app's memory. */
    private val saveSide: Int = 4096,
    private val onSaved: (Long) -> Unit = {},
) : Entity() {
    /** The edits so far. */
    var edit: PhotoEdit by state(PhotoEdit())
        private set

    /** The panel shown. */
    var tool: EditTool by state(if (item.video) EditTool.Trim else EditTool.Crop)
        private set

    /** The panels there are for [item]. */
    val tools: List<EditTool> = when {
        // What is drawn or written lies over every picture of a video; taking a thing out of each is another matter.
        item.video -> listOfNotNull(EditTool.Trim, EditTool.Crop, EditTool.Filters, EditTool.Adjust, EditTool.Draw, EditTool.Text.takeIf { source.canWrite })
        source.canWrite -> EditTool.entries - EditTool.Trim
        else -> EditTool.entries - EditTool.Trim - EditTool.Text
    }

    /** Shows [tool]'s panel; the preview is cropped everywhere but on the crop panel. */
    fun show(tool: EditTool) {
        if (tool == this.tool) return
        this.tool = tool
        film?.let { film ->
            if (tool == EditTool.Trim) film.follow() else if (film.rest()) read(film.still)
        }
        mixing = false
        if (!removing) marked = emptyList()
        removeFailed = false
        render()
        makeSmall()
    }

    /** The slider the adjust panel shows. */
    var adjustment: Adjustment by state(Adjustment.Brightness)

    /** Whether the adjust panel changes single colours, and which one. */
    var mixing: Boolean by state(false)
    var colour: PhotoColour by state(PhotoColour.Red)

    /**
     * The edited preview: uncropped while the crop panel shows (the box is drawn over it),
     * cropped on the others. `null` until the picture was read.
     */
    var preview: Image? by state(null)
        private set

    /** The preview's size in pixels, also where there is no [Image] (tests without a renderer). */
    var previewWidth: Int by state(0)
        private set
    var previewHeight: Int by state(0)
        private set

    /** The picture as it is now under each filter, small; empty until the filters were opened. */
    var filterPreviews: Map<PhotoFilter, Image> by state(emptyMap())
        private set

    /** While `true`, [preview] is the picture as it was, in the shape it has now, to compare. */
    var comparing: Boolean by state(false)
        private set

    /** Whether the picture could not be read. */
    var failed: Boolean by state(false)
        private set

    /** Whether a copy is being saved. */
    var saving: Boolean by state(false)
        private set

    /** How much of a video is saved, 0 to 1. */
    var saved: Float by state(0f)
        private set

    /** Whether the last save failed. */
    var saveFailed: Boolean by state(false)
        private set

    /** Whether it failed with the storage full. */
    var storageFull: Boolean by state(false)
        private set

    /** Whether [saveOver] works on this photo, and not only [save]. */
    val canReplace: Boolean = source.canReplace(item)

    /** Whether the photo was saved over before and [revert] can bring back what it was. */
    var hasOriginal: Boolean by state(false)
        private set

    private val undone = ArrayList<PhotoEdit>()
    private val redone = ArrayList<PhotoEdit>()

    private var hasSteps: Boolean by state(false)

    /** Whether there is a step to undo, or one undone to do again. */
    val canUndo: Boolean get() = hasSteps || marked.isNotEmpty()
    var canRedo: Boolean by state(false)
        private set

    // The slider being dragged, an [Adjustment] or [TILT]: its steps make one undo step.
    private var dragging: Any? = null

    private var base: Pixels? = null

    // The picture at a glance: enough for its light and for the filters' previews.
    private var small: Pixels? = null

    // What [balance] last set, while the sliders still say so.
    private var balance: Map<Adjustment, Float>? = null
    private var rendering = false

    // The preview before anything is drawn on it, and what it was made of.
    private var coloured: Pixels? = null
    private var colouredOf: PhotoEdit? = null
    private var colouredCropped = false
    private var renderAgain = false

    init {
        if (canReplace) launch { hasOriginal = source.hasOriginal(item) }
        read(0)
    }

    /** The player and the strip of a video; `null` for a photo. */
    val film: Film? = if (item.video) Film(source, this) else null

    override fun release() {
        film?.release()
        super.release()
    }

    // Reads the picture to edit: the photo, or the video's at [at].
    private fun read(at: Long) {
        launch {
            var read: Pixels? = null
            if (item.video) source.frames(item, listOf(at), previewSide) { _, pixels -> read = pixels } else read = source.pixels(item, previewSide)
            val picture = read
            if (picture == null) {
                // Without a new one, a video's last picture still shows what an edit does.
                failed = base == null
            } else {
                base = picture
                small = withContext(work) { shrunk(picture, SMALL) }
                // What was made of the picture before this one.
                coloured = null
                colouredOf = null
                smallOf = null
                render()
                makeSmall()
            }
        }
    }

    /** The picture's size once turned, before cropping: what the crop box is a fraction of. */
    val turnedWidth: Int get() = base?.let { edit.turnedSize(it.width, it.height).first } ?: 0
    val turnedHeight: Int get() = base?.let { edit.turnedSize(it.width, it.height).second } ?: 0

    /** Turns the picture a quarter clockwise. */
    fun turn() = change(edit.turned())

    /** Mirrors the picture left to right. */
    fun flip() = change(edit.flipped())

    /** Crops to [aspect], as large as fits in the middle; [Aspect.Free] keeps the box as it is. */
    fun aspect(aspect: Aspect) {
        val b = base ?: return
        val (w, h) = edit.turnedSize(b.width, b.height)
        val ratio = when (aspect) {
            Aspect.Free -> 0f
            Aspect.Original -> w.toFloat() / h
            else -> aspect.ratio
        }
        val crop = if (aspect == Aspect.Free) edit.crop else CropBox.centred(ratio, w, h)
        change(edit.copy(aspect = aspect, crop = crop))
    }

    /**
     * Moves [corner] of the box that was [from] when the drag started by [dx], [dy] (fractions
     * of the turned picture). A fixed aspect keeps its shape, led by the horizontal move.
     */
    fun dragCorner(corner: Corner, from: CropBox, dx: Float, dy: Float, last: Boolean = false) {
        // A fixed shape on a long picture (a square of a scrolled screenshot, 9:16 of a
        // panorama) is thinner than the smallest box a drag otherwise leaves: then it may stay
        // as thin as it is, or at the picture's edge there would be no room to keep it in.
        val minW = minOf(MIN_CROP, from.width)
        val minH = minOf(MIN_CROP, from.height)
        var l = from.left
        var t = from.top
        var r = from.right
        var b = from.bottom
        when (corner) {
            Corner.TopLeft -> { l = (l + dx).coerceIn(0f, r - minW); t = (t + dy).coerceIn(0f, b - minH) }
            Corner.TopRight -> { r = (r + dx).coerceIn(l + minW, 1f); t = (t + dy).coerceIn(0f, b - minH) }
            Corner.BottomRight -> { r = (r + dx).coerceIn(l + minW, 1f); b = (b + dy).coerceIn(t + minH, 1f) }
            Corner.BottomLeft -> { l = (l + dx).coerceIn(0f, r - minW); b = (b + dy).coerceIn(t + minH, 1f) }
        }
        var box = CropBox(l, t, r, b)
        val ratio = fixedRatio()
        if (ratio > 0f) box = keepRatio(box, corner, ratio)
        dragTo(edit.copy(crop = box), last)
    }

    /** Moves the whole box that was [from] by [dx], [dy], keeping it inside the picture. */
    fun moveCrop(from: CropBox, dx: Float, dy: Float, last: Boolean = false) {
        val x = dx.coerceIn(-from.left, 1f - from.right)
        val y = dy.coerceIn(-from.top, 1f - from.bottom)
        dragTo(edit.copy(crop = CropBox(from.left + x, from.top + y, from.right + x, from.bottom + y)), last)
    }

    /** Sets [adjustment] to [value]; the steps of one drag of a slider undo together. */
    fun adjust(adjustment: Adjustment, value: Float) = slideTo(edit.with(adjustment, value), adjustment)

    /** Straightens the picture by [degrees] clockwise; the steps of one drag of the slider undo together. */
    fun straighten(degrees: Float) = slideTo(edit.tilted(degrees), TILT)

    /** Whether the sliders are where [balance] put them. */
    val balanced: Boolean get() = balance != null && edit.light == balance

    /**
     * Sets the sliders by the picture's own light ([balancedLight]) as one step, or back to 0
     * where they already are there. The ones it does not use go to 0 as well: it starts from the
     * picture, not from what was tried before.
     */
    fun balance() {
        if (balanced) return change(edit.copy(light = emptyMap()))
        val from = small ?: return
        launch {
            val wanted = edit.shapeOnly()
            val light = withContext(work) { balancedLight(wanted.apply(from)) }
            balance = light
            change(edit.copy(light = light))
            // Also where nothing changed: the button shows it.
            notify()
        }
    }

    /** Changes [colour] by itself; the steps of one drag of a slider undo together. */
    fun shift(shift: ColourShift) {
        val before = edit.shift(colour)
        // The three sliders of each colour are steps of their own.
        val moved = when {
            shift.hue != before.hue -> 0
            shift.saturation != before.saturation -> 1
            else -> 2
        }
        slideTo(edit.with(colour, shift), colour to moved)
    }

    /** Makes all but [colour] grey, or gives the others their colours back. */
    fun keepOnly(on: Boolean) = change(edit.keepingOnly(colour, on))

    /** Chooses the [colour] the photo has at ([x], [y]) in fractions of the preview; a grey one chooses none. */
    fun pickColour(x: Float, y: Float) {
        val from = small ?: return
        val seen = edit.shapeOnly().apply(from)
        val atX = (x * seen.width).toInt()
        val atY = (y * seen.height).toInt()
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        // A little around it as well: one pixel is no more than its noise.
        for (py in atY - 1..atY + 1) for (px in atX - 1..atX + 1) {
            if (px !in 0 until seen.width || py !in 0 until seen.height) continue
            val c = seen[px, py]
            r += c shr 16 and 0xFF
            g += c shr 8 and 0xFF
            b += c and 0xFF
            n++
        }
        if (n > 0) PhotoColour.of((r / n shl 16) or (g / n shl 8) or b / n)?.let { colour = it }
    }

    /** Lays [filter] over the picture at its full strength, or none. */
    fun filter(filter: PhotoFilter?) = change(edit.copy(filter = filter, filterStrength = 1f))

    /** How much of the filter shows, 0 to 1; the steps of one drag of the slider undo together. */
    fun filterStrength(strength: Float) = slideTo(edit.copy(filterStrength = strength.coerceIn(0f, 1f)), STRENGTH)

    /** Shows the picture as it was while [on], as a finger rests on it. */
    fun compare(on: Boolean) {
        if (on == comparing || (on && !edit.hasColour && !edit.hasMarks)) return
        comparing = on
        render()
    }

    private fun slideTo(next: PhotoEdit, slider: Any) {
        if (next == edit) return
        if (dragging == slider) {
            edit = next
            writeLabels()
            render()
        } else {
            change(next)
            dragging = slider
        }
    }

    // Where the picture in the editor's stage is in the turned one: what every touch goes through.

    private fun turned(): Pair<Int, Int> = base?.let { edit.turnedSize(it.width, it.height) } ?: (1 to 1)

    /** What [preview] shows of the turned picture. */
    private val shown: CropBox get() = if (tool == EditTool.Crop) CropBox() else edit.crop

    /**
     * The fractions of the turned picture that [Stroke]s and [Label]s count in, for the point
     * ([x], [y]) in fractions of the preview.
     */
    fun inPicture(x: Float, y: Float): Point {
        val (w, h) = turned()
        val box = shown
        val px = (box.left + x * box.width) * w
        val py = (box.top + y * box.height) * h
        val leaning = Leaning(w.toFloat(), h.toFloat(), edit.tilt)
        return Point(leaning.backX(px, py) / w, leaning.backY(px, py) / h)
    }

    /** The other way around: where in the preview, in its fractions, a point of the turned picture shows. */
    fun inPreview(x: Float, y: Float): Point {
        val (w, h) = turned()
        val box = shown
        val leaning = Leaning(w.toFloat(), h.toFloat(), edit.tilt)
        return Point(
            (leaning.x(x * w, y * h) / w - box.left) / box.width,
            (leaning.y(x * w, y * h) / h - box.top) / box.height,
        )
    }

    /** How long, in fractions of the preview's width, a length in fractions of the longest side shows. */
    fun lengthInPreview(length: Float): Float {
        val (w, h) = turned()
        return length * max(w, h) * Leaning(w.toFloat(), h.toFloat(), edit.tilt).scale / (shown.width * w)
    }

    /** Changes what is kept of a video; the steps of one drag, up to the [last], undo together. */
    internal fun cut(clip: Clip, last: Boolean) {
        if (dragStart == null) dragStart = edit
        edit = edit.copy(clip = clip)
        if (last) {
            val start = dragStart!!
            dragStart = null
            if (start != edit) record(start)
        }
        film?.follow()
    }

    // Taking things out.

    /** What is painted over to be taken out, until [remove] does it. */
    var marked: List<Stroke> by state(emptyList())
        private set

    // What was taken out and still is in the preview: it goes when the preview has it, too.
    private var leaving: List<Stroke> by state(emptyList())

    /** Whether [stroke] marks something to be taken out. */
    fun isMark(stroke: Stroke): Boolean = stroke in marked || stroke in leaving

    /** Whether it is being taken out, and how much of that is done, 0 to 1. */
    var removing: Boolean by state(false)
        private set
    var removed: Float by state(0f)
        private set

    /** Whether the last [remove] found nothing to fill the hole with. */
    var removeFailed: Boolean by state(false)
        private set

    /** How wide a finger marks, 0 to 1. */
    var reach: Float by state(0.4f)

    private var removal: Job? = null

    // Counts the removals: one that was stopped has nothing to say about the next.
    private var removals = 0

    /**
     * Takes out what is [marked] and fills the hole from the rest of the photo ([Removal]), as
     * one step. Only the preview is looked at; what was found fits the full photo as well.
     */
    fun remove() {
        val from = base ?: return
        if (removing || marked.isEmpty()) return
        val wanted = edit
        val marks = marked.map(wanted::onFile)
        removing = true
        removed = 0f
        removeFailed = false
        val mine = ++removals
        removal = launch {
            val progress = MutableStateFlow(0f)
            val shown = launch { progress.collect { removed = it } }
            try {
                val found = withContext(work) { removal(wanted.cleared(from), holeOf(marks, from.width, from.height)) { progress.value = it } }
                if (found == null) {
                    removeFailed = true
                } else if (edit.removed == wanted.removed) {
                    // Only in the photo it was found in.
                    leaving = marked
                    change(edit.copy(removed = edit.removed + found))
                }
                marked = emptyList()
            } finally {
                shown.cancel()
                if (mine == removals) removing = false
            }
        }
    }

    /** Stops [remove]; what was marked stays marked. */
    fun stopRemoving() {
        if (!removing) return
        removals++
        removal?.cancel()
        removing = false
    }

    /** Marks nothing any more. */
    fun unmark() {
        if (!removing) marked = emptyList()
    }

    // Drawing.

    /** What there is to draw with: no mosaic on a video, where other pixels lie under it in every picture. */
    val brushes: List<Brush> = if (item.video) Brush.entries - Brush.Mosaic else Brush.entries

    /** What a finger draws with, how thick (0 to 1), and its colour. */
    var brush: Brush by state(Brush.Pen)
    var thickness: Float by state(0.3f)
    var ink: Int by state(INKS[2])

    /** The stroke under the finger, which the preview does not have yet. */
    var drawing: Stroke? by state(null)
        private set

    /** The strokes that [preview] shows. */
    private var previewStrokes: List<Stroke> by state(emptyList())

    // A playing video lies over the preview: what is drawn on it has to lie over the video.
    private val overVideo: Boolean get() = film != null && tool == EditTool.Trim

    /** The strokes to draw over the preview: the finger's, the last ones until the preview has them, and all of them over a playing video. */
    val strokesOver: List<Stroke>
        get() {
            val waiting = when {
                comparing -> emptyList()
                overVideo -> edit.strokes
                else -> edit.strokes.filter { stroke -> previewStrokes.none { it === stroke } } + marked + leaving
            }
            return drawing?.let { waiting + it } ?: waiting
        }

    /** How wide the brush draws, as a fraction of the picture's longest side. */
    val brushWidth: Float
        get() {
            val thin = when (brush) {
                Brush.Pen -> 0.003f
                Brush.Marker -> 0.015f
                Brush.Mosaic, Brush.Eraser -> 0.02f
            }
            return thin * (1f + thickness * thickness * 11f)
        }

    private val erasing: Boolean get() = tool == EditTool.Draw && brush == Brush.Eraser

    /** A finger went down at ([x], [y]) in fractions of the preview. */
    fun drawFrom(x: Float, y: Float) {
        if (removing) return
        val at = inPicture(x, y)
        drawing = null
        if (tool == EditTool.Remove) {
            removeFailed = false
            drawing = Stroke(Brush.Marker, MARKED, (0.01f + reach * 0.09f) * max(shown.width, shown.height), floatArrayOf(at.x, at.y))
        } else if (erasing) {
            erasedAt = at
            erase(at)
        } else {
            // In a part of the picture a brush keeps its size on the screen.
            val width = brushWidth * max(shown.width, shown.height)
            drawing = Stroke(brush, ink, width, floatArrayOf(at.x, at.y))
        }
    }

    /** And moved to ([x], [y]). */
    fun drawTo(x: Float, y: Float) {
        val at = inPicture(x, y)
        if (erasing) return erase(at)
        val line = drawing ?: return
        val n = line.points.size
        // Closer together than anyone sees: a finger that rests would fill the stroke with them.
        if (abs(line.points[n - 2] - at.x) + abs(line.points[n - 1] - at.y) < 0.0008f) return
        val points = line.points.copyOf(n + 2)
        points[n] = at.x
        points[n + 1] = at.y
        drawing = Stroke(line.brush, line.color, line.width, points)
    }

    /** The finger lifted: the stroke, or all that was erased with it, is one step. A cancelled one is none. */
    fun endDrawing(cancelled: Boolean = false) {
        val line = drawing
        drawing = null
        if (erasing) {
            erasedAt = null
            val start = dragStart ?: return
            dragStart = null
            if (cancelled) {
                edit = start
                render()
            } else if (start != edit) {
                record(start)
            }
            return
        }
        if (line == null || cancelled) return
        if (tool == EditTool.Remove) marked = marked + line else change(edit.copy(strokes = edit.strokes + line))
    }

    private var erasedAt: Point? = null

    private fun erase(at: Point) {
        val from = erasedAt ?: at
        erasedAt = at
        val (w, h) = turned()
        val reach = brushWidth * max(w, h) / 2f
        val left = edit.strokes.filterNot { it.touches(from.x * w, from.y * h, at.x * w, at.y * h, w.toFloat(), h.toFloat(), reach) }
        if (left.size != edit.strokes.size) dragTo(edit.copy(strokes = left), last = false)
    }

    // Words and stickers.

    /** Whether words can be laid over the picture here. */
    val canWrite: Boolean get() = source.canWrite

    /** Which of [PhotoEdit.labels] the text panel changes, or −1. */
    var selected: Int by state(-1)
        private set

    /** The label the text panel changes. */
    val selectedLabel: Label? get() = edit.labels.getOrNull(selected)

    /** The labels' pictures, by what they look like. */
    private var written: Map<LabelLook, WrittenLabel> by state(emptyMap())

    // What was last shown for each label: a letter more has its picture a moment later, and the
    // words must not blink until then.
    private val lastWritten = HashMap<Int, WrittenLabel>()

    /** The picture of the label at [index], or `null` until it is made. */
    fun writtenLabel(index: Int): WrittenLabel? {
        val label = edit.labels.getOrNull(index) ?: return null
        if (label.text.isBlank()) return null
        val made = written[label.look]
        if (made != null) lastWritten[index] = made
        return made ?: lastWritten[index]
    }

    /** Selects the label at [index] for the panel, or none with −1. */
    fun select(index: Int) {
        selected = if (index in edit.labels.indices) index else -1
        dragging = null
    }

    /** Lays [text] over the middle of what is seen, selected, as high as [size] of the longest side. */
    fun addLabel(text: String, size: Float = WORDS) {
        val middle = inPicture(0.5f, 0.5f)
        val box = shown
        val label = Label(
            text, labelInk, labelFilled, middle.x, middle.y,
            size = size * max(box.width, box.height),
            // Upright on a picture that was straightened, too.
            angle = -edit.tilt,
        )
        change(edit.copy(labels = edit.labels + label))
        select(edit.labels.lastIndex)
        dragging = "text$selected"
    }

    /** The colour of the next label, and whether it stands on a field of it. */
    var labelInk: Int by state(INKS[0])
        private set
    var labelFilled: Boolean by state(false)
        private set

    /** Writes [text] into the selected label, or into a new one; what is typed in one go is one step. */
    fun write(text: String) {
        val label = selectedLabel
        if (label == null) {
            if (text.isNotEmpty()) addLabel(text)
        } else {
            slideTo(with(label.copy(text = text)), "text$selected")
        }
    }

    /** Gives the selected label and the next one [color]. */
    fun labelColor(color: Int) {
        labelInk = color
        selectedLabel?.let { change(with(it.copy(color = color))) }
    }

    /** Puts the selected label and the next one on a field of their colour, or takes it away. */
    fun labelField(filled: Boolean) {
        labelFilled = filled
        selectedLabel?.let { change(with(it.copy(filled = filled))) }
    }

    /** Takes the selected label off the picture. */
    fun removeLabel() {
        val index = selected
        if (selectedLabel == null) return
        // The ones after it move up a place, their pictures with them.
        lastWritten.clear()
        change(edit.copy(labels = edit.labels.filterIndexed { i, _ -> i != index }))
        selected = -1
    }

    private fun with(label: Label): PhotoEdit =
        edit.copy(labels = edit.labels.mapIndexed { i, old -> if (i == selected) label else old })

    /** The label at ([x], [y]) in a preview [width] × [height] large, the topmost first, or −1. */
    fun labelAt(x: Float, y: Float, width: Float, height: Float): Int {
        for (i in edit.labels.indices.reversed()) {
            val box = labelBox(i, width, height) ?: continue
            val (dx, dy) = box.along(x, y)
            // A finger is wider than a small word.
            if (abs(dx) <= max(box.width / 2f, FINGER) && abs(dy) <= max(box.height / 2f, FINGER)) return i
        }
        return -1
    }

    /** Where the label at [index] is on a preview [width] × [height] large. */
    fun labelBox(index: Int, width: Float, height: Float): LabelBox? {
        val label = edit.labels.getOrNull(index) ?: return null
        val picture = writtenLabel(index)
        val at = inPreview(label.x, label.y)
        val line = lengthInPreview(label.size) * width
        val high = line * (picture?.lines ?: 1)
        val wide = if (picture == null) line else high * picture.width / picture.height
        return LabelBox(at.x * width, at.y * height, wide, high, label.angle + edit.tilt)
    }

    private var labelStart: Label? = null

    /** A finger took hold of the selected label, to move it or by its corner. */
    fun holdLabel() {
        labelStart = selectedLabel
    }

    /** Moves the held label by ([dx], [dy]) in fractions of the preview from where it was. */
    fun moveLabel(dx: Float, dy: Float, last: Boolean = false) {
        val start = labelStart ?: return
        val was = inPreview(start.x, start.y)
        // Its middle stays on the picture, or it could not be taken hold of again.
        val to = inPicture((was.x + dx).coerceIn(0f, 1f), (was.y + dy).coerceIn(0f, 1f))
        dragTo(with(start.copy(x = to.x, y = to.y)), last)
        if (last) labelStart = null
    }

    /**
     * Pulls the held label by its corner: it was ([fromX], [fromY]) from its middle and is now
     * ([toX], [toY]), in pixels of the screen. It grows and turns with the finger, and rests
     * upright and at the quarters when it comes close.
     */
    fun pullLabel(fromX: Float, fromY: Float, toX: Float, toY: Float, last: Boolean = false) {
        val start = labelStart ?: return
        val before = hypot(fromX, fromY)
        val now = hypot(toX, toY)
        if (before > 0f && now > 0f) {
            val turned = ((atan2(toY, toX) - atan2(fromY, fromX)) * 180 / PI).toFloat()
            var angle = upTo180(start.angle + edit.tilt + turned)
            val quarter = (angle / 90f).roundToInt() * 90f
            if (abs(angle - quarter) < 4f) angle = quarter
            val size = (start.size * now / before).coerceIn(0.015f, 0.8f)
            dragTo(with(start.copy(size = size, angle = upTo180(angle - edit.tilt))), last)
        } else if (last) {
            dragTo(edit, last = true)
        }
        if (last) labelStart = null
    }

    // Makes the pictures of the labels that have none yet.
    private fun writeLabels() {
        if (!source.canWrite) return
        val looks = edit.labels.filter { it.text.isNotBlank() }.map { it.look }.distinct()
        val missing = looks.filter { it !in written && it !in writing }
        if (missing.isEmpty()) return
        writing += missing
        launch {
            val made = withContext(work) { missing.map { look -> look to source.write(look, LINE) } }
            writing -= missing.toSet()
            val now = edit.labels.map { it.look }.toSet()
            // Without the ones nobody has any more: every letter typed made one.
            written = buildMap {
                for ((look, picture) in written) if (look in now) put(look, picture)
                for ((look, pixels) in made) {
                    if (pixels != null) put(look, WrittenLabel(source.image(pixels), pixels.width, pixels.height, look.lines))
                }
            }
            // One that came back with an undo meanwhile.
            if (looks.toSet() != now) writeLabels()
        }
    }

    private val writing = HashSet<LabelLook>()

    // The labels for a picture to be saved, as sharp as they will be in it.
    private fun written(edit: PhotoEdit, full: Pixels): Map<LabelLook, Pixels> {
        val (w, h) = edit.turnedSize(full.width, full.height)
        return edit.written(w, h, source::write)
    }

    /** Undoes the last step. */
    fun undo() {
        if (removing) return stopRemoving()
        // What is only marked has changed nothing yet.
        if (marked.isNotEmpty()) {
            marked = marked.dropLast(1)
            return
        }
        val previous = undone.removeLastOrNull() ?: return
        redone += edit
        set(previous)
    }

    /** Does the last undone step again. */
    fun redo() {
        if (removing) return
        val next = redone.removeLastOrNull() ?: return
        undone += edit
        set(next)
    }

    /** Back to the original picture, as one step that can be undone. */
    fun reset() {
        stopRemoving()
        marked = emptyList()
        if (edit != PhotoEdit()) change(PhotoEdit())
    }

    /**
     * Saves the edited picture as a new photo next to the original, from the full picture (up
     * to [saveSide]), and calls back with the copy's id.
     */
    fun save() = saving {
        if (item.video) source.saveVideo(item, edit) { saved = it } else source.saveCopy(item, edited() ?: return@saving null)
    }

    private var savingJob: Job? = null

    /** Whether saving goes on when the app is left. */
    val savesInBackground: Boolean get() = item.video && source.savesVideosInBackground

    /** Stops saving a video, which can take as long as it plays; nothing of it is left. */
    fun stopSaving() {
        if (item.video) savingJob?.cancel()
    }

    /**
     * Saves the edited picture over the photo itself, which keeps its place and its id; what it
     * was stays kept, and [revert] brings it back. Whoever says no to the platform's question is
     * back in the editor.
     */
    fun saveOver() = saving(asks = true) {
        val picture = edited() ?: return@saving null
        if (source.replace(item, picture)) item.id else null
    }

    /** Brings back the photo as it was before it was first saved over. */
    fun revert() = saving(asks = true) { if (source.revert(item)) item.id else null }

    // The edit as it is when the saving begins, on the full picture.
    private suspend fun edited(): Pixels? {
        val wanted = edit
        val full = source.pixels(item, saveSide) ?: return null
        return withContext(work) { wanted.apply(full, mayChangeSource = true, written = written(wanted, full)) }
    }

    // One at a time: [write] returns the id of the photo to show, or `null` when it failed.
    private fun saving(asks: Boolean = false, write: suspend () -> Long?) {
        if (saving || removing) return
        saving = true
        saved = 0f
        saveFailed = false
        film?.video?.pause()
        savingJob = launch {
            var refused = false
            val id = try {
                refused = asks && !source.mayReplace(item)
                if (refused) null else write()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // No room, a picture too large for the memory, a codec that gives up: the edit stays, to try again.
                null
            } finally {
                saving = false
            }
            if (id != null) onSaved(id) else if (!refused) {
                storageFull = source.lacksRoom(item)
                saveFailed = true
            }
        }
    }

    private fun fixedRatio(): Float {
        val b = base ?: return 0f
        val (w, h) = edit.turnedSize(b.width, b.height)
        // The box is in fractions; a ratio of pixels is (fw · w) / (fh · h).
        return when (edit.aspect) {
            Aspect.Free -> 0f
            Aspect.Original -> 1f
            else -> edit.aspect.ratio * h / w
        }
    }

    // Shrinks the box to [ratio] (in fractions) towards the corner opposite the dragged one.
    private fun keepRatio(box: CropBox, corner: Corner, ratio: Float): CropBox {
        var w = box.width
        var h = w / ratio
        if (h > box.height) {
            h = box.height
            w = h * ratio
        }
        return when (corner) {
            Corner.TopLeft -> CropBox(box.right - w, box.bottom - h, box.right, box.bottom)
            Corner.TopRight -> CropBox(box.left, box.bottom - h, box.left + w, box.bottom)
            Corner.BottomRight -> CropBox(box.left, box.top, box.left + w, box.top + h)
            Corner.BottomLeft -> CropBox(box.right - w, box.top, box.right, box.top + h)
        }
    }

    // A drag is one undo step: the first move remembers where it started.
    private var dragStart: PhotoEdit? = null

    private fun dragTo(next: PhotoEdit, last: Boolean) {
        if (dragStart == null) dragStart = edit
        edit = next
        if (last) {
            val start = dragStart!!
            dragStart = null
            if (start != next) record(start)
        }
        render()
    }

    private fun change(next: PhotoEdit) {
        if (next == edit) return
        saveFailed = false
        record(edit)
        set(next)
    }

    private fun record(previous: PhotoEdit) {
        undone += previous
        redone.clear()
        dragging = null
        hasSteps = true
        canRedo = false
    }

    private fun set(next: PhotoEdit) {
        dragging = null
        edit = next
        if (selected >= next.labels.size) selected = -1
        writeLabels()
        hasSteps = undone.isNotEmpty()
        canRedo = redone.isNotEmpty()
        film?.follow()
        render()
        makeSmall()
    }

    /**
     * Makes the preview again, when the edit or the panel changed. One at a time, and once more
     * with the newest edit after it: a slider sends its steps faster than a phone makes pictures,
     * and dropping each for the next would show none until the finger stops.
     */
    fun render() {
        val b = base ?: return
        renderAgain = true
        if (rendering) return
        rendering = true
        launch {
            try {
                while (renderAgain) {
                    renderAgain = false
                    val wanted = if (comparing) edit.shapeOnly() else edit
                    val cropped = tool != EditTool.Crop
                    val plain = wanted.withoutMarks().copy(clip = Clip())
                    val kept = coloured.takeIf { plain == colouredOf && cropped == colouredCropped }
                    val out = withContext(work) {
                        // Kept without the strokes: a new one is no reason to colour it all again.
                        val under = kept ?: plain.apply(b, cropped)
                        coloured = under
                        colouredOf = plain
                        colouredCropped = cropped
                        val (w, h) = wanted.turnedSize(b.width, b.height)
                        // The labels lie over the preview as pictures of their own, to be moved.
                        if (overVideo) under else wanted.marked(under, w, h, cropped, mayChangeIt = false, written = emptyMap())
                    }
                    preview = source.image(out)
                    previewStrokes = if (overVideo) emptyList() else wanted.strokes
                    if (wanted.removed == edit.removed) leaving = emptyList()
                    previewWidth = out.width
                    previewHeight = out.height
                }
            } finally {
                rendering = false
            }
        }
    }

    // What the filters' previews were made of, so that they are made again only when that changed.
    private var smallOf: PhotoEdit? = null

    private fun makeSmall() {
        val from = small ?: return
        val wanted = edit.withoutMarks().copy(filter = null, filterStrength = 1f, clip = Clip())
        if (tool != EditTool.Filters || wanted == smallOf) return
        smallOf = wanted
        launch {
            val made = withContext(work) { PhotoFilter.entries.map { it to wanted.copy(filter = it).apply(from) } }
            // The picture may have been turned meanwhile, and the newer ones be there already.
            if (smallOf != wanted) return@launch
            filterPreviews = buildMap { for ((filter, pixels) in made) source.image(pixels)?.let { put(filter, it) } }
        }
    }

    private companion object {
        const val TILT = "tilt"
        const val STRENGTH = "strength"

        /** The colour over what will be taken out: none that a photo has much of. */
        const val MARKED = 0xFFFF2D87.toInt()

        /** The longest side of [small]. */
        const val SMALL = 192

        /** How high a line of a label is drawn for the preview. */
        const val LINE = 120

        /** How high new words are, as a fraction of the longest side. */
        const val WORDS = 0.08f

        /** Half of what a finger covers. */
        const val FINGER = 22f
    }
}

/** The colours to draw and write with, as Samsung's editor offers them in a row. */
val INKS: List<Int> = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFF44336, 0xFFFF9800, 0xFFFFEB3B, 0xFF4CAF50, 0xFF2196F3, 0xFF9C27B0, 0xFFFF80AB,
).map { it.toInt() }

/** A [Label]'s words as a picture of [width] × [height] pixels with [lines] lines; no [image] where nothing is drawn. */
class WrittenLabel(val image: Image?, val width: Int, val height: Int, val lines: Int)

/** Where a label is on the screen: its middle, its size, and how far it is turned, clockwise. */
class LabelBox(val x: Float, val y: Float, val width: Float, val height: Float, val angle: Float) {
    private val c = cos(angle * PI / 180).toFloat()
    private val s = sin(angle * PI / 180).toFloat()

    /** How far ([px], [py]) is from the middle, along the label and across it. */
    fun along(px: Float, py: Float): Pair<Float, Float> {
        val dx = px - x
        val dy = py - y
        return dx * c + dy * s to -dx * s + dy * c
    }

    /** Where its bottom right corner is, the one it is pulled by. */
    val corner: Point get() = Point(x + width / 2f * c - height / 2f * s, y + width / 2f * s + height / 2f * c)
}
