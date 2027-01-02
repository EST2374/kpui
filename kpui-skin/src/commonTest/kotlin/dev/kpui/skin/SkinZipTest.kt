package dev.kpui.skin

import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** ZIP files with skins: those that people make, and those that are made to do harm. */
class SkinZipTest {
    private val manifest = Zipped("manifest.json", "{}")

    // What zlib makes of "kpui " a thousand times, without a header.
    private val plain = "kpui ".repeat(1000).encodeToByteArray()
    private val packed = Base64.decode("7cQhEQAACASwKtTj3mDoTwrcJpbZrkiSJEmSJEn67AA=")

    private suspend fun refused(zip: ByteArray): String = assertFailsWith<SkinFileException> { SkinPackage.read(zip) }.message.orEmpty()

    @Test
    fun theManifestAndThePicturesAreReadAndNothingElse() = runTest {
        val skin = SkinPackage.read(
            zip(manifest, Zipped("assets/", ""), Zipped("assets/wood.png", "wood"), Zipped("assets/Key-2.JPG", plain, packed, method = 8), Zipped("LICENSE.txt", "free"), Zipped("assets/a b.png", "x"), comment = "made by hand"),
        )
        assertEquals("{}", skin.manifest)
        assertEquals(setOf("wood.png", "Key-2.JPG"), skin.files.keys)
        assertContentEquals(plain, skin.files["Key-2.JPG"])
        assertEquals(listOf("LICENSE.txt", "assets/a b.png"), skin.notes.map { it.path })
        assertTrue(skin.notes.none { it.isError })
        assertEquals("{}", SkinPackage.read(zip(Zipped("manifest.json", "\uFEFF{}"))).manifest)
    }

    @Test
    fun aFolderAroundItAllIsAsGood() = runTest {
        val skin = SkinPackage.read(
            zip(Zipped("Wood/", ""), Zipped("Wood/assets/wood.png", "wood"), Zipped("Wood/manifest.json", "{}"), Zipped("__MACOSX/Wood/._manifest.json", "mac"), Zipped("Wood/.DS_Store", "mac")),
        )
        assertEquals(setOf("wood.png"), skin.files.keys)
        assertTrue(skin.notes.isEmpty())
        assertEquals("there is no manifest.json in it", refused(zip(Zipped("a/b/manifest.json", "{}"))))
        assertEquals("there is no manifest.json in it", refused(zip()))
    }

    @Test
    fun aNameThatLeadsOutOfItIsRefused() = runTest {
        for (name in listOf("../assets/a.png", "assets/../../a.png", "/etc/a.png", "assets\\a.png", "C:a.png", "assets/a\u0000.png")) {
            assertTrue(refused(zip(manifest, Zipped(name, "x"))).startsWith("a name in it leads out of it"), name)
        }
    }

    @Test
    fun whatItSaysOfItselfHasToBeTrue() = runTest {
        fun picture(size: Long = 5000, packedSize: Long = packed.size.toLong(), checksum: Int = SkinZip.checksum(plain), name: String = "assets/a.png", flags: Int = 0, method: Int = 8, at: Long? = null, bytes: ByteArray = packed) =
            zip(manifest, Zipped("assets/a.png", plain, bytes, method, flags, size, packedSize, checksum, name, at))
        assertEquals(1, SkinPackage.read(picture()).files.size)
        // Says less than it is, as an archive does that wants to get past a limit, and more.
        assertTrue("larger than it says" in refused(picture(size = 4999)) || "not as large" in refused(picture(size = 4999)))
        refused(picture(size = 5001))
        assertEquals("\"assets/a.png\" is damaged", refused(picture(checksum = 1)))
        refused(picture(packedSize = packed.size - 3L))
        refused(picture(packedSize = packed.size + 3L))
        refused(picture(packedSize = 0xFFFFFFFFL))
        assertTrue("once it is unpacked" in refused(picture(size = 100L * 1024 * 1024)))
        assertTrue("not as large" in refused(picture(size = 0xFFFFFFFFL)))
        refused(picture(bytes = ByteArray(packed.size) { 0x55 }))
        refused(picture(bytes = ByteArray(0)))
        assertEquals("\"assets/a.png\" is not where the directory says", refused(picture(name = "assets/b.png")))
        assertEquals("\"assets/a.png\" is not where the directory says", refused(picture(at = 46)))
        refused(picture(at = 0xFFFFFFF0L))
        assertEquals("\"assets/a.png\" has a password", refused(picture(flags = 1)))
        assertEquals("\"assets/a.png\" is packed in a way that is not known here", refused(picture(method = 12)))
        assertTrue("not as large" in refused(picture(method = 0)))
    }

