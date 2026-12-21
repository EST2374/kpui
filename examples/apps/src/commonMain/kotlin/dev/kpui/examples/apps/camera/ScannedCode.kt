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

    /**
     * A passkey sign-in from another device (`FIDO:/…`, the hybrid transport of CTAP 2.2): a
     * computer shows it to sign in with a passkey kept on this phone. Only the system can
     * finish it, so the camera hands it over, as the phone's own camera does.
     */
    class Passkey(text: String) : ScannedCode(text) {
        override val title get() = "Passkey sign-in"
        override val detail get() = "Sign in on the other device with this phone"
        override val action get() = CodeAction.SignIn
    }

    /**
     * A key for two-step sign-in codes (`otpauth://totp/Issuer:account?secret=…`), for an
     * authenticator app. [issuer] and [account] name it; the secret stays out of the chip.
     */
    class OneTimeCodes(text: String, val issuer: String?, val account: String) : ScannedCode(text) {
        override val title get() = "Two-step codes"
        override val detail get() = listOfNotNull(issuer, account.ifEmpty { null }).joinToString(" · ").ifEmpty { "Authenticator key" }
        override val action get() = CodeAction.Add
    }

    /** A text message to write (`smsto:number:message`, `sms:number?body=message` or `sms:number&body=message`). */
    class Sms(text: String, val number: String, val message: String) : ScannedCode(text) {
        override val title get() = "Text message"
        override val detail get() = if (message.isEmpty()) number else "$number · ${message.take(40)}"
        override val action get() = CodeAction.Open
    }

    /** A contact card (`BEGIN:VCARD` or `MECARD:`), to add to the contacts. */
    class Contact(text: String, val name: String, val phone: String?, val email: String?) : ScannedCode(text) {
        override val title get() = "Contact"
        override val detail get() = name.ifEmpty { phone ?: email ?: "" }
        override val action get() = CodeAction.Add
    }

    /** A calendar event (`BEGIN:VEVENT`), to add to the calendar. [start] and [end] as written (`20261224T180000`). */
    class Event(text: String, val summary: String, val start: String?, val end: String?, val location: String?) : ScannedCode(text) {
        override val title get() = "Event"
        override val detail get() = listOfNotNull(summary.ifEmpty { null }, start?.let(::readableTime)).joinToString(" · ")
        override val action get() = CodeAction.Add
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
                lower.startsWith("fido:/") -> Passkey(trimmed)
                lower.startsWith("otpauth://") -> oneTimeCodes(text, trimmed) ?: Text(text)
                lower.startsWith("smsto:") -> trimmed.substring(6).let { Sms(text, it.substringBefore(':'), it.substringAfter(':', "")) }
                // "sms:number?body=…", or "sms:number&body=…" as iPhones write it.
                lower.startsWith("sms:") -> trimmed.substring(4).let {
                    Sms(text, it.substringBefore('?').substringBefore('&'), it.substringAfter("body=", "").substringBefore('&').decodePercent())
                }
                lower.startsWith("begin:vcard") -> vcard(text, trimmed)
                lower.startsWith("mecard:") -> trimmed.substring(7).let { body ->
                    Contact(text, field(body, "N")?.split(',')?.reversed()?.joinToString(" ")?.trim() ?: "", field(body, "TEL"), field(body, "EMAIL"))
                }
                lower.startsWith("begin:vevent") || (lower.startsWith("begin:vcalendar") && "begin:vevent" in lower) -> event(text, trimmed)
                lower.startsWith("wifi:") -> {
                    val body = trimmed.substring(5)
                    val name = field(body, "S")
                    if (name == null) Text(text) else Wifi(text, name, field(body, "P"), field(body, "T"))
                }
                else -> Text(text)
            }
        }

        private fun oneTimeCodes(text: String, uri: String): OneTimeCodes? {
            val rest = uri.substringAfter("://").substringAfter('/')
            val label = rest.substringBefore('?').decodePercent()
            val query = rest.substringAfter('?', "")
            if (query.split('&').none { it.startsWith("secret=", ignoreCase = true) }) return null
            val issuer = query.split('&').firstOrNull { it.startsWith("issuer=", ignoreCase = true) }?.substringAfter('=')?.decodePercent()
                ?: label.substringBefore(':', "").ifEmpty { null }
            return OneTimeCodes(text, issuer, label.substringAfter(':').trim())
        }

        /** The lines of a vCard or iCalendar text as name to value, the first of each; folded lines joined. */
        private fun properties(body: String): Map<String, String> {
            val unfolded = body.replace("\r\n", "\n").replace(Regex("\n[ \t]"), "")
            val result = LinkedHashMap<String, String>()
            for (line in unfolded.lines()) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                // "TEL;TYPE=cell" is TEL; parameters after the name do not matter here.
                val name = line.substring(0, colon).substringBefore(';').uppercase()
                val value = line.substring(colon + 1).replace("\\,", ",").replace("\\;", ";").trim()
                if (name !in result) result[name] = value
            }
            return result
        }

        private fun vcard(text: String, body: String): Contact {
            val p = properties(body)
            val name = p["FN"] ?: p["N"]?.split(';')?.let { listOf(it.getOrElse(1) { "" }, it[0]) }?.joinToString(" ")?.trim() ?: ""
            return Contact(text, name, p["TEL"], p["EMAIL"])
        }

        private fun event(text: String, body: String): Event {
            val p = properties(body.substring(body.uppercase().indexOf("BEGIN:VEVENT").coerceAtLeast(0)))
            return Event(text, p["SUMMARY"] ?: "", p["DTSTART"], p["DTEND"], p["LOCATION"])
        }

        /** "20261224T180000" as "2026-12-24 18:00", or the text as it was. */
        internal fun readableTime(value: String): String {
            val m = Regex("(\\d{4})(\\d{2})(\\d{2})(?:T(\\d{2})(\\d{2}))?").find(value) ?: return value
            val (y, mo, d, h, mi) = m.destructured
            return if (h.isEmpty()) "$y-$mo-$d" else "$y-$mo-$d $h:$mi"
        }

        private fun String.decodePercent(): String {
            if ('%' !in this && '+' !in this) return this
            val bytes = ArrayList<Byte>()
            var i = 0
            while (i < length) {
                val c = this[i]
                if (c == '%' && i + 2 <= lastIndex) {
                    val v = substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) { bytes.add(v.toByte()); i += 3; continue }
                }
                for (b in (if (c == '+') " " else c.toString()).encodeToByteArray()) bytes.add(b)
                i++
            }
            return bytes.toByteArray().decodeToString()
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

    /** Hands a passkey sign-in to the system. */
    SignIn("Sign in"),

    /** Adds a contact, an event or an authenticator key in the app that keeps them. */
    Add("Add"),
}
