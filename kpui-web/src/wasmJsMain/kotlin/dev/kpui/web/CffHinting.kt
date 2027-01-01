package dev.kpui.web

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// FreeType does not auto-hint CFF fonts (OpenType with a `CFF ` table, such as Noto Sans CJK) in
// light mode: its CFF driver hints them with Adobe's CFF engine, from the stem hints in the
// glyphs' charstrings (src/psaux: psintrp.c, pshints.c, psblues.c, psfont.c, psft.c, and the
// DICT parsing of src/cff, FreeType 2.14). This is a port of what that engine does with stem
// darkening off, FreeType's default: vertical hinting only, in the same 16.16 fixed-point
// numbers. Variable fonts (CFF2), Type 1 and `seac` accents are left out. Portions of this file
// are copyright (C) 2007-2014 Adobe Systems Incorporated and (C) 2013-2025 by David Turner,
// Robert Wilhelm, and Werner Lemberg, used under the FreeType License (FTL).

/**
 * The glyph [glyph] of a CFF font, hinted as FreeType hints it for a font of [size] pixels, in
 * pixels with y upwards (x unhinted), or null if its charstring is broken. [table] is the
 * font's `CFF ` table and [cff] what [CffFont.read] found in it.
 */
internal fun hintCff(cff: CffFont, table: Table, glyph: Int, size: Float): Outline? {
    if (glyph !in 0 until cff.charStrings.count || cff.overruns >= MOST_OVERRUNS) return null
    // FreeType's size->metrics.y_scale, made a factor from font units to pixels (psft.c).
    val scale = (divFix((size * 64f).roundToInt(), cff.upem) + 32) / 64
    val run = CffGlyph(cff, table, cff.privateOf(table, glyph), scale)
    return run.interpret(cff.charStrings.start(table, glyph), cff.charStrings.end(table, glyph))
}

// ---------------------------------------------------------------------------------------------
// The table: INDEXes, DICTs, the Private DICT of each glyph.
// ---------------------------------------------------------------------------------------------

/** An INDEX: [count] pieces of data, each found by an offset. */
internal class CffIndex private constructor(val count: Int, private val offSize: Int, private val offsets: Int, private val data: Int, val next: Int) {
    fun start(t: Table, i: Int) = data + offset(t, i)

    fun end(t: Table, i: Int) = data + offset(t, i + 1)

    private fun offset(t: Table, i: Int): Int {
        var v = 0
        for (k in 0 until offSize) v = (v shl 8) or t.u8(offsets + i * offSize + k)
        return v
    }

    /** How charstrings number the subroutines of this INDEX: from minus a bias. */
    val bias: Int get() = if (count < 1240) 107 else if (count < 33900) 1131 else 32768

    companion object {
        /**
         * The INDEX at [at], or null where the table has none: a damaged table says what it
         * likes, and what is read as an INDEX there can claim to hold megabytes that the
         * hinter then walks through for every glyph.
         */
        fun read(t: Table, at: Int): CffIndex? {
            if (at < 0 || at + 2 > t.size) return null
            val count = t.u16(at)
            if (count == 0) return CffIndex(0, 1, at + 2, at + 2, at + 2)
            val offSize = t.u8(at + 2)
            if (offSize !in 1..4) return null
            val offsets = at + 3
            // Offsets count from 1, at the byte before the data.
            val data = offsets + (count + 1) * offSize - 1
            if (data >= t.size) return null
            val next = CffIndex(count, offSize, offsets, data, 0).end(t, count - 1)
            if (next < data || next > t.size) return null
            return CffIndex(count, offSize, offsets, data, next)
        }
    }
}

/** What the hinter reads of a Private DICT (cfftoken.h); blues in 16.16 font units. */
internal class CffPrivate(
    val blueValues: IntArray,
    val otherBlues: IntArray,
    val familyBlues: IntArray,
    val familyOtherBlues: IntArray,
    /** BlueScale times 1000, 16.16. */
    val blueScale: Int,
    val blueShift: Int,
    val blueFuzz: Int,
    val languageGroup: Int,
    val subrs: CffIndex?,
)

