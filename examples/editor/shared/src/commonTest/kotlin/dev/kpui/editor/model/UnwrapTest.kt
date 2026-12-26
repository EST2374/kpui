package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class UnwrapTest {
    // What is offered at the `|` of [code], each with what it makes of the text.
    private fun ways(code: String, tokenizer: Tokenizer = KotlinTokenizer): List<Pair<String, String>> {
        val marked = if (code.startsWith("\n")) code.trimIndent() else code
        val text = marked.replace("|", "")
        val rope = Rope.of(text)
        return Unwrap.at(Highlighter(rope, tokenizer), marked.indexOf('|')).map { way ->
            var made = rope
            for (edit in way.edits.asReversed()) made = made.replace(edit.start, edit.end, edit.text)
            way.name to made.toString()
        }
    }

    private fun assertWays(code: String, tokenizer: Tokenizer = KotlinTokenizer, vararg expected: Pair<String, String>) =
        assertEquals(expected.map { it.first to it.second.trimIndent() }, ways(code, tokenizer))

    @Test
    fun theBlocksAroundTheCaretAreOfferedTheInnermostFirst() = assertWays(
        """
        fun a() {
            for (cup in cups) {
                if (cup.isEmpty()) {
                    fill(cup)|

                    val text = ${"\"\"\""}
            as it is
                    ${"\"\"\""}
                }
            }
        }
        """,
        KotlinTokenizer,
        "Unwrap if (cup.isEmpty())" to """
        fun a() {
            for (cup in cups) {
                fill(cup)

                val text = ${"\"\"\""}
            as it is
                    ${"\"\"\""}
            }
        }
        """,
        "Unwrap for (cup in cups)" to """
        fun a() {
            if (cup.isEmpty()) {
                fill(cup)

                val text = ${"\"\"\""}
            as it is
                    ${"\"\"\""}
            }
        }
        """,
    )

    @Test
    fun anElseGoesOrStaysWithoutItsIf() {
        val code = """
        fun a() {
            if (b) {
                c()
            } else {
                d()|
                e()
            }
            f()
        }
        """
        assertWays(
            code, KotlinTokenizer,
            "Unwrap else" to """
            fun a() {
                if (b) {
                    c()
                }
                d()
                e()
                f()
            }
            """,
            "Remove else" to """
            fun a() {
                if (b) {
                    c()
                }
                f()
            }
            """,
            "Unwrap if (b)" to """
            fun a() {
                c()
                f()
            }
            """,
        )
        // From the line of the brace, the block it opens is meant.
        assertEquals(listOf("Unwrap else", "Remove else", "Unwrap if (b)"), ways(code.replace("|", "").replace("} else", "} el|se")).map { it.first })
        assertEquals(listOf("Unwrap if (b)"), ways(code.replace("|", "").replace("if (b)", "i|f (b)")).map { it.first })
    }

    @Test
    fun anElseIfGoesFromBetween() = assertEquals(
        "if (a) {\n    1\n} else {\n    3\n}\n",
        ways("if (a) {\n    1\n} else if (b) {\n    |2\n} else {\n    3\n}\n").first { it.first == "Remove else if (b)" }.second,
    )

    @Test
    fun aTryLeavesWhatItsFinallyDoes() {
        val code = "void a() {\n\ttry {\n\t\tone();\n\t} catch (A e) {\n\t\ttwo();\n\t} catch (B e) {\n\t\t|three();\n\t} finally {\n\t\tfour();\n\t}\n}\n"
        val ways = ways(code, JavaTokenizer)
        assertEquals(listOf("Remove catch (B e)", "Unwrap try"), ways.map { it.first })
        assertEquals("void a() {\n\ttry {\n\t\tone();\n\t} catch (A e) {\n\t\ttwo();\n\t} finally {\n\t\tfour();\n\t}\n}\n", ways[0].second)
        assertEquals("void a() {\n\tone();\n\tfour();\n}\n", ways[1].second)
        // The only one stays: a try without either is none.
        assertEquals(listOf("Unwrap try"), ways("try {\n    a()\n} finally {\n    |b()\n}\n").map { it.first })
    }

    @Test
    fun bracesOnLinesOfTheirOwn() = assertWays(
        """
        class A
        {
            void B()
            {
                do
                {
                    C();|
                } while (d);
                E();
            }
        }
        """,
        CSharpTokenizer,
        "Unwrap do" to """
        class A
        {
            void B()
            {
                C();
                E();
            }
        }
        """,
    )

    @Test
    fun whatStandsOnOneLineAndWhatIsEmpty() {
        assertEquals(listOf("Unwrap if (a)" to "    b()\n"), ways("    if (a) { |b() }\n"))
        assertEquals(listOf("Unwrap while (a)" to "x();\ny();\n"), ways("x();\nwhile (a) {|\n}\ny();\n", CTokenizer))
        assertEquals(listOf("Unwrap { }" to "x();\nz();\ny();\n"), ways("x();\n{\n  z();|\n}\ny();\n", JavaTokenizer))
        assertEquals(listOf("Unwrap if (a)" to "// why\nb()\n"), ways("if (a) { // why\n    b()|\n}\n"))
    }

    @Test
    fun aCallWithABlockGoesInKotlin() {
        assertEquals(listOf("Unwrap run" to "a()\n"), ways("run {\n    a()|\n}\n"))
        assertEquals(listOf("Unwrap scope.launch(io)" to "a()\n"), ways("scope.launch(io) {\n    a()|\n}\n"))
        // Its parameter would be missed.
        assertEquals(emptyList(), ways("items.forEach { item ->\n    a(item)|\n}\n"))
    }

    @Test
    fun rustHasNoParenthesesAroundItsConditions() {
        val code = "fn a() {\n    'outer: for (i, x) in xs.iter().enumerate() {\n        if let Cup { size, .. } = x {\n            fill(size)|;\n        } else if x.iter().any(|y| { *y > 0 }) {\n            b();\n        } else {\n            c();\n        }\n    }\n}\n"
        val ways = ways(code.replace("(|y|", "(\u0001y\u0001"), RustTokenizer).map { it.first to it.second.replace('\u0001', '|') }
        assertEquals(listOf("Unwrap if let Cup { size, .. } = x", "Unwrap 'outer: for (i, x) in xs.iter().enumerate()"), ways.map { it.first })
        assertEquals("fn a() {\n    'outer: for (i, x) in xs.iter().enumerate() {\n        fill(size);\n    }\n}\n", ways[0].second)
        val between = ways("if a {\n    1\n} else if let Some(b) = c {\n    |2\n} else {\n    3\n}\n", RustTokenizer)
        assertEquals("if a {\n    1\n} else {\n    3\n}\n", between.first { it.first == "Remove else if let Some(b) = c" }.second)
        assertEquals(listOf("Unwrap if a && b" to "c();\n"), ways("if a\n    && b\n{\n    c()|;\n}\n", RustTokenizer))
        assertEquals(listOf("Unwrap loop", "Unwrap unsafe", "Unwrap while let Some(x) = y.pop()", "Unwrap { }"), ways("x();\n{\n  while let Some(x) = y.pop() {\n    unsafe {\n      loop {\n        a()|\n      }\n    }\n  }\n}\n", RustTokenizer).map { it.first })
        // None of these can go, or it is a value.
        for (stays in listOf(
            "impl Brew for Cup {\n    a|\n}\n", "match a {\n    B => {\n        c()|\n    }\n}\n", "let a = if b {\n    c|\n} else {\n    d\n};\n",
            "let Some(a) = b else {\n    return|;\n};\n", "fn a<T>() where T: B {\n    c|\n}\n", "fn a<T>()\nwhere\n    T: B,\n{\n    c|\n}\n", "unsafe fn a() {\n    b|\n}\n", "let a = Cup {\n    size: 1|,\n};\n", "a.map(move {\n    b|\n})\n",
        )) assertEquals(emptyList(), ways(stays, RustTokenizer), stays)
    }

    @Test
    fun goEndsAStatementWithItsLine() {
        val code = "func a() {\n\tx := 1\n\tif err := f(x); err != nil {\n\t\tb()|\n\t} else if x > 1 &&\n\t\tx < 3 {\n\t\tc()\n\t}\n}\n"
        assertEquals(listOf("Unwrap if err := f(x); err != nil" to "func a() {\n\tx := 1\n\tb()\n}\n"), ways(code, GoTokenizer))
        assertEquals("Remove else if x > 1 && x < 3", ways(code.replace("|", "").replace("c()", "c()|"), GoTokenizer).first().first)
        assertEquals(listOf("Unwrap for _, n := range []int{1, 2}" to "x := 1\ng(n)\n"), ways("x := 1\nfor _, n := range []int{1, 2} {\n\tg(n)|\n}\n", GoTokenizer))
        assertEquals(listOf("Unwrap { }", "Unwrap for", "Unwrap for i := 0; i < 3; i++"), ways("for i := 0; i < 3; i++ {\n\tfor {\n\t\ti++\n\t\t{\n\t\t\ta()|\n\t\t}\n\t}\n}\n", GoTokenizer).map { it.first })
        for (stays in listOf(
            "switch a {\ncase 1:\n\tb()|\n}\n", "go func() {\n\ta()|\n}()\n", "type A struct {\n\tb| int\n}\n", "a := []B{\n\t{\n\t\t1|,\n\t},\n}\n",
            "func (a *A) b() error {\n\tc()|\n}\n", "select {\ncase <-a:\n\tb|\n}\n",
        )) assertEquals(emptyList(), ways(stays, GoTokenizer), stays)
    }

    @Test
    fun pythonIsUnwrappedByHowFarItsLinesStandIn() {
        val code = "def a():\n    for x in f(\n            y):\n        if x:\n            # why\n            b(x)|\n\n            c = \"\"\"\n  as it is\n\"\"\"\n        elif y:\n            d()\n        else:\n            e()\n    f()\n"
        val ways = ways(code, PythonTokenizer)
        assertEquals(listOf("Unwrap if x", "Unwrap for x in f( y)"), ways.map { it.first })
        assertEquals("def a():\n    for x in f(\n            y):\n        # why\n        b(x)\n\n        c = \"\"\"\n  as it is\n\"\"\"\n    f()\n", ways[0].second)
        val last = ways(code.replace("|", "").replace("e()", "e()|"), PythonTokenizer)
        assertEquals(listOf("Unwrap else", "Remove else", "Unwrap if x"), last.take(3).map { it.first })
        assertEquals(true, last[0].second.endsWith("        elif y:\n            d()\n        e()\n    f()\n"), last[0].second)
        assertEquals(true, last[1].second.endsWith("        elif y:\n            d()\n    f()\n"), last[1].second)

        // What a try needs stays with it.
        val tried = "try:\n    a()\nexcept A:\n    b()|\nelse:\n    c()\nfinally:\n    d()"
        assertEquals(listOf("Unwrap try" to "a()\nc()\nd()"), ways(tried, PythonTokenizer))
        assertEquals("try:\n    a()\nexcept A:\n    b()\nelse:\n    c()\n", ways(tried.replace("|", "") + "|", PythonTokenizer).first().second)
        assertEquals(listOf("Unwrap async with a as b"), ways("async with a as b:  # so: \n    c()|\n", PythonTokenizer).map { it.first })
        for (stays in listOf("class A:\n    b = 1|\n", "def a():\n    b()|\n", "if a: b()|\n", "a = {\n    1: 2|\n}\n", "if a:|\n", "else:\n    a()|\n", "match a:\n    case 1:\n        b()|\n", "|", "# a|\n")) {
            assertEquals(emptyList(), ways(stays, PythonTokenizer), stays)
        }
    }

    @Test
    fun functionsClassesAndValuesStay() {
        assertEquals(emptyList(), ways("class A {\n    init {\n        b()|\n    }\n}\n"))
        assertEquals(emptyList(), ways("fun a() {\n    b()|\n}\n"))
        assertEquals(emptyList(), ways("val a = if (b) {\n    c|\n} else {\n    d\n}\n"))
        assertEquals(emptyList(), ways("when (a) {\n    1 -> b()|\n}\n"))
        assertEquals(emptyList(), ways("if (a) {\n    b()|\n} else c()\n"))
        assertEquals(emptyList(), ways("if (a) {\n    b()|\n} // not a\n/* but */ else {\n    c()\n}\n"))
        assertEquals(emptyList(), ways("int a[2][2] = {\n  {1,\n    2|},\n  {3, 4}\n};\n", CTokenizer))
        assertEquals(emptyList(), ways("const a = {\n  b: 1|\n};\n", ScriptTokenizer.JavaScript))
        assertEquals(emptyList(), ways("a|\n"))
        assertEquals(emptyList(), ways("if (a) {\n    b()|\n"))
    }

    @Test
    fun aFileMadeForABrowserIsNotGoneThrough() {
        val rope = Rope.of("function f(a) { if (a) { b() } }".repeat(3_000))
        assertEquals(emptyList(), Unwrap.at(Highlighter(rope, Tokenizer.forFile("a.js")), 25).map { it.name })
    }
}
