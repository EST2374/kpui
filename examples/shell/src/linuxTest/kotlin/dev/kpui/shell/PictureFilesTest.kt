package dev.kpui.shell

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.native.Pixels
import dev.kpui.native.installNativeImageDecoder
import dev.kpui.native.writePng
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.posix.*
import kotlin.test.*

/** What is read of the pictures other programs name, and what of them stays on the disk. The converters are scripts of the test's own. */
@OptIn(ExperimentalForeignApi::class)
class PictureFilesTest {
    private val folder = "/tmp/kpui-pictures-test-${getpid()}"
    private val cache = "$folder/cache/kpui-shell"
    private val passing = "$folder/run/kpui-shell-pictures"
    private val before = listOf("XDG_CACHE_HOME", "XDG_RUNTIME_DIR", "PATH").associateWith { getenv(it)?.toKString() }

    @BeforeTest fun makeFolder() {
        installNativeImageDecoder()
        for (name in listOf("cache", "run", "bin")) makeDirectories("$folder/$name")
        setenv("XDG_CACHE_HOME", "$folder/cache", 1)
        setenv("XDG_RUNTIME_DIR", "$folder/run", 1)
        setenv("PATH", "$folder/bin:${before["PATH"]}", 1)
        picture("$folder/small.png", 36)
        // What ImageMagick would make, whatever it is asked for: the last word names the file.
        program("magick", "for last; do :; done; echo \"\${last#png32:}\" >> $folder/made; cp $folder/small.png \"\${last#png32:}\"")
    }

    @AfterTest fun removeFolder() {
        for ((name, value) in before) if (value == null) unsetenv(name) else setenv(name, value, 1)
        output("rm -r ${quote(folder)}")
    }

    private fun picture(path: String, side: Int) = assertTrue(writePng(path, Pixels(side, side, IntArray(side * side) { 0xFF3060C0.toInt() })))

    private fun program(name: String, script: String) {
        writeText("$folder/bin/$name", "#!/bin/sh\n$script\n")
        chmod("$folder/bin/$name", 0x1C0u)
    }

    /** What [request] gives within ten seconds: one that never comes back fails the test instead of holding it up. */
    private fun load(request: ImageRequest?): Image? = runBlocking {
        val loading = CoroutineScope(Job()).async { assertNotNull(request).load(36, 36) }
        withTimeout(10_000) { loading.await() }
    }

    @Test fun onlyAnIconsSmallerCopyStaysOnTheDisk() {
        picture("$folder/photo.png", 400)
        val pictures = Pictures()
        for (kind in listOf(PictureKind.Passing, PictureKind.Cover)) {
            assertEquals(36, load(pictures.request("$folder/photo.png", kind))?.width, "$kind")
            assertEquals(emptyList(), listFiles(cache), "$kind")
            assertEquals(emptyList(), listFiles(passing), "$kind")
        }
        val made = readText("$folder/made").orEmpty().lines().filter { it.isNotEmpty() }
        assertEquals(2, made.size)
        for (file in made) assertTrue(file.startsWith("$passing/"), "not on the disk even while it is read: $file")
        assertEquals(36, load(pictures.request("$folder/photo.png", PictureKind.Kept))?.width)
        assertEquals(1, listFiles(cache).size)
        assertTrue(exists("$folder/photo.png"), "the picture itself is nobody's to remove")
    }

    @Test fun onlyACoverIsFetched() {
        program("curl", "echo asked >> $folder/asked; while [ \"$1\" != -o ]; do shift; done; cp $folder/small.png \"$2\"")
        val pictures = Pictures()
        val address = "https://example.org/a.png"
        assertNull(pictures.request(address, PictureKind.Passing))
        assertNull(pictures.request(address, PictureKind.Kept))
        assertNull(pictures.request("http://example.org/a.png", PictureKind.Cover))
        assertFalse(exists("$folder/asked"))
        repeat(2) { assertEquals(36, load(pictures.request(address, PictureKind.Cover))?.width) }
        assertEquals("asked\n", readText("$folder/asked"), "it is fetched once")
        assertEquals(emptyList(), listFiles(cache))
    }

    @Test fun whatIsNoOrdinaryFileOrTooLargeIsNoPicture() {
        val pictures = Pictures()
        val pipe = "$folder/pipe"
        assertEquals(0, mkfifo(pipe, 0x180u))
        try {
            assertNull(load(pictures.request(pipe, PictureKind.Passing)))
        } finally {
            // Lets go of whoever still waits for a writer.
            close(open(pipe, O_WRONLY or O_NONBLOCK))
        }
        assertNull(load(pictures.request(folder, PictureKind.Passing)))
        writeText("$folder/empty.png", "")
        assertNull(load(pictures.request("$folder/empty.png", PictureKind.Passing)))
        // A small picture with nothing but zeros after it, which take no room on the disk.
        val large = "$folder/large.png"
        picture(large, 36)
        assertEquals(36, load(pictures.request(large, PictureKind.Passing))?.width)
        assertEquals(0, truncate(large, 50_000_001))
        assertNull(load(pictures.request(large, PictureKind.Passing)))
    }

    @Test fun aConverterThatDoesNotEndIsEnded() {
        program("magick", "exec sleep 60")
        picture("$folder/photo.png", 400)
        assertNull(load(Pictures(seconds = 1).request("$folder/photo.png", PictureKind.Passing)))
        assertEquals(emptyList(), listFiles(passing))
    }

    @Test fun aDamagedPictureIsMissing() {
        val file = "$folder/damaged.png"
        val whole = readBytes("$folder/small.png")!!
        val fd = open(file, O_WRONLY or O_CREAT, 0x180)
        whole.usePinned { write(fd, it.addressOf(0), 40u) }
        close(fd)
        assertNull(load(Pictures().request(file, PictureKind.Passing)))
    }

    @Test fun whatWasNotUsedForAMonthGoes() {
        fun old(path: String, days: Int) {
            writeText(path, "x")
            memScoped {
                val times = allocArray<timeval>(2)
                for (i in 0..1) times[i].tv_sec = time(null) - days * 24 * 3600L
                utimes(path, times)
            }
        }
        val pictures = Pictures()
        old("$cache/made-a.png", 31)
        old("$cache/made-b.png", 29)
        // From before the kinds were kept apart: it may be of anything.
        old("$cache/1234.png", 1)
        old("$cache/web-1234", 1)
        old("$passing/web-1", 1)
        writeText("$passing/web-2", "x")
        pictures.tidy()
        assertEquals(listOf("made-b.png"), listFiles(cache))
        assertEquals(listOf("web-2"), listFiles(passing))
    }
}