/** The parts of a `CFF ` table the hinter needs: offsets only, the bytes stay in HarfBuzz's memory. */
internal class CffFont private constructor(
    val upem: Int,
    val charStrings: CffIndex,
    val globalSubrs: CffIndex,
    private val privates: List<CffPrivate>,
    private val fdSelect: Int,
) {
    /**
     * How many charstrings ran out of steps ([hintCff] gives up at [MOST_OVERRUNS]): a table that
     * is damaged so that its glyphs go round and round costs a few of them, not each one that
     * a text shows, at each size.
     */
    var overruns = 0

    /** The Private DICT of [glyph]: its Font DICT's in a CID-keyed font (FDSelect), else the only one. */
    fun privateOf(t: Table, glyph: Int): CffPrivate {
        if (fdSelect < 0 || privates.size == 1) return privates[0]
        val fd = when (t.u8(fdSelect)) {
            0 -> t.u8(fdSelect + 1 + glyph)
            3 -> {
                // Ranges of (first glyph, fd), sorted, ended by a sentinel glyph.
                var low = 0
                var high = t.u16(fdSelect + 1) - 1
                var found = 0
                while (low <= high) {
                    val mid = (low + high) ushr 1
                    val at = fdSelect + 3 + 3 * mid
                    if (t.u16(at) <= glyph) {
                        found = t.u8(at + 2)
                        low = mid + 1
                    } else {
                        high = mid - 1
                    }
                }
                found
            }
            else -> 0
        }
        return privates[min(fd, privates.size - 1)]
    }

    companion object {
        /** Reads the structure of [t], a `CFF ` table; null if it is not CFF version 1. */
        fun read(t: Table, upem: Int): CffFont? {
            if (t.size < 4 || t.u8(0) != 1) return null
            val names = CffIndex.read(t, t.u8(2)) ?: return null
            val tops = CffIndex.read(t, names.next) ?: return null
            val strings = CffIndex.read(t, tops.next) ?: return null
            val globalSubrs = CffIndex.read(t, strings.next) ?: return null
            if (tops.count < 1) return null
            val top = Dict(t, tops.start(t, 0), tops.end(t, 0))
            if (!top.has(17)) return null
            val charStrings = CffIndex.read(t, top.int(17, 0)) ?: return null
            val privates = ArrayList<CffPrivate>()
            var fdSelect = -1
            if (top.has(FD_ARRAY) && top.has(FD_SELECT)) {
                val fds = CffIndex.read(t, top.int(FD_ARRAY, 0)) ?: return null
                // As many as FreeType takes (CFF_MAX_CID_FONTS).
                if (fds.count > 256) return null
                for (i in 0 until fds.count) privates.add(private(t, Dict(t, fds.start(t, i), fds.end(t, i))))
                fdSelect = top.int(FD_SELECT, 0)
            }
            if (privates.isEmpty()) privates.add(private(t, top))
            return CffFont(upem, charStrings, globalSubrs, privates, fdSelect)
        }

        private fun private(t: Table, dict: Dict): CffPrivate {
            val size = dict.int(18, 0)
            val at = dict.int(18, 1)
            if (!dict.has(18) || size <= 0) return CffPrivate(IntArray(0), IntArray(0), IntArray(0), IntArray(0), DEFAULT_BLUE_SCALE, 7, 1, 0, null)
            val p = Dict(t, at, at + size)
            val blueShift = p.num(0x10A, 7).let { if (it > 1000 || it < 0) 7 else it }
            val blueFuzz = p.num(0x10B, 1).let { if (it > 1000 || it < 0) 1 else it }
            return CffPrivate(
                blueValues = p.deltas(6, 14).let { it.copyOf(it.size and 1.inv()) },
                otherBlues = p.deltas(7, 10),
                familyBlues = p.deltas(8, 14),
                familyOtherBlues = p.deltas(9, 10),
                blueScale = if (p.has(0x109)) p.fixed(0x109, 0, 3) else DEFAULT_BLUE_SCALE,
                blueShift = blueShift,
                blueFuzz = blueFuzz,
                languageGroup = p.num(0x111, 0),
                subrs = if (p.has(19)) CffIndex.read(t, at + p.int(19, 0)) else null,
            )
        }

        private const val FD_ARRAY = 0x124
        private const val FD_SELECT = 0x125

        // 0.039625 * 1000 in 16.16, as cffload.c sets it.
        private const val DEFAULT_BLUE_SCALE = 2596864
    }
}

/** A DICT: operators (escaped ones as `0x100 + b1`) with the offsets of their operands. */
private class Dict(private val t: Table, from: Int, to: Int) {
    private val operands = HashMap<Int, IntArray>()

    init {
        val pending = ArrayList<Int>()
        var p = max(from, 0)
        // No DICT is as long as this, and none is outside the table: a damaged one that says so
        // is read as far as a real one goes.
        val end = min(min(to, t.size).toLong(), p.toLong() + LONGEST_DICT).toInt()
        while (p < end) {
            val b = t.u8(p)
            when {
                b <= 21 || b in 22..27 || b == 31 -> {
                    val op = if (b == 12) 0x100 or t.u8(p + 1) else b
                    p += if (b == 12) 2 else 1
                    operands[op] = pending.toIntArray()
                    pending.clear()
                }
                else -> {
                    // More operands than any operator takes (FreeType's stack holds 96): no DICT.
                    if (pending.size >= 96) break
                    pending.add(p)
                    p += when {
                        b == 28 -> 3
                        b == 29 || b == 255 -> 5
                        b == 30 -> {
                            var q = p + 1
                            while (q < end && (t.u8(q) and 0x0F) != 0x0F && (t.u8(q) and 0xF0) != 0xF0) q++
                            q + 1 - p
                        }
                        b <= 246 -> 1
                        else -> 2
                    }
                }
            }
        }
    }

    fun has(op: Int) = op in operands

    /** Operand [k] of [op] as an integer, as cff_parse_integer reads it (reals truncated). */
    fun int(op: Int, k: Int): Int {
        val at = operands[op]?.getOrNull(k) ?: return 0
        return when (t.u8(at)) {
            30 -> real(at, 0) shr 16
            255 -> (t.u32(at + 1) + 0x8000) shr 16
            else -> integer(at)
        }
    }

    /** A number field (CFF_FIELD_NUM) with its default. */
    fun num(op: Int, default: Int) = if (has(op)) int(op, 0) else default

    /** Operand [k] of [op] in 16.16, times ten to the [scaling] (do_fixed). */
    fun fixed(op: Int, k: Int, scaling: Int = 0): Int {
        val at = operands[op]?.getOrNull(k) ?: return 0
        return when (t.u8(at)) {
            30 -> real(at, scaling)
            255 -> t.u32(at + 1) * POWER_TENS[scaling].toInt()
            else -> {
                val v = integer(at).toLong() * POWER_TENS[scaling]
                if (v > 0x7FFF) 0x7FFFFFFF else if (v < -0x7FFF) -0x7FFFFFFF else (v shl 16).toInt()
            }
        }
    }

    /** A delta-coded array (BlueValues and the like) in 16.16, at most [limit] numbers. */
    fun deltas(op: Int, limit: Int): IntArray {
        val count = min(operands[op]?.size ?: 0, limit)
        var sum = 0
        return IntArray(count) { sum += fixed(op, it); sum }
    }

    private fun integer(at: Int): Int {
        val b = t.u8(at)
        return when {
            b == 28 -> t.s16(at + 1)
            b == 29 -> t.u32(at + 1)
            b <= 246 -> b - 139
            b <= 250 -> (b - 247) * 256 + t.u8(at + 1) + 108
            else -> -(b - 251) * 256 - t.u8(at + 1) - 108
        }
    }

