package dev.kpui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

// The text layers of a Lottie file (roadmap K17): what they say and how they look, where each
// letter stands, and how the animators of a layer move letters apart from each other. A file
// may bring the outlines of the letters it uses; other letters are drawn with a system font.

/** What a text layer shows from frame [time] on: the text and its look, all of one style. */
internal class LottieTextDocument(
    val time: Float,
    val text: String,
    val font: LottieFont,
    val size: Float,
    /** 0 is left, 1 right and 2 in the middle. */
    val justify: Int,
    /** The room added between letters, in thousandths of the size. */
    val tracking: Float,
    val lineHeight: Float,
    val baselineShift: Float,
    val fill: Color?,
    val stroke: Color?,
    val strokeWidth: Float,
    val strokeOver: Boolean,
    val corner: StrokeCorner,
    /** The box the text is wrapped in, or `null` for text that starts at a point. */
    val box: Rect?,
) {
    /** Where its letters stand while no animator moves them, worked out when first drawn. */
    var laidOut: List<LottieLetter>? = null
}

/** A font as a file names it: its [family] and its [style], "Bold Italic"; [ascent] is in hundredths of the size. */
internal class LottieFont(val family: String, val style: String, val weight: FontWeight, val italic: Boolean, val ascent: Float)

/** The outline of a letter at size 100, with its origin on the baseline, and how far the next one stands. */
internal class LottieGlyph(val advance: Float, val shapes: List<LottieItem>)

/**
 * A letter of a text, or several that a system font draws in one piece. It stands at ([x], [y]),
 * on the baseline, and takes [advance].
 */
internal class LottieLetter(
    val text: String,
    val glyph: LottieGlyph?,
    val advance: Float,
    val line: Int,
    val word: Int,
    /** Its number among all letters, and among those that are no spaces. */
    val letter: Int,
    val visible: Int,
) {
    var x = 0f
    var y = 0f
}

/**
 * Which letters an animator takes hold of, and how much: a stretch of the text from [start] to
 * [end] moved by [offset], over which [shape] says how the hold comes and goes.
 */
internal class LottieSelector(
    val start: LottieProp?,
    val end: LottieProp?,
    val offset: LottieProp?,
    val amount: LottieProp?,
    /** In letters, words or lines, whatever [basedOn] says, and not in hundredths of all of them. */
    val byIndex: Boolean,
    /** 1 letters, 2 letters without the spaces, 3 words, 4 lines. */
    val basedOn: Int,
    /** 1 square, 2 ramp up, 3 ramp down, 4 triangle, 5 round, 6 smooth. */
    val shape: Int,
    val easeHigh: LottieProp?,
    val easeLow: LottieProp?,
    val smoothness: LottieProp?,
    val shuffled: Boolean,
) {
    // The order that a shuffled selector goes through its units in, kept for their number.
    private var order = IntArray(0)

    /** Its hold on unit [index] of [total], from -1 to 1. */
    fun hold(index: Int, total: Int, frame: Float): Float {
        if (total <= 0) return 0f
        val unit = if (byIndex) 1f else total / 100f
        val moved = (offset?.at(frame)?.get(0) ?: 0f) * unit
        val a = (start?.at(frame)?.get(0) ?: 0f) * unit + moved
        val b = (end?.at(frame)?.get(0) ?: if (byIndex) total.toFloat() else 100f) * unit + moved
        val from = min(a, b)
        val to = max(a, b)
        val at = if (shuffled) shuffle(total)[index] else index
        val span = to - from
        // The middle of the unit, as a share of the way through the stretch.
        val through = if (span > 0f) ((at + 0.5f - from) / span).coerceIn(0f, 1f) else if (at >= to) 1f else 0f
        val hold = when (shape) {
            2 -> eased(through, frame)
            3 -> eased(1f - through, frame)
            4 -> if (span <= 0f) 0f else eased(if (through < 0.5f) through * 2f else 2f - through * 2f, frame)
            5 -> if (span <= 0f) 0f else eased(sqrt(max(0f, 1f - (2f * through - 1f) * (2f * through - 1f))), frame)
            6 -> if (span <= 0f) 0f else eased((1f - cos(2f * PI.toFloat() * through)) / 2f, frame)
            else -> square(at, from, to, frame)
        }
        return hold * ((amount?.at(frame)?.get(0) ?: 100f) / 100f).coerceIn(-1f, 1f)
    }

    /** As much of the unit [at] as lies between [from] and [to]; without smoothness all of it or nothing. */
    private fun square(at: Int, from: Float, to: Float, frame: Float): Float {
        val share = (min(to, at + 1f) - max(from, at.toFloat())).coerceIn(0f, 1f)
        val smooth = ((smoothness?.at(frame)?.get(0) ?: 100f) / 100f).coerceIn(0f, 1f)
        if (smooth >= 1f) return share
        val low = 0.5f - smooth / 2f
        return if (smooth <= 0f) (if (share >= 0.5f) 1f else 0f) else ((share - low) / smooth).coerceIn(0f, 1f)
    }

    private fun eased(hold: Float, frame: Float): Float {
        val low = ((easeLow?.at(frame)?.get(0) ?: 0f) / 100f).coerceIn(-1f, 1f)
        val high = ((easeHigh?.at(frame)?.get(0) ?: 0f) / 100f).coerceIn(-1f, 1f)
        if (low == 0f && high == 0f) return hold
        return cubicEase(max(0f, low), max(0f, -low), 1f - max(0f, high), 1f - max(0f, -high), hold)
    }

    // Any order serves, but the same in every frame and every time it is played.
    private fun shuffle(total: Int): IntArray {
        if (order.size == total) return order
        val next = IntArray(total) { it }
        var seed = 0x2545F491
        for (i in total - 1 downTo 1) {
            seed = seed * 1103515245 + 12345
            val other = (seed ushr 8) % (i + 1)
            next[i] = next[other].also { next[other] = next[i] }
        }
        order = next
        return next
    }
}

