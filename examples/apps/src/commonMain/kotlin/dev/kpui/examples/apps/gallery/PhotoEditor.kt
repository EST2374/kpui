package dev.kpui.examples.apps.gallery

import dev.kpui.Entity
import dev.kpui.Image
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/** The editor's panels, as Samsung's has them: turn and crop, the filters, light and colour. */
enum class EditTool { Crop, Filters, Adjust }

/** The smallest side a drag leaves the crop box, as a fraction of the picture's. */
private const val MIN_CROP = 0.08f

/** A corner of the crop box, clockwise from the top left. */
enum class Corner { TopLeft, TopRight, BottomRight, BottomLeft }

/**
 * The editor of one photo (APPS-ROADMAP.md, G9): the [edit] so far with undo, a preview of it,
 * and saving it as a copy. The preview is the picture at about the screen's size, edited on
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
    var tool: EditTool by state(EditTool.Crop)
        private set

    /** Shows [tool]'s panel; the preview is cropped everywhere but on the crop panel. */
    fun show(tool: EditTool) {
        if (tool == this.tool) return
        this.tool = tool
        render()
        makeSmall()
    }

    /** The slider the adjust panel shows. */
    var adjustment: Adjustment by state(Adjustment.Brightness)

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

    /** While `true`, [preview] is without the changes of light and colour, to compare. */
    var comparing: Boolean by state(false)
        private set

    /** Whether the picture could not be read. */
    var failed: Boolean by state(false)
        private set

    /** Whether a copy is being saved. */
    var saving: Boolean by state(false)
        private set

    /** Whether the last save failed. */
    var saveFailed: Boolean by state(false)
        private set

    private val undone = ArrayList<PhotoEdit>()
    private val redone = ArrayList<PhotoEdit>()

    /** Whether there is a step to undo, or one undone to do again. */
    var canUndo: Boolean by state(false)
        private set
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
    private var renderAgain = false

    init {
        launch {
            val read = source.pixels(item, previewSide)
            if (read == null) {
                failed = true
            } else {
                base = read
                small = withContext(work) { shrunk(read, SMALL) }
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
            val wanted = edit.withoutColour()
            val light = withContext(work) { balancedLight(wanted.apply(from)) }
            balance = light
            change(edit.copy(light = light))
            // Also where nothing changed: the button shows it.
            notify()
        }
    }

    /** Lays [filter] over the picture at its full strength, or none. */
    fun filter(filter: PhotoFilter?) = change(edit.copy(filter = filter, filterStrength = 1f))

    /** How much of the filter shows, 0 to 1; the steps of one drag of the slider undo together. */
    fun filterStrength(strength: Float) = slideTo(edit.copy(filterStrength = strength.coerceIn(0f, 1f)), STRENGTH)

    /** Shows the picture without the changes of light and colour while [on], as a finger rests on it. */
    fun compare(on: Boolean) {
        if (on == comparing || (on && !edit.hasColour)) return
        comparing = on
        render()
    }

    private fun slideTo(next: PhotoEdit, slider: Any) {
        if (next == edit) return
        if (dragging == slider) {
            edit = next
            render()
        } else {
            change(next)
            dragging = slider
        }
    }

    /** Undoes the last step. */
    fun undo() {
        val previous = undone.removeLastOrNull() ?: return
        redone += edit
        set(previous)
    }

    /** Does the last undone step again. */
    fun redo() {
        val next = redone.removeLastOrNull() ?: return
        undone += edit
        set(next)
    }

    /** Back to the original picture, as one step that can be undone. */
    fun reset() {
        if (edit != PhotoEdit()) change(PhotoEdit())
    }

    /**
     * Saves the edited picture as a new photo next to the original, from the full picture (up
     * to [saveSide]), and calls back with the copy's id.
     */
    fun save() {
        if (saving) return
        saving = true
        saveFailed = false
        val wanted = edit
        launch {
            val id = try {
                val full = source.pixels(item, saveSide)
                if (full == null) null else source.saveCopy(item, withContext(work) { wanted.apply(full, mayChangeSource = true) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // No room, or a picture too large for the memory: the edit stays, to try again.
                null
            } finally {
                saving = false
            }
            if (id == null) saveFailed = true else onSaved(id)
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
        canUndo = true
        canRedo = false
    }

    private fun set(next: PhotoEdit) {
        dragging = null
        edit = next
        canUndo = undone.isNotEmpty()
        canRedo = redone.isNotEmpty()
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
                    val wanted = if (comparing) edit.withoutColour() else edit
                    val cropped = tool != EditTool.Crop
                    val out = withContext(work) { wanted.apply(b, cropped) }
                    preview = source.image(out)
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
        val wanted = edit.copy(filter = null, filterStrength = 1f)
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

        /** The longest side of [small]. */
        const val SMALL = 192
    }
}
