package dev.kpui.examples.apps.gallery

/**
 * An album of the gallery (APPS-ROADMAP.md, G4): all media, the favourites, the media of one
 * folder ("Camera", "Screenshots", "Download") or what the user put into an [OwnAlbum], newest first. A place (G8) is one too: the
 * photos taken in a town. [key] stays the same while the
 * album's media change, so an album that is open stays open when a new photo arrives.
 */
data class Album(val key: String, val name: String, val items: List<MediaItem>) {
    /** The newest item, shown on the album's card; `null` for an empty album. */
    val cover: MediaItem? get() = items.firstOrNull()

    /** How many of [items] are pictures. */
    val photos: Int get() = items.count { !it.video }

    /** How many of [items] are videos. */
    val videos: Int get() = items.size - photos

    /** Whether the user made it (an [OwnAlbum]) and can rename it, fill it and delete it. */
    val own: Boolean get() = key.startsWith(OWN)

    /** Whether the user can pin and hide it: a folder's album or an own one, not those of all media and of the favourites. */
    val arrangeable: Boolean get() = own || key.startsWith("bucket:")

    companion object {
        /** The key of the album of all media. */
        const val ALL = "all"

        /** The key of the favourites. */
        const val FAVOURITES = "favourites"

        /** What the key of an [OwnAlbum] starts with. */
        const val OWN = "own:"

        /** The key of the album of the folder [bucket]. */
        fun folder(bucket: String): String = "bucket:$bucket"

        /** The key of the place [name] (G8): the photos taken in a town. */
        fun place(name: String): String = "place:$name"
    }
}

// The folders the phone's gallery puts first, in this order; the others follow by their newest
// item.
private val firstFolders = listOf("Camera", "Screenshots")

/**
 * The albums of [media] (newest first), as the phone's gallery lists them: all media, the
 * favourites (also when there are none yet, so that the user finds where they will be), the
 * user's [own] ones in the order they were made (also while they are empty), then a folder each: Camera and Screenshots first, the others by their newest photo.
 */
fun albumsOf(media: List<MediaItem>, own: List<OwnAlbum> = emptyList()): List<Album> {
    val byFolder = LinkedHashMap<String, ArrayList<MediaItem>>()
    val favourites = ArrayList<MediaItem>()
    for (item in media) {
        byFolder.getOrPut(item.bucket) { ArrayList() } += item
        if (item.favorite) favourites += item
    }
    val albums = ArrayList<Album>(byFolder.size + 2)
    albums += Album(Album.ALL, "Recent", media)
    albums += Album(Album.FAVOURITES, "Favourites", favourites)
    for (album in own) albums += Album(album.key, album.name, album.items(media))
    for (name in firstFolders) byFolder.remove(name)?.let { albums += Album(Album.folder(name), name, it) }
    // Insertion order is the order of each folder's newest item, since the media are newest first.
    for ((name, items) in byFolder) albums += Album(Album.folder(name), name.ifEmpty { "Other" }, items)
    return albums
}

/** What an album's count says: "1 photo", "1325 photos, 53 videos", "No items". */
fun albumCount(album: Album): String {
    val photos = album.photos
    val videos = album.videos
    val parts = ArrayList<String>(2)
    if (photos > 0) parts += if (photos == 1) "1 photo" else "$photos photos"
    if (videos > 0) parts += if (videos == 1) "1 video" else "$videos videos"
    return if (parts.isEmpty()) "No items" else parts.joinToString(", ")
}

/**
 * How the user arranged the albums: the keys of those pinned to the top, in the order they were
 * pinned, and of those hidden. A folder that is gone for now keeps its place here, so that it
 * comes back where it was. Hiding puts away only the album's card; its photos stay among the
 * photos by day and in the search.
 */
data class AlbumOrder(val pinned: List<String> = emptyList(), val hidden: Set<String> = emptySet()) {
    /** [albums] that show, as [albumsOf] lists them but with the pinned ones before the other folders. */
    fun shown(albums: List<Album>): List<Album> {
        if (pinned.isEmpty() && hidden.isEmpty()) return albums
        val byKey = albums.associateBy { it.key }
        val first = pinned.mapNotNull(byKey::get)
        val rest = albums.filter { it.arrangeable && it.key !in pinned && it.key !in hidden }
        return albums.filter { !it.arrangeable } + first + rest
    }

    /** [albums] that the user hid. */
    fun hidden(albums: List<Album>): List<Album> = albums.filter { it.key in hidden }

    /** With [key] pinned below those pinned before, or no longer pinned. A pinned album shows. */
    fun pin(key: String, on: Boolean): AlbumOrder =
        if (on) AlbumOrder(pinned - key + key, hidden - key) else copy(pinned = pinned - key)

    /** With [key] hidden, and then no longer pinned, or shown again. */
    fun hide(key: String, on: Boolean): AlbumOrder =
        if (on) AlbumOrder(pinned - key, hidden + key) else copy(hidden = hidden - key)
}
