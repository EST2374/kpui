package dev.kpui.examples.isle.web

import dev.kpui.SettingsStore
import dev.kpui.examples.apps.gallery.PhotoHead
import dev.kpui.examples.apps.gallery.Pixels
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import java.util.TimeZone
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The photos app's pictures in a folder the browser gives: here one of its own, as for [FolderSourceTest]. */
class FolderMediaTest {
    private lateinit var files: FolderSource
    private val settings = SettingsStore.inMemory()

    private suspend fun media(name: String = "photos-test", readOnly: Boolean = false): FolderMedia {
        files = FolderSource(emptyFolder(name).await<JsAny>(), readOnly)
        return FolderMedia(files, settings)
    }

    /** A picture of [width] × [height], red on the left and blue on the right, taken at [clock] on the camera's own. */
    private suspend fun photo(path: String, clock: Long?, width: Int = 40, height: Int = 20) {
        val plain = jpegOf(Pixels(width, height, IntArray(width * height) { if (it % width < width / 2) RED else BLUE })).await<JsAny>()
        val blob = if (clock == null) plain else jpegWith(plain, PhotoHead.exifFor(null, clock, width, height))
        val folder = path.substringBeforeLast('/', "")
        if (folder.isNotEmpty()) files.run { runCatching { makeFolder(folder.substringBeforeLast('/', ""), folder.substringAfterLast('/')) } }
        assertEquals(path, files.add(folder, path.substringAfterLast('/'), blob))
    }

    private suspend fun FolderMedia.all() = media().items

    @Test
    fun photosAreThereByWhenTheyWereTaken() = runTest {
        val media = media()
        photo("old.jpg", NOON)
        photo("Camera/new.jpg", NOON + DAY, 30, 60)
        photo("Camera/.thumbnails/t.jpg", NOON)
        photo("without.jpg", null)
        files.add("", "notes.txt", textBlob("no picture"))
        val items = media.all()
        assertEquals(listOf("without.jpg", "new.jpg", "old.jpg"), items.map { it.name }, "what does not say when goes by its file")
        val new = items[1]
        assertEquals("Camera", new.bucket)
        assertEquals("photos-test", items[2].bucket)
        assertEquals(30 to 60, new.width to new.height)
        val zone = TimeZone.getDefault()
        assertEquals(NOON + DAY, new.taken + zone.getOffset(new.taken), "noon where the browser is")
        assertEquals(items, media.all(), "the same ones with the same ids when read again")
    }

    @Test
    fun whatThePhotosAppChangesIsInTheFolder() = runTest {
        val media = media()
        photo("a.jpg", NOON)
        photo("b.jpg", NOON + DAY)
        var told = 0
        media.observe { told++ }
        val (b, a) = media.all()
        assertTrue(media.favorite(listOf(a), true))
        assertEquals(listOf(false, true), media.all().map { it.favorite })
        assertTrue(FolderMedia(files, settings).all().last().favorite, "also at the next visit")

        // An Undo knows the photo as it was in the grid, not as the trash has it.
        assertTrue(media.trash(listOf(a)))
        assertTrue(media.restore(listOf(a)))
        assertEquals(listOf("b.jpg", "a.jpg"), media.all().map { it.name })
        assertEquals(emptyList(), media.trashed())

        assertTrue(media.trash(listOf(a)))
        assertEquals(listOf(b), media.all())
        val thrown = media.trashed().single()
        assertEquals("a.jpg" to a.taken, thrown.name to thrown.taken)
        assertTrue(thrown.expires > now() + 29 * DAY)
        assertNotNull(media.thumbnail(thrown).load(20, 20))
        assertTrue(media.restore(listOf(thrown)))
        assertTrue(media.all().last().favorite, "back as it was")
        assertEquals(emptyList(), media.trashed())

        media.trash(listOf(a, b))
        assertTrue(media.delete(media.trashed()))
        assertEquals(emptyList(), files.trashed())
        assertEquals(7, told)
    }

    @Test
    fun aCopyLiesBesideThePhotoAndIsAsOld() = runTest {
        val media = media()
        photo("Trip/a.jpg", NOON, 80, 40)
        val a = media.all().single()
        val pixels = assertNotNull(media.pixels(a, 40))
        assertEquals(40 to 20, pixels.width to pixels.height)
        fun near(wanted: Int, at: Int) = listOf(0, 8, 16).all { kotlin.math.abs((wanted shr it and 0xff) - (at shr it and 0xff)) < 12 }
        assertTrue(near(RED, pixels[2, 10]) && near(BLUE, pixels[37, 10]), "the colours are in their places")
        val id = assertNotNull(media.saveCopy(a, Pixels(20, 40, IntArray(800) { BLUE })))
        val copy = media.all().single { it.id == id }
        assertEquals(listOf("a-edited.jpg", "Trip", 20, 40, a.taken), listOf(copy.name, copy.bucket, copy.width, copy.height, copy.taken))
        val drawn = assertNotNull(media.thumbnail(copy).load(20, 40))
        assertEquals(20 to 40, drawn.width to drawn.height)
        assertNotNull(media.saveCopy(a, pixels))
        assertEquals(3, media.all().size, "a second copy does not take the first one's place")
    }

    @Test
    fun aFolderToBeReadOffersNoChange() = runTest {
        val media = media(readOnly = true)
        assertTrue(media.canChange)
        assertFalse(media.canTrash)
        assertFalse(media.canEdit)
        assertEquals(emptyList(), media.trashed())
    }

    @Test
    fun aBrokenPictureIsNone() = runTest {
        val media = media()
        files.add("", "broken.jpg", textBlob("no picture"))
        files.add("", "broken.mp4", textBlob("no video"))
        for (item in media.all()) assertNull(media.thumbnail(item).load(20, 20), item.name)
        assertNull(media.pixels(media.all().first { !it.video }, 40))
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L

        // 6 December 2025, 12:00 on the camera's clock.
        const val NOON = 1_765_022_400_000L
        const val RED = 0xFFE01010.toInt()
        const val BLUE = 0xFF1010E0.toInt()
    }
}

private fun textBlob(text: String): JsAny = js("new Blob([text])")
