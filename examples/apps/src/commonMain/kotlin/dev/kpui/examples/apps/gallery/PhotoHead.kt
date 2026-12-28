package dev.kpui.examples.apps.gallery

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * What the first bytes of a picture's file say about it: a JPEG's EXIF and its size, a PNG's size.
 * For the hosts whose system does not read them, as a phone's does. Nothing here trusts the file:
 * what makes no sense is left out.
 */
class PhotoHead(
    /** The size in pixels as the picture is shown, upright; 0 where [BYTES] do not reach it. */
    val width: Int = 0,
    val height: Int = 0,
    /** When it was taken, as the camera's clock showed it, counted as if that clock were UTC; `null` where it does not say. */
    val takenByClock: Long? = null,
    /** How many minutes the camera's clock was ahead of UTC, where it says so. */
    val clockOffset: Int? = null,
    /** The camera, the exposure and the place. */
    val info: PhotoInfo = PhotoInfo(),
) {
    companion object {
        /** How much of a file [of] needs: a JPEG's EXIF has at most 64 KB, and the size mostly follows soon after. */
        const val BYTES = 128 * 1024

        /** Reads the beginning of a file, [BYTES] of it or all it has. */
        fun of(bytes: ByteArray): PhotoHead = try {
            val data = Data(bytes, 0, bytes.size)
            when {
                data.short(0) == JPEG -> ofJpeg(data)
                data.int(0) == PNG && data.int(12) == PNG_HEAD -> PhotoHead(data.int(16).coerceAtLeast(0), data.int(20).coerceAtLeast(0))
                else -> PhotoHead()
            }
        } catch (e: OutOfData) {
            PhotoHead()
        }

        private fun ofJpeg(data: Data): PhotoHead {
            var head = PhotoHead()
            var turned = false
            eachPart(data) { marker, from, size ->
                if (marker == EXIF_PART && isExif(data, from, size)) {
                    try {
                        Exif(Data(data.bytes, from + EXIF_NAME.size, size - EXIF_NAME.size)).let {
                            turned = it.orientation in 5..8
                            head = it.head()
                        }
                    } catch (e: OutOfData) {
                        // The picture has a size all the same.
                    }
                } else if (marker in SIZES && marker !in NO_SIZES) {
                    val height = data.short(from + 1)
                    val width = data.short(from + 3)
                    head = PhotoHead(if (turned) height else width, if (turned) width else height, head.takenByClock, head.clockOffset, head.info)
                    return@eachPart false
                }
                true
            }
            return head
        }

        /**
         * The EXIF part of a JPEG file, marker and all, for a picture made from the photo whose file
         * begins with [original], [width] × [height] pixels and upright: the camera, the time and the
         * place stay, the small picture inside goes. Where the [original] does not say when it was
         * taken, it holds only that: [takenByClock], as [PhotoHead.takenByClock] counts.
         */
        fun exifFor(original: ByteArray?, takenByClock: Long, width: Int, height: Int): ByteArray =
            original?.takeIf { of(it).takenByClock != null }?.let { copied(it, width, height) } ?: made(takenByClock)

        private fun copied(original: ByteArray, width: Int, height: Int): ByteArray? = try {
            val data = Data(original, 0, original.size)
            var part: ByteArray? = null
            if (data.short(0) == JPEG) eachPart(data) { marker, from, size ->
                if (marker != EXIF_PART || !isExif(data, from, size)) return@eachPart true
                val copy = original.copyOfRange(from - 4, from + size)
                Exif(Data(copy, 4 + EXIF_NAME.size, size - EXIF_NAME.size)).makeUpright(width, height)
                part = copy
                false
            }
            part
        } catch (e: OutOfData) {
            null
        }

        private fun made(takenByClock: Long): ByteArray {
            val time = clockText(takenByClock).encodeToByteArray() + 0
            // Big-endian: one entry that leads to the photo's own ones, of which there is one, its time.
            val tiff = numbers(0x4D4D, 42, 0, 8) + numbers(1, EXIF_FOLDER, LONG, 0, 1, 0, 26, 0, 0) + numbers(1, TAKEN, TEXT, 0, time.size, 0, 44, 0, 0) + time
            val size = 2 + EXIF_NAME.size + tiff.size
            return numbers(EXIF_PART, size) + EXIF_NAME + tiff
        }

        private fun numbers(vararg values: Int) = ByteArray(values.size * 2) { i -> (values[i / 2] shr if (i % 2 == 0) 8 else 0).toByte() }

        // Calls [on] with each part's marker, where its data begins and how long that is, until it says no or the picture itself begins.
        private inline fun eachPart(data: Data, on: (marker: Int, from: Int, size: Int) -> Boolean) {
            var at = 2
            while (at + 4 <= data.size) {
                val marker = data.short(at)
                // Any number of FF may fill up before a marker.
                if (marker == 0xFFFF) { at++; continue }
                if (marker < 0xFF00 || marker == PICTURE) return
                val size = data.short(at + 2)
                if (size < 2) return
                if (at + 2 + size > data.size && marker == EXIF_PART) return
                if (!on(marker, at + 4, size - 2)) return
                at += 2 + size
            }
        }

        private fun isExif(data: Data, from: Int, size: Int) = size > EXIF_NAME.size && EXIF_NAME.indices.all { data.byte(from + it) == EXIF_NAME[it].toInt() }

        private const val JPEG = 0xFFD8
        private const val PNG = 0x89504E47.toInt()
        private const val PNG_HEAD = 0x49484452
        private const val EXIF_PART = 0xFFE1
        private const val PICTURE = 0xFFDA
        private val EXIF_NAME = "Exif".encodeToByteArray() + byteArrayOf(0, 0)

        // The parts that say the size, one for each way a JPEG can be packed; the three between are something else.
        private val SIZES = 0xFFC0..0xFFCF
        private val NO_SIZES = setOf(0xFFC4, 0xFFC8, 0xFFCC)
    }
}

