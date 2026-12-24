package dev.kpui

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

/**
 * A QR code (ISO/IEC 18004) of a text, for [qrCode] to show: an address, an invite, a Wi-Fi
 * password or a contact that another device takes from the screen with its camera. The text goes
 * in as UTF-8, up to 2331 bytes of it, with error correction M, which reads with about 15 % of
 * the code hidden. The more text, the finer the code: keep what is read from a screen under some
 * 300 bytes.
 */
class QrCode private constructor(
    /** How many modules a side has. */
    val size: Int,
    private val dark: BooleanArray,
) {
    /** Whether the module in column [x] of row [y] is dark. */
    operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]

    companion object {
        /**
         * The code of [text], or `null` when it is too long for one. Working it out takes a
         * moment (a long text's several milliseconds), so keep it instead of making it in `render`.
         */
        fun of(text: String): QrCode? {
            val bytes = text.encodeToByteArray()
            val layout = (1..40).firstNotNullOfOrNull { version -> Layout(version).takeIf { bytes.size <= it.capacity } } ?: return null
            val words = interleaved(layout, data(layout, bytes))
            return (0..7).map { mask -> Drawing(layout).apply { draw(words, mask) } }
                .minBy { it.penalty() }.let { QrCode(it.size, it.dark) }
        }

        // How the words of a version are split up, and where its alignment marks are.
        private class Layout(val version: Int) {
            /** How many words of error correction each block has. */
            val correction = CORRECTION[version - 1]

            /** How many words of data each block has; where they differ the longer ones come last. */
            val blocks: List<Int>

            /** The columns and rows in which the middles of the alignment marks are. */
            val marks: List<Int>
            val lengthBits = if (version < 10) 8 else 16
            val capacity: Int

            init {
                // What is left of the square without corners, timing lines, marks and the words
                // that say version and format.
                val perSide = if (version == 1) 0 else version / 7 + 2
                var modules = (16 * version + 128) * version + 64
                if (perSide > 0) modules -= (25 * perSide - 10) * perSide - 55
                if (version >= 7) modules -= 36
                val words = modules / 8
                val count = BLOCKS[version - 1]
                blocks = List(count) { words / count - correction + if (it >= count - words % count) 1 else 0 }
                capacity = blocks.sum() - (4 + lengthBits + 7) / 8
                // Even steps from the far edge; what is left over is between the first two.
                val step = if (version == 32) 26 else (version * 4 + perSide * 2 + 1) / maxOf(perSide * 2 - 2, 1) * 2
                marks = List(perSide) { if (it == 0) 6 else 10 + 4 * version - (perSide - 1 - it) * step }
            }
        }

        // The standard's table for error correction M: the words of correction in a block and the
        // number of blocks, for the versions 1 to 40.
        private val CORRECTION = intArrayOf(
            10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26,
            26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28,
        )
        private val BLOCKS = intArrayOf(
            1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16,
            17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49,
        )

        private fun data(layout: Layout, bytes: ByteArray): IntArray {
            val words = IntArray(layout.blocks.sum())
            var at = 0
            fun put(value: Int, bits: Int) {
                for (bit in bits - 1 downTo 0) {
                    if (value shr bit and 1 == 1) words[at / 8] = words[at / 8] or (0x80 shr at % 8)
                    at++
                }
            }
            put(4, 4) // Bytes follow.
            put(bytes.size, layout.lengthBits)
            for (byte in bytes) put(byte.toInt() and 0xFF, 8)
            // Four zeros end the text, and the rest is filled up with these two in turn.
            var next = (minOf(at + 4, words.size * 8) + 7) / 8
            var filler = 0xEC
            while (next < words.size) {
                words[next++] = filler
                filler = filler xor (0xEC xor 0x11)
            }
            return words
        }

        // Multiplies in the field of 256 elements that the code's correction works in.
        private fun times(a: Int, b: Int): Int {
            var product = 0
            for (bit in 7 downTo 0) {
                product = product shl 1 xor (product shr 7) * 0x11D
                if (b shr bit and 1 == 1) product = product xor a
            }
            return product
        }

        private fun correction(block: IntArray, count: Int): IntArray {
            val generator = IntArray(count).also { it[count - 1] = 1 }
            var root = 1
            repeat(count) {
                for (i in 0 until count) {
                    generator[i] = times(generator[i], root)
                    if (i + 1 < count) generator[i] = generator[i] xor generator[i + 1]
                }
                root = times(root, 2)
            }
            val rest = IntArray(count)
            for (word in block) {
                val factor = word xor rest[0]
                rest.copyInto(rest, 0, 1)
                rest[count - 1] = 0
                for (i in 0 until count) rest[i] = rest[i] xor times(generator[i], factor)
            }
            return rest
        }

        // One word of every block in turn, so that a stain costs each of them a little.
        private fun interleaved(layout: Layout, words: IntArray): List<Int> {
            var from = 0
            val blocks = layout.blocks.map { length -> words.copyOfRange(from, from + length).also { from += length } }
            val corrections = blocks.map { correction(it, layout.correction) }
            return buildList {
                for (i in 0 until layout.blocks.max()) for (block in blocks) if (i < block.size) add(block[i])
                for (i in 0 until layout.correction) for (block in corrections) add(block[i])
            }
        }

        private class Drawing(private val layout: Layout) {
            val size = 17 + 4 * layout.version
            val dark = BooleanArray(size * size)
            private val fixed = BooleanArray(size * size)

            private fun set(x: Int, y: Int, value: Boolean) {
                dark[y * size + x] = value
                fixed[y * size + x] = true
            }

            fun draw(words: List<Int>, mask: Int) {
                for (i in 0 until size) {
                    set(6, i, i % 2 == 0)
                    set(i, 6, i % 2 == 0)
                }
                for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) for (dy in -4..4) for (dx in -4..4) {
                    val ring = maxOf(abs(dx), abs(dy))
                    if (cx + dx in 0 until size && cy + dy in 0 until size) set(cx + dx, cy + dy, ring != 2 && ring != 4)
                }
                val last = layout.marks.lastIndex
                for ((i, cx) in layout.marks.withIndex()) for ((j, cy) in layout.marks.withIndex()) {
                    val inCorner = (i == 0 && j == 0) || (i == 0 && j == last) || (i == last && j == 0)
                    if (!inCorner) for (dy in -2..2) for (dx in -2..2) set(cx + dx, cy + dy, maxOf(abs(dx), abs(dy)) != 1)
                }
                format(mask)
                if (layout.version >= 7) version()
                fill(words, mask)
            }

            private fun format(mask: Int) {
                // The two bits for error correction M are 00, which leaves the mask.
                var rest = mask
                repeat(10) { rest = rest shl 1 xor (rest shr 9) * 0x537 }
                val bits = (mask shl 10 or rest) xor 0x5412
                fun bit(i: Int) = bits shr i and 1 == 1
                for (i in 0..5) set(8, i, bit(i))
                set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
                for (i in 9..14) set(14 - i, 8, bit(i))
                for (i in 0..7) set(size - 1 - i, 8, bit(i))
                for (i in 8..14) set(8, size - 15 + i, bit(i))
                set(8, size - 8, true)
            }

            private fun version() {
                var rest = layout.version
                repeat(12) { rest = rest shl 1 xor (rest shr 11) * 0x1F25 }
                val bits = layout.version shl 12 or rest
                for (i in 0..17) {
                    val value = bits shr i and 1 == 1
                    set(size - 11 + i % 3, i / 3, value)
                    set(i / 3, size - 11 + i % 3, value)
                }
            }

            // Two columns at a time from the right, up and down in turn, around what is there.
            private fun fill(words: List<Int>, mask: Int) {
                var at = 0
                var right = size - 1
                while (right >= 1) {
                    if (right == 6) right = 5
                    for (step in 0 until size) for (x in right downTo right - 1) {
                        val y = if ((right + 1) and 2 == 0) size - 1 - step else step
                        if (fixed[y * size + x]) continue
                        val value = at < words.size * 8 && words[at / 8] shr (7 - at % 8) and 1 == 1
                        at++
                        dark[y * size + x] = value != masked(mask, x, y)
                    }
                    right -= 2
                }
            }

            private fun masked(mask: Int, x: Int, y: Int): Boolean = when (mask) {
                0 -> (x + y) % 2
                1 -> y % 2
                2 -> x % 3
                3 -> (x + y) % 3
                4 -> (x / 3 + y / 2) % 2
                5 -> x * y % 2 + x * y % 3
                6 -> (x * y % 2 + x * y % 3) % 2
                else -> ((x + y) % 2 + x * y % 3) % 2
            } == 0

            /** How hard the code is to read, by the standard's four rules; the mask with the least is taken. */
            fun penalty(): Int {
                var sum = 0
                for (turned in listOf(false, true)) for (a in 0 until size) {
                    fun at(b: Int) = if (turned) dark[b * size + a] else dark[a * size + b]
                    var run = 1
                    var last = if (at(0)) 1 else 0
                    for (b in 1..size) {
                        if (b < size && at(b) == at(b - 1)) run++
                        else {
                            if (run >= 5) sum += run - 2
                            run = 1
                        }
                        if (b == size) break
                        // What looks like a corner's mark: 1:1:3:1:1 with room of four on a side.
                        last = (last shl 1 or (if (at(b)) 1 else 0)) and 0x7FF
                        if (b >= 10 && (last == 0b10111010000 || last == 0b00001011101)) sum += 40
                    }
                }
                for (y in 0 until size - 1) for (x in 0 until size - 1) {
                    val one = dark[y * size + x]
                    if (one == dark[y * size + x + 1] && one == dark[(y + 1) * size + x] && one == dark[(y + 1) * size + x + 1]) sum += 3
                }
                return sum + abs(dark.count { it } * 20 - size * size * 10) / (size * size) * 10
            }
        }
    }
}

