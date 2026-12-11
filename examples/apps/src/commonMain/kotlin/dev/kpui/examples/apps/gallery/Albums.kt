package dev.kpui.examples.apps.gallery

/**
 * An album of the gallery (APPS-ROADMAP.md, G4): all media, the favourites, or the media of one
 * folder ("Camera", "Screenshots", "Download"), newest first. A place (G8) is one too: the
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

    companion object {
        /** The key of the album of all media. */
        const val ALL = "all"

        /** The key of the favourites. */
        const val FAVOURITES = "favourites"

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
 * favourites (also when there are none yet, so that the user finds where they will be), then a
 * folder each: Camera and Screenshots first, the others by their newest photo.
 */
fun albumsOf(media: List<MediaItem>): List<Album> {
    val byFolder = LinkedHashMap<String, ArrayList<MediaItem>>()
    val favourites = ArrayList<MediaItem>()
    for (item in media) {
        byFolder.getOrPut(item.bucket) { ArrayList() } += item
        if (item.favorite) favourites += item
    }
    val albums = ArrayList<Album>(byFolder.size + 2)
    albums += Album(Album.ALL, "Recent", media)
    albums += Album(Album.FAVOURITES, "Favourites", favourites)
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