    @Test
    fun aBombIsRefusedBeforeItIsUnpacked() = runTest {
        // Many files that are the same bytes in the archive: each alone would be within the limits.
        val one = Zipped("assets/a0.png", plain, packed, method = 8)
        val start = zip(manifest).size - 22 - 46 - 13L
        val same = Array(20) { Zipped("assets/a$it.png", plain, if (it == 0) packed else ByteArray(0), method = 8, packedSize = packed.size.toLong(), nameBefore = if (it == 0) one.name else "assets/a$it.png", at = start) }
        val message = refused(zip(manifest, *same))
        assertTrue("lie over each other" in message || "not where" in message, message)
        assertEquals("two files in it lie over each other", refused(zip(manifest, Zipped("assets/a.png", plain, packed, method = 8, packedSize = packed.size + 30L), Zipped("assets/b.png", ByteArray(40)))))
        assertEquals("there are 30 pictures in it, 24 are allowed", refused(zip(manifest, *Array(30) { Zipped("assets/a$it.png", "x") })))
        assertEquals("there are 301 files in it, 200 are allowed", refused(zip(manifest, *Array(300) { Zipped("x$it", "") })))
        assertEquals("\"assets/a.png\" is there 2 times", refused(zip(manifest, Zipped("assets/a.png", "1"), Zipped("assets/a.png", "2"))))
        assertEquals("its manifest.json is longer than 65536 characters", refused(zip(Zipped("manifest.json", ByteArray(300_000)))))
        assertEquals("it is larger than 4 MB", refused(ByteArray(SkinPackage.MAX_BYTES + 1)))
    }

    @Test
    fun oneThatIsCutShortOrHasPartsElsewhereIsRefused() = runTest {
        val whole = zip(manifest, Zipped("assets/a.png", plain, packed, method = 8))
        for (length in 0 until whole.size) refused(whole.copyOf(length))
        refused(whole + 0)
        refused(ByteArray(10) + whole)
        refused(zip(manifest, count = 2))
        refused(zip(manifest, count = 0))
        refused(zip(manifest, disk = 1))
    }

    @Test
    fun noBytesMakeItThrowAnythingElse() = runTest {
        val whole = zip(manifest, Zipped("assets/a.png", plain, packed, method = 8), Zipped("assets/b.png", "x"))
        val random = Random(7)
        repeat(3000) {
            val bytes = whole.copyOf()
            repeat(random.nextInt(1, 4)) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            try {
                SkinPackage.read(bytes)
            } catch (e: SkinFileException) {
                // What it is for.
            }
        }
    }

    @Test
    fun aZipFileIsToldFromAManifest() {
        assertTrue(SkinPackage.isZip(zip(manifest)))
        assertFalse(SkinPackage.isZip("{}".encodeToByteArray()))
        assertFalse(SkinPackage.isZip("PK, the initials".encodeToByteArray()))
    }

    @Test
    fun theSizeOfAPictureIsReadFromItsFirstBytes() {
        fun bytes(hex: String) = hex.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals(300 to 20, sizeOfPicture(bytes("89504E470D0A1A0A 0000000D 49484452 0000012C 00000014 08060000")))
        assertEquals(300 to 20, sizeOfPicture(bytes("FFD8 FFE0 0004 0000 FFC4 0003 00 FFFF C0 0011 08 0014 012C 03")))
        assertEquals(300 to 20, sizeOfPicture(bytes("52494646 00000000 57454250 56503820 0A000000 000000 9D012A 2C01 1400")))
        assertEquals(300 to 20, sizeOfPicture(bytes("52494646 00000000 57454250 5650384C 05000000 2F 2BC10400")))
        // In the extended form, where the picture inside has to be of the same size.
        val extended = "52494646 00000000 57454250 56503858 0A000000 00 000000 2B0100 130000 5650384C 05000000 2F 2BC10400"
        assertEquals(300 to 20, sizeOfPicture(bytes(extended)))
        assertEquals(null, sizeOfPicture(bytes(extended.replace("2B0100", "2C0100"))))
        assertEquals(null, sizeOfPicture(bytes(extended.replace("0A000000 00", "0A000000 02"))), "one that moves")
        for (other in listOf("", "89504E470D0A1A0A", "FFD8FF", "FFD8FFDA0002", "47494638396101000100", "52494646 00000000 57454250", "89504E470D0A1A0A 0000000D 49484452 80000000 00000014")) {
            assertEquals(null, sizeOfPicture(bytes(other)), other)
        }
    }
}
