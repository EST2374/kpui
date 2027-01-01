package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InlineVariableTest {
    private fun at(name: String, text: String): Pair<Rope, Inlining> {
        val rope = Rope.of(text.replace("|", ""))
        return rope to InlineVariable(Highlighter(rope, Tokenizer.forFile(name))).at(text.indexOf('|'))
    }

    private fun inline(name: String, text: String, all: Boolean = true): String {
        val (rope, found) = at(name, text)
        assertEquals(null, found.refusal, text)
        return applyEdits(rope, found.edits(all).sortedBy { it.start }).toString()
    }

    private fun why(name: String, text: String): String? = at(name, text).second.refusal

    @Test
    fun theValueTakesThePlaceOfTheVariable() {
        assertEquals("fun f() {\n    show(cart.items, 1)\n    g(cart.items.size)\n}", inline("a.kt", "fun f() {\n    val it|ems = cart.items\n    show(items, 1)\n    g(items.size)\n}"))
        // From where it is used, there alone or everywhere.
        assertEquals("fun f() {\n    val items = cart.items\n    show(cart.items, 1)\n    g(items.size)\n}", inline("a.kt", "fun f() {\n    val items = cart.items\n    show(it|ems, 1)\n    g(items.size)\n}", all = false))
        assertEquals(2, at("a.kt", "fun f() {\n    val items = cart.items\n    show(it|ems, 1)\n    g(items.size)\n}").second.uses)
        assertTrue(at("a.kt", "fun f() {\n    val items = cart.items\n    show(it|ems, 1)\n}").second.isAtUse)
        // A call that is made more than once then.
        assertTrue(at("a.kt", "fun f() {\n    val |x = load()\n    g(x, x)\n}").second.repeats)
        assertFalse(at("a.kt", "fun f() {\n    val |x = load()\n    g(x)\n}").second.repeats)
        assertFalse(at("a.kt", "fun f() {\n    val |x = a.b[1]\n    g(x, x)\n}").second.repeats)
        // With a type, over lines, and another's name left alone.
        assertEquals("fun f() {\n    show(a\n        .b(), x.sum, sum = 1)\n}", inline("a.kt", "fun f() {\n    val s|um: Int = a\n        .b()\n    show(sum, x.sum, sum = 1)\n}"))
        assertEquals("fun f() {\n    a.map { user -> g(user.name) }\n}", inline("a.kt", "fun f() {\n    a.map { user -> val na|me = user.name; g(name) }\n}"))
    }

    @Test
    fun parenthesesWhereTheyAreNeeded() {
        assertEquals("fun f() {\n    g((a + b) * 2, a + b, (a + b).c)\n    return a + b\n}", inline("a.kt", "fun f() {\n    val s|um = a + b\n    g(sum * 2, sum, sum.c)\n    return sum\n}"))
        assertEquals("fun f() {\n    g((if (a) 1 else 2) + 1)\n}", inline("a.kt", "fun f() {\n    val |x = if (a) 1 else 2\n    g(x + 1)\n}"))
        assertEquals("fun f() {\n    g(a.b(1) * 2)\n}", inline("a.kt", "fun f() {\n    val |x = a.b(1)\n    g(x * 2)\n}"))
    }

    @Test
    fun stringsWithCodeInThem() {
        assertEquals("fun f() {\n    g(\"\${a.b} and \${a.b.c} \$xy\")\n}", inline("a.kt", "fun f() {\n    val |x = a.b\n    g(\"\$x and \${x.c} \$xy\")\n}"))
        assertEquals("function f() {\n  g(`\${a + b} \${(a + b) * 2}`)\n}\n", inline("a.js", "function f() {\n  const |x = a + b\n  g(`\${x} \${x * 2}`)\n}\n"))
        assertEquals("x is used in a string", why("a.rs", "fn f() {\n    let |x = a.b;\n    println!(\"{x}\");\n}\n"))
        assertEquals("x is used in a string", why("a.py", "def f():\n    |x = a.b\n    print(f\"{x}\")\n"))
    }

    @Test
    fun whatCannotGoSaysWhy() {
        assertEquals("No local variable here", why("a.kt", "val |x = 1\nval y = x\n"))
        assertEquals("No local variable here", why("a.kt", "class A {\n    val |x = 1\n    fun f() = x\n}\n"))
        assertEquals("No local variable here", why("a.kt", "fun f(|x: Int) {\n    g(x)\n}\n"))
        assertEquals("x gets another value further down", why("a.kt", "fun f() {\n    var |x = 1\n    x += 2\n    g(x)\n}\n"))
        assertEquals("x is declared again further down", why("a.kt", "fun f() {\n    val |x = 1\n    a.map { x -> x + 1 }\n}\n"))
        assertEquals("x is changed further down", why("a.kt", "fun f() {\n    val |x = FloatArray(3)\n    x[1] = 2f\n    g(x)\n}\n"))
        assertEquals("x is changed further down", why("a.c", "void f() {\n    Cup |x = cup;\n    x.size = 2;\n    g(x);\n}\n"))
        assertEquals("x can change further down", why("a.rs", "fn f() {\n    let mut |x = a.iter();\n    g(x);\n}\n"))
        assertEquals("b gets another value before x is used", why("a.kt", "fun f() {\n    val |x = b.c\n    b = d\n    g(x)\n}\n"))
        assertEquals("x is not used", why("a.kt", "fun f() {\n    val |x = 1\n}\n"))
        assertEquals("x has no value where it is declared", why("a.kt", "fun f() {\n    val |x by lazy { 1 }\n    g(x)\n}\n"))
        assertEquals("x has no value where it is declared", why("A.java", "class A {\n  void f() {\n    int |x;\n    x = 1;\n    g(x);\n  }\n}\n"))
        assertEquals("Declare a on its own first", why("a.js", "function f() {\n  let |a = 1, b = 2\n  g(a, b)\n}\n"))
        assertEquals("x is used outside of this block as well", why("a.py", "def f():\n    if a:\n        |x = 1\n        g(x)\n    return x\n"))
        assertEquals("No local variable here", why("a.py", "class A:\n    |x = 1\n    y = x\n"))
    }

    @Test
    fun otherLanguages() {
        assertEquals("class A {\n  void f() {\n    g(b.size());\n  }\n}\n", inline("A.java", "class A {\n  void f() {\n    final List<String> |x = b.size();\n    g(x);\n  }\n}\n"))
        assertEquals("class A\n{\n    void F()\n    {\n        G(b.Size, x: 1);\n    }\n}\n", inline("a.cs", "class A\n{\n    void F()\n    {\n        var |x = b.Size;\n        G(x, x: 1);\n    }\n}\n"))
        assertEquals("function f() {\n  return { items: cart.items, all: cart.items }\n}\n", inline("a.ts", "function f() {\n  const it|ems: Item[] = cart.items\n  return { items, all: items }\n}\n"))
        assertEquals("package a\n\nfunc f() {\n\tg(len(b))\n}\n", inline("a.go", "package a\n\nfunc f() {\n\t|n := len(b)\n\tg(n)\n}\n"))
        assertEquals("fn f() {\n    g(b.len());\n}\n", inline("a.rs", "fn f() {\n    let |n = b.len();\n    g(n);\n}\n"))
        assertEquals("def f(b):\n    for i in b.items():\n        g(i)\n", inline("a.py", "def f(b):\n    |x = b.items()\n    for i in x:\n        g(i)\n"))
        assertEquals("int f() {\n    return b->n * 2;\n}\n", inline("a.c", "int f() {\n    int |n = b->n;\n    return n * 2;\n}\n"))
    }

    @Test
    fun namesOfOthersStay() {
        assertEquals("function f() {\n  g({ size() { return 1 }, get size() { return a.b } })\n}\n", inline("a.js", "function f() {\n  const |size = a.b\n  g({ size() { return 1 }, get size() { return size } })\n}\n"))
        assertEquals("fn f() {\n    while (Cup { size: 1 }).size > 0 {\n        g(Cup { size: 1 });\n    }\n}\n", inline("a.rs", "fn f() {\n    let |x = Cup { size: 1 };\n    while x.size > 0 {\n        g(x);\n    }\n}\n"))
        assertEquals("fun f() {\n    p.a.size = 1\n}\n", inline("a.kt", "fun f() {\n    val |x = p.a\n    x.size = 1\n}\n"))
    }

    @Test
    fun extractingAndInliningGoBothWays() {
        val text = "fun f() {\n    g(1)\n    show(cart.items, 1)\n    g(cart.items.size)\n}"
        val rope = Rope.of(text)
        val extract = ExtractVariable(Highlighter(rope, KotlinTokenizer))
        val made = extract.extract(extract.expressions(text.indexOf("items"), text.indexOf("items"))[0], all = true)
        val after = applyEdits(rope, made.edits)
        val back = InlineVariable(Highlighter(after, KotlinTokenizer)).at(made.names[0].first)
        assertEquals(text, applyEdits(after, back.edits(all = true).sortedBy { it.start }).toString())
    }

    @Test
    fun brokenCodeDoesNoHarm() {
        val text = "fun f() {\n    val a = b.c(d, { x -> a[1 }\n    if (a ) } else g(<a, \"i\${a}\n  var a( = a; let a = a }\n"
        val rope = Rope.of(text)
        for (name in listOf("a.kt", "a.java", "a.ts", "a.py", "a.go", "a.rs", "a.cs", "a.c")) {
            val inline = InlineVariable(Highlighter(rope, Tokenizer.forFile(name)))
            for (i in 0..text.length) inline.at(i).let { if (it.refusal == null) applyEdits(rope, it.edits(all = true).sortedBy { e -> e.start }) }
        }
    }
}