    /** A real number in nibbles, in 16.16 times ten to the [powerTen] (cff_parse_real without scaling). */
    private fun real(at: Int, powerTen: Int): Int {
        var p = at
        var phase = 4
        fun nibble(): Int {
            if (phase != 0) p++
            if (p >= t.size) return 0xF
            val n = (t.u8(p) shr phase) and 0xF
            phase = 4 - phase
            return n
        }
        var sign = false
        var number = 0L
        var exponent = 0L
        var exponentAdd = 0L
        var integerLength = 0L
        var fractionLength = 0L
        var nib: Int
        while (true) {
            nib = nibble()
            if (nib == 0xE) {
                sign = true
            } else if (nib > 9) {
                break
            } else if (number >= 0xCCCCCCCL) {
                exponentAdd++
            } else if (nib != 0 || number != 0L) {
                integerLength++
                number = number * 10 + nib
            }
        }
        if (nib == 0xA) {
            while (true) {
                nib = nibble()
                if (nib >= 10) break
                if (nib == 0 && number == 0L) {
                    exponentAdd--
                } else if (number < 0xCCCCCCCL && fractionLength < 9) {
                    fractionLength++
                    number = number * 10 + nib
                }
            }
        }
        var exponentSign = false
        var overflow = false
        if (nib == 12) {
            exponentSign = true
            nib = 11
        }
        if (nib == 11) {
            while (true) {
                nib = nibble()
                if (nib >= 10) break
                if (exponent > 1000) overflow = true else exponent = exponent * 10 + nib
            }
            if (exponentSign) exponent = -exponent
        }
        if (number == 0L) return 0
        val max = if (sign) -0x7FFFFFFF else 0x7FFFFFFF
        if (overflow) return if (exponentSign) 0 else max
        exponent += powerTen + exponentAdd
        integerLength += exponent
        fractionLength -= exponent
        if (integerLength > 5) return max
        if (integerLength < -5) return 0
        if (integerLength < 0) {
            number /= POWER_TENS[(-integerLength).toInt()]
            fractionLength += integerLength
        }
        if (fractionLength == 10L) {
            number /= 10
            fractionLength -= 1
        }
        val result: Long = if (fractionLength > 0) {
            val power = POWER_TENS[min(fractionLength, 9L).toInt()]
            if (number / power > 0x7FFF) 0 else ((number shl 16) + power / 2) / power
        } else {
            number *= POWER_TENS[min(-fractionLength, 9L).toInt()]
            if (number > 0x7FFF) return max
            number shl 16
        }
        return if (sign) -result.toInt() else result.toInt()
    }

    companion object {
        val POWER_TENS = longArrayOf(1, 10, 100, 1000, 10000, 100000, 1000000, 10000000, 100000000, 1000000000)
    }
}

// ---------------------------------------------------------------------------------------------
// Hints: blue zones (psblues.c) and the maps from font units to pixels (pshints.c).
// ---------------------------------------------------------------------------------------------

private const val ONE = 0x10000

// The bytes of the longest DICT that is read; those of real fonts have a few hundred.
private const val LONGEST_DICT = 4096

// The steps of a charstring, counting its subroutines'. The largest glyphs of real fonts take a
// few thousand; FreeType allows twenty million, which it runs through in a blink and a page
// does not.
private const val MOST_STEPS = 50_000

// After this many charstrings that ran out of steps a table's hints are left alone.
private const val MOST_OVERRUNS = 4
private const val GHOST_BOTTOM = 0x1
private const val GHOST_TOP = 0x2
private const val PAIR_BOTTOM = 0x4
private const val PAIR_TOP = 0x8
private const val LOCKED = 0x10
private const val SYNTHETIC = 0x20

/** Counters (the space between stems) of at least half a pixel survive rounding. */
private const val MIN_COUNTER = 0x8000
private const val MAX_HINTS = 96

private fun fixedRound(x: Int) = (x + 0x8000) and 0xFFFF0000.toInt()

private fun fixedFraction(x: Int) = x - (x and 0xFFFF0000.toInt())

/** One edge of a stem hint, in font units ([cs]) and pixels ([ds]), 16.16. */
private class Hint {
    var flags = 0
    var cs = 0
    var ds = 0
    var scale = 0
    var index = 0

    fun set(o: Hint) {
        flags = o.flags
        cs = o.cs
        ds = o.ds
        scale = o.scale
        index = o.index
    }

    fun clear() {
        flags = 0
        cs = 0
        ds = 0
        scale = 0
        index = 0
    }

    val valid get() = flags != 0
    val isPair get() = (flags and (PAIR_BOTTOM or PAIR_TOP)) != 0
    val isPairTop get() = (flags and PAIR_TOP) != 0
    val isTop get() = (flags and (PAIR_TOP or GHOST_TOP)) != 0
    val isBottom get() = (flags and (PAIR_BOTTOM or GHOST_BOTTOM)) != 0
    val locked get() = (flags and LOCKED) != 0
    val synthetic get() = (flags and SYNTHETIC) != 0
}

/** A stem hint of the charstring, and where the first hint map that used it put its edges. */
private class StemHint(val min: Int, val max: Int) {
    var used = false
    var minDS = 0
    var maxDS = 0
}

/** The blue zones of a Private DICT at one scale (cf2_blues_init). */
private class Blues(p: CffPrivate, val scale: Int) {
    var count = 0
    val bottomZone = BooleanArray(12)
    val csBottom = IntArray(12)
    val csTop = IntArray(12)
    val csFlat = IntArray(12)
    val dsFlat = IntArray(12)
    var blueScale = divFix(p.blueScale, 1000 shl 16)
    val blueShift = p.blueShift shl 16
    val blueFuzz = p.blueFuzz shl 16
    var boost = 0
    var suppressOvershoot = false
    var doEmBoxHints = false
    val emBoxBottom = Hint()
    val emBoxTop = Hint()

    init {
        val blues = p.blueValues
        // Ideographic fonts without real zones get synthetic ghost hints at the em box instead
        // (ICF bottom -120 and top 880 for 1000 units).
        val bottom = -120 shl 16
        val top = 880 shl 16
        if (p.languageGroup == 1 && (blues.isEmpty() || (blues.size == 4 && blues[0] < bottom && blues[1] < bottom && blues[2] > top && blues[3] > top))) {
            emBoxBottom.cs = bottom - 1
            emBoxBottom.ds = fixedRound(mulFix(emBoxBottom.cs, scale)) - MIN_COUNTER
            emBoxBottom.scale = scale
            emBoxBottom.flags = GHOST_BOTTOM or LOCKED or SYNTHETIC
            emBoxTop.cs = top + 1
            emBoxTop.ds = fixedRound(mulFix(emBoxTop.cs, scale)) + MIN_COUNTER
            emBoxTop.scale = scale
            emBoxTop.flags = GHOST_TOP or LOCKED or SYNTHETIC
            doEmBoxHints = true
        } else {
            init(p)
        }
    }

