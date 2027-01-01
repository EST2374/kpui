package dev.kpui.editor.model

import kotlinx.coroutines.runBlocking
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
                    val said = PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.toPath()))
                    if (said == "rwx------") "700" else said
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
