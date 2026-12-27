package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.OpenPlace
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.MediaSource
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.web.BrowserWindow

/**
 * The photos app in a page: with made-up pictures at first, and with those in a folder of the
 * user's own once one is opened from the menu at the top ([OwnFolders]).
 */
internal class PhotosPage(
    private val asker: PlatformAsker,
    private val folders: DiskFolders = diskFolders(),
    /** The window the videos show in. */
    private val window: () -> BrowserWindow? = { null },
) : View() {
    private val own = OwnFolders("photos", folders) { change(theirs(it)) }

    private var shown: GalleryView by state(madeUp())

    /** The app's model on the photos that show now. */
    val model: GalleryModel get() = shown.model

    /** Looks for new photos, and opens the last folder if the browser lets the page have it without a question. */
    fun resume() {
        model.resume()
        model.startVideo()
        own.openLast()
    }

    /** Another app is in front: a video stops where it is. */
    fun pause() = model.stopVideo()

    override fun render(): Element = div { sizeFull(); child(shown) }

    private fun madeUp(): GalleryView {
        val media = SampleMedia(now(), picture = ::landscape, toImage = ::imageOf, pixelSide = 800)
        return on(object : MediaSource by media {
            override val others: List<OpenPlace> get() = listOfNotNull(own.before, own.picking("Open a folder"))
        }, "photos")
    }

    private fun theirs(folder: OwnFolder): GalleryView {
        // The albums made of a folder's photos and the favourites among them belong to that folder.
        val name = "photos-" + folder.name.encodeToByteArray().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.take(MOST_NAME)
        return on(FolderMedia(FolderSource(folder.handle, folder.readOnly, folders), Kpui.settings(name), window) {
            listOf(own.picking("Open another folder"), OpenPlace("Made-up photos", "To look around") { change(madeUp()) })
        }, name)
    }

    private fun on(source: MediaSource, settings: String) = GalleryView(GalleryModel(asker, source, BrowserDates, settings = Kpui.settings(settings)))

    private fun change(to: GalleryView) {
        val before = shown
        shown = to
        to.model.resume()
        before.model.release()
    }

    private companion object {
        const val MOST_NAME = 200
    }
}