    private fun init(p: CffPrivate) {
        var maxZoneHeight = 0
        var i = 0
        while (i + 1 < p.blueValues.size) {
            csBottom[count] = p.blueValues[i]
            csTop[count] = p.blueValues[i + 1]
            val height = csTop[count] - csBottom[count]
            if (height >= 0) {
                maxZoneHeight = max(maxZoneHeight, height)
                // The first pair is the baseline zone; the others are top zones.
                bottomZone[count] = i == 0
                csFlat[count] = if (i == 0) csTop[count] else csBottom[count]
                count++
            }
            i += 2
        }
        i = 0
        while (i + 1 < p.otherBlues.size) {
            csBottom[count] = p.otherBlues[i]
            csTop[count] = p.otherBlues[i + 1]
            val height = csTop[count] - csBottom[count]
            if (height >= 0) {
                maxZoneHeight = max(maxZoneHeight, height)
                bottomZone[count] = true
                csFlat[count] = csTop[count]
                count++
            }
            i += 2
        }

        // A family's flat edges win when within a pixel, so that its members line up.
        val unitsPerPixel = divFix(ONE, scale)
        for (z in 0 until count) {
            val flat = csFlat[z]
            var minDiff = Int.MAX_VALUE
            if (bottomZone[z]) {
                var j = 0
                while (j + 1 < p.familyOtherBlues.size) {
                    val family = p.familyOtherBlues[j + 1]
                    val diff = kotlin.math.abs(flat - family)
                    if (diff < minDiff && diff < unitsPerPixel) {
                        csFlat[z] = family
                        minDiff = diff
                        if (diff == 0) break
                    }
                    j += 2
                }
                if (p.familyBlues.size >= 2) {
                    val family = p.familyBlues[1]
                    val diff = kotlin.math.abs(flat - family)
                    if (diff < minDiff && diff < unitsPerPixel) csFlat[z] = family
                }
            } else {
                var j = 2
                while (j < p.familyBlues.size) {
                    val family = p.familyBlues[j]
                    val diff = kotlin.math.abs(flat - family)
                    if (diff < minDiff && diff < unitsPerPixel) {
                        csFlat[z] = family
                        minDiff = diff
                        if (diff == 0) break
                    }
                    j += 2
                }
            }
        }

        if (maxZoneHeight > 0 && blueScale > divFix(ONE, maxZoneHeight)) blueScale = divFix(ONE, maxZoneHeight)
        // Below BlueScale, overshoot is suppressed and zones are pushed up to 0.6 pixel to
        // the next whole one.
        if (scale < blueScale) {
            suppressOvershoot = true
            boost = min(SIX_TENTHS - mulDiv(SIX_TENTHS, scale, blueScale), 0x7FFF)
        }
        for (z in 0 until count) {
            dsFlat[z] = fixedRound(mulFix(csFlat[z], scale) + if (bottomZone[z]) -boost else boost)
        }
    }

    /** Aligns the stem edges to a zone that holds one of them (cf2_blues_capture). */
    fun capture(bottom: Hint, top: Hint): Boolean {
        var move = 0
        var captured = false
        for (z in 0 until count) {
            if (bottomZone[z] && bottom.isBottom && csBottom[z] - blueFuzz <= bottom.cs && bottom.cs <= csTop[z] + blueFuzz) {
                val ds = when {
                    suppressOvershoot -> dsFlat[z]
                    // At least a pixel of overshoot.
                    csTop[z] - bottom.cs >= blueShift -> min(fixedRound(bottom.ds), dsFlat[z] - ONE)
                    else -> fixedRound(bottom.ds)
                }
                move = ds - bottom.ds
                captured = true
                break
            }
            if (!bottomZone[z] && top.isTop && csBottom[z] - blueFuzz <= top.cs && top.cs <= csTop[z] + blueFuzz) {
                val ds = when {
                    suppressOvershoot -> dsFlat[z]
                    top.cs - csBottom[z] >= blueShift -> max(fixedRound(top.ds), dsFlat[z] + ONE)
                    else -> fixedRound(top.ds)
                }
                move = ds - top.ds
                captured = true
                break
            }
        }
        if (captured) {
            if (bottom.valid) {
                bottom.ds += move
                bottom.flags = bottom.flags or LOCKED
            }
            if (top.valid) {
                top.ds += move
                top.flags = top.flags or LOCKED
            }
        }
        return captured
    }

    companion object {
        // cf2_doubleToFixed(.6)
        const val SIX_TENTHS = 39322
    }
}

/** Which stem hints are on, a bit each, horizontal ones first (CF2_HintMask). */
private class HintMask {
    var valid = false
    var isNew = false
    var bitCount = 0
    var byteCount = 0
    val mask = ByteArray((MAX_HINTS + 7) / 8)

    /** Sets the size; 0 if there are too many hints, in which case the glyph fails. */
    fun setCounts(bits: Int, glyph: CffGlyph): Int {
        if (bits > MAX_HINTS) {
            glyph.failed = true
            return 0
        }
        bitCount = bits
        byteCount = (bits + 7) / 8
        valid = true
        isNew = true
        return bits
    }

    fun setAll(bits: Int, glyph: CffGlyph) {
        if (setCounts(bits, glyph) == 0) return
        for (i in 0 until byteCount) mask[i] = 0xFF.toByte()
        mask[byteCount - 1] = (mask[byteCount - 1].toInt() and ((1 shl (-bits and 7)) - 1).inv()).toByte()
    }

    fun set(o: HintMask) {
        valid = o.valid
        isNew = o.isNew
        bitCount = o.bitCount
        byteCount = o.byteCount
        o.mask.copyInto(mask)
    }
}

/** Edges sorted by [Hint.cs], and between them the pixels the font units map to (CF2_HintMap). */
private class HintMap(private val glyph: CffGlyph, val scale: Int) {
    var initial: HintMap = this
    var count = 0
    var lastIndex = 0
    var valid = false
    val edges = Array(2 * MAX_HINTS) { Hint() }

    fun set(o: HintMap) {
        initial = o.initial
        count = o.count
        lastIndex = o.lastIndex
        valid = o.valid
        for (i in 0 until o.count) edges[i].set(o.edges[i])
    }

