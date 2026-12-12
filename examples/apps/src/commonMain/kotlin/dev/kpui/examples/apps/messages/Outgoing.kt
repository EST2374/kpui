package dev.kpui.examples.apps.messages

/**
 * How long a text is as SMS (APPS-ROADMAP.md, S3): how many [parts] it is sent as and how many
 * characters still fit into the last one ([remaining]). A text of the GSM 7-bit alphabet fits
 * 160 characters into one SMS and 153 into each part of a longer one; one character outside it
 * (an emoji, a Cyrillic or Greek letter beyond the few the alphabet has) makes the whole text
 * UCS-2, with 70 and 67. The characters of the alphabet's extension table (`€ [ ] { } ^ ~ | \`)
 * take two places.
 *
 * Android splits with `SmsManager.divideMessage`, which counts the same way; national language
 * tables, which some networks use for Turkish or Portuguese, are left out here.
 */
data class SmsLength(val parts: Int, val remaining: Int, val unicode: Boolean) {
    companion object {
        /** The length of [text]. An empty text is one part with all of it left. */
        fun of(text: String): SmsLength {
            var septets = 0
            var unicode = false
            var units = 0
            for (ch in text) {
                units++
                when {
                    ch in GSM_BASIC -> septets += 1
                    ch in GSM_EXTENSION -> septets += 2
                    else -> unicode = true
                }
            }
            return if (unicode) {
                // UCS-2 counts UTF-16 units: an emoji outside the basic plane takes two.
                split(units, single = 70, multi = 67, unicode = true)
            } else {
                split(septets, single = 160, multi = 153, unicode = false)
            }
        }

        private fun split(size: Int, single: Int, multi: Int, unicode: Boolean): SmsLength {
            if (size <= single) return SmsLength(1, single - size, unicode)
            val parts = (size + multi - 1) / multi
            return SmsLength(parts, parts * multi - size, unicode)
        }

        // The GSM 03.38 default alphabet, as the characters Java and Kotlin have for it.
        private const val GSM_BASIC =
            "@£\$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?" +
                "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"
        private const val GSM_EXTENSION = "\u000C^{}\\[~]|€"
    }
}
