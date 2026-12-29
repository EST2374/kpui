package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExtractMethodTest {
    // [text] with the code that becomes a method between two `|`, or the caret at one.
    private class Code(name: String, text: String, known: KnownCode = KnownCode.Nothing, unit: String = "    ") {
        val from = text.indexOf('|')
        val until = text.indexOf('|', from + 1).let { if (it < 0) from else it - 1 }
        val rope = Rope.of(text.replaceFirst("|", "").let { if (until > from) it.substring(0, until) + it.substring(until + 1) else it })
        val extract = ExtractMethod(Highlighter(rope, Tokenizer.forFile(name)), unit, known)
        val found = extract.candidates(from, until)
        val texts get() = found.map { it.text }

        /** What the file is afterwards; what nobody knows stands in `<>`, and the end of the visit is `^`. */
        fun made(expression: String? = null): String {
            val code = if (expression == null) found.single() else found.first { it.text == expression }
            assertEquals(null, extract.refusal(code))
            val made = extract.extract(code)
            val result = applyEdits(rope, made.edits).toString()
            assertEquals(1, made.names.map { result.substring(it.first, it.last + 1) }.distinct().size, "the name is the same in both places")
            val marks = made.gaps.flatMap { listOf(it.first to "<", it.last + 1 to ">") } + (made.end to "^")
            return marks.sortedByDescending { it.first }.fold(result) { all, (at, mark) -> all.substring(0, at) + mark + all.substring(at) }
        }

        fun why(): String? = extract.refusal(found.single())
    }

    private class Project(private val lines: Map<String, List<String>>) : KnownCode {
        override fun declarationsOf(name: String): List<String> = lines[name].orEmpty()
    }

    private fun kotlin(text: String, known: KnownCode = KnownCode.Nothing) = Code("a.kt", text, known)

    @Test
    fun linesOfAFunctionWithWhatTheyUseAndGiveBack() {
        assertEquals(
            """
            |fun total(items: List<Int>, tax: Int): Int {
            |    var sum = 0
            |    sum = getSum(items, sum)^
            |    return sum * tax
            |}
            |
            |private fun getSum(items: List<Int>, sum: Int): Int {
            |    var sum = sum
            |    for (item in items) {
            |        sum += item
            |    }
            |    return sum
            |}
            |
            """.trimMargin(),
            kotlin("fun total(items: List<Int>, tax: Int): Int {\n    var sum = 0\n|    for (item in items) {\n        sum += item\n    }\n|    return sum * tax\n}\n").made(),
        )
    }

    @Test
    fun aValueThatTheLinesBelowNeedIsDeclaredWhereItIsCalled() {
        assertEquals(
            """
            |class Cart {
            |    fun print(name: String) {
            |        val line = getLine(name)^
            |        println(line)
            |    }
            |
            |    private fun getLine(name: String): String {
            |        val short = name.trim()
            |        return short + "!"
            |    }
            |
            |    fun other() {}
            |}
            |
            """.trimMargin(),
            kotlin("class Cart {\n    fun print(name: String) {\n|        val short = name.trim()\n        val line = short + \"!\"\n|        println(line)\n    }\n\n    fun other() {}\n}\n").made(),
        )
    }

    @Test
    fun anExpressionBecomesAFunctionWithOne() {
        val code = kotlin("fun f(cups: List<Cup>, more: Int) {\n    pour(cups.si|ze + more)\n}\n")
        assertEquals(listOf("cups.size", "cups.size + more"), code.texts.take(2))
        assertEquals("fun f(cups: List<Cup>, more: Int) {\n    pour(getMore(cups, more)^)\n}\n\nprivate fun getMore(cups: List<Cup>, more: Int) = cups.size + more\n", code.made("cups.size + more"))
    }

    @Test
    fun whatNobodyKnowsIsAskedFor() {
        val text = "fun f() {\n    val cup = shelf.next()\n|    cup.wash()\n    cup.dry()\n|}\n"
        val unasked = object : KnownCode {
            override fun declarationsOf(name: String): List<String>? = null
        }
        assertTrue(kotlin(text, unasked).let { "shelf" in it.extract.questions(it.found.single()) })
        val unknown = kotlin(text)
        assertEquals("fun f() {\n    val cup = shelf.next()\n    extracted(cup)^\n}\n\nprivate fun extracted(cup: <Any>) {\n    cup.wash()\n    cup.dry()\n}\n", unknown.made())
        // The language server's hint, or the project's files.
        val hinted = object : KnownCode {
            override fun typeOf(offset: Int) = if (offset == text.indexOf("cup") + 3) "Cup" else null
        }
        assertTrue("(cup: Cup) {" in kotlin(text, hinted).made())
        val told = Project(mapOf("shelf" to listOf("val shelf: Shelf"), "Shelf" to listOf("class Shelf"), "next" to listOf("fun next(): Cup")))
        assertTrue("(cup: Cup) {" in kotlin(text, told).made())
    }

    @Test
    fun whatIsSaidAboutAVariableInFrontOfTheCodeCounts() {
        assertTrue("(cup: Cup) {" in kotlin("fun f(cup: Cup?) {\n    if (cup != null) {\n|        cup.wash()\n|    }\n}\n").made())
        assertTrue("(cup: Cup) {" in kotlin("fun f(cup: Cup?) {\n    if (cup == null) return\n|    cup.wash()\n|}\n").made())
        assertTrue("(drink: Tea) {" in kotlin("fun f(drink: Drink) {\n    if (drink is Tea) {\n|        drink.steep()\n|    }\n}\n").made())
        assertTrue("(cup: Cup?) {" in kotlin("fun f(cup: Cup?) {\n|    wash(cup)\n|}\n").made())
        assertTrue("(x: string) {" in Code("a.ts", "function h(x: unknown) {\n  if (typeof x === \"string\") {\n|    g(x.trim());\n|  }\n}\n").made())
    }

    @Test
    fun theReceiverOfALambdaGoesAlong() {
        val known = Project(mapOf("context" to listOf("fun context(name: String, block: KeymapContext.() -> Unit): Keymap")))
        assertEquals(
            "fun f() {\n    keymap.context(\"a\") {\n        extracted()^\n    }\n}\n\nprivate fun KeymapContext.extracted() {\n    bind(\"b\", 2)\n}\n",
            kotlin("fun f() {\n    keymap.context(\"a\") {\n|        bind(\"b\", 2)\n|    }\n}\n", known).made(),
        )
        assertTrue("(it: Cup) = it.size + 1" in kotlin("fun f(cups: List<Cup>) = cups.map { |it.size + 1| }\n").made())
    }

    @Test
    fun suspendingCodeStaysSo() {
        assertTrue("private suspend fun extracted() {" in kotlin("suspend fun f() {\n|    delay(1)\n    delay(2)\n|    g()\n}\n").made())
        assertTrue("await this.extracted(url)" in Code("a.ts", "class A {\n  async load(url: string) {\n|    await fetch(url);\n    await fetch(url);\n|    this.go();\n  }\n}\n").made())
    }

    @Test
    fun aReturnAtTheEndGoesAlongAndOneInTheMiddleDoesNot() {
        assertEquals(
            "fun f(a: Int): Int {\n    return extracted(a)^\n}\n\nprivate fun extracted(a: Int): Int {\n    val b = a * 2\n    return b + 1\n}\n",
            kotlin("fun f(a: Int): Int {\n|    val b = a * 2\n    return b + 1\n|}\n").made(),
        )
        assertEquals("Only a part of the code returns: select up to the last return as well", kotlin("fun f(a: Int): Int {\n|    if (a > 2) return 1\n|    return a\n}\n").why())
        assertEquals("The code jumps out of the lines that are selected", kotlin("fun f(a: List<Int>) {\n    for (b in a) {\n|        if (b > 2) break\n|        g(b)\n    }\n}\n").why())
    }

    @Test
    fun typesAndHalvesAreNoCode() {
        for (text in listOf(
            "fun f(a: |Int|) {}\n", "fun f(a: Any) = a is |Cup|\n", "fun f() {\n    val x = a.|b()|\n}\n", "fun f() {\n    if (a) {\n|        b()\n    }|\n}\n",
            "fun f() {\n    a.map { |cup ->| cup }\n}\n",
        )) assertEquals(emptyList(), kotlin(text).texts, text)
        assertTrue(kotlin("fun f() {\n    |a()\n    b(|)\n}\n").texts.isEmpty())
    }

    @Test
    fun severalStatementsOnOneLine() {
        assertEquals("fun f() {\n    extracted()^; b()\n}\n\nprivate fun extracted() {\n    a()\n}\n", kotlin("fun f() {\n    |a();| b()\n}\n").made())
    }

    @Test
    fun softKeywordsAreNames() {
        assertTrue("(out: StringBuilder) {" in kotlin("fun f() {\n    val out = StringBuilder()\n|    out.append(1)\n    out.append(2)\n|    g(out)\n}\n").made())
    }

    @Test
    fun java() {
        assertEquals(
            """
            |class A<K> {
            |    static int total(int[] items, int tax) throws IOException {
            |        int sum = 0;
            |        sum = getSum(items, sum);^
            |        return sum * tax;
            |    }
            |
            |    private static int getSum(int[] items, int sum) throws IOException {
            |        for (int item : items) {
            |            sum += item;
            |        }
            |        return sum;
            |    }
            |}
            |
            """.trimMargin(),
            Code("A.java", "class A<K> {\n    static int total(int[] items, int tax) throws IOException {\n        int sum = 0;\n|        for (int item : items) {\n            sum += item;\n        }\n|        return sum * tax;\n    }\n}\n").made(),
        )
        assertTrue("private <T extends Comparable<T>> " in Code("A.java", "class A {\n    <T extends Comparable<T>> T max(T a, T b) {\n        return |a.compareTo(b) > 0 ? a : b|;\n    }\n}\n").made())
        assertTrue("may have no value yet" in Code("A.java", "class A {\n    int f(int x) {\n        int r;\n|        if (x > 1) r = 2; else r = 3;\n|        return r;\n    }\n}\n").why().orEmpty())
    }

    @Test
    fun cSharp() {
        val made = Code("A.cs", "class A\n{\n    int size;\n    int Total(int[] items)\n    {\n        int sum = 0, n = size;\n|        foreach (var item in items)\n        {\n            sum += item;\n            n++;\n        }\n|        return sum / n;\n    }\n}\n").made()
        assertTrue("(sum, n) = Extracted(sum, n, items)" in made || "(sum, n) = Extracted(items, sum, n)" in made || "(sum, n) = Extracted(sum, items, n)" in made, made)
        assertTrue("private (int sum, int n) Extracted(" in made && "return (sum, n);" in made, made)
        assertTrue("private int Extracted() {\n" in Code("A.cs", "class A {\n    int size;\n    int F() { return |size * 2|; }\n}\n").made())
        assertTrue("private int Extracted() {\n" in Code("A.cs", "class A {\n    int size;\n    int Size {\n        get {\n|            int k = size * 2;\n            return k + 1;\n|        }\n    }\n}\n").made())
        assertEquals("a has to get its value in this function", Code("A.cs", "class A {\n    void F(out int a) {\n|        a = 1;\n|    }\n}\n").why())
        assertTrue("Extracted(object key, object value)" in Code("A.cs", "class A {\n    void F(D d) {\n        foreach (var (key, value) in d) {\n|            G(key, value);\n|        }\n    }\n}\n").made().replace("<", "").replace(">", ""))
    }

    @Test
    fun javaScriptAndTypeScript() {
        assertEquals(
            "function f(a: number) {\n  const { x, y } = extracted(a);^\n  g(x, y);\n}\n\nfunction extracted(a: number) {\n  const x = a + 1;\n  const y = x * 2;\n  return { x, y };\n}\n",
            Code("a.ts", "function f(a: number) {\n|  const x = a + 1;\n  const y = x * 2;\n|  g(x, y);\n}\n", unit = "  ").made(),
        )
        assertEquals("this means something else outside of this function", Code("a.js", "const o = {\n  f(a) {\n|    g(a + this.k);\n|  },\n};\n").why())
        assertEquals("enum Color { Red }\nnamespace N {\n  export function m(c: Color) {\n    return getRed(c)^;\n  }\n\n  function getRed(c: Color) {\n    return c === Color.Red;\n  }\n}\n", Code("a.ts", "enum Color { Red }\nnamespace N {\n  export function m(c: Color) {\n    return |c === Color.Red|;\n  }\n}\n", unit = "  ").made())
    }

    @Test
    fun goGivesBackSeveralValues() {
        val made = Code("a.go", "package a\n\nfunc (c *Cart) f(items []int) int {\n\tsum := 0\n\tn := 1\n|\tfor _, item := range items {\n\t\tsum += item\n\t\tn++\n\t}\n|\treturn sum / n\n}\n", unit = "\t").made()
        assertTrue("sum, n = c.extracted(" in made && "func (c *Cart) extracted(" in made && ") (int, int) {" in made && "\treturn sum, n\n" in made, made)
    }

    @Test
    fun python() {
        assertEquals(
            "class A:\n    def f(self, items):\n        total = self.get_total(items)^\n        return total\n\n    def get_total(self, items):\n        total = 0\n        for i in items:\n            total += i\n        return total\n",
            Code("a.py", "class A:\n    def f(self, items):\n|        total = 0\n        for i in items:\n            total += i\n|        return total\n").made(),
        )
    }

    @Test
    fun whatPythonAssignsBesideOtherThings() {
        assertTrue("def extracted(self, size):" in Code("a.py", "class A:\n    def f(self, pair):\n        size, self.cups[0] = pair\n|        g(size)\n        h(size)\n|        k()\n").made())
        // The `=` in the `try` is not all that it does.
        assertEquals(
            "def f(n):\n    n = get_n(n)^\n    return n\n\n\ndef get_n(n):\n    g()\n    try:\n        n = int(n)\n        h()\n    except ValueError:\n        n = 0\n    return n\n",
            Code("a.py", "def f(n):\n|    g()\n    try:\n        n = int(n)\n        h()\n    except ValueError:\n        n = 0\n|    return n\n").made(),
        )
    }

    @Test
    fun anElseBehindASemicolonBelongsToItsIf() {
        assertEquals(emptyList(), Code("A.java", "class A {\n    void f(int x) {\n|        if (x > 1) g();\n|        else h();\n    }\n}\n").texts)
        assertTrue("extracted(x);" in Code("A.java", "class A {\n    void f(int x) {\n|        if (x > 1) g(); else h();\n|    }\n}\n").made())
    }

    @Test
    fun onlyTheLanguagesItReads() {
        for (name in listOf("a.kt", "A.java", "a.cs", "a.ts", "a.js", "a.go", "a.py")) assertTrue(ExtractMethod.knows(Tokenizer.forFile(name)), name)
        for (name in listOf("a.txt", "a.rs", "a.c", "a.md", "a.json")) assertFalse(ExtractMethod.knows(Tokenizer.forFile(name)), name)
    }

    @Test
    fun brokenCodeDoesNoHarm() {
        val whole = "class A(val b: Int) {\n    fun f(a: List<Int>): Int {\n        var n = 0\n        a.forEach { n += it }\n        if (n > 2) { return n }\n        return n + b\n    }\n}\n"
        val sources = listOf("a.kt", "A.java", "a.cs", "a.ts", "a.go", "a.py").flatMap { name -> (0..whole.length step 7).flatMap { cut -> listOf(name to whole.take(cut), name to whole.drop(cut)) } }
        for ((name, text) in sources) {
            val extract = ExtractMethod(Highlighter(Rope.of(text), Tokenizer.forFile(name)), "    ")
            for (from in 0..text.length step 11) for (until in from..text.length step 23) for (code in extract.candidates(from, until)) {
                extract.questions(code)
                if (extract.refusal(code) == null) applyEdits(Rope.of(text), extract.extract(code).edits)
            }
        }
    }
}