/**
 * Shows [code] in a square [size] wide: black on white in a dark theme too, with the free edge
 * around it that a reader needs. Its modules are whole pixels of the screen, as large as fit, so
 * that the edges are sharp. A screen reader says [label], which should say what the code holds.
 *
 * ```
 * private val invite = QrCode.of("https://example.org/join/7Q4X")
 * ...
 * invite?.let { qrCode(it, "Invitation as a QR code") }
 * ```
 *
 * A module should stay at 2 pixels or more: text of 60 bytes makes 41 of them a side with the
 * edge, 280 bytes 73. Style rule: `qrcode`.
 */
fun qrCode(code: QrCode, label: String = "QR code", size: Px = 200.px, style: Div.() -> Unit = {}): Div =
    buildQrCode(code, label, size, style)

/** Adds a [qrCode] to this element. */
fun ParentElement.qrCode(code: QrCode, label: String = "QR code", size: Px = 200.px, style: Div.() -> Unit = {}): Div =
    add(buildQrCode(code, label, size, style))

/** The free edge that the standard asks for around a code, in modules. */
private const val EDGE = 4

private fun buildQrCode(code: QrCode, label: String, size: Px, style: Div.() -> Unit): Div {
    val current = theme
    val root = Div()
    root.apply {
        size(size); flexNone(); rounded(8.px)
        // Not the theme's colours: many readers do not take a light code on a dark ground.
        bg(Color.White)
        role(Role.Image); label(label)
        canvas({ sizeFull() }) {
            val side = min(width, height)
            val modules = code.size + 2 * EDGE
            // Whole pixels of the screen, unless not even one is left for each.
            val module = (floor(side * scale / modules) / scale).takeIf { it > 0f } ?: (side / modules)
            fun middle(length: Float) = floor((length - module * code.size) / 2f * scale) / scale
            path(outline(code, middle(width), middle(height), module), fill = Color.Black)
        }
        current.styles.apply(this, "qrcode")
        style()
    }
    return root
}

// One path, not a box for each module: boxes that meet between two pixels show a pale line there.
private fun outline(code: QrCode, left: Float, top: Float, module: Float): Path {
    val path = Path()
    for (y in 0 until code.size) {
        var x = 0
        while (x < code.size) {
            val from = x
            while (x < code.size && code[x, y]) x++
            if (x > from) {
                val x0 = left + from * module
                val x1 = left + x * module
                val y0 = top + y * module
                path.moveTo(x0, y0).lineTo(x1, y0).lineTo(x1, y0 + module).lineTo(x0, y0 + module).close()
            }
            x++
        }
    }
    return path
}
