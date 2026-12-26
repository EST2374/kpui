package java.lang

/** Java's ways to write a long in another base: all 64 bits, a negative number as it is held. */
object Long {
    fun toHexString(value: kotlin.Long): String = value.toULong().toString(16)
    fun toOctalString(value: kotlin.Long): String = value.toULong().toString(8)
    fun toBinaryString(value: kotlin.Long): String = value.toULong().toString(2)
}

/** Java's way to write an int in another base. */
object Integer {
    fun toHexString(value: Int): String = value.toUInt().toString(16)
}

/** The characters of the signs that take more than one, by Java's names. */
object Character {
    fun isValidCodePoint(point: Int): Boolean = point in 0..0x10FFFF

    /** The sign [point] as one character or, beyond the first 65536, as two. */
    fun toChars(point: Int): CharArray =
        if (point < 0x10000) charArrayOf(point.toChar())
        else charArrayOf((0xD800 + ((point - 0x10000) shr 10)).toChar(), (0xDC00 + ((point - 0x10000) and 0x3FF)).toChar())
}
