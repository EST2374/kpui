package java.lang

/** Java's ways to write a long in another base: all 64 bits, a negative number as it is held. */
object Long {
    fun toHexString(value: kotlin.Long): String = value.toULong().toString(16)
    fun toOctalString(value: kotlin.Long): String = value.toULong().toString(8)
    fun toBinaryString(value: kotlin.Long): String = value.toULong().toString(2)
}
