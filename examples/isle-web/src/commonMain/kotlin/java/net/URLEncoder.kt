package java.net

/** Text for the query of an address, as an HTML form sends it: a space is `+`. */
object URLEncoder {
    /** [text] in [charset], which is UTF-8: what else stands in an address today. */
    fun encode(text: String, charset: String): String {
        require(charset.equals("UTF-8", ignoreCase = true)) { "Only UTF-8, not $charset" }
        val out = StringBuilder()
        for (byte in text.encodeToByteArray()) {
            val c = (byte.toInt() and 0xff).toChar()
            when {
                c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in ".-*_" -> out.append(c)
                c == ' ' -> out.append('+')
                else -> out.append('%').append(c.code.toString(16).uppercase().padStart(2, '0'))
            }
        }
        return out.toString()
    }
}
