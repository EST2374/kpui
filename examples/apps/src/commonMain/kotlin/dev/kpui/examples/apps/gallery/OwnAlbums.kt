package dev.kpui.examples.apps.gallery

import dev.kpui.SettingsStore

/**
 * An album the user made (APPS-ROADMAP.md, G4): a [name] and what was put into it. It is a list
 * of the gallery's own and no folder: the files stay where they are, a photo can be in several,
 * and what is taken out of one is still among the photos. [key] is its [Album.key].
 */
class OwnAlbum(val key: String, val name: String, val entries: List<Entry>) {
    /**
     * One item in it. The library numbers its items anew when the system builds its index again,
     * and could give [id] to another photo, so [taken] and the file's [name] are kept beside it:
     * they tell whether it is still the same one, and find it under its new number.
     */
    data class Entry(val id: Long, val taken: Long, val name: String) {
        constructor(item: MediaItem) : this(item.id, item.taken, item.name)

        /** Whether [item], which has this [id], is still the photo that was put in: edited or renamed, but not another. */
        fun same(item: MediaItem): Boolean = item.taken == taken || name.isNotEmpty() && item.name == name

        /** Whether [item] is this photo under another number. */
        fun moved(item: MediaItem): Boolean = item.taken == taken && item.name == name
    }

    /**
     * What of [media] is in the album, in the order of [media]. An entry without its photo (in
     * the trash, on a card taken out) stays an entry, and the photo is back in the album when it
     * is back in the library.
     */
    fun items(media: List<MediaItem>): List<MediaItem> {
        if (entries.isEmpty()) return emptyList()
        val byId = entries.associateByTo(HashMap()) { it.id }
        val found = HashSet<Long>()
        for (item in media) if (byId[item.id]?.same(item) == true) found += item.id
        if (found.size < byId.size) {
            // Those not found by their number, by when they were taken and their names.
            val lost = byId.values.filterTo(ArrayList()) { it.id !in found }.associateByTo(HashMap()) { it.taken to it.name }
            for (item in media) if (item.id !in found && lost.remove(item.taken to item.name) != null) found += item.id
        }
        return if (found.isEmpty()) emptyList() else media.filter { it.id in found }
    }

    /** With [items] put in; those in it already stay as they are. [media] is the whole library. */
    fun with(items: List<MediaItem>, media: List<MediaItem>): OwnAlbum {
        val there = items(media).mapTo(HashSet()) { it.id }
        val ids = entries.mapTo(HashSet()) { it.id }
        val added = items.filter { it.id !in there }
        // A number that was another photo's is this one's now.
        val stale = added.mapTo(HashSet()) { it.id }.apply { retainAll(ids) }
        return OwnAlbum(key, name, entries.filter { it.id !in stale } + added.map(::Entry))
    }

    /** Without [items]. */
    fun without(items: List<MediaItem>): OwnAlbum =
        OwnAlbum(key, name, entries.filter { entry -> items.none { it.id == entry.id && entry.same(it) || entry.moved(it) } })

    /** By another [name]. */
    fun named(name: String): OwnAlbum = OwnAlbum(key, name, entries)
}

/**
 * The [OwnAlbum]s in the app's [settings]: one value names them, in the order they were made,
 * and each has one for what is in it, so that a change writes only its own album.
 */
internal class OwnAlbumStore(private val settings: SettingsStore) {
    fun read(): List<OwnAlbum> = lines(ALBUMS).mapNotNull { line ->
        val key = line.substringBefore('\t')
        val name = line.substringAfter('\t', "")
        if (name.isEmpty()) null else OwnAlbum(key, name, lines(entriesOf(key)).mapNotNull(::entry))
    }

    /** Writes [next], of which [last] was read or written before. */
    fun write(last: List<OwnAlbum>, next: List<OwnAlbum>) {
        val before = last.associateBy { it.key }
        for (album in next) {
            if (before[album.key]?.entries != album.entries) {
                settings[entriesOf(album.key)] = album.entries.joinToString("\n") { "${it.id} ${it.taken} ${it.name.oneLine()}" }
            }
        }
        for (gone in before.keys - next.mapTo(HashSet()) { it.key }) settings.remove(entriesOf(gone))
        settings[ALBUMS] = next.joinToString("\n") { "${it.key}\t${it.name.oneLine()}" }
    }

    private fun entry(line: String): OwnAlbum.Entry? {
        val parts = line.split(' ', limit = 3)
        val id = parts[0].toLongOrNull() ?: return null
        val taken = parts.getOrNull(1)?.toLongOrNull() ?: return null
        return OwnAlbum.Entry(id, taken, parts.getOrNull(2).orEmpty())
    }

    private fun entriesOf(key: String) = "albums.$key"

    private fun lines(key: String): List<String> = settings[key].orEmpty().split('\n').filter { it.isNotEmpty() }

    private companion object {
        const val ALBUMS = "albums.own"
    }
}

/** This text without what would end a line or a field of the settings. */
internal fun String.oneLine(): String = replace('\n', ' ').replace('\t', ' ')