/** What an animator does to the letters that its [selector] takes hold of; all of them without one. */
internal class LottieAnimator(
    val selector: LottieSelector?,
    val anchor: LottieProp?,
    val position: LottieProp?,
    val scale: LottieProp?,
    val rotation: LottieProp?,
    val skew: LottieProp?,
    val skewAxis: LottieProp?,
    val opacity: LottieProp?,
    val fill: LottieProp?,
    val fillOpacity: LottieProp?,
    val stroke: LottieProp?,
    val strokeOpacity: LottieProp?,
    val strokeWidth: LottieProp?,
    val tracking: LottieProp?,
)

/** A letter as a frame shows it: [matrix] places it, in the layer, from its origin on the baseline. */
internal class LottiePlacedLetter(
    val letter: LottieLetter,
    val matrix: Matrix2D,
    val fill: Color?,
    val stroke: Color?,
    val strokeWidth: Float,
)

internal class LottieText(
    private val documents: List<LottieTextDocument>,
    private val animators: List<LottieAnimator>,
    /** What turns and grows around one point: 1 a letter, 2 a word, 3 a line, 4 the text. */
    private val grouping: Int,
    private val alignment: LottieProp?,
    private val path: LottieTextPath?,
    private val glyph: (LottieFont, String) -> LottieGlyph?,
) {
    /** What it says at [frame]: a text changes at once, from one keyframe to the next. */
    fun documentAt(frame: Float): LottieTextDocument? = documents.lastOrNull { it.time <= frame } ?: documents.firstOrNull()

    /** Whether any letter it shows at [frame] has no shape in the file. */
    fun needsFont(frame: Float, measure: (LottieFont, String) -> Float): Boolean =
        laidOut(documentAt(frame) ?: return false, measure).any { it.glyph == null && !it.text.isBlank() }

    private fun laidOut(document: LottieTextDocument, measure: (LottieFont, String) -> Float): List<LottieLetter> =
        document.laidOut ?: layOut(document, measure).also { document.laidOut = it }

    /**
     * The letters of [document] at [frame], in the order they are drawn. [measure] tells how wide
     * a system font sets a text at size 100, where the file has no outline of a letter.
     */
    fun letters(document: LottieTextDocument, frame: Float, measure: (LottieFont, String) -> Float): List<LottiePlacedLetter> {
        val letters = laidOut(document, measure)
        if (letters.isEmpty()) return emptyList()
        val walk = path?.at(frame)
        if (animators.isEmpty() && walk == null) {
            return letters.map { LottiePlacedLetter(it, Matrix2D.translate(it.x, it.y), document.fill, document.stroke, document.strokeWidth) }
        }
        val last = letters.last()
        val holds = Array(animators.size) { a ->
            val selector = animators[a].selector ?: return@Array FloatArray(letters.size) { 1f }
            FloatArray(letters.size) { i ->
                val letter = letters[i]
                when (selector.basedOn) {
                    2 -> if (letter.text.isBlank()) 0f else selector.hold(letter.visible, last.visible + 1, frame)
                    3 -> selector.hold(letter.word, last.word + 1, frame)
                    4 -> selector.hold(letter.line, last.line + 1, frame)
                    else -> selector.hold(letter.letter, last.letter + 1, frame)
                }
            }
        }
        val shifts = tracked(document, letters, holds, frame)
        if (walk != null && walk.forced) spread(letters, shifts, walk)
        val align = alignment?.at(frame)
        val alignX = (align?.getOrElse(0) { 0f } ?: 0f) / 200f
        val alignY = (align?.getOrElse(1) { 0f } ?: 0f) / 100f * CAPITALS * document.size
        val out = ArrayList<LottiePlacedLetter>(letters.size)
        var groupFrom = 0
        while (groupFrom < letters.size) {
            var groupTo = groupFrom + 1
            while (groupTo < letters.size && together(letters[groupFrom], letters[groupTo])) groupTo++
            // Its middle on the baseline, moved by the alignment: at 100 to its right edge, and down by the height of capitals.
            var left = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            for (i in groupFrom until groupTo) {
                if (letters[i].text.isBlank() && groupTo - groupFrom > 1) continue
                left = min(left, letters[i].x + shifts[i])
                right = max(right, letters[i].x + shifts[i] + letters[i].advance)
            }
            if (right < left) { left = letters[groupFrom].x; right = left }
            val pivotX = (left + right) / 2f + (right - left) * alignX
            for (i in groupFrom until groupTo) {
                val x = letters[i].x + shifts[i]
                out.add(placed(document, letters[i], i, holds, frame, x, pivotX - x, alignY, walk))
            }
            groupFrom = groupTo
        }
        return out
    }

    private fun together(a: LottieLetter, b: LottieLetter): Boolean = when (grouping) {
        2 -> a.word == b.word && a.line == b.line
        3 -> a.line == b.line
        4 -> true
        else -> false
    }

    /**
     * How far the animators' tracking moves each letter. Half of a letter's lies before it and half
     * after it, none before the first of a line nor after its last, and a line that is not set from
     * the left grows to the side it is not held at.
     */
    private fun tracked(document: LottieTextDocument, letters: List<LottieLetter>, holds: Array<FloatArray>, frame: Float): FloatArray {
        val shifts = FloatArray(letters.size)
        if (animators.none { it.tracking != null }) return shifts
        val own = FloatArray(letters.size) { i ->
            var sum = 0f
            for ((a, animator) in animators.withIndex()) animator.tracking?.let { sum += it.at(frame)[0] * holds[a][i] }
            sum
        }
        var from = 0
        while (from < letters.size) {
            var to = from + 1
            while (to < letters.size && letters[to].line == letters[from].line) to++
            var grown = 0f
            for (i in from until to) {
                if (i > from) grown += own[i] / 2f
                shifts[i] = grown
                if (i < to - 1) grown += own[i] / 2f
            }
            val back = when (document.justify) { 1 -> grown; 2 -> grown / 2f; else -> 0f }
            for (i in from until to) shifts[i] -= back
            from = to
        }
        return shifts
    }

    /** Moves each line to the start of [walk] and its letters apart until the last one stands at the end. */
    private fun spread(letters: List<LottieLetter>, shifts: FloatArray, walk: LottieTextPath.Walk) {
        var from = 0
        while (from < letters.size) {
            var to = from + 1
            while (to < letters.size && letters[to].line == letters[from].line) to++
            var end = to
            while (end > from + 1 && letters[end - 1].text.isBlank()) end--
            val left = letters[from].x + shifts[from]
            val width = letters[end - 1].x + shifts[end - 1] + letters[end - 1].advance - left
            val gap = if (end - from > 1) (walk.length + walk.last - walk.first - width) / (end - from - 1) else 0f
            for (i in from until to) shifts[i] += walk.first - left + (i - from) * gap
            from = to
        }
    }

    /**
     * How far along [walk] a letter at 0 stands: a text starts at its beginning, ends at its end
     * or has its middle there, and the box of one that is wrapped does.
     */
    private fun begin(document: LottieTextDocument, walk: LottieTextPath.Walk): Float {
        if (walk.forced) return 0f
        val room = walk.length - (document.box?.width ?: 0f)
        return -(document.box?.x ?: 0f) + when (document.justify) {
            1 -> room + walk.last
            2 -> (room + walk.first + walk.last) / 2f
            else -> walk.first
        }
    }

    private fun placed(
        document: LottieTextDocument, letter: LottieLetter, index: Int, holds: Array<FloatArray>, frame: Float,
        x: Float, pivotX: Float, pivotY: Float, walk: LottieTextPath.Walk?,
    ): LottiePlacedLetter {
        var moveX = 0f; var moveY = 0f
        var anchorX = 0f; var anchorY = 0f
        var scaleX = 1f; var scaleY = 1f
        var turn = 0f; var skew = 0f; var axis = 0f
        var opacity = 1f
        var fill = document.fill
        var stroke = document.stroke
        var fillOpacity = 1f; var strokeOpacity = 1f
        var width = document.strokeWidth
        for ((a, animator) in animators.withIndex()) {
            val hold = holds[a][index]
            if (hold == 0f) continue
            animator.position?.at(frame)?.let { moveX += it[0] * hold; moveY += it.getOrElse(1) { 0f } * hold }
            animator.anchor?.at(frame)?.let { anchorX += it[0] * hold; anchorY += it.getOrElse(1) { 0f } * hold }
            animator.scale?.at(frame)?.let {
                scaleX *= 1f + (it[0] / 100f - 1f) * hold
                scaleY *= 1f + (it.getOrElse(1) { _ -> it[0] } / 100f - 1f) * hold
            }
            animator.rotation?.let { turn += it.at(frame)[0] * hold }
            animator.skew?.let { skew += it.at(frame)[0] * hold }
            animator.skewAxis?.let { axis += it.at(frame)[0] * hold }
            // Opacities and colours do not add up: a later animator brings back what one before hid.
            animator.opacity?.let { opacity += (it.at(frame)[0] / 100f - opacity) * hold }
            animator.fillOpacity?.let { fillOpacity += (it.at(frame)[0] / 100f - fillOpacity) * hold }
            animator.strokeOpacity?.let { strokeOpacity += (it.at(frame)[0] / 100f - strokeOpacity) * hold }
            // A colour that the text itself does not have is none that could be changed.
            animator.fill?.let { to -> fill = fill?.let { mixed(it, to.at(frame), hold) } }
            animator.stroke?.let { to -> stroke = stroke?.let { mixed(it, to.at(frame), hold) } }
            animator.strokeWidth?.let { width += it.at(frame)[0] * hold }
        }
        var m = Matrix2D.translate(-pivotX - anchorX, -pivotY - anchorY)
        m = Matrix2D.scale(scaleX, scaleY).times(m)
        if (skew != 0f) {
            val shear = Matrix2D(1f, 0f, tan(-skew * PI.toFloat() / 180f), 1f, 0f, 0f)
            m = Matrix2D.rotate(axis).times(shear).times(Matrix2D.rotate(-axis)).times(m)
        }
        if (turn != 0f) m = Matrix2D.rotate(turn).times(m)
        if (walk == null) {
            m = Matrix2D.translate(x + moveX + pivotX, letter.y + moveY + pivotY).times(m)
        } else {
            // The middle of the letter stands on the path, whatever it turns around.
            val middle = if (grouping == 1) pivotX else letter.advance / 2f
            m = walk.matrix(begin(document, walk) + x + moveX + middle)
                .times(Matrix2D.translate(pivotX - middle, letter.y - (document.box?.y ?: 0f) + moveY + pivotY)).times(m)
        }
        return LottiePlacedLetter(
            letter, m,
            fill?.let { faded(it, opacity * fillOpacity) },
            stroke?.let { faded(it, opacity * strokeOpacity) },
            width,
        )
    }

    private fun faded(color: Color, by: Float): Color =
        if (by >= 1f) color else color.withAlpha((color.alpha / 255f * by).coerceIn(0f, 1f))

    private fun mixed(from: Color, to: FloatArray, hold: Float): Color {
        fun part(shift: Int, i: Int): Int {
            val own = ((from.argb ushr shift) and 0xFF) / 255f
            val other = to.getOrElse(i) { own }
            return ((own + (other - own) * hold).coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl shift
        }
        return Color((from.argb and 0xFF000000.toInt()) or part(16, 0) or part(8, 1) or part(0, 2))
    }

    // ------------------------------------------------------------------ where the letters stand

    private fun layOut(document: LottieTextDocument, measure: (LottieFont, String) -> Float): List<LottieLetter> {
        val scale = document.size / 100f
        val between = document.tracking / 1000f * document.size
        val lines = ArrayList<List<LottieLetter>>()
        var letter = 0
        var visible = 0
        var word = 0
        var spaced = false
        for (paragraph in document.text.split('\r', '\n', '\u0003')) {
            var line = ArrayList<LottieLetter>()
            var width = 0f
            fun end() {
                lines.add(line)
                line = ArrayList()
                width = 0f
            }
            if (letter > 0) spaced = true
            for (piece in pieces(document, paragraph)) {
                val outline = glyph(document.font, piece)
                val advance = (outline?.advance ?: measure(document.font, piece)) * scale
                val blank = piece.isBlank()
                if (document.box != null && !blank && line.isNotEmpty() && width + advance > document.box.width) {
                    // The word that does not fit goes to the next line whole, if it is not the only one.
                    val space = line.indexOfLast { it.text.isBlank() }
                    val moves = space > 0 && line.subList(0, space).any { !it.text.isBlank() }
                    val taken = if (moves) line.drop(space + 1) else emptyList()
                    if (moves) line = ArrayList(line.take(space + 1))
                    end()
                    for (moved in taken) {
                        line.add(LottieLetter(moved.text, moved.glyph, moved.advance, lines.size, moved.word, moved.letter, moved.visible))
                        width += moved.advance + between
                    }
                }
                if (!blank && spaced) { word++; spaced = false }
                if (blank && letter > 0) spaced = true
                line.add(LottieLetter(piece, outline, advance, lines.size, word, letter, if (blank) max(0, visible - 1) else visible))
                letter++
                if (!blank) visible++
                width += advance + between
            }
            end()
        }
        val box = document.box
        for ((index, line) in lines.withIndex()) {
            // The spaces at its end count for nothing.
            var end = line.size
            while (end > 0 && line[end - 1].text.isBlank()) end--
            var width = 0f
            for (i in 0 until end) width += line[i].advance + if (i < end - 1) between else 0f
            val room = box?.width ?: 0f
            var x = (box?.x ?: 0f) + when (document.justify) { 1 -> room - width; 2 -> (room - width) / 2f; else -> 0f }
            val top = if (box != null) box.y + document.font.ascent / 100f * document.size else 0f
            for (one in line) {
                one.x = x
                one.y = top + index * document.lineHeight - document.baselineShift
                x += one.advance + between
            }
        }
        return lines.flatten()
    }

    /**
     * What is placed apart from each other in [text]: each letter. Where a system font draws them
     * and nothing moves them one by one, it is all of the text, or its words if they are to be
     * wrapped, since the font knows better how its letters stand together.
     */
    private fun pieces(document: LottieTextDocument, text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val letters = ArrayList<String>(text.length)
        var at = 0
        while (at < text.length) {
            val next = Graphemes.next(text, at)
            letters.add(text.substring(at, next))
            at = next
        }
        val apart = animators.isNotEmpty() || path != null || document.tracking != 0f ||
            letters.any { !it.isBlank() && glyph(document.font, it) != null }
        if (apart) return letters
        if (document.box == null) return listOf(text)
        val words = ArrayList<String>()
        for (letter in letters) {
            val last = words.lastOrNull()
            if (last != null && !letter.isBlank() && !last.isBlank()) words[words.size - 1] = last + letter else words.add(letter)
        }
        return words
    }

    private companion object {
        // What an alignment of 100 moves the middle by, for text of size 1: the height that
        // lottie-web takes capitals to have.
        const val CAPITALS = 1.2f * 0.714f
    }
}
