package dev.kpui.editor.desktop

import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

/**
 * The file that keeps this machine's token for `--serve`. Whoever reads it can open, change and
 * run what the served project holds, so no other user of the machine may read it at any time:
 * not for the moment between writing it and closing it to them either.
 */
internal object TokenFile {
    private val OWNER_ONLY = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
    private val FOLDER_OWNER_ONLY = OWNER_ONLY + PosixFilePermission.OWNER_EXECUTE

    // Windows has no such permissions; a file in the user's folder is the user's there.
    private val posix = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

    /**
     * The token in [file], which is closed to other users first if it was open to them; without
     * a usable one there, a new token from [make], kept in [file].
     */
    fun read(file: File, make: () -> String): String {
        val path = file.toPath()
        if (Files.isRegularFile(path)) {
            // One written by an older version in its open moment, or put back by a backup.
            if (posix && Files.getPosixFilePermissions(path) != OWNER_ONLY) Files.setPosixFilePermissions(path, OWNER_ONLY)
            file.readText().trim().takeIf { it.length >= MIN_LENGTH }?.let { return it }
        }
        val token = make()
        write(path, token)
        return token
    }

    /** Puts a new token from [make] in the place of the one in [file], whose holders are then refused, and returns it. */
    fun renew(file: File, make: () -> String): String = make().also { write(file.toPath(), it) }

    // Written beside the file under a name of its own, closed from its first byte, and moved
    // over it whole: nobody else reads it, or half of it, on the way.
    private fun write(path: Path, token: String) {
        val folder = path.toAbsolutePath().parent
        if (!Files.isDirectory(folder)) {
            if (posix) Files.createDirectories(folder, PosixFilePermissions.asFileAttribute(FOLDER_OWNER_ONLY)) else Files.createDirectories(folder)
        }
        val fresh = if (posix) {
            Files.createTempFile(folder, "token", ".new", PosixFilePermissions.asFileAttribute(OWNER_ONLY))
        } else {
            Files.createTempFile(folder, "token", ".new")
        }
        try {
            Files.writeString(fresh, token + "\n")
            Files.move(fresh, path, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(fresh)
        }
    }

    /** A shorter text in the file is no token: a file that was emptied or cut off. */
    const val MIN_LENGTH = 16
}
