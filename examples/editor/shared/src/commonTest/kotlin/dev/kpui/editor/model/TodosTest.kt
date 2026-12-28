package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** What is still to be done in a file, by its comments. */
class TodosTest {
    private fun of(name: String, text: String) = Todos.of(name, text).map { "${it.line + 1}:${it.column + 1} ${it.preview}" }

    @Test
    fun aCommentSaysWhatIsToBeDone() {
        val text = "// TODO: tell why\nval a = 1 // FIXME later  \n/* TODO one */ val b = 2\n/**\n * Reads it.\n * TODO(anna) two of it: TODO\n */\nfun f() = Unit\n"
        assertEquals(listOf("1:4 TODO: tell why", "2:14 FIXME later", "3:4 TODO one", "6:4 TODO(anna) two of it: TODO"), of("A.kt", text))
        assertEquals(listOf("2:3 TODO x"), of("a.py", "a = 1\n# TODO x\n"))
        assertEquals(listOf("1:6 TODO x"), of("a.html", "<!-- TODO x -->\n<p>TODO y</p>\n"))
        assertEquals(listOf("2:4 TODO x"), of("A.cs", "\r\n// TODO x\r\n"))
    }

    @Test
    fun theSameLettersElsewhereSayNothing() {
        assertEquals(emptyList(), of("A.kt", "val s = \"TODO\"\nval TODO = 1\n// TODOS, myTODO, TODO_LIST and todo\n"))
        // Prose has no comments.
        assertEquals(emptyList(), of("a.txt", "TODO x\n"))
        // Kotlin's call throws until the code is there.
        assertEquals(listOf("1:11 TODO(\"later\")"), of("A.kt", "fun f() = TODO(\"later\")\n"))
        // One in a string does not hide the one behind it.
        assertEquals(listOf("1:19 TODO b"), of("A.kt", "f(\"TODO\") // xxx, TODO b\n"))
    }

    @Test
    fun aListEndsAtItsLimit() {
        assertEquals(2, Todos.of("A.kt", "// TODO\n".repeat(5), limit = 2).size)
        assertEquals(300, Todos.of("A.kt", "// TODO " + "x".repeat(900)).single().preview.length)
    }
}
