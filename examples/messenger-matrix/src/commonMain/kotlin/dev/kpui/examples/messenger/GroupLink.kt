package dev.kpui.examples.messenger

/**
 * Where a link to a group leads: the [room], which is the room itself (`!…`) or a name a server
 * gave it (`#…`), and the servers that know the way to it.
 *
 * Links are read as the Matrix apps write them: `https://matrix.to/#/!room:server?via=server`, the
 * newer `matrix:roomid/room:server?via=server`, and a room's bare address. What is written here is
 * the first kind, which the most apps understand.
 */
internal data class GroupLink(val room: String, val via: Set<String>) {
    /** Whether [room] is a name and not the room itself. */
    val named: Boolean get() = room.startsWith("#")

    companion object {
        private const val WEB = "https://matrix.to/#/"
        private const val ROOM = "matrix:roomid/"
        private const val NAME = "matrix:r/"

        /** So many servers are asked for the way; a link may name any number. */
        private const val MOST_SERVERS = 3
        private const val LONGEST = 255
        private val SERVER = Regex("""([A-Za-z0-9.-]{1,253}|\[[0-9A-Fa-f:.]{2,45}])(:[0-9]{1,5})?""")

        /** The link to [room] for somebody who may be on another server than [server], which knows it. */
        fun to(room: String, server: String) = "$WEB$room?via=$server"

        /** What [text] leads to, or `null` if it is no link to a group. */
        fun parse(text: String): GroupLink? {
            val link = text.trim()
            val rest = when {
                link.startsWith(WEB) -> link.removePrefix(WEB)
                link.startsWith(ROOM) -> "!" + link.removePrefix(ROOM)
                link.startsWith(NAME) -> "#" + link.removePrefix(NAME)
                link.startsWith("!") || link.startsWith("#") -> link
                else -> return null
            }
            // A link to one message of a room names the message after the room.
            val room = plain(rest.substringBefore('?').substringBefore('/')) ?: return null
            if (room.length !in 2..LONGEST || room[0] != '!' && room[0] != '#' || room.any { it.isWhitespace() || it < ' ' }) return null
            // A name always says whose it is. A room no longer does, in the newest kind of rooms.
            if (room[0] == '#' && ':' !in room) return null
            val via = rest.substringAfter('?', "").split('&').filter { it.startsWith("via=") }.mapNotNull { plain(it.removePrefix("via=")) }.filter { SERVER.matches(it) }
            return GroupLink(room, via.take(MOST_SERVERS).toSet())
        }

        // "%21" for "!", as a browser's address bar writes it.
        private fun plain(text: String): String? {
            if ('%' !in text) return text
            val bytes = ArrayList<Byte>(text.length)
            var at = 0
            while (at < text.length) {
                val char = text[at]
                if (char == '%') {
                    val code = text.substring(at + 1, minOf(at + 3, text.length)).takeIf { it.length == 2 }?.toIntOrNull(16) ?: return null
                    bytes += code.toByte()
                    at += 3
                } else {
                    if (char.code > 0x7F) return null
                    bytes += char.code.toByte()
                    at++
                }
            }
            return runCatching { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
        }
    }
}