private class OutOfData : RuntimeException()

/** [size] bytes from [from] on; what lies outside them is an [OutOfData]. */
private class Data(val bytes: ByteArray, private val from: Int, val size: Int) {
    var littleEndian = false

    fun byte(at: Int): Int {
        if (at < 0 || at >= size || from + at >= bytes.size) throw OutOfData()
        return bytes[from + at].toInt() and 0xFF
    }

    fun short(at: Int): Int = if (littleEndian) byte(at) or (byte(at + 1) shl 8) else (byte(at) shl 8) or byte(at + 1)

    fun int(at: Int): Int = if (littleEndian) short(at) or (short(at + 2) shl 16) else (short(at) shl 16) or short(at + 2)

    fun putShort(at: Int, value: Int) {
        byte(at + 1)
        bytes[from + at] = (if (littleEndian) value else value shr 8).toByte()
        bytes[from + at + 1] = (if (littleEndian) value shr 8 else value).toByte()
    }

    fun putInt(at: Int, value: Int) {
        putShort(at, if (littleEndian) value else value ushr 16)
        putShort(at + 2, if (littleEndian) value ushr 16 else value)
    }
}

// The tags of EXIF that a photo app shows, and the types of their values.
private const val MAKE = 0x010F
private const val MODEL = 0x0110
private const val ORIENTATION = 0x0112
private const val EXIF_FOLDER = 0x8769
private const val GPS_FOLDER = 0x8825
private const val EXPOSURE = 0x829A
private const val F_NUMBER = 0x829D
private const val ISO = 0x8827
private const val TAKEN = 0x9003
private const val TAKEN_OFFSET = 0x9011
private const val FOCAL_LENGTH = 0x920A
private const val PIXELS_WIDE = 0xA002
private const val PIXELS_HIGH = 0xA003
private const val TEXT = 2
private const val SHORT = 3
private const val LONG = 4
private const val RATIO = 5

/** The folders of tags in the EXIF [data], which is laid out as a TIFF file. */
private class Exif(private val data: Data) {
    // Where each tag's entry is.
    private val main: Map<Int, Int>
    private val photo: Map<Int, Int>
    private val place: Map<Int, Int>
    private val mainAt: Int

    init {
        data.littleEndian = data.short(0) == 0x4949
        mainAt = data.int(4)
        main = folder(mainAt)
        photo = main[EXIF_FOLDER]?.let { folder(data.int(it + 8)) }.orEmpty()
        place = main[GPS_FOLDER]?.let { folder(data.int(it + 8)) }.orEmpty()
    }

    val orientation: Int get() = main[ORIENTATION]?.let { data.short(it + 8) } ?: 1

    // Read as far as it goes: a folder that is cut off has told what came before.
    private fun folder(at: Int): Map<Int, Int> {
        val entries = HashMap<Int, Int>()
        try {
            for (i in 0 until data.short(at)) {
                val entry = at + 2 + 12 * i
                data.byte(entry + 11)
                entries[data.short(entry)] = entry
            }
        } catch (e: OutOfData) {
            // The rest of it is missing.
        }
        return entries
    }

    fun head(): PhotoHead {
        val taken = photo.text(TAKEN)
        val latitude = angle(1, "S", 90.0)
        val longitude = angle(3, "W", 180.0)
        // Phones without a fix write 0, 0, which is in the sea.
        val placed = latitude != null && longitude != null && (latitude != 0.0 || longitude != 0.0)
        return PhotoHead(
            takenByClock = taken?.let(::clockTime),
            clockOffset = photo.text(TAKEN_OFFSET)?.let(::offsetMinutes),
            info = PhotoInfo(camera(), exposure(), latitude.takeIf { placed }, longitude.takeIf { placed }),
        )
    }

    private fun camera(): String {
        val make = main.text(MAKE).orEmpty()
        val model = main.text(MODEL).orEmpty()
        return if (model.startsWith(make, ignoreCase = true)) model else "$make $model".trim()
    }