    /** Where [cs] lands in pixels, between the edges around it (cf2_hintmap_map). */
    fun map(cs: Int): Int {
        if (count == 0) return mulFix(cs, scale)
        var i = lastIndex
        while (i < count - 1 && cs >= edges[i + 1].cs) i++
        while (i > 0 && cs < edges[i].cs) i--
        lastIndex = i
        return if (i == 0 && cs < edges[0].cs) {
            mulFix(cs - edges[0].cs, scale) + edges[0].ds
        } else {
            mulFix(cs - edges[i].cs, edges[i].scale) + edges[i].ds
        }
    }

    /** Puts the edges that no zone locked on whole pixels, keeping counters (cf2_hintmap_adjustHints). */
    fun adjustHints() {
        val moves = glyph.moves
        moves.clear()
        var i = 0
        while (i < count) {
            val isPair = edges[i].isPair
            val j = if (isPair) i + 1 else i
            val dsI = edges[i].ds
            val dsJ = edges[j].ds
            if (!edges[i].locked) {
                val fracDown = fixedFraction(dsI)
                val fracUp = fixedFraction(dsJ)
                val downMoveDown = -fracDown
                val upMoveDown = -fracUp
                val downMoveUp = if (fracDown == 0) 0 else ONE - fracDown
                val upMoveUp = if (fracUp == 0) 0 else ONE - fracUp
                val moveUp = min(downMoveUp, upMoveUp)
                val moveDown = max(downMoveDown, upMoveDown)
                var move: Int
                var saveEdge = false
                val roomBelow = i == 0 || edges[i - 1].ds <= dsI + moveDown - MIN_COUNTER
                if (j >= count - 1 || edges[j + 1].ds >= dsJ + moveUp + MIN_COUNTER) {
                    move = if (roomBelow) (if (-moveDown < moveUp) moveDown else moveUp) else moveUp
                } else if (roomBelow) {
                    move = moveDown
                    saveEdge = moveUp < -moveDown
                } else {
                    move = 0
                    saveEdge = true
                }
                if (saveEdge && j < count - 1 && !edges[j + 1].locked) moves.add(j, moveUp - move)
                edges[i].ds = dsI + move
                if (isPair) edges[j].ds = dsJ + move
            }
            if (i > 0 && edges[i].cs != edges[i - 1].cs) {
                edges[i - 1].scale = divFix(edges[i].ds - edges[i - 1].ds, edges[i].cs - edges[i - 1].cs)
            }
            if (isPair) {
                if (edges[j].cs != edges[j - 1].cs) {
                    edges[j - 1].scale = divFix(edges[j].ds - edges[j - 1].ds, edges[j].cs - edges[j - 1].cs)
                }
                i++
            }
            i++
        }
        // Edges that rounded down for lack of room above get up after all if the room is there now.
        for (k in moves.size - 1 downTo 0) {
            val j = moves.edge[k]
            val up = moves.up[k]
            if (edges[j + 1].ds >= edges[j].ds + up + MIN_COUNTER) {
                edges[j].ds += up
                if (edges[j].isPair) edges[j - 1].ds += up
            }
        }
    }

    /** Adds a stem's edges unless they overlap others (cf2_hintmap_insertHint). */
    fun insert(bottom: Hint, top: Hint) {
        var isPair = true
        var first = bottom
        val second = top
        if (!bottom.valid) {
            first = top
            isPair = false
        } else if (!top.valid) {
            isPair = false
        }
        if (isPair && top.cs < bottom.cs) return
        var at = 0
        while (at < count && edges[at].cs < first.cs) at++
        if (at < count) {
            if (edges[at].cs == first.cs) return
            if (isPair && edges[at].cs <= second.cs) return
            if (edges[at].isPairTop) return
        }
        // Stems not in a zone go where the initial map puts their middle, keeping their width.
        if (initial.valid && !first.locked) {
            if (isPair) {
                val midpoint = initial.map(first.cs + (second.cs - first.cs) / 2)
                val halfWidth = mulFix((second.cs - first.cs) / 2, scale)
                first.ds = midpoint - halfWidth
                second.ds = midpoint + halfWidth
            } else {
                first.ds = initial.map(first.cs)
            }
        }
        if (at > 0 && first.ds < edges[at - 1].ds) return
        if (at < count && (if (isPair) second.ds else first.ds) > edges[at].ds) return
        val shift = if (isPair) 2 else 1
        if (count - 1 + shift >= edges.size) return
        for (k in count - 1 downTo at) edges[k + shift].set(edges[k])
        edges[at].set(first)
        count++
        if (isPair) {
            edges[at + 1].set(second)
            count++
        }
    }
}

/** Edges moved down for lack of room, and how far up they would have liked to go. */
private class Moves {
    var size = 0
    val edge = IntArray(2 * MAX_HINTS)
    val up = IntArray(2 * MAX_HINTS)

    fun clear() {
        size = 0
    }

    fun add(j: Int, moveUp: Int) {
        if (size == edge.size) return
        edge[size] = j
        up[size] = moveUp
        size++
    }
}

// ---------------------------------------------------------------------------------------------
// One glyph: the charstring interpreter (psintrp.c) and the path it draws (pshints.c).
// ---------------------------------------------------------------------------------------------

private class CffGlyph(private val font: CffFont, private val t: Table, private val private: CffPrivate, private val scale: Int) {
    var failed = false
    val moves = Moves()
    val blues = Blues(private, scale)
    private val hStems = ArrayList<StemHint>()
    private val vStems = ArrayList<StemHint>()
    private val hintMask = HintMask()
    private val initialMap = HintMap(this, scale)
    private val firstMap = HintMap(this, scale).also { it.initial = initialMap }
    private val hintMap = HintMap(this, scale).also { it.initial = initialMap }

    // The output, in 26.6 as FreeType's builder keeps it.
    private val commands = ArrayList<Char>()
    private val xs = ArrayList<Int>()
    private val ys = ArrayList<Int>()
    private var begun = false

    // The glyph path (CF2_GlyphPath) with darkening off: no offsets, so no intersections.
    private var currentX = 0
    private var currentY = 0
    private var startX = 0
    private var startY = 0
    private var currentDsX = 0
    private var currentDsY = 0
    private var moveIsPending = true
    private var pathIsOpen = false
    private var pathIsClosing = false
    private var elemIsQueued = false
    private var prevIsCurve = false
    private val prev = IntArray(8)
    private var offsetStartX = 0
    private var offsetStartY = 0
    private var pointX = 0
    private var pointY = 0

