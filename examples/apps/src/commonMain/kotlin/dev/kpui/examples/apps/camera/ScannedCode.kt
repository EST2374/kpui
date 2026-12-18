package dev.kpui.examples.apps.camera

/**
 * A QR code the camera saw, read for what it holds: the camera offers what fits ([action]),
 * as Samsung's and Google's cameras do. [text] is the code's text as it was.
 */
sealed class ScannedCode(val text: String) {
    /** The line the chip shows first: what kind of code it is. */
    abstract val title: String

    /** The line under it: what it holds, readable. */
    abstract val detail: String

    /** What a tap on the chip's button does. */
    abstract val action: CodeAction

    /** A web address (`http` or `https`). */
    class Link(text: String, val url: String) : ScannedCode(text) {
        override val title get() = "Link"
        override val detail get() = url.substringAfter("://").removeSuffix("/")
        override val action get() = CodeAction.Open
    }

    /** A phone number (`tel:`). */
    class Phone(text: String, val number: String) : ScannedCode(text) {
        override val title get() = "Phone number"
        override val detail get() = number
        override val action get() = CodeAction.Open
    }

    /** An e-mail address (`mailto:` or `MATMSG:`). */
    class Email(text: String, val address: String) : ScannedCode(text) {
        override val title get() = "E-mail"
        override val detail get() = address
        override val action get() = CodeAction.Open
    }

    /** A place (`geo:latitude,longitude`). */
    class Place(text: String, val latitude: Double, val longitude: Double) : ScannedCode(text) {
        override val title get() = "Place"
        override val detail get() = "$latitude, $longitude"
        override val action get() = CodeAction.Open
    }

    /**
     * A Wi-Fi network (`WIFI:S:name;T:WPA;P:password;;`). Joining one needs the system's own
     * question on Android, so the camera offers the password to copy and names the network.
     */
    class Wifi(text: String, val network: String, val password: String?, val security: String?) : ScannedCode(text) {
        override val title get() = "Wi-Fi"
        override val detail get() = network
        override val action get() = if (password.isNullOrEmpty()) CodeAction.Open else CodeAction.CopyPassword
    }

    /** Anything else: plain text, to copy. */
    class Text(text: String) : ScannedCode(text) {
        override val title get() = "Text"
        override val detail get() = text.lineSequence().first().take(80)
        override val action get() = CodeAction.Copy
    }

    override fun equals(other: Any?) = other is ScannedCode && other.text == text && other::class == this::class
    override fun hashCode() = text.hashCode()

    companion object {
        /** Reads [text], a code's content, for what it holds. */
        fun read(text: String): ScannedCode {
            val trimmed = text.trim()
            val lower = trimmed.lowercase()
            return when {
                lower.startsWith("http://") || lower.startsWith("https://") -> Link(text, trimmed)
                // A bare address, as many codes on posters carry: "www.example.com".
                lower.startsWith("www.") && ' ' !in trimmed -> Link(text, "https://$trimmed")
                lower.startsWith("tel:") -> Phone(text, trimmed.substring(4))
                lower.startsWith("mailto:") -> Email(text, trimmed.substring(7).substringBefore('?'))
                lower.startsWith("matmsg:") -> Email(text, field(trimmed.substring(7), "TO") ?: "")
                lower.startsWith("geo:") -> place(text, trimmed.substring(4)) ?: Text(text)
                lower.startsWith("wifi:") -> {
                    val body = trimmed.substring(5)
                    val name = field(body, "S")
                    if (name == null) Text(text) else Wifi(text, name, field(body, "P"), field(body, "T"))
                }
                else -> Text(text)
            }
        }

        private fun place(text: String, body: String): Place? {
            val parts = body.substringBefore('?').substringBefore(';').split(',')
            val lat = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
            val lon = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
            return Place(text, lat, lon)
        }

        /**
         * The value of [key] in a `KEY:value;KEY:value;` body, as Wi-Fi and MATMSG codes write
         * them: a backslash escapes `;`, `,`, `:` and itself.
         */
        internal fun field(body: String, key: String): String? {
            var i = 0
            while (i < body.length) {
                val colon = body.indexOf(':', i)
                if (colon < 0) return null
                val name = body.substring(i, colon)
                val value = StringBuilder()
                var j = colon + 1
                while (j < body.length && body[j] != ';') {
                    if (body[j] == '\\' && j + 1 < body.length) j++
                    value.append(body[j])
                    j++
                }
                if (name.equals(key, ignoreCase = true)) return value.toString()
                i = j + 1
            }
            return null
        }
    }
}

/** What the chip of a [ScannedCode] offers. */
enum class CodeAction(val label: String) {
    /** Hands the code to the app that opens it: the browser, the dialer, mail, maps, Wi-Fi. */
    Open("Open"),

    /** Copies the code's text. */
    Copy("Copy"),

    /** Copies a Wi-Fi network's password. */
    CopyPassword("Copy password"),
}