    private fun exposure(): String {
        val parts = ArrayList<String>(4)
        photo.ratio(F_NUMBER)?.let { parts += "f/${tenths(it)}" }
        photo.ratio(EXPOSURE)?.let { parts += if (it >= 1) "${tenths(it)} s" else "1/${(1 / it).roundToInt()} s" }
        photo[ISO]?.let { if (data.short(it + 2) == LONG) data.int(it + 8) else data.short(it + 8) }?.takeIf { it > 0 }?.let { parts += "ISO $it" }
        photo.ratio(FOCAL_LENGTH)?.let { parts += "${tenths(it)} mm" }
        return parts.joinToString(" · ")
    }

    private fun tenths(value: Double): String {
        val steps = round(value * 10).toLong()
        return if (steps % 10 == 0L) "${steps / 10}" else "${steps / 10}.${steps % 10}"
    }

    /** Degrees from the tag after [side], which says the half of the world ([negative] for the one below 0). */
    private fun angle(side: Int, negative: String, most: Double): Double? {
        val half = place.text(side) ?: return null
        val entry = place[side + 1]?.takeIf { data.short(it + 2) == RATIO } ?: return null
        val parts = List(3) { ratioAt(data.int(entry + 8) + 8 * it) ?: 0.0 }
        val value = parts[0] + parts[1] / 60 + parts[2] / 3600
        return if (value > most) null else if (half.equals(negative, ignoreCase = true)) -value else value
    }

    private fun Map<Int, Int>.text(tag: Int): String? {
        val entry = this[tag] ?: return null
        return orNull {
            val length = data.int(entry + 4)
            if (data.short(entry + 2) != TEXT || length !in 1..MOST_TEXT) return null
            val at = if (length <= 4) entry + 8 else data.int(entry + 8)
            ByteArray(length) { data.byte(at + it).toByte() }.decodeToString().substringBefore('\u0000').trim().ifEmpty { null }
        }
    }

    private fun Map<Int, Int>.ratio(tag: Int): Double? = this[tag]?.takeIf { data.short(it + 2) == RATIO }?.let { orNull { ratioAt(data.int(it + 8)) } }?.takeIf { it > 0 }

    // The two halves count up to 4 billion.
    private fun ratioAt(at: Int): Double? = orNull {
        val under = data.int(at + 4).toUInt().toDouble()
        if (under == 0.0) null else data.int(at).toUInt().toDouble() / under
    }

    private inline fun <T> orNull(read: () -> T?): T? = try {
        read()
    } catch (e: OutOfData) {
        null
    }

    /** Says that the picture is upright and [width] × [height] pixels, and has no small one with it. */
    fun makeUpright(width: Int, height: Int) {
        main[ORIENTATION]?.let { data.putShort(it + 8, 1) }
        for ((tag, value) in listOf(PIXELS_WIDE to width, PIXELS_HIGH to height)) {
            val entry = photo[tag] ?: continue
            if (data.short(entry + 2) == SHORT) data.putShort(entry + 8, value) else data.putInt(entry + 8, value)
        }
        // The small picture is in the folder after the first one.
        data.putInt(mainAt + 2 + 12 * data.short(mainAt), 0)
    }

    private companion object {
        const val MOST_TEXT = 256
    }
}

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

// "2026:12:06 10:15:12", as EXIF writes a time; what no clock shows ("0000:00:00 00:00:00") is none.
private fun clockTime(text: String): Long? {
    val numbers = text.split(':', ' ').map { it.toIntOrNull() ?: return null }
    if (numbers.size < 6) return null
    val (year, month, day, hour, minute) = numbers
    if (year < 1900 || month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || numbers[5] !in 0..60) return null
    return daysOf(year, month, day) * DAY + hour * HOUR + minute * MINUTE + numbers[5] * 1000L
}

private fun clockText(time: Long): String {
    val days = floor(time.toDouble() / DAY).toLong()
    // The year first, then the month, by what [daysOf] counts for them.
    var year = 1970 + floor(days / 365.2425).toInt()
    if (daysOf(year, 1, 1) > days) year-- else if (daysOf(year + 1, 1, 1) <= days) year++
    val month = (12 downTo 1).first { daysOf(year, it, 1) <= days }
    fun two(value: Long) = value.toString().padStart(2, '0')
    val rest = time - days * DAY
    return "${year.toString().padStart(4, '0')}:${two(month.toLong())}:${two(days - daysOf(year, month, 1) + 1)} ${two(rest / HOUR)}:${two(rest / MINUTE % 60)}:${two(rest / 1000 % 60)}"
}

// Days since 1970, with the years counted from March so that a leap day is their last.
private fun daysOf(year: Int, month: Int, day: Int): Long {
    val y = if (month > 2) year else year - 1
    val m = (month + 9) % 12
    return 365L * y + y / 4 - y / 100 + y / 400 + (153 * m + 2) / 5 + day - 1 - 719_468
}

// "+02:00", as [exifOffset] writes it.
private fun offsetMinutes(text: String): Int? {
    val match = Regex("""([+-])(\d\d):(\d\d)""").matchEntire(text) ?: return null
    val minutes = match.groupValues[2].toInt() * 60 + match.groupValues[3].toInt()
    return (if (match.groupValues[1] == "-") -minutes else minutes).takeIf { abs(it) <= 14 * 60 }
}
