package dev.kpui.editor.desktop

import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The file with the token of `--serve`: only its owner reads it, from its first byte on. */
class TokenFileTest {
    private val home: File = Files.createTempDirectory("kpui-editor-token").toFile()
    private val file = File(home, "config/kpui-editor/token")
    private val posix = "posix" in FileSystems.getDefault().supportedFileAttributeViews()
    private val ownerOnly = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
    private var made = 0

    @AfterTest
    fun clean() {
        home.deleteRecursively()
    }

    private fun read(): String = TokenFile.read(file) { "token-number-${++made}-of-this-machine" }

    @Test
    fun theTokenIsMadeOnceAndStaysTheSame() {
        val first = read()
        assertEquals("token-number-1-of-this-machine", first)
        assertEquals(first + "\n", file.readText())
        assertEquals(first, read())
        assertEquals(1, made)
        assertEquals(listOf("token"), file.parentFile.list().orEmpty().toList(), "nothing is left beside it")
    }

    @Test
    fun aNewTokenTakesThePlaceOfTheOldOne() {
        val make = { "token-number-${++made}-of-this-machine" }
        val old = read()
        val new = TokenFile.renew(file, make)
        assertEquals("token-number-2-of-this-machine", new)
        assertTrue(old != new)
        assertEquals(new, read(), "the next start has the new one")
        assertEquals(listOf("token"), file.parentFile.list().orEmpty().toList(), "the old one is nowhere beside it")
        if (posix) assertEquals(ownerOnly, Files.getPosixFilePermissions(file.toPath()))
        // Also where none was made yet.
        file.parentFile.deleteRecursively()
        assertEquals("token-number-3-of-this-machine", TokenFile.renew(file, make))
        assertEquals("token-number-3-of-this-machine", read())
    }

    @Test
    fun onlyItsOwnerReadsTheFileAndItsFolder() {
        if (!posix) return
        read()
        assertEquals(ownerOnly, Files.getPosixFilePermissions(file.toPath()))
        assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(file.parentFile.toPath()))
    }

    // Written by a version that closed the file only after writing it, or put back by a backup.
    @Test
    fun aFileThatOthersCouldReadIsClosedToThem() {
        if (!posix) return
        file.parentFile.mkdirs()
        file.writeText("a-token-from-an-older-version\n")
        Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-r--r--"))
        assertEquals("a-token-from-an-older-version", read())
        assertEquals(ownerOnly, Files.getPosixFilePermissions(file.toPath()))
        assertEquals(0, made, "the phone's token still fits")
    }

    @Test
    fun aFileWithoutATokenGetsANewOne() {
        file.parentFile.mkdirs()
        for (broken in listOf("", "short\n")) {
            file.writeText(broken)
            if (posix) Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-rw-rw-"))
            val token = read()
            assertTrue(token.length >= TokenFile.MIN_LENGTH)
            assertEquals(token + "\n", file.readText())
            if (posix) assertEquals(ownerOnly, Files.getPosixFilePermissions(file.toPath()))
        }
        assertEquals(2, made)
    }
}
