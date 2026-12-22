package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** IntelliJ's Go to Class and Go to Symbol without a language server (E5). */
class SymbolSearchTest {
    private val fs = MemoryFs(
        "/p/build.gradle.kts" to "val version = \"1\"\n",
        "/p/src/Keyboard.kt" to """
            package demo

            class KeyboardModel(val rows: Int) {
                var shift = false
                fun down(pointer: Int) { val local = 1 }
                companion object { const val GAP = 6f }
            }

            interface KeyTarget { fun commit(text: String) }

            enum class KeyKind { Char, Space }

            object Keys { val all = listOf<String>() }

            fun keyboardThemes() = 1
        """.trimIndent(),
        "/p/src/Map.kt" to "class MapCamera {\n    fun move(by: Int) {}\n}\nfun mapOfKeys() = 0\n",
        "/p/src/Service.cs" to "namespace Demo {\n    public class KeyService {\n        public void Move(int by) {}\n    }\n}\n",
        "/p/docs/notes.md" to "# class KeyboardModel\n",
        "/p/build/generated/Gen.kt" to "class GeneratedKeys\n",
    )

    private suspend fun symbols(): List<ProjectSymbol> {
        val index = FileIndex(fs, "/p").apply { scan() }
        return ProjectSymbols.scan(index.files) { Rope.of(fs.read(it)) }
    }

    private fun List<SymbolMatch>.names() = map { it.symbol.name }

    @Test
    fun theProjectsDeclarationsAreReadWithTheClassTheyAreIn() = runTest {
        val all = symbols()
        val model = all.single { it.name == "KeyboardModel" }
        assertEquals(SymbolKind.Class, model.kind)
        assertEquals("src/Keyboard.kt", model.file.relative)
        assertNull(model.container)
        assertEquals("class ".length + fs.read("/p/src/Keyboard.kt").indexOf("class KeyboardModel"), model.offset, "where the name is")
        assertEquals("KeyboardModel", all.single { it.name == "down" }.container)
        assertEquals(SymbolKind.Interface, all.single { it.name == "KeyTarget" }.kind)
        assertEquals("KeyTarget", all.single { it.name == "commit" }.container)
        assertEquals(SymbolKind.Enum, all.single { it.name == "KeyKind" }.kind)
        assertEquals(SymbolKind.Object, all.single { it.name == "Keys" }.kind)
        assertTrue(all.none { it.name == "local" }, "what a function declares inside is left out")
        assertTrue(all.none { it.name == "GeneratedKeys" }, "build output is not part of the project")
        assertTrue(all.none { it.file.relative == "docs/notes.md" }, "nor is text that is not code")
        // C#: the class in its namespace, the method in its class; the namespace is no entry.
        assertEquals("Demo", all.single { it.name == "KeyService" }.container)
        assertEquals("KeyService", all.single { it.name == "Move" }.container)
        assertTrue(all.none { it.kind == SymbolKind.Namespace })
    }

    @Test
    fun goToClassFindsClassesByTheirCapitals() = runTest {
        val all = symbols()
        assertEquals(listOf("KeyboardModel"), ProjectSymbols.find("KM", all, classes = true).names())
        assertEquals("KeyKind", ProjectSymbols.find("KeyK", all, classes = true).names().first())
        val keys = ProjectSymbols.find("key", all, classes = true).names()
        assertEquals("Keys", keys.first(), "the shortest name that fits first")
        assertEquals(setOf("Keys", "KeyKind", "KeyTarget", "KeyService", "KeyboardModel"), keys.toSet())
        assertTrue(ProjectSymbols.find("down", all, classes = true).isEmpty(), "a function is no class")
        assertTrue(ProjectSymbols.find("", all).isEmpty(), "nothing typed, nothing listed")
        assertTrue(ProjectSymbols.find("  ", all).isEmpty())
    }

    @Test
    fun goToSymbolFindsEveryDeclarationAndLooksInsideAClass() = runTest {
        val all = symbols()
        val move = ProjectSymbols.find("move", all)
        assertEquals(listOf("move", "Move"), move.names().sorted().reversed(), "both, whatever the case typed")
        assertEquals("move", ProjectSymbols.find("move", all).first().symbol.name, "as it was typed first")
        assertEquals("Move", ProjectSymbols.find("Move", all).first().symbol.name, "a capital typed asks for one")
        assertEquals(listOf("MapCamera"), ProjectSymbols.find("MapCamera.move", all).map { it.symbol.container })
        assertEquals(listOf("Move"), ProjectSymbols.find("KS.move", all).names(), "the class by its capitals too")
        assertEquals("keyboardThemes", ProjectSymbols.find("kthemes", all).names().first())
        val exact = ProjectSymbols.find("shift", all).first()
        assertEquals("shift", exact.symbol.name)
        assertEquals(listOf(0, 1, 2, 3, 4), exact.positions.toList(), "the letters that matched, to mark them")
        assertEquals(2, ProjectSymbols.find("k", all, limit = 2).size)
    }

    @Test
    fun aFileThatCannotBeReadOrIsHugeIsLeftOut() = runTest {
        val index = FileIndex(fs, "/p").apply { scan() }
        val big = "val x = 1\n".repeat(ProjectSymbols.MAX_FILE_CHARS / 10 + 1)
        val read = ProjectSymbols.scan(index.files) { path ->
            when {
                path.endsWith("Map.kt") -> error("gone")
                path.endsWith("Service.cs") -> Rope.of(big)
                path.endsWith("Keyboard.kt") -> null
                else -> Rope.of(fs.read(path))
            }
        }
        assertEquals(listOf("version"), read.map { it.name })
    }
}