    // The operand stack: 16.16 numbers, or integers where [isFixed] is false.
    private val stack = IntArray(48)
    private val isFixed = BooleanArray(48)
    private var sp = 0

    fun interpret(from: Int, to: Int): Outline? {
        var ptr = from
        var end = to
        var depth = 0
        val returnPtr = IntArray(17)
        val returnEnd = IntArray(17)
        var curX = 0
        var curY = 0
        var steps = 0
        if (ptr < 0 || end > t.size) return null
        loop@ while (!failed) {
            if (++steps > MOST_STEPS) {
                font.overruns++
                return null
            }
            val op = if (ptr >= end) (if (depth > 0) 11 else 14) else t.u8(ptr++)
            when (op) {
                1, 18 -> {
                    if (!hintMask.valid) stems(hStems)
                    sp = 0
                }
                3, 23 -> {
                    if (!hintMask.valid) stems(vStems)
                    sp = 0
                }
                4 -> {
                    curY += popFixed()
                    moveTo(curX, curY)
                    sp = 0
                }
                5 -> {
                    var i = 0
                    while (i < sp) {
                        curX += real(i)
                        curY += real(i + 1)
                        lineTo(curX, curY)
                        i += 2
                    }
                    sp = 0
                }
                6, 7 -> {
                    var isX = op == 6
                    for (i in 0 until sp) {
                        if (isX) curX += real(i) else curY += real(i)
                        isX = !isX
                        lineTo(curX, curY)
                    }
                    sp = 0
                }
                8, 24 -> {
                    var i = 0
                    while (i + 6 <= sp) {
                        val x1 = real(i) + curX
                        val y1 = real(i + 1) + curY
                        val x2 = real(i + 2) + x1
                        val y2 = real(i + 3) + y1
                        curX = real(i + 4) + x2
                        curY = real(i + 5) + y2
                        curveTo(x1, y1, x2, y2, curX, curY)
                        i += 6
                    }
                    if (op == 24) {
                        curX += real(i)
                        curY += real(i + 1)
                        lineTo(curX, curY)
                    }
                    sp = 0
                }
                10, 29 -> {
                    if (depth > 16) return null
                    val subrs = if (op == 29) font.globalSubrs else private.subrs ?: return null
                    val index = popInt() + subrs.bias
                    if (index !in 0 until subrs.count) return null
                    returnPtr[depth] = ptr
                    returnEnd[depth] = end
                    depth++
                    ptr = subrs.start(t, index)
                    end = subrs.end(t, index)
                    if (ptr < 0 || end > t.size) return null
                }
                11 -> {
                    if (depth < 1) return null
                    depth--
                    ptr = returnPtr[depth]
                    end = returnEnd[depth]
                }
                12 -> {
                    val pair = curX.toLong() shl 32 or (curY.toLong() and 0xFFFFFFFFL)
                    val moved = when (t.u8(ptr++)) {
                        34 -> flex(pair, HFLEX, false)
                        35 -> flex(pair, FLEX, false)
                        36 -> flex(pair, HFLEX1, false)
                        37 -> flex(pair, FLEX1, true)
                        else -> pair
                    }
                    curX = (moved shr 32).toInt()
                    curY = moved.toInt()
                    sp = 0
                }
                14 -> {
                    closeOpenPath()
                    break@loop
                }
                19, 20 -> {
                    if (sp > 1 && hintMask.valid) {
                        sp = 0
                    } else {
                        stems(vStems)
                        val bits = hStems.size + vStems.size
                        if (op == 19) {
                            if (hintMask.setCounts(bits, this) != 0) {
                                for (i in 0 until hintMask.byteCount) hintMask.mask[i] = t.u8(ptr++).toByte()
                            }
                        } else {
                            // A counter mask builds a map too: it decides where its stems go.
                            val counterMap = HintMap(this, scale).also { it.initial = initialMap }
                            val counterMask = HintMask()
                            if (counterMask.setCounts(bits, this) != 0) {
                                for (i in 0 until counterMask.byteCount) counterMask.mask[i] = t.u8(ptr++).toByte()
                            }
                            build(counterMap, counterMask, false)
                        }
                    }
                }
                21 -> {
                    curY += popFixed()
                    curX += popFixed()
                    moveTo(curX, curY)
                    sp = 0
                }
                22 -> {
                    curX += popFixed()
                    moveTo(curX, curY)
                    sp = 0
                }
                25 -> {
                    var i = 0
                    while (i + 6 < sp) {
                        curX += real(i)
                        curY += real(i + 1)
                        lineTo(curX, curY)
                        i += 2
                    }
                    while (i < sp) {
                        val x1 = real(i) + curX
                        val y1 = real(i + 1) + curY
                        val x2 = real(i + 2) + x1
                        val y2 = real(i + 3) + y1
                        curX = real(i + 4) + x2
                        curY = real(i + 5) + y2
                        curveTo(x1, y1, x2, y2, curX, curY)
                        i += 6
                    }
                    sp = 0
                }
                26, 27 -> {
                    // vvcurveto, hhcurveto
                    val vertical = op == 26
                    val count = sp and 2.inv()
                    var i = sp - count
                    while (i < count) {
                        var x1 = curX
                        var y1 = curY
                        if ((count - i) and 1 != 0) {
                            if (vertical) x1 += real(i) else y1 += real(i)
                            i++
                        }
                        val x2: Int
                        val y2: Int
                        if (vertical) {
                            y1 += real(i)
                            x2 = real(i + 1) + x1
                            y2 = real(i + 2) + y1
                            curX = x2
                            curY = real(i + 3) + y2
                        } else {
                            x1 += real(i)
                            x2 = real(i + 1) + x1
                            y2 = real(i + 2) + y1
                            curX = real(i + 3) + x2
                            curY = y2
                        }
                        curveTo(x1, y1, x2, y2, curX, curY)
                        i += 4
                    }
                    sp = 0
                }
                28 -> {
                    push(t.s16(ptr), false)
                    ptr += 2
                }
                30, 31 -> {
                    // vhcurveto, hvcurveto
                    var alternate = op == 31
                    val count = sp and 2.inv()
                    var i = sp - count
                    while (i < count) {
                        val x1: Int
                        val y1: Int
                        val x2: Int
                        val y2: Int
                        val x3: Int
                        val y3: Int
                        if (alternate) {
                            x1 = real(i) + curX
                            y1 = curY
                            x2 = real(i + 1) + x1
                            y2 = real(i + 2) + y1
                            y3 = real(i + 3) + y2
                            if (count - i == 5) {
                                x3 = real(i + 4) + x2
                                i++
                            } else {
                                x3 = x2
                            }
                        } else {
                            x1 = curX
                            y1 = real(i) + curY
                            x2 = real(i + 1) + x1
                            y2 = real(i + 2) + y1
                            x3 = real(i + 3) + x2
                            if (count - i == 5) {
                                y3 = real(i + 4) + y2
                                i++
                            } else {
                                y3 = y2
                            }
                        }
                        alternate = !alternate
                        curveTo(x1, y1, x2, y2, x3, y3)
                        curX = x3
                        curY = y3
                        i += 4
                    }
                    sp = 0
                }
                in 32..246 -> push(op - 139, false)
                in 247..250 -> push((op - 247) * 256 + t.u8(ptr++) + 108, false)
                in 251..254 -> push(-(op - 251) * 256 - t.u8(ptr++) - 108, false)
                255 -> {
                    push(t.u32(ptr), true)
                    ptr += 4
                }
                else -> sp = 0
            }
        }
        if (failed) return null
        if (begun) commands.add('Z')
        return Outline(commands.toCharArray(), FloatArray(xs.size) { xs[it] / 64f }, FloatArray(ys.size) { ys[it] / 64f })
    }

