package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileSearchTest {
    private val fs = MemoryFs(
        "/p/build.gradle.kts" to "",
        "/p/src/main/App.kt" to "",
        "/p/src/main/AppState.kt" to "",
        "/p/src/main/Util.kt" to "",
        "/p/src/test/AppTest.kt" to "",
        "/p/docs/applying.md" to "",
        "/p/build/generated/App.kt" to "",
        "/p/.git/config" to "",
    )

    private suspend fun index() = FileIndex(fs, "/p").apply { scan() }

    private fun List<FileMatch>.names() = map { it.file.relative }

    @Test
    fun theIndexLeavesOutBuildOutputAndVersionControl() = runTest {
        val files = index().files.map { it.relative }.sorted()
        assertEquals(listOf("build.gradle.kts", "docs/applying.md", "src/main/App.kt", "src/main/AppState.kt", "src/main/Util.kt", "src/test/AppTest.kt"), files)
    }

    @Test
    fun theIndexLeavesOutWhatOtherLanguagesBuild() = runTest {
        val files = MemoryFs(
            "/p/Cargo.toml" to "", "/p/target/debug/made.rs" to "", "/p/src/target/aim.rs" to "",
            "/p/tools/.venv/lib/site.py" to "", "/p/tools/__pycache__/run.pyc" to "", "/p/tools/run.py" to "",
        )
        assertEquals(listOf("Cargo.toml", "src/target/aim.rs", "tools/run.py"), FileIndex(files, "/p").apply { scan() }.files.map { it.relative }.sorted())
    }

    @Test
    fun theIndexKnowsTheFoldersToo() = runTest {
        val index = index()
        assertEquals(listOf("docs", "src", "src/main", "src/test"), index.folders.map { it.relative }.sorted())
        assertEquals("/p/src/main", index.folders.first { it.name == "main" }.path)
    }

    @Test
    fun aNameBeatsAPathAndWordStartsBeatLettersInside() = runTest {
        val files = index().files
        assertEquals("src/main/App.kt", FileSearch.find("app", files).names().first(), "the shortest name that starts with it")
        assertEquals("src/test/AppTest.kt", FileSearch.find("AT", files).names().first(), "capitals of the words")
        assertEquals("src/main/AppState.kt", FileSearch.find("appst", files).names().first())
        assertTrue("docs/applying.md" in FileSearch.find("app", files).names())
    }

    @Test
    fun aSlashAsksForFolders() = runTest {
        val files = index().files
        assertEquals(listOf("src/test/AppTest.kt"), FileSearch.find("test/app", files).names())
    }

    @Test
    fun positionsMarkTheMatchedCharacters() = runTest {
        val file = index().files.first { it.relative == "src/test/AppTest.kt" }
        val match = FileSearch.match("AT", file)!!
        assertEquals("AT", match.positions.map { file.relative[it] }.joinToString(""))
        assertNull(FileSearch.match("xyz", file))
    }

    @Test
    fun anEmptyQueryListsFilesByPath() = runTest {
        assertEquals("build.gradle.kts", FileSearch.find("", index().files, limit = 2).names().first())
    }
}
