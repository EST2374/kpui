package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.MemoryFs
import dev.kpui.editor.model.Rope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What extends what in a project, by its files alone. */
class ProjectTypesTest {
    private suspend fun types(vararg files: Pair<String, String>): ProjectTypes {
        val fs = MemoryFs(*files)
        val index = FileIndex(fs, "/work/tea")
        index.scan()
        return ProjectTypes({ "file://$it" }) { ProjectTypes.Sources(index.files) { path -> if (path.endsWith("Gone.kt")) error("gone") else Rope.of(fs.read(path)) } }
    }

    private suspend fun ProjectTypes.around(name: String, path: String, side: HierarchySide): List<String> =
        around(named(name, path)!!, side).map { "${it.item.name} ${it.item.location.uri.substringAfterLast('/')}:${it.item.location.range.start.line + 1}" }

    @Test
    fun aRustTypeExtendsWhatItsImplsSayWhereverTheyAre() = runTest {
        val types = types(
            "/work/tea/src/cup.rs" to "pub struct Cup;\n",
            "/work/tea/src/brew.rs" to "use std::fmt::Display;\npub trait Brew {}\nimpl Brew for Cup {}\nimpl Display for Cup {}\n",
        )
        assertEquals(listOf("Brew brew.rs:2", "Display brew.rs:4"), types.around("Cup", "/work/tea/src/cup.rs", HierarchySide.Supertypes))
        assertEquals(listOf("Cup brew.rs:3"), types.around("Brew", "/work/tea/src/cup.rs", HierarchySide.Subtypes), "where it is implemented")
        // No declaration: an `impl` alone does not make a type of the project.
        assertNull(types.named("Display", "/work/tea/src/cup.rs"))
    }

    @Test
    fun oneNameTwiceIsTheOneOfTheFileThatAsks() = runTest {
        val types = types(
            "/work/tea/A.kt" to "class Cup : Mug()\nopen class Mug\n",
            "/work/tea/B.kt" to "class Cup : Bowl()\nopen class Mug\n",
            "/work/tea/Gone.kt" to "class Mug\n",
            "/work/tea/cup.py" to "class Pot(Mug): pass\n",
        )
        assertEquals("file:///work/tea/A.kt", types.named("Cup", "/work/tea/A.kt")!!.location.uri)
        assertEquals(listOf("Bowl B.kt:1"), types.around("Cup", "/work/tea/B.kt", HierarchySide.Supertypes), "not what the other Cup extends")
        assertEquals(listOf("Mug A.kt:2"), types.around("Cup", "/work/tea/A.kt", HierarchySide.Supertypes))
        assertEquals(listOf("Cup A.kt:1"), types.around("Mug", "/work/tea/B.kt", HierarchySide.Subtypes))
        assertNull(types.named("Cup", "/work/tea/cup.py"), "another language's")
        assertNull(types.named("Cup", "/work/tea/notes.txt"))
    }
}
