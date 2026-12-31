package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ExtractVariableTest {
    // [text] with the caret at `|`, or the selection between two of them.
    private class Code(name: String, text: String) {
        val from = text.indexOf('|')
        val until = text.indexOf('|', from + 1).let { if (it < 0) from else it - 1 }
        val rope = Rope.of(text.replace("|", ""))
        val extract = ExtractVariable(Highlighter(rope, Tokenizer.forFile(name)))
        val found = extract.expressions(from, until)
        val texts get() = found.map { it.text }

        fun of(expression: String, all: Boolean = false): String {
            val made = extract.extract(found.first { it.text == expression }, all)
            val result = applyEdits(rope, made.edits).toString()
            // The name is the same wherever it is said to be.
            assertEquals(1, made.names.map { result.substring(it.first, it.last + 1) }.distinct().size)
            return result
        }

        fun why(expression: String = texts.first()) = extract.refusal(found.first { it.text == expression })
    }

    private fun kotlin(text: String) = Code("a.kt", text)

    @Test
    fun theExpressionsAroundTheCaret() {
        assertEquals(listOf("cart.items", "cart.items.size", "cart.items.size * price", "2 + cart.items.size * price"), kotlin("fun f() {\n    val a = 2 + cart.it|ems.size * price\n}").texts)
        assertEquals(listOf("cart.total(tax)", "round(cart.total(tax))"), kotlin("fun f() {\n    val a = round(cart.total(ta|x))\n}").texts)
        assertEquals(listOf("a > b", "ok && a > b"), kotlin("fun f() {\n    return ok && a >| b\n}").texts)
        assertEquals(listOf("users.filter { it.isOld }", "users.filter { it.isOld }.size"), kotlin("fun f() {\n    val a = users.fil|ter { it.isOld }.size\n}").texts)
        assertEquals(listOf("\"tea \${a.b} x\"", "\"tea \${a.b} x\" + c"), kotlin("fun f() {\n    val a = \"te|a \${a.b} x\" + c\n}").texts)
        assertEquals(listOf("a.b as List<String>"), kotlin("fun f() {\n    val x = a.b as| List<String>\n}").texts)
        assertEquals(listOf("listOf<Int>(1)"), kotlin("fun f() {\n    val x = list|Of<Int>(1)\n}").texts)
    }

    @Test
    fun theSignsForBitsBindAsTheLanguageSays() {
        // In Go, Python and Rust before a comparison, in Java and JavaScript after it.
        assertEquals(listOf("a & b", "a & b == 0"), Code("a.go", "package a\nfunc f() {\n\tx := a &| b == 0\n}").texts)
        assertEquals(listOf("a & b", "a & b == 0"), Code("a.py", "def f():\n    x = a &| b == 0\n").texts)
        assertEquals(listOf("b == 0", "a & b == 0"), Code("a.js", "function f() {\n  const x = a & b =|= 0;\n}").texts)
    }

    @Test
    fun aLineOfPythonGoesOnBehindABackslash() {
        assertEquals(listOf("a + b"), Code("a.py", "def f():\n    x = a +| b\n    -c\n").texts)
        assertEquals("a + \\\n        b", Code("a.py", "def f():\n    x = a +| \\\n        b\n").texts.last())
    }

    @Test
    fun namesThatAreDeclaredOrSetAreNoExpressions() {
        for (text in listOf("fun f() {\n    val na|me = 1\n}", "fun f() {\n    a.na|me = 1\n}", "fun f(na|me: Int) {\n}", "fun f() {\n    g(na|me = 1)\n}", "import a.b|.c\n", "class Cu|p\n"))
            assertEquals(emptyList(), kotlin(text).texts, text)
        assertEquals(emptyList(), Code("a.java", "class A {\n  void f() {\n    String na|me = x;\n  }\n}").texts)
    }

    @Test
    fun aTemplateWithSeveralValuesEndsWhereItDoes() {
        assertEquals(listOf("`\${a}\${b}`"), Code("a.js", "function f() {\n  const x = `\${a}\${|b}`;\n  g(x);\n}\n").texts)
    }

    @Test
    fun aSelectionMustBeAWholeExpression() {
        assertEquals(listOf("b * c"), kotlin("fun f() {\n    val x = a + |b * c|\n}").texts)
        assertEquals(emptyList(), kotlin("fun f() {\n    val x = |a + b| * c\n}").texts)
        assertEquals(listOf("a + b"), kotlin("fun f() {\n    val x = |a + b| + c\n}").texts)
        assertEquals(emptyList(), kotlin("fun f() {\n    val x = a - |b - c|\n}").texts)
        assertEquals(emptyList(), kotlin("fun f() {\n    val x = a.|b()|\n}").texts)
        assertEquals(listOf("limit"), kotlin("fun f() {\n    val x = | limit |\n}").texts)
        assertEquals(listOf("12"), kotlin("fun f() {\n    val x = |12|\n}").texts)
    }

    @Test
    fun theVariableStandsBeforeItsStatement() {
        assertEquals("fun f() {\n    val items = cart.items\n    show(items, 1)\n}", kotlin("fun f() {\n    show(cart.it|ems, 1)\n}").of("cart.items"))
        // Over several lines, in a condition, behind an `else`.
        assertEquals(
            "fun f() {\n    val c = b.c\n    val x = a\n        .map(c)\n        .g()\n}",
            kotlin("fun f() {\n    val x = a\n        .map(b.|c)\n        .g()\n}").of("b.c"),
        )
        assertEquals(
            "fun f() {\n    val c = b.c\n    if (a) {\n        g()\n    } else if (c) {\n        h()\n    }\n}",
            kotlin("fun f() {\n    if (a) {\n        g()\n    } else if (b.|c) {\n        h()\n    }\n}").of("b.c"),
        )
        // Alone on its line it only gets a name.
        assertEquals("fun f() {\n    val first = users.first()\n    g()\n}", kotlin("fun f() {\n    users.fir|st()\n    g()\n}").of("users.first()"))
        // In a lambda on one line, after its parameters.
        assertEquals("fun f() {\n    a.map { user -> val name = user.name; g(name) }\n}", kotlin("fun f() {\n    a.map { user -> g(user.na|me) }\n}").of("user.name"))
        assertEquals("val size = a.b.size\nval x = size + 1\n", kotlin("val x = a.b.si|ze + 1\n").of("a.b.size"))
    }

    @Test
    fun everyOccurrenceBelowCanBecomeTheVariable() {
        val code = kotlin("fun f() {\n    g(cart.items)\n    show(cart.it|ems)\n    show(cart.items.size, other.cart.items)\n    cart.items = 2\n}\nfun g() = cart.items\n")
        assertEquals(2, code.extract.occurrences(code.found[0]).size)
        assertEquals("fun f() {\n    g(cart.items)\n    val items = cart.items\n    show(items)\n    show(items.size, other.cart.items)\n    cart.items = 2\n}\nfun g() = cart.items\n", code.of("cart.items", all = true))
        // `a + b` is no part of `a + b * c`.
        // Python's functions end without a bracket.
        val python = Code("a.py", "def f(a):\n    if a:\n        g(a.it|ems)\n        h(a.items)\n    h(a.items)\n\ndef g(a):\n    h(a.items)\n")
        assertEquals("def f(a):\n    if a:\n        items = a.items\n        g(items)\n        h(items)\n    h(a.items)\n\ndef g(a):\n    h(a.items)\n", python.of("a.items", all = true))
        val sum = kotlin("fun f() {\n    g(|a + b|)\n    g(a + b * c)\n    g(a + b, 1)\n}")
        assertEquals("fun f() {\n    val value = a + b\n    g(value)\n    g(a + b * c)\n    g(value, 1)\n}", sum.of("a + b", all = true))
    }

    @Test
    fun theNameFitsAndIsNew() {
        assertEquals("fun f(user: User): Int {\n    val user1 = repo.getUser(1)\n    g(user1)\n}", kotlin("fun f(user: User): Int {\n    g(repo.getUs|er(1))\n}").of("repo.getUser(1)"))
        assertEquals("fun f() {\n    val maxSize = A.MAX_SIZE\n    g(maxSize)\n}", kotlin("fun f() {\n    g(A.MAX|_SIZE)\n}").of("A.MAX_SIZE"))
        assertEquals("fun f() {\n    val text = \"tea\"\n    g(text)\n}", kotlin("fun f() {\n    g(\"te|a\")\n}").of("\"tea\""))
        assertEquals("fun f() {\n    val number = 12\n    g(number)\n}", kotlin("fun f() {\n    g(1|2)\n}").of("12"))
    }

    @Test
    fun whereItCannotStandItSaysWhy() {
        val block = "Put braces around this statement first"
        for (text in listOf(
            "fun f() = a.b|.c", "fun f() {\n    if (x) g(a.b|)\n}", "fun f() {\n    if (x) g()\n    else g(a.b|)\n}",
            "fun f() {\n    when (x) {\n        1 -> g(a.b|)\n    }\n}", "class A {\n    val x: Int\n        get() = a.b|\n}",
        )) assertEquals(block, kotlin(text).why("a.b"), text)
        for (text in listOf("fun f(x: Int = a.b|) {\n}", "fun f() {\n    when (x) {\n        a.b|, 2 -> g()\n    }\n}", "@Named(\"a.b|\")\nclass A\n")) assertEquals("No variable can be declared here", kotlin(text).why(), text)
        assertEquals("The loop works this out again each time", kotlin("fun f() {\n    while (a.ne|xt()) {\n    }\n}").why())
        assertEquals(null, kotlin("fun f() {\n    for (x in a.ne|xt()) {\n    }\n}").why())
        assertEquals(block, Code("a.js", "const x = list.map(x => x.na|me)\n").why())
        assertEquals("No variable can be declared here", Code("A.java", "class A {\n    int x = b.c|();\n}\n").why())
        assertEquals("The loop works this out again each time", Code("A.java", "class A {\n  void f() {\n    for (int i = 0; i < a.si|ze(); i++) {\n    }\n  }\n}\n").why())
        assertEquals("Give this statement lines of its own first", Code("a.py", "def f():\n    if x: g(a.b|)\n").why())
    }

    // Found by trying it at some 2,500 places of real code and reading the results with the languages' own parsers.
    @Test
    fun whatRealCodeLooksLike() {
        // Go and Rust have no parentheses around a condition, whose block is no part of it.
        assertEquals(listOf("n > 0"), Code("a.go", "package a\n\nfunc f() {\n\tif n := g(); n >| 0 {\n\t\th()\n\t}\n}\n").texts)
        assertEquals(emptyList(), Code("a.go", "package a\n\nfunc f() {\n\tif ok {|\n\t\th()\n\t}\n}\n").texts)
        assertEquals("package a\n\nfunc f() {\n\ttext := \"a b\"\n\tall := []struct{ in string }{\n\t\t{text},\n\t}\n}\n", Code("a.go", "package a\n\nfunc f() {\n\tall := []struct{ in string }{\n\t\t{\"a| b\"},\n\t}\n}\n").of("\"a b\""))
        // Without the parentheses it stood in, a value over two lines gets its own.
        assertEquals("def f():\n    value = (a.b\n            and c)\n    if (value):\n        g()\n", Code("a.py", "def f():\n    if (a.b\n            an|d c):\n        g()\n").of("a.b\n            and c"))
        assertEquals(listOf("'tea '\n      'milk'"), Code("a.py", "def f():\n    g('te|a '\n      'milk')\n").texts)
        // What gets a value there is none itself.
        assertEquals("No variable can be declared here", Code("a.js", "function f() {\n  const { size = 1|2 } = cup\n}\n").why())
        assertEquals("fun f() {\n    boil(4)\n    val boil1 = boil(4)\n    fun boil(4)\n}", kotlin("fun f() {\n    boil(4)\n    bo|il(4)\n    fun boil(4)\n}").of("boil(4)", all = true))
        // A condition over lines, whose sign begins the next one.
        assertEquals("function f() {\n  const c1 = b.c;\n  return a\n    ? c\n    : c1;\n}\n", Code("a.js", "function f() {\n  return a\n    ? c\n    : b.|c;\n}\n").of("b.c"))
        // Types in angle brackets are no comparison.
        assertEquals(emptyList(), Code("a.cpp", "int f() {\n    return cast<int, lo|ng>(1);\n}\n").texts)
    }

    @Test
    fun java() {
        val text = "class A {\n    void f(List<User> users) {\n        g();\n        if (users.get(0).getName().isEmpty() && ready) {\n            g();\n        }\n    }\n}\n"
        val code = Code("A.java", text.replace("getName", "getNa|me"))
        assertEquals(listOf("users.get(0).getName()", "users.get(0).getName().isEmpty()", "users.get(0).getName().isEmpty() && ready"), code.texts)
        assertEquals(text.replace("        if (users.get(0).getName()", "        var name = users.get(0).getName();\n        if (name"), code.of("users.get(0).getName()"))
        assertEquals("class A {\n    void f() {\n        var user = new User(1);\n    }\n}\n", Code("A.java", "class A {\n    void f() {\n        new Us|er(1);\n    }\n}\n").of("new User(1)"))
        assertEquals("class A {\n    void f() {\n        var size = b.size();\n        long a =\n            (long) size;\n    }\n}\n", Code("A.java", "class A {\n    void f() {\n        long a =\n            (long) b.si|ze();\n    }\n}\n").of("b.size()"))
    }

    @Test
    fun otherLanguages() {
        assertEquals("const { a } = b;\nfunction f() {\n  const items = cart.items;\n  return { all: items, one: [1] };\n}\n", Code("a.js", "const { a } = b;\nfunction f() {\n  return { all: cart.it|ems, one: [1] };\n}\n").of("cart.items"))
        assertEquals("function f() {\n  const items = cart.items\n  return items\n}\nf()\ng()\nh()\ni()\nj()\n", Code("a.ts", "function f() {\n  return cart.it|ems\n}\nf()\ng()\nh()\ni()\nj()\n").of("cart.items"))
        assertEquals("def f(cart):\n    items = cart.get_items()\n    if not items:\n        return 1\n", Code("a.py", "def f(cart):\n    if not cart.get_it|ems():\n        return 1\n").of("cart.get_items()"))
        assertEquals("package a\n\nfunc f() {\n\tlen1 := len(cart.Items)\n\tif x := g(); len1 > x {\n\t}\n}\n", Code("a.go", "package a\n\nfunc f() {\n\tif x := g(); le|n(cart.Items) > x {\n\t}\n}\n").of("len(cart.Items)"))
        assertEquals("package a\n\nfunc f() {\n\titems := cart.Items\n\tfor _, i := range items {\n\t}\n}\n", Code("a.go", "package a\n\nfunc f() {\n\tfor _, i := range cart.It|ems {\n\t}\n}\n").of("cart.Items"))
        assertEquals("fn f() {\n    let items = cart.items()?;\n    println!(\"{}\", items);\n}\n", Code("a.rs", "fn f() {\n    println!(\"{}\", cart.it|ems()?);\n}\n").of("cart.items()?"))
        assertEquals("class A\n{\n    void F()\n    {\n        var items = cart.Items;\n        G(new Cup { Size = items });\n    }\n}\n", Code("a.cs", "class A\n{\n    void F()\n    {\n        G(new Cup { Size = cart.It|ems });\n    }\n}\n").of("cart.Items"))
        assertEquals("#include <x.h>\n\nint f() {\n    auto next = cup->next;\n    return next->size;\n}\n", Code("a.cpp", "#include <x.h>\n\nint f() {\n    return cup->ne|xt->size;\n}\n").of("cup->next"))
        assertNotEquals(emptyList(), Code("a.ts", "const x = a ?? b.|c\n").texts)
    }

    @Test
    fun brokenCodeDoesNoHarm() {
        val text = "fun f() {\n    val a = b.c(d, { x -> x[1 }\n    if (a ) } else g(<h, \"i\${j}\n  k.l( = 3; }\n"
        for (i in 0..text.length) {
            val rope = Rope.of(text)
            for (name in listOf("a.kt", "a.java", "a.ts", "a.py", "a.go", "a.rs", "a.cs", "a.c")) {
                val extract = ExtractVariable(Highlighter(rope, Tokenizer.forFile(name)))
                for (until in listOf(i, minOf(text.length, i + 5))) for (found in extract.expressions(i, until)) {
                    if (extract.refusal(found) == null) applyEdits(rope, extract.extract(found, all = true).edits)
                }
            }
        }
    }

    @Test
    fun whatIsStillToBeWrittenIsNoExpression() {
        assertEquals(emptyList(), kotlin("fun f() = shop(1)|.").texts)
        assertEquals(emptyList(), Code("a.go", "{|").texts)
        // `a.b.c...` around one caret: no more of them than a list can show.
        assertEquals(true, kotlin("val x = |a" + ".b".repeat(5_000)).texts.size in 10..100)
    }

    @Test
    fun anEscapedBraceOfPythonEndsWithItsString() {
        for (text in listOf("f'{{'", "f'{a}{{'", "f'{{{a}'", "f'{{{{ }}'", "f'}}'")) {
            assertEquals(listOf("cup.size", "$text + cup.size"), Code("a.py", "def f(a, cup):\n    x = $text + cup.si|ze\n").texts, text)
        }
    }
}
