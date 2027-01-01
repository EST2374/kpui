package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Places of several files edited in one text. */
class ExcerptsTest {
    // A project of [files] with the places of [word] open to be edited, and the files as they are changed.
    private class Open(val files: MutableMap<String, String>, word: String, around: Int = 1, most: Int = 500) {
        val found = files.keys.sorted().mapNotNull { name ->
            val hits = Regex(word).findAll(files.getValue(name)).map { ProjectHit(0, 0, it.range.first, word.length, "", 0) }.toList()
            if (hits.isEmpty()) null else ProjectFileHits(FileIndex.File("/p/$name", name), hits)
        }
        val excerpts = Excerpts.of(found, around, most) { path -> files[path.removePrefix("/p/")]?.let { Rope.of(it) } }
        val document = Document(excerpts.text).also { doc ->
            doc.fixed = excerpts
            excerpts.history = doc::textsKept
            doc.onEdit = { before, edits ->
                for (change in excerpts.changed(before, doc.rope, edits)) {
                    val name = change.path.removePrefix("/p/")
                    assertEquals(files[name], change.before.toString())
                    files[name] = applyEdits(Rope.of(files.getValue(name)), change.edits).toString()
                }
            }
        }
        val text get() = document.rope.toString()

        fun caret(before: String) = document.setCaret(text.indexOf(before).also { assertTrue(it >= 0, before) })
        fun select(from: String, to: String) = document.select(text.indexOf(from), text.indexOf(to) + to.length)

        // Another program, or another tab, changes a file.
        fun outside(name: String, edits: List<Edit>) {
            files[name] = applyEdits(Rope.of(files.getValue(name)), edits).toString()
            val own = excerpts.follow("/p/$name", edits)
            if (own.isNotEmpty()) document.takeOver(own)
        }

        // Every character that belongs to a file is the one that stands there.
        fun check() {
            val rope = document.rope
            for (line in 0 until rope.lineCount) {
                if (excerpts.isLabel(line)) continue
                for (at in rope.lineStart(line)..rope.lineEnd(line)) {
                    if (at == rope.length) break
                    if (at == rope.lineEnd(line) && line + 1 < rope.lineCount && excerpts.isLabel(line + 1)) break
                    val (path, offset) = excerpts.sourceAt(at)!!
                    val file = files.getValue(path.removePrefix("/p/"))
                    assertEquals(rope[at], file.drop(offset).first { it != '\r' }, "at $at in\n$rope\n---\n$files")
                }
            }
        }
    }

    private fun project() = Open(
        linkedMapOf(
            "A.kt" to "one\ntwo\nfind me\nfour\nfive\nsix\nseven\nfind it\nnine",
            "b.txt" to "x\r\ny find\r\nz\r\nlast\r\n",
        ),
        "find",
    )

    @Test
    fun placesStandUnderTheNamesOfTheirFiles() {
        val open = project()
        assertEquals("A.kt\ntwo\nfind me\nfour\n⋯\nseven\nfind it\nnine\nb.txt\nx\ny find\nz", open.text)
        assertEquals(open.text.indexOf("find"), open.excerpts.first)
        val lines = (0 until open.document.rope.lineCount).map { open.excerpts.sourceLine(it) }
        assertEquals(listOf(-1, 1, 2, 3, -1, 6, 7, 8, -1, 0, 1, 2), lines)
        assertEquals(listOf(0, 8), lines.indices.filter { open.excerpts.namesFile(it) })
        assertEquals(8, open.excerpts.lastSourceLine())
        assertEquals("/p/b.txt" to 5, open.excerpts.sourceAt(open.text.indexOf("find\nz") + 0).let { it!!.first to it.second })
        open.check()
    }

    @Test
    fun placesThatTouchAreOne() {
        val open = Open(linkedMapOf("a" to "find\n1\n2\nfind\n3\n4\n5\nfind"), "find")
        assertEquals("a\nfind\n1\n2\nfind\n3\n⋯\n5\nfind", open.text)
        assertFalse(open.excerpts.isTruncated)
        val few = Open(linkedMapOf("a" to "find\n1\n2\n3\n4\nfind\n", "b" to "find"), "find", most = 1)
        assertEquals("a\nfind\n1", few.text)
        assertTrue(few.excerpts.isTruncated)
    }

