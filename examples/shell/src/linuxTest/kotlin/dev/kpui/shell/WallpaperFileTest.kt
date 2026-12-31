package dev.kpui.shell

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.posix.*
import kotlin.test.*

/** What is made of a wallpaper for a screen, by ImageMagick; nothing is tested where that is missing. */
@OptIn(ExperimentalForeignApi::class)
class WallpaperFileTest {
    private val folder = "/tmp/kpui-wallpaper-test-${getpid()}"

    @BeforeTest fun makeFolder() {
        dev.kpui.native.installNativeImageDecoder()
        makeDirectories(folder)
        setenv("XDG_CACHE_HOME", folder, 1)
    }

    @AfterTest fun removeFolder() {
        output("rm -r ${quote(folder)}")
        unsetenv("XDG_CACHE_HOME")
    }

    @Test fun anUprightScreenGetsOnlyWhatItShowsOfAWidePicture() = runBlocking {
        val file = "$folder/wide.png"
        // Red to the left and right, blue in the middle.
        if (output("magick -size 1600x800 xc:red -fill blue -draw 'rectangle 500,0 1100,800' ${quote(file)}") == null) return@runBlocking
        val pictures = Pictures()
        val wallpaper = pictures.wallpaper(file)!!
        val upright = wallpaper.load(500, 1000)!!
        assertEquals(500 to 1000, upright.width to upright.height)
        val pixels = upright.platformImage as ByteArray
        assertEquals(listOf(0, 0, 255), (0..2).map { pixels[it].toInt() and 0xFF }, "the middle of the picture, up to the edge")
        assertSame(upright, pictures.wallpaper(file)!!.load(500, 1000), "the lock screen has what the home screen shows")
        val lying = wallpaper.load(1000, 625)!!
        assertEquals(1250 to 625, lying.width to lying.height)
    }
}
