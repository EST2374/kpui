package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class QuickDocTest {
    private fun doc(text: String, name: String): String = QuickDoc.of(Rope.of(text), text.indexOf(name))

    @Test
    fun aKDocCommentAndTheLineOfTheDeclaration() {
        val text = """
            package demo

            /**
             * Moves the camera [by] steps.
             *
             * Negative steps go back.
             */
            @Suppress("unused")
            fun move(by: Int) {
                position += by
            }
        """.trimIndent()
        assertEquals("fun move(by: Int)\n\nMoves the camera [by] steps.\n\nNegative steps go back.", doc(text, "move"))
    }

    @Test
    fun aSignatureOverSeveralLinesAndAOneLineComment() {
        val text = """
            /** The keys of a keyboard. */
            class KeyboardModel(
                val rows: Int,
                val columns: Int,
            ) : Model() {
            }
        """.trimIndent()
        assertEquals("class KeyboardModel( val rows: Int, val columns: Int, ) : Model()\n\nThe keys of a keyboard.", doc(text, "KeyboardModel"))
    }

    @Test
    fun lineCommentsAndCSharpsXmlTags() {
        val text = """
            // Twice the number,
            // as the name says.
            fun twice(x: Int) = 2 * x

            /// <summary>
            /// Adds <paramref name="a"/> to the total.
            /// </summary>
            [Obsolete]
            public void Add(int a) { }

            val plain = 1
        """.trimIndent()
        assertEquals("fun twice(x: Int) = 2 * x\n\nTwice the number,\nas the name says.", doc(text, "twice"))
        assertEquals("public void Add(int a)\n\nAdds  to the total.", doc(text, "Add(int"))
        assertEquals("fn first(of: Vec<T>) -> T\n\nThe first of a `Vec<T>`.", doc("/// The first of a `Vec<T>`.\n#[inline]\nfn first(of: Vec<T>) -> T {\n}", "first(of"))
        assertEquals("val plain = 1", doc(text, "plain"), "a declaration without a comment is its line alone")
    }

    @Test
    fun pythonSaysItInside() {
        val text = """
            # How many.
            LIMIT = 3
            class Cup(Base):  # why
                '''
                Holds tea.

                    A lot.
                '''
                # Fills it.
                @cached
                def fill(
                    self, n: int,
                ) -> str:
                    pass
                def drink(self): return 1
                def drop(self):
                    r'''Lets it fall.'''
        """.trimIndent()
        fun doc(name: String) = QuickDoc.of(Rope.of(text), text.indexOf(name), isPython = true)
        assertEquals("LIMIT = 3\n\nHow many.", doc("LIMIT"))
        assertEquals("class Cup(Base)\n\nHolds tea.\n\nA lot.", doc("Cup"))
        assertEquals("def fill( self, n: int, ) -> str\n\nFills it.", doc("fill("))
        assertEquals("def drink(self): return 1", doc("drink"), "not what the next one says")
        assertEquals("def drop(self)\n\nLets it fall.", doc("drop"))
    }
}
