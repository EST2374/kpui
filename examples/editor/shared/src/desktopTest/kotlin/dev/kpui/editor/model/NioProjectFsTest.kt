package dev.kpui.editor.model

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.io.path.createDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class NioProjectFsTest {
    @Test
    fun listsFoldersFirstAndReadsWhatItWrote() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor")
        root.resolve("b.kt").writeText("val b = 2")
        root.resolve("A.kt").writeText("val a = 1")
        root.resolve("src").createDirectory()

        val entries = NioProjectFs.list(root.toString())
        assertEquals(listOf("src", "A.kt", "b.kt"), entries.map { it.name })
        assertEquals(listOf(true, false, false), entries.map { it.isDirectory })

        val file = entries.single { it.name == "b.kt" }.path
        assertEquals("val b = 2", NioProjectFs.read(file))
        NioProjectFs.write(file, "val b = 3\nüber")
        assertEquals("val b = 3\nüber", NioProjectFs.read(file))
        root.toFile().deleteRecursively()
        Unit
    }
}
