package dev.kpui.examples.isle.web

import dev.kpui.CalendarDate
import dev.kpui.Kpui
import dev.kpui.examples.apps.counted
import kotlinx.coroutines.await
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CENTRAL
import java.util.zip.END
import java.util.zip.LOCAL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.crc32
import java.util.zip.numberIn
import java.util.zip.timeIn
import kotlin.js.Promise

/**
 * All that the page keeps in the browser: the [files] of the notes, the calendars, the contacts
 * and the skins with pictures ([KeptFiles]) and the [settings] of the apps, by `store/key`. As a file it is a ZIP archive that
 * other programs can use too: the notes are Markdown, the events `.ics` and the contacts `.vcf`.
 *
 * @property made when it was made, in milliseconds since 1970
 */
internal class Backup(val made: Long, val files: List<Kept>, val settings: Map<String, String>) {
    /** A file by its [path] below [KeptFiles.FOLDER]. */
    class Kept(val path: String, val bytes: ByteArray, val modified: Long)

    private fun count(folder: String, vararg endings: String): Int = files.count { file ->
        // Not what is in the trash, or a note of a program's own.
        file.path.startsWith("$folder/") && file.path.split('/').none { it.startsWith(".") } && endings.any(file.path::endsWith)
    }

    val notes: Int get() = count("notes", ".md", ".txt")
    val events: Int get() = count("calendars", ".ics")
    val contacts: Int get() = count("contacts", ".vcf")

    /** "5 notes, 1 event or task, 9 contacts", without what there is none of, or "nothing". */
    val content: String
        get() = listOfNotNull(
            if (notes > 0) counted(notes, "note") else null,
            if (events > 0) counted(events, "event or task", "events and tasks") else null,
            if (contacts > 0) counted(contacts, "contact") else null,
        ).joinToString().ifEmpty { "nothing" }

