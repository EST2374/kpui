package dev.kpui.examples.apps.chat

import dev.kpui.backend.Iso
import dev.kpui.backend.Json
import dev.kpui.examples.apps.Dates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The user's chats as a file they can keep: a ZIP archive with a text for every chat, which
 * anybody can read, and in `data` the same as JSON, for a program that wants to bring them
 * somewhere else. Its pictures and files are in a folder of the chat's name.
 */
internal class ChatExport(private val me: Person, private val dates: Dates) {
    /**
     * Writes the chats of [backend] into [out], one after the other as they come from the
     * server; [progress] hears how many are done. Call it on the UI thread, as the backend.
     */
    suspend fun write(backend: ChatBackend, out: OutputStream, progress: (done: Int, of: Int) -> Unit) {
        val chats = backend.state.value.chats
        val names = hashSetOf("data")
        val zip = ZipOutputStream(out)
        for ((index, one) in chats.withIndex()) {
            progress(index, chats.size)
            val chat = backend.wholeChat(one.id)
            val name = fileName(chat.name, names)
            val files = files(backend, chat, name, zip)
            withContext(Dispatchers.Default) {
                zip.entry("$name.txt", text(chat, files))
                zip.entry("data/$name.json", json(chat, files))
            }
        }
        withContext(Dispatchers.Default) { zip.close() }
    }

    /** Puts the files of [chat] into [zip], and says under which names, by their messages. */
    private suspend fun files(backend: ChatBackend, chat: Chat, folder: String, zip: ZipOutputStream): Map<String, String> {
        val files = HashMap<String, String>()
        val names = HashSet<String>()
        for (message in chat.messages) {
            val file = message.file ?: continue
            val bytes = try {
                backend.file(chat.id, message.id)
            } catch (_: ChatProblem) {
                // The server deletes old files, and one alone must not keep the user from all the others.
                continue
            }
            val name = "$folder/${fileName(file.name, names, keepsEnding = true)}"
            withContext(Dispatchers.Default) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            files[message.id] = name
        }
        return files
    }

    private fun ZipOutputStream.entry(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.encodeToByteArray())
        closeEntry()
    }

    /** [chat] to read: a heading for every day, and under it who wrote what. */
    fun text(chat: Chat, files: Map<String, String> = emptyMap()): String = buildString {
        append(chat.name).append('\n')
        if (chat.group) append(chat.names).append('\n')
        val byId = chat.messages.associateBy { it.id }
        val notes = chat.notes.groupBy { it.after }
        var day: Long? = null
        fun begin(at: Long) {
            val on = dates.day(at)
            if (on != day) append("\n").append(dates.dayName(on)).append(' ').append(date(on).take(4)).append("\n\n")
            day = on
        }
        fun happened(after: String?) {
            for (note in notes[after].orEmpty()) {
                begin(note.at)
                append(dates.time(note.at).padStart(5)).append("  ").append(note.text).append('\n')
            }
        }
        happened(null)
        for (message in chat.messages) {
            begin(message.at)
            val time = dates.time(message.at).padStart(5)
            append(time).append("  ").append(writer(chat, message)).append(": ")
            message.replyTo?.let { append("(to “").append(byId[it]?.summary?.shortened() ?: "a message that is gone").append("”) ") }
            // What goes on in a second line stands under the first.
            append(words(message, files).replace("\n", "\n" + " ".repeat(time.length + 2)))
            if (message.edited) append(" (changed)")
            for (reaction in message.reactions) append("  ").append(reaction.emoji).append(if (reaction.count > 1) " ${reaction.count}" else "")
            append('\n')
            happened(message.id)
        }
    }

    /** [chat] for a program. The times are UTC. */
    fun json(chat: Chat, files: Map<String, String> = emptyMap()): String = Json.write(
        mapOf(
            "id" to chat.id,
            "name" to chat.name,
            "group" to chat.group,
            "people" to (chat.people + me).map { mapOf("name" to it.name, "address" to it.address) },
            "messages" to chat.messages.map { message ->
                val from = if (message.mine) me else message.sender ?: chat.people.firstOrNull()
                mapOf(
                    "id" to message.id,
                    "at" to Iso.format(message.at),
                    "from" to (from?.address ?: ""),
                    "text" to words(message, emptyMap()),
                    "file" to files[message.id],
                    "answers" to message.replyTo,
                    "edited" to message.edited.takeIf { it },
                    "deleted" to message.deleted.takeIf { it },
                    "unreadable" to message.unreadable.takeIf { it },
                    "reactions" to message.reactions.takeIf { it.isNotEmpty() }?.map { mapOf("emoji" to it.emoji, "count" to it.count) },
                ).filterValues { it != null }
            },
            "events" to chat.notes.map { mapOf("at" to Iso.format(it.at), "text" to it.text) },
        ),
    )

    private fun writer(chat: Chat, message: Message): String =
        if (message.mine) "You" else (message.sender ?: chat.people.firstOrNull())?.name ?: chat.name

    private fun words(message: Message, files: Map<String, String>): String {
        if (message.file != null && !message.deleted) {
            val file = "[" + (files[message.id] ?: "${message.file.name}, which the server no longer has") + "]"
            return if (message.text.isEmpty()) file else "$file ${message.text}"
        }
        val poll = message.poll ?: return if (message.text.isEmpty() || message.deleted || message.unreadable) message.summary else message.text
        return message.summary + poll.options.joinToString("") { "\n- ${it.text}" + if (poll.showsVotes) ": ${it.votes}" else "" }
    }

    private fun String.shortened(): String = if (length <= QUOTED) this else take(QUOTED).trimEnd() + "…"

    /** The day as `2026-12-06`. */
    private fun date(day: Long): String = Iso.format(day * DAY_MILLIS).take(10)

    companion object {
        private const val QUOTED = 40
        private const val DAY_MILLIS = 86_400_000L

        /** What the file with everything is called, when it is made at [now]. */
        fun archiveName(dates: Dates): String = "chats-${Iso.format(dates.day(dates.now()) * DAY_MILLIS).take(10)}.zip"

        /**
         * [chat] as the name of a file that every system takes, and that is not in [taken] yet, where it is added.
         * For a file's own name [keepsEnding] leaves what follows its last dot at the end.
         */
        fun fileName(chat: String, taken: MutableSet<String>, keepsEnding: Boolean = false): String {
            val clean = chat.map { if (it < ' ' || it in "/\\:*?\"<>|") '_' else it }.joinToString("")
            val dot = if (keepsEnding) clean.lastIndexOf('.').takeIf { it > 0 && clean.length - it <= 8 } ?: clean.length else clean.length
            val name = clean.take(dot).take(60).trim { it == ' ' || it == '.' }.ifEmpty { if (keepsEnding) "File" else "Chat" }
            // Windows and macOS see no difference between "Anna" and "anna".
            return generateSequence(1) { it + 1 }.map { (if (it == 1) name else "$name $it") + clean.drop(dot) }.first { taken.add(it.lowercase()) }
        }
    }
}
