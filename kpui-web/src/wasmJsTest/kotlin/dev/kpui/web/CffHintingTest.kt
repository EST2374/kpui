package dev.kpui.web

import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * [hintCff] against FreeType's CFF engine, on a font made for it (no machine has the same CJK
 * fonts). Its glyph 1 has five horizontal stems, one a ghost at the top, and a vertical one; a
 * counter mask; hint replacement between its contours; a flex; a local and a global subroutine;
 * the `hv`, `vh`, `vv` and `rcurveline` forms; and a BlueScale written as a real number. The
 * expected outlines are what FreeType 2.15 makes of the same bytes, loaded as a bare CFF font
 * with FT_LOAD_TARGET_LIGHT, in 26.6.
 */
class CffHintingTest {
    private val font = hex(
        "01000404000104000000010000000c4b7075694366665465737400010400000001000000121d00000057111d0000001b" +
        "1d000000d012000000010400000001000000158bf75c05bda9a99f1aa98ba9778b6d8bfb8e180b000204000000010000" +
        "00040000006bf8880efaae8bdbf75cbd6dd1c7dbf7527712bddb1714b013bcbd8b15f7f2dbfba2f770f770d1fb70c7f7" +
        "b6db06f71631c72c1e2c314ffb161f1344f856fb7a15ef06a99f9fa91ffb2a0613bcf75cfbde159f869f86958b958b9f" +
        "909f90bd0c23200af75cfc2415201d0e7f97f88897f7469506fb6695071e0a039625ff0c091d0000001b130001040000" +
        "0001000000088bf888278b050b",
    )

    private fun hinted(size: Float): String {
        val table = Table(font.toUint8Array())
        val cff = assertNotNull(CffFont.read(table, 1000))
        val outline = assertNotNull(hintCff(cff, table, 1, size))
        // As FreeType keeps it: in 26.6, without a last line back to where the contour began.
        val out = StringBuilder()
        var p = 0
        var startX = 0
        var startY = 0
        for ((i, command) in outline.commands.withIndex()) {
            val n = when (command) {
                'M', 'L' -> 1
                'C' -> 3
                else -> 0
            }
            if (command == 'M') {
                startX = (outline.xs[p] * 64).roundToInt()
                startY = (outline.ys[p] * 64).roundToInt()
            }
            val closing = command == 'L' && outline.commands.getOrNull(i + 1) == 'Z' &&
                (outline.xs[p] * 64).roundToInt() == startX && (outline.ys[p] * 64).roundToInt() == startY
            if (!closing) {
                out.append(command)
                repeat(n) { out.append(' ').append((outline.xs[p + it] * 64).roundToInt()).append(',').append((outline.ys[p + it] * 64).roundToInt()) }
                out.append(' ')
            }
            p += n
        }
        return out.toString().trim()
    }

    @Test
    fun smallSizesSuppressOvershoot() {
        assertEquals(
            "M 44,0 L 358,0 L 358,71 L 116,71 L 116,257 L 313,257 L 313,320 L 116,320 L 116,376 L 376,376 L 376,448 C 376,579 295,640 210,640 C 125,640 44,579 44,448 Z " +
            "M 448,256 L 537,256 C 564,256 582,273 582,300 L 448,300 Z " +
            "M 627,0 C 645,-5 663,-9 672,-9 C 681,-9 699,-5 717,0 L 717,439 L 627,439 Z " +
            "M 806,88 L 806,257 C 806,302 833,329 833,348 C 860,348 887,329 887,302 L 887,88 Z",
            hinted(14f),
        )
    }

    @Test
    fun largerSizesKeepOvershoot() {
        assertEquals(
            "M 150,0 L 1203,0 L 1203,240 L 391,240 L 391,896 L 1052,896 L 1052,1106 L 391,1106 L 391,1295 L 1263,1295 L 1263,1536 C 1263,1930 992,2112 706,2112 C 421,2112 150,1930 150,1536 Z " +
            "M 1503,832 L 1804,832 C 1894,832 1955,892 1955,982 L 1503,982 Z " +
            "M 2105,0 C 2165,-16 2225,-31 2255,-31 C 2285,-31 2346,-16 2406,0 L 2406,1505 L 2105,1505 Z " +
            "M 2707,300 L 2707,896 C 2707,1046 2797,1138 2797,1200 C 2887,1200 2977,1138 2977,1046 L 2977,300 Z",
            hinted(47f),
        )
    }

    @Test
    fun fractionalSizes() {
        assertEquals(
            "M 30,0 L 243,0 L 243,48 L 79,48 L 79,192 L 212,192 L 212,234 L 79,234 L 79,271 L 255,271 L 255,320 C 255,407 200,448 142,448 C 85,448 30,407 30,320 Z " +
            "M 304,161 L 365,161 C 383,161 395,173 395,192 L 304,192 Z " +
            "M 425,0 C 438,-4 450,-7 456,-7 C 462,-7 474,-4 486,0 L 486,313 L 425,313 Z " +
            "M 547,61 L 547,192 C 547,222 565,240 565,252 C 584,252 602,240 602,222 L 602,61 Z",
            hinted(9.5f),
        )
    }

    @Test
    fun anEmptyGlyphHasNoContours() {
        val table = Table(font.toUint8Array())
        val cff = assertNotNull(CffFont.read(table, 1000))
        assertEquals(0, assertNotNull(hintCff(cff, table, 0, 14f)).commands.size)
    }

    // A damaged table says what it likes about where its parts are. Read as it was, some of
    // these took seconds each, in which a page drew nothing: they went through megabytes that
    // the table does not have, a byte at a time.
    @Test
    fun aDamagedTableIsReadAtOnce() {
        val bytes = font
        var read = 0
        val took = measureTime {
            for (at in bytes.indices) for (value in intArrayOf(0x00, 0xFF, 0x1D, 0x0A)) {
                val damaged = bytes.copyOf().also { it[at] = value.toByte() }
                val table = Table(damaged.toUint8Array())
                val cff = CffFont.read(table, 1000) ?: continue
                read++
                for (size in floatArrayOf(9f, 48f)) for (glyph in 0..2) hintCff(cff, table, glyph, size)
            }
        }
        assertTrue(read > bytes.size, "$read tables were read")
        assertTrue(took < 60.seconds, "took $took")
    }

    @Test
    fun aTableThatEndsEarlyIsNoFontOrHasNoGlyph() {
        val bytes = font
        for (length in 0 until bytes.size) {
            val table = Table(bytes.copyOf(length).toUint8Array())
            val cff = CffFont.read(table, 1000) ?: continue
            for (glyph in 0..2) hintCff(cff, table, glyph, 16f)
        }
        // An INDEX whose offsets take no bytes, or more than four, is none.
        assertNull(CffFont.read(Table(bytes.copyOf().also { it[6] = 0 }.toUint8Array()), 1000))
        assertNull(CffFont.read(Table(bytes.copyOf().also { it[6] = 9 }.toUint8Array()), 1000))
    }
}

internal fun hex(text: String) = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