    /** The archive it is saved as. */
    fun zip(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray, time: Long) {
                zip.putNextEntry(ZipEntry(name).also { it.time = time })
                zip.write(bytes)
                zip.closeEntry()
            }
            put(ABOUT, jsAbout(VERSION, made.toDouble(), jsPairs().also { for ((key, value) in settings) jsPair(it, key, value) }).encodeToByteArray(), made)
            for (file in files) put(file.path, file.bytes, file.modified)
        }
        return out.toByteArray()
    }

    /**
     * Puts this in the place of what the page keeps, and waits until the browser has it. Answers
     * with the reason if it could not be kept; then all is as it was.
     */
    suspend fun putBack(): String? {
        val before = ofPage(now())
        write()
        KeptFiles.putAway()?.let { reason ->
            before.write()
            return reason
        }
        // Read by the apps when they start, which is why those that run elsewhere start again.
        for (key in before.settings.keys + settings.keys) {
            Kpui.settings(key.substringBefore('/'))[key.substringAfter('/')] = settings[key]
        }
        jsTellOthers()
        return null
    }

    private fun write() {
        val home = File(KeptFiles.FOLDER)
        val paths = files.mapTo(HashSet()) { it.path }
        for (file in filesIn(home)) if (file.relativeTo(home).path !in paths) file.delete()
        // Folders that are empty now, which would be calendars without a name.
        for (folder in home.walkBottomUp().filter { it.isDirectory && it.path != home.path }.toList()) folder.delete()
        for (kept in files) {
            val file = File(home, kept.path)
            file.canonicalFile.parentFile.mkdirs()
            file.writeBytes(kept.bytes)
            file.setLastModified(kept.modified)
        }
    }

    companion object {
        /** What the file says about itself; a ZIP without it is none of these. */
        private const val ABOUT = "kpui-backup.json"
        private const val VERSION = 1

        /** The folders the apps keep their files in; nothing else is taken out of an archive. */
        private val folders = listOf("notes", "calendars", "contacts", "skins")

        /** The settings of the backup page itself, which say when one was saved here. */
        const val OWN_SETTINGS = "backup"

        /** What the file made at [millis] is called. */
        fun fileName(millis: Long): String {
            val date = CalendarDate.ofEpochDay(BrowserDates.day(millis))
            fun two(number: Int) = number.toString().padStart(2, '0')
            return "kpui-backup-${date.year}-${two(date.month)}-${two(date.day)}.zip"
        }

        private fun filesIn(home: File) = home.walkTopDown().filter { it.isFile }.toList()

        /** What the page keeps [now]. */
        fun ofPage(now: Long): Backup {
            val home = File(KeptFiles.FOLDER)
            val settings = LinkedHashMap<String, String>()
            val stored = jsSettings("$APP/")
            for (i in 0 until jsCount(stored) step 2) {
                if (!jsText(stored, i).startsWith("$OWN_SETTINGS/")) settings[jsText(stored, i)] = jsText(stored, i + 1)
            }
            return Backup(now, filesIn(home).map { Kept(it.relativeTo(home).path, it.readBytes(), it.lastModified()) }, settings)
        }

        /** Reads the archive [bytes]; an [IOException] says in words why it is no backup or cannot be read. */
        suspend fun read(bytes: ByteArray): Backup {
            val entries = unzip(bytes)
            // Unpacked and packed again it may lie in a folder.
            val about = entries.filter { it.path == ABOUT || it.path.endsWith("/$ABOUT") }.minByOrNull { it.path.length }
                ?: throw IOException("It is a ZIP file, but no backup of these apps.")
            val base = about.path.removeSuffix(ABOUT)
            val said = jsReadAbout(about.bytes.decodeToString()) ?: throw IOException("It is damaged.")
            if (jsVersion(said) > VERSION) throw IOException("It was made by a newer version of these apps. Load this page again, then try once more.")
            val settings = LinkedHashMap<String, String>()
            for (i in 1 until jsCount(said) step 2) {
                val key = jsText(said, i)
                if (key.indexOf('/') > 0 && !key.startsWith("$OWN_SETTINGS/")) settings[key] = jsText(said, i + 1)
            }
            val made = jsMade(said).toLong()
            val files = entries.filter { it.path.startsWith(base) && it !== about }.mapNotNull { entry ->
                val path = entry.path.substring(base.length)
                val parts = path.split('/')
                if (parts[0] !in folders || parts.size < 2 || parts.any { it.isEmpty() || it == "." || it == ".." || '\\' in it }) null
                else Kept(path, entry.bytes, if (entry.modified < 0) made else entry.modified)
            }
            return Backup(made, files, settings)
        }
    }
}

/** The name the page's settings are kept under in the browser. */
internal const val APP = "kpui-isle"

/** The most a backup may take, packed or not: what a page can still hold in memory twice. */
internal const val MAX_BACKUP = 300_000_000L

/**
 * The files in the archive [bytes], compressed or not, by its list at the end. Suspends, since a
 * browser unpacks behind a page's back; the page's [java.util.zip.ZipInputStream] cannot wait.
 */
internal suspend fun unzip(bytes: ByteArray): List<Backup.Kept> {
    fun number(at: Int, count: Int): Int = if (at < 0 || at + count > bytes.size) throw IOException(DAMAGED) else numberIn(bytes, at, count)
    if (bytes.size < 22 || number(0, 4) != LOCAL && number(0, 4) != END) throw IOException("It is no ZIP file.")
    // A comment may follow the end's record.
    val end = (bytes.size - 22 downTo maxOf(0, bytes.size - 22 - 0xFFFF)).firstOrNull { number(it, 4) == END } ?: throw IOException(DAMAGED)
    val files = ArrayList<Backup.Kept>()
    var at = number(end + 16, 4)
    var total = 0L
    repeat(number(end + 10, 2)) {
        if (number(at, 4) != CENTRAL) throw IOException(DAMAGED)
        val method = number(at + 10, 2)
        val packed = number(at + 20, 4)
        val size = number(at + 24, 4)
        val nameEnd = at + 46 + number(at + 28, 2)
        val extraEnd = nameEnd + number(at + 30, 2)
        val local = number(at + 42, 4)
        number(nameEnd, 0)
        val name = bytes.decodeToString(at + 46, nameEnd)
        if (!name.endsWith("/")) {
            if (number(at + 8, 2) and 1 != 0) throw IOException("It is protected by a password.")
            total += size
            if (size < 0 || packed < 0 || total > MAX_BACKUP) throw IOException("It is too large.")
            val from = local + 30 + number(local + 26, 2) + number(local + 28, 2)
            number(from, packed)
            val content = bytes.copyOfRange(from, from + packed)
            val file = when (method) {
                0 -> content
                8 -> inflate(content)
                else -> throw IOException("It is packed in a way that a browser cannot read.")
            }
            if (file.size != size || crc32(file) != number(at + 16, 4)) throw IOException(DAMAGED)
            files += Backup.Kept(name, file, timeIn(bytes, number(at + 12, 4), nameEnd, extraEnd))
        }
        at = extraEnd + number(at + 32, 2)
    }
    return files
}