    @Test
    fun whatIsTypedGoesToTheFile() {
        val open = project()
        open.caret("me")
        open.document.type("only ")
        assertEquals("one\ntwo\nfind only me\nfour\nfive\nsix\nseven\nfind it\nnine", open.files["A.kt"])
        open.caret("four")
        open.document.newline()
        open.caret("it\nnine")
        open.document.type("!")
        assertEquals("one\ntwo\nfind only me\n\nfour\nfive\nsix\nseven\nfind !it\nnine", open.files["A.kt"])
        open.check()
        repeat(9) { open.document.undo() }
        assertEquals(project().files, open.files)
        repeat(9) { open.document.redo() }
        assertEquals("one\ntwo\nfind only me\n\nfour\nfive\nsix\nseven\nfind !it\nnine", open.files["A.kt"])
        open.check()
    }

    @Test
    fun filesFromWindowsKeepTheirBreaks() {
        val open = project()
        open.caret("z")
        open.document.type("1")
        open.document.newline()
        open.caret("find\n1")
        open.document.type("we ")
        assertEquals("x\r\ny we find\r\n1\r\nz\r\nlast\r\n", open.files["b.txt"])
        open.document.undo()
        open.document.undo()
        open.document.undo()
        assertEquals("x\r\ny find\r\nz\r\nlast\r\n", open.files["b.txt"])
        open.check()
    }

    @Test
    fun severalCaretsChangeSeveralFiles() {
        val open = project()
        open.document.selectRanges(Regex("find").findAll(open.text).map { it.range }.toList())
        open.document.type("search")
        assertEquals("one\ntwo\nsearch me\nfour\nfive\nsix\nseven\nsearch it\nnine", open.files["A.kt"])
        assertEquals("x\r\ny search\r\nz\r\nlast\r\n", open.files["b.txt"])
        open.document.undo()
        assertEquals(project().files, open.files)
        open.check()
    }

    @Test
    fun namesStay() {
        val open = project()
        val before = open.text
        for (name in listOf("A.kt", ".kt", "⋯", "\nseven", "b.txt", "\nx\n")) {
            open.caret(name)
            open.document.type("x")
            open.document.newline()
            open.document.setComposition("か")
            open.document.commitComposition("か")
        }
        assertEquals(before, open.text)
        // Deleting backwards from the first character, or forwards from the last, takes no name away.
        open.caret("seven")
        open.document.backspace()
        open.caret("two")
        open.document.backspace()
        open.caret("\n⋯")
        open.document.deleteForward()
        open.document.joinLines()
        open.document.moveLines(up = false)
        open.caret("seven")
        open.document.moveLines(up = true)
        assertEquals(before, open.text)
        assertEquals(project().files, open.files)
    }

    @Test
    fun deletingAcrossFilesTakesFromEach() {
        val open = project()
        open.select("it", "\nx")
        open.document.type("+")
        assertEquals("A.kt\ntwo\nfind me\nfour\n⋯\nseven\nfind +\nb.txt\n\ny find\nz", open.text)
        assertEquals("one\ntwo\nfind me\nfour\nfive\nsix\nseven\nfind +", open.files["A.kt"])
        assertEquals("\r\ny find\r\nz\r\nlast\r\n", open.files["b.txt"])
        assertEquals(open.text.indexOf("+") + 1, open.document.primary.head)
        open.check()
        open.document.undo()
        assertEquals(project().files, open.files)
        // Several lines have no place among them.
        open.select("it", "\nx")
        open.document.paste("a\nb")
        assertEquals(project().files, open.files)
        // The last line of a place goes with its break.
        open.caret("four")
        open.document.deleteLines()
        assertEquals("one\ntwo\nfind me\nfive\nsix\nseven\nfind it\nnine", open.files["A.kt"])
        open.check()
    }