    private fun push(value: Int, fixed: Boolean) {
        if (sp == stack.size) {
            failed = true
            return
        }
        stack[sp] = value
        isFixed[sp] = fixed
        sp++
    }

    /** Operand [i] in 16.16 (cf2_stack_getReal). */
    private fun real(i: Int): Int {
        if (i >= sp) {
            failed = true
            return 0
        }
        return if (isFixed[i]) stack[i] else stack[i] shl 16
    }

    private fun popFixed(): Int {
        if (sp == 0) {
            failed = true
            return 0
        }
        sp--
        return if (isFixed[sp]) stack[sp] else stack[sp] shl 16
    }

    private fun popInt(): Int {
        if (sp == 0) {
            failed = true
            return 0
        }
        sp--
        return if (isFixed[sp]) ((stack[sp] + 0x8000) ushr 16) else stack[sp]
    }

    /** Stem hints from the operands, each relative to the one before (cf2_doStems). */
    private fun stems(into: ArrayList<StemHint>) {
        var position = 0
        var i = sp and 1
        while (i < sp) {
            val min = position + real(i)
            position = min
            val max = position + real(i + 1)
            position = max
            into.add(StemHint(min, max))
            i += 2
        }
        sp = 0
    }

    /** The two curves of a flex, from the operands [read] says are given (cf2_doFlex); returns the new point. */
    private fun flex(current: Long, read: BooleanArray, conditionalLast: Boolean): Long {
        val curX = (current shr 32).toInt()
        val curY = current.toInt()
        val vals = IntArray(14)
        vals[0] = curX
        vals[1] = curY
        var idx = 0
        val isHFlex = !read[9]
        val top = if (isHFlex) 9 else 10
        for (i in 0 until top) {
            vals[i + 2] = vals[i]
            if (read[i]) vals[i + 2] += real(idx++)
        }
        if (isHFlex) vals[11] = curY
        if (conditionalLast) {
            val lastIsX = kotlin.math.abs(vals[10] - curX) > kotlin.math.abs(vals[11] - curY)
            val last = real(idx)
            if (lastIsX) {
                vals[12] = vals[10] + last
                vals[13] = curY
            } else {
                vals[12] = curX
                vals[13] = vals[11] + last
            }
        } else {
            vals[12] = if (read[10]) vals[10] + real(idx++) else curX
            vals[13] = if (read[11]) vals[11] + real(idx) else curY
        }
        for (j in 0 until 2) curveTo(vals[j * 6 + 2], vals[j * 6 + 3], vals[j * 6 + 4], vals[j * 6 + 5], vals[j * 6 + 6], vals[j * 6 + 7])
        sp = 0
        return vals[12].toLong() shl 32 or (vals[13].toLong() and 0xFFFFFFFFL)
    }

    // -- Hint maps --------------------------------------------------------------------------

    private fun hintInit(hint: Hint, index: Int, bottom: Boolean) {
        hint.clear()
        val stem = hStems[index]
        val width = stem.max - stem.min
        when {
            // Ghost hints: a single edge, at the bottom (-21) or the top (-20).
            width == -21 shl 16 -> if (bottom) {
                hint.cs = stem.max
                hint.flags = GHOST_BOTTOM
            }
            width == -20 shl 16 -> if (!bottom) {
                hint.cs = stem.min
                hint.flags = GHOST_TOP
            }
            width < 0 -> if (bottom) {
                hint.cs = stem.max
                hint.flags = PAIR_BOTTOM
            } else {
                hint.cs = stem.min
                hint.flags = PAIR_TOP
            }
            else -> if (bottom) {
                hint.cs = stem.min
                hint.flags = PAIR_BOTTOM
            } else {
                hint.cs = stem.max
                hint.flags = PAIR_TOP
            }
        }
        hint.scale = scale
        hint.index = index
        if (hint.flags != 0 && stem.used) {
            hint.ds = if (hint.isTop) stem.maxDS else stem.minDS
            hint.flags = hint.flags or LOCKED
        } else {
            hint.ds = mulFix(hint.cs, scale)
        }
    }

    private val bottomEdge = Hint()
    private val topEdge = Hint()
    private val dummy = Hint()
    private val tempMask = HintMask()