private const val DAMAGED = "It is damaged."

private suspend fun inflate(bytes: ByteArray): ByteArray = try {
    bytesOf(jsInflate(latinOf(bytes)).await<JsString>().toString())
} catch (e: Throwable) {
    throw IOException(DAMAGED)
}

private fun jsInflate(latin: String): Promise<JsString> = js(
    """(async () => {
        const packed = new Blob([Uint8Array.from(latin, c => c.charCodeAt(0))]);
        const bytes = new Uint8Array(await new Response(packed.stream().pipeThrough(new DecompressionStream('deflate-raw'))).arrayBuffer());
        const parts = [];
        for (let i = 0; i < bytes.length; i += 32768) parts.push(String.fromCharCode.apply(null, bytes.subarray(i, i + 32768)));
        return parts.join('');
    })()""",
)

/** Has the page start again when another one put a backup in place: its apps know what was there before. */
internal fun startAgainAfterBackups() {
    js("{ if (globalThis.BroadcastChannel) new BroadcastChannel('kpui-isle-backup').onmessage = () => location.reload(); }")
}

private fun jsTellOthers() {
    js("{ if (globalThis.BroadcastChannel) { const others = new BroadcastChannel('kpui-isle-backup'); others.postMessage('put back'); others.close(); } }")
}

/** Keys and values one after the other, of everything in the browser's storage below [prefix], whose keys come without it. */
private fun jsSettings(prefix: String): JsAny = js(
    """(() => {
        try {
            return Object.keys(localStorage).filter(key => key.startsWith(prefix)).sort().flatMap(key => [key.slice(prefix.length), localStorage.getItem(key)]);
        } catch (e) {
            return [];
        }
    })()""",
)

private fun jsPairs(): JsAny = js("({})")

private fun jsPair(pairs: JsAny, key: String, value: String) { js("pairs[key] = value") }

private fun jsAbout(version: Int, made: Double, settings: JsAny): String =
    js("JSON.stringify({ about: 'What the kpui apps kept in a browser. Bring it back on their page, under Backup.', version, made, settings }, null, 2)")

/** The version and the time in [text] as the first item, then keys and values of the settings one after the other; null for something else. */
private fun jsReadAbout(text: String): JsAny? = js(
    """(() => {
        try {
            const about = JSON.parse(text);
            if (!Number.isFinite(about.version) || !Number.isFinite(about.made)) return null;
            return [about, ...Object.entries(about.settings || {}).filter(pair => typeof pair[1] === 'string').flat()];
        } catch (e) {
            return null;
        }
    })()""",
)

private fun jsVersion(about: JsAny): Double = js("about[0].version")

private fun jsMade(about: JsAny): Double = js("about[0].made")

private fun jsCount(list: JsAny): Int = js("list.length")

private fun jsText(list: JsAny, index: Int): String = js("list[index]")

/** Has the browser download [bytes] as the file [name]. */
internal fun download(name: String, bytes: ByteArray) = jsDownload(name, latinOf(bytes))

private fun jsDownload(name: String, latin: String) {
    js(
        """{
            const link = document.createElement('a');
            link.href = URL.createObjectURL(new Blob([Uint8Array.from(latin, c => c.charCodeAt(0))], { type: 'application/zip' }));
            link.download = name;
            link.click();
            // The browser reads it after this.
            setTimeout(() => URL.revokeObjectURL(link.href), 60000);
        }""",
    )
}