    @Test
    fun changesFromElsewhereComeIn() {
        val open = project()
        // Above, in between and below: the places go along.
        open.outside("A.kt", listOf(Edit(0, 0, "zero\n"), Edit(21, 25, "FIVE\n5"), Edit(open.files["A.kt"]!!.length, open.files["A.kt"]!!.length, "\nten")))
        assertEquals("A.kt\ntwo\nfind me\nfour\n⋯\nseven\nfind it\nnine\nten\nb.txt\nx\ny find\nz", open.text)
        assertEquals(2, open.excerpts.sourceLine(1))
        assertEquals(8, open.excerpts.sourceLine(5))
        open.check()
        open.outside("b.txt", listOf(Edit(3, 4, "Y\r\n")))
        assertTrue("\nx\nY\n find\nz" in open.text)
        open.caret(" find")
        open.document.type("?")
        assertEquals("x\r\nY\r\n? find\r\nz\r\nlast\r\n", open.files["b.txt"])
        open.check()
    }

    @Test
    fun eachPlaceHasItsLanguagesColours() {
        val open = Open(linkedMapOf("A.kt" to "/* a\nb\nc\nd find\n*/\nval x = 1", "b.py" to "# find\ndef f(): pass", "c.txt" to "val find"), "find")
        val rope = open.document.rope
        val lines = Highlighter(rope, open.excerpts.tokenizer)
        fun kinds(line: Int): List<TokenKind> {
            val out = Tokens()
            lines.tokens(line, out)
            return (0 until out.count).map { out.kind(it) }.filter { it != TokenKind.Whitespace }.distinct()
        }
        assertEquals("A.kt\nc\nd find\n*/\nb.py\n# find\ndef f(): pass\nc.txt\nval find", rope.toString())
        // Asked for from below, and line by line.
        assertEquals(listOf(TokenKind.Identifier), kinds(8))
        assertEquals(listOf(TokenKind.Identifier), kinds(0))
        for (line in listOf(1, 2, 3, 5)) assertEquals(listOf(TokenKind.Comment), kinds(line), "line $line")
        assertEquals(TokenKind.Keyword, kinds(6).first())
        assertEquals("#", lines.languageAt(6).lineComment)
        assertEquals("//", lines.languageAt(1).lineComment)
        assertTrue(lines.startsInside(1))
        assertFalse(lines.startsInside(5))
    }

    @Test
    fun anythingDoneToItKeepsTheFilesTheSame() {
        val random = Random(20261226)
        repeat(60) { round ->
            val files = LinkedHashMap<String, String>()
            repeat(3) { file ->
                val br = if (random.nextInt(3) == 0) "\r\n" else "\n"
                files["f$file"] = List(random.nextInt(1, 25)) { if (random.nextInt(4) == 0) "find $it" else "l$it" }.joinToString(br)
            }
            val open = Open(files, "find", around = random.nextInt(3))
            if (open.found.isEmpty()) return@repeat
            val doc = open.document
            val start = LinkedHashMap(open.files)
            var isOwn = true
            fun place() = random.nextInt(doc.rope.length + 1)
            repeat(80) {
                when (random.nextInt(18)) {
                    0, 1, 2 -> doc.setCaret(place())
                    3 -> doc.select(place(), place())
                    4 -> doc.setSelections(List(3) { Selection(place()) }, 0)
                    5, 6 -> doc.type("ab"[random.nextInt(2)].toString())
                    7 -> doc.newline()
                    8 -> doc.backspace()
                    9 -> doc.deleteForward()
                    10 -> doc.deleteLines()
                    11 -> doc.moveLines(random.nextBoolean())
                    12 -> doc.joinLines()
                    13 -> doc.paste(if (round % 3 == 0) "p\r\nq" else "p\nq")
                    14 -> { doc.setComposition("k"); doc.setComposition("ka"); if (random.nextBoolean()) doc.cancelComposition() }
                    15 -> doc.undo()
                    16 -> doc.redo()
                    17 -> if (round % 2 == 0) {
                        val name = open.files.keys.random(random)
                        val length = open.files.getValue(name).length
                        val a = random.nextInt(length + 1)
                        val b = minOf(length, a + random.nextInt(6))
                        isOwn = false
                        open.outside(name, listOf(Edit(a, b, listOf("", "o", "\n", "new\n", "\nnew").random(random))).filter { it.start != it.end || it.text.isNotEmpty() })
                    }
                }
                open.check()
            }
            if (isOwn) {
                while (doc.canUndo) doc.undo()
                assertEquals(start.toString(), open.files.toString())
            }
        }
    }
}
