package dev.kpui.gpu

/**
 * The textures a GPU renderer has of the images of an [ImageStore], by the images' numbers: made
 * with [make] when a frame first draws an image, given up with [release] once the store has
 * forgotten it. [T] is what the renderer's API calls a texture.
 */
class ImageTextures<T : Any>(
    private val images: ImageStore?,
    private val make: (images: ImageStore, id: Int) -> T,
    private val release: (T) -> Unit,
) {
    private val textures = ArrayList<T?>()
    private var versions = IntArray(16)
    private var changes = 0

    /** Gives up the textures of images the store has forgotten. To be called before a frame's images are [prepare]d. */
    fun releaseForgotten() {
        val store = images ?: return
        if (changes == store.changes) return
        changes = store.changes
        for (id in textures.indices) {
            val texture = textures[id] ?: continue
            if (versions[id] == store.version(id)) continue
            textures[id] = null
            release(texture)
        }
    }

    /** Makes the texture of image [id] unless it is there. */
    fun prepare(id: Int) {
        val store = images ?: return
        while (textures.size <= id) textures.add(null)
        if (textures[id] != null) return
        if (id >= versions.size) versions = versions.copyOf(maxOf(id + 1, versions.size * 2))
        versions[id] = store.version(id)
        textures[id] = make(store, id)
    }

    /** The texture of image [id], or null if it was not [prepare]d. */
    operator fun get(id: Int): T? = textures.getOrNull(id)

    /** Gives up all textures. */
    fun close() {
        for (texture in textures) if (texture != null) release(texture)
        textures.clear()
    }
}
