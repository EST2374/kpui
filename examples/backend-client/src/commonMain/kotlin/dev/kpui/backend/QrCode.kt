package dev.kpui.backend

import dev.kpui.*
import kotlin.math.abs

/**
 * A QR code (ISO/IEC 18004) of a short text: bytes, error correction M, versions 1 to 10, which is
 * room for 213 bytes. The kpui apps have a reader of their own (the camera), and this is the other
 * half: a secret or an invite that another device takes from the screen.
 */
class QrCode private constructor(
    /** How many modules a side has. */
    val size: Int,
    private val dark: BooleanArray,
) {
    /** Whether the module in column [x] of row [y] is dark. */
    operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]

    companion object {
        /** The code of [text], or `null` when it is too long for one. */
        fun of(text: String): QrCode? {
            val bytes = text.encodeToByteArray()
            val layout = LAYOUTS.firstOrNull { bytes.size <= it.capacity } ?: return null
            val words = interleaved(layout, data(layout, bytes))
            return (0..7).map { mask -> Drawing(layout).apply { draw(words, mask) } }
                .minBy { it.penalty() }.let { QrCode(it.size, it.dark) }
        }

        // Error correction M: how the words of a version are split up, and where its alignment marks are.
        private class Layout(val version: Int, val correction: Int, val blocks: List<Int>, val marks: List<Int>) {
            val lengthBits = if (version < 10) 8 else 16
            val capacity = blocks.sum() - (4 + lengthBits + 7) / 8
        }

        private val LAYOUTS = listOf(
            Layout(1, 10, listOf(16), emptyList()),
            Layout(2, 16, listOf(28), listOf(6, 18)),
            Layout(3, 26, listOf(44), listOf(6, 22)),
            Layout(4, 18, listOf(32, 32), listOf(6, 26)),
            Layout(5, 24, listOf(43, 43), listOf(6, 30)),
            Layout(6, 16, listOf(27, 27, 27, 27), listOf(6, 34)),
            Layout(7, 18, listOf(31, 31, 31, 31), listOf(6, 22, 38)),
            Layout(8, 22, listOf(38, 38, 39, 39), listOf(6, 24, 42)),
            Layout(9, 22, listOf(36, 36, 36, 37, 37), listOf(6, 26, 46)),
            Layout(10, 26, listOf(43, 43, 43, 43, 44), listOf(6, 28, 50)),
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
                    for (b in 1..size) {
                        if (b < size && at(b) == at(b - 1)) run++
                        else {
                            if (run >= 5) sum += run - 2
                            run = 1
                        }
                    }
                    // What looks like a corner's mark: 1:1:3:1:1 with room of four on a side.
                    for (b in 0..size - 11) if (LOOKALIKES.any { like -> like.indices.all { at(b + it) == like[it] } }) sum += 40
                }
                for (y in 0 until size - 1) for (x in 0 until size - 1) {
                    val one = dark[y * size + x]
                    if (one == dark[y * size + x + 1] && one == dark[(y + 1) * size + x] && one == dark[(y + 1) * size + x + 1]) sum += 3
                }
                return sum + abs(dark.count { it } * 20 - size * size * 10) / (size * size) * 10
            }
        }

        private val LOOKALIKES = listOf("10111010000", "00001011101").map { it.map { bit -> bit == '1' } }
    }
}

/**
 * Shows [code] at [module] pixels a module on white, whatever the theme, with the free edge that
 * a reader needs. [description] is what a screen reader says.
 */
internal fun ParentElement.qrCode(code: QrCode, description: String, module: Int = 4) {
    val side = ((code.size + 2 * EDGE) * module).toFloat()
    val box = Div()
    box.apply {
        size(Px(side)); flexNone(); bg(Color.White); rounded(8.px); role(Role.Image); label(description)
        canvas({ sizeFull() }) {
            for (y in 0 until code.size) {
                var x = 0
                while (x < code.size) {
                    val from = x
                    while (x < code.size && code[x, y]) x++
                    if (x > from) {
                        quad(Rect(((from + EDGE) * module).toFloat(), ((y + EDGE) * module).toFloat(), ((x - from) * module).toFloat(), module.toFloat()), Color.Black)
                    } else {
                        x++
                    }
                }
            }
        }
    }
    add(box)
}

private const val EDGE = 4
