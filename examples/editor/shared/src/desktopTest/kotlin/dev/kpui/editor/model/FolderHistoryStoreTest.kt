package dev.kpui.editor.model

import kotlinx.coroutines.runBlocking
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test

class FolderHistoryStoreTest {
    @Test
    fun keepsTextsInAFolderOfTheUsersOwn() {
        val root = Files.createTempDirectory("kpui-history").toFile()
        try {
            val folder = root.resolve("state/history")
            runBlocking {
                checkHistoryStore(FolderHistoryStore(folder)) {
                    // Windows has no such permissions: there the folder is the user's as all in their home is.
                    if ("posix" !in FileSystems.getDefault().supportedFileAttributeViews()) return@checkHistoryStore null
                    val said = PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.toPath()))
                    if (said == "rwx------") "700" else said
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
