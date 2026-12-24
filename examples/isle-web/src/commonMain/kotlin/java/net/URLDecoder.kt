package java.net

/** Reads what [URLEncoder] and other addresses write. */
object URLDecoder {
    /** [text] with its `%20` and `+` taken back, in [charset], which is UTF-8. */
    fun decode(text: String, charset: String): String {
        require(charset.equals("UTF-8", ignoreCase = true)) { "Only UTF-8, not $charset" }
        val bytes = text.encodeToByteArray()
        val out = ByteArray(bytes.size)
        var size = 0
        var i = 0
        while (i < bytes.size) {
            val c = bytes[i++].toInt().toChar()
            out[size++] = when (c) {
                '+' -> ' '.code.toByte()
                '%' -> {
                    require(i + 2 <= bytes.size) { "Cut off after %: $text" }
                    i += 2
                    bytes.decodeToString(i - 2, i).toInt(16).toByte()
                }
                else -> c.code.toByte()
            }
        }
        return out.decodeToString(0, size)
    }
}