    /** Builds [map] from the stems [mask] turns on (cf2_hintmap_build). */
    private fun build(map: HintMap, mask: HintMask, initialMap: Boolean) {
        if (!initialMap && !map.initial.valid) build(map.initial, HintMask(), true)
        if (!mask.valid) {
            mask.setAll(hStems.size + vStems.size, this)
            if (!mask.valid) return
        }
        map.count = 0
        map.lastIndex = 0
        val temp = if (initialMap) HintMask() else tempMask
        temp.set(mask)
        val bitCount = hStems.size
        if (bitCount > mask.bitCount) return
        if (blues.doEmBoxHints) {
            dummy.clear()
            map.insert(Hint().also { it.set(blues.emBoxBottom) }, dummy)
            dummy.clear()
            map.insert(dummy, Hint().also { it.set(blues.emBoxTop) })
        }
        // First the stems that a blue zone captures, or that an earlier map placed.
        for (i in 0 until bitCount) {
            val bit = 0x80 ushr (i and 7)
            if ((temp.mask[i shr 3].toInt() and bit) == 0) continue
            hintInit(bottomEdge, i, true)
            hintInit(topEdge, i, false)
            if (bottomEdge.locked || topEdge.locked || blues.capture(bottomEdge, topEdge)) {
                map.insert(bottomEdge, topEdge)
                temp.mask[i shr 3] = (temp.mask[i shr 3].toInt() and bit.inv()).toByte()
            }
        }
        if (initialMap) {
            // The initial map needs an edge at 0 or one each side of it.
            if (map.count == 0 || map.edges[0].cs > 0 || map.edges[map.count - 1].cs < 0) {
                val edge = Hint()
                edge.flags = GHOST_BOTTOM or LOCKED or SYNTHETIC
                edge.scale = scale
                dummy.clear()
                map.insert(edge, dummy)
            }
        } else {
            for (i in 0 until bitCount) {
                val bit = 0x80 ushr (i and 7)
                if ((temp.mask[i shr 3].toInt() and bit) == 0) continue
                hintInit(bottomEdge, i, true)
                hintInit(topEdge, i, false)
                map.insert(bottomEdge, topEdge)
            }
        }
        map.adjustHints()
        if (!initialMap) {
            // Later maps keep these stems where this one put them.
            for (i in 0 until map.count) {
                val edge = map.edges[i]
                if (edge.synthetic) continue
                val stem = hStems[edge.index]
                if (edge.isTop) stem.maxDS = edge.ds else stem.minDS = edge.ds
                stem.used = true
            }
        }
        map.valid = true
        mask.isNew = false
    }

    // -- The path -----------------------------------------------------------------------------

    private fun hintPoint(map: HintMap, x: Int, y: Int) {
        pointX = mulFix(scale, x)
        pointY = map.map(y)
    }

    private fun emitStart() {
        if (!begun) {
            commands.add('M')
            xs.add(currentDsX shr 10)
            ys.add(currentDsY shr 10)
            begun = true
        }
    }

    private fun emitLine(x: Int, y: Int) {
        emitStart()
        commands.add('L')
        xs.add(x shr 10)
        ys.add(y shr 10)
        currentDsX = x
        currentDsY = y
    }

    private fun pushPrevElem(nextX: Int, nextY: Int, close: Boolean) {
        if (!prevIsCurve) {
            hintPoint(if (close) firstMap else hintMap, prev[2], prev[3])
            if (pointX != currentDsX || pointY != currentDsY) emitLine(pointX, pointY)
        } else {
            emitStart()
            commands.add('C')
            for (k in 1..3) {
                hintPoint(hintMap, prev[2 * k], prev[2 * k + 1])
                xs.add(pointX shr 10)
                ys.add(pointY shr 10)
            }
            currentDsX = pointX
            currentDsY = pointY
        }
        hintPoint(if (close) firstMap else hintMap, nextX, nextY)
        if (pointX != currentDsX || pointY != currentDsY) emitLine(pointX, pointY)
    }

    private fun pushMove(x: Int, y: Int) {
        if (!hintMap.valid) moveTo(startX, startY)
        hintPoint(hintMap, x, y)
        // A new contour: FreeType's builder closes the last one.
        if (begun) commands.add('Z')
        begun = false
        currentDsX = pointX
        currentDsY = pointY
        offsetStartX = x
        offsetStartY = y
    }

    private fun moveTo(x: Int, y: Int) {
        closeOpenPath()
        currentX = x
        currentY = y
        startX = x
        startY = y
        moveIsPending = true
        if (!hintMap.valid || hintMask.isNew) build(hintMap, hintMask, false)
        firstMap.set(hintMap)
    }

    private fun lineTo(x: Int, y: Int) {
        val newHintMap = hintMask.isNew && !pathIsClosing
        if (currentX == x && currentY == y && !newHintMap) return
        if (moveIsPending) {
            pushMove(currentX, currentY)
            moveIsPending = false
            pathIsOpen = true
        }
        if (elemIsQueued) pushPrevElem(currentX, currentY, false)
        elemIsQueued = true
        prevIsCurve = false
        prev[0] = currentX
        prev[1] = currentY
        prev[2] = x
        prev[3] = y
        if (newHintMap) build(hintMap, hintMask, false)
        currentX = x
        currentY = y
    }

    private fun curveTo(x1: Int, y1: Int, x2: Int, y2: Int, x3: Int, y3: Int) {
        if (moveIsPending) {
            pushMove(currentX, currentY)
            moveIsPending = false
            pathIsOpen = true
        }
        if (elemIsQueued) pushPrevElem(currentX, currentY, false)
        elemIsQueued = true
        prevIsCurve = true
        prev[0] = currentX
        prev[1] = currentY
        prev[2] = x1
        prev[3] = y1
        prev[4] = x2
        prev[5] = y2
        prev[6] = x3
        prev[7] = y3
        if (hintMask.isNew) build(hintMap, hintMask, false)
        currentX = x3
        currentY = y3
    }

    private fun closeOpenPath() {
        if (!pathIsOpen) return
        pathIsClosing = true
        lineTo(startX, startY)
        if (elemIsQueued) pushPrevElem(offsetStartX, offsetStartY, true)
        moveIsPending = true
        pathIsOpen = false
        pathIsClosing = false
        elemIsQueued = false
    }

    companion object {
        // Which of the twelve flex values a flex operator gives; the rest repeat the point before.
        val HFLEX = booleanArrayOf(true, false, true, true, true, false, true, false, true, false, true, false)
        val FLEX = BooleanArray(12) { true }
        val HFLEX1 = booleanArrayOf(true, true, true, true, true, false, true, false, true, true, true, false)
        val FLEX1 = booleanArrayOf(true, true, true, true, true, true, true, true, true, true, false, false)
    }
}
