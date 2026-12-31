package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class RenameLocalTest {
    // [code] with the name at `|` renamed to [new], or why it cannot be.
    private fun renamed(file: String, code: String, new: String): String {
        val offset = code.indexOf('|')
        val rope = Rope.of(code.removeRange(offset, offset + 1))
        val found = RenameLocal(Highlighter(rope, Tokenizer.forFile(file))).at(offset)
        val why = found.refusal ?: found.problem(new)
        return why ?: applyEdits(rope, found.edits(new)).toString()
    }

    private fun check(file: String, new: String, before: String, after: String) = assertEquals(after, renamed(file, before, new), before)

    @Test
    fun kotlin() {
        check("A.kt", "mug", "fun f() {\n    val c|up = 1\n    print(cup + a.cup)\n}\nval cup = 2\n", "fun f() {\n    val mug = 1\n    print(mug + a.cup)\n}\nval cup = 2\n")
        // From a use, and in strings.
        check("A.kt", "mug", "fun f(cup: Int) = g(\"\$cup \${cup + 1} \\\$cup cup\", cu|p)", "fun f(mug: Int) = g(\"\$mug \${mug + 1} \\\$cup cup\", mug)")
        check("A.kt", "mug", "fun f(cup: Cup) = \"\${g(cup = c|up.cup, \"\$cup\")}\"", "fun f(mug: Cup) = \"\${g(cup = mug.cup, \"\$mug\")}\"")
        // One of the same name further in is another one.
        check("A.kt", "mug", "fun f(cu|p: Int) {\n    g(cup) { cup -> h(cup) }\n    val cup = cup + 1\n    h(cup)\n}", "fun f(mug: Int) {\n    g(mug) { cup -> h(cup) }\n    val cup = mug + 1\n    h(cup)\n}")
        check("A.kt", "mug", "fun f(cup: Int) {\n    g(cup) { cu|p -> h(cup) }\n    h(cup)\n}", "fun f(cup: Int) {\n    g(cup) { mug -> h(mug) }\n    h(cup)\n}")
        // A function of the same name.
        check("A.kt", "top", "fun f(a: Int) {\n    val ma|x = max(a, 1)\n    print(max(max, 2))\n}", "fun f(a: Int) {\n    val top = max(a, 1)\n    print(max(top, 2))\n}")
        check("A.kt", "then", "fun f(do|ne: () -> Unit) {\n    done()\n}", "fun f(then: () -> Unit) {\n    then()\n}")
        check("A.kt", "brew", "fun f() {\n    fun bo|il() = 1\n    boil()\n}", "fun f() {\n    fun brew() = 1\n    brew()\n}")
        check("A.kt", "brew", "fun f() {\n    fun bo|il(a: () -> Unit) = a()\n    boil { return@boil }\n}", "fun f() {\n    fun brew(a: () -> Unit) = a()\n    brew { return@brew }\n}")
        // Kotlin's functions between two values are none of a variable's name, and what stands behind them is.
        check("A.kt", "end", "fun f(t|o: Int) = 1 to to - 1", "fun f(end: Int) = 1 to end - 1")
        check("A.kt", "end", "fun f(la|st: Int) = if (a) 1 to last else null", "fun f(end: Int) = if (a) 1 to end else null")
        // Up to where it is known: past a lambda, a line that gives nothing back, and in the condition of a loop.
        check("A.kt", "mug", "fun f() {\n    for (c|up in cups) a.getOrPut(1) { B() } += cup\n    g(cup)\n}", "fun f() {\n    for (mug in cups) a.getOrPut(1) { B() } += mug\n    g(cup)\n}")
        check("A.kt", "mug", "fun f() = g { a ->\n    val c|up = a ?: return@g\n    val b = cup\n}", "fun f() = g { a ->\n    val mug = a ?: return@g\n    val b = mug\n}")
        check("A.kt", "mug", "fun f() {\n    do {\n        val c|up = g()\n    } while (cup > 1)\n    h(cup)\n}", "fun f() {\n    do {\n        val mug = g()\n    } while (mug > 1)\n    h(cup)\n}")
        // What calls it by its name, and what the comment says about it.
        check(
            "A.kt", "many",
            "/**\n * Boils [size] cups.\n * @param size how many\n * @param sizes more\n */\nfun boil(si|ze: Int, sizes: Int) = size\n\nval a = boil(size = 3, sizes = 4)\nval b = pour(size = 3)\n",
            "/**\n * Boils [many] cups.\n * @param many how many\n * @param sizes more\n */\nfun boil(many: Int, sizes: Int) = many\n\nval a = boil(many = 3, sizes = 4)\nval b = pour(size = 3)\n",
        )
    }

    @Test
    fun aSentenceOfACommentKeepsItsWords() {
        check(
            "A.kt", "thing",
            "/**\n * What an item is. The item goes in, see [item].\n * @param item the item\n */\nfun put(it|em: Int) {\n    // The item is new.\n    g(item)\n}\n",
            "/**\n * What an item is. The item goes in, see [thing].\n * @param thing the item\n */\nfun put(thing: Int) {\n    // The item is new.\n    g(thing)\n}\n",
        )
    }

    @Test
    fun whatOthersSeeIsLeftAlone() {
        val no = "Without a language server only names inside a function can be renamed"
        for ((file, code) in listOf(
            "A.kt" to "val cu|p = 1", "A.kt" to "class A(val cu|p: Int)", "A.kt" to "class A private constructor(private val cu|p: Int)", "A.kt" to "class A {\n    fun Str|ing.b() = 1\n}", "A.kt" to "class A(cu|p: Int) { val a = cup }", "A.kt" to "class A {\n    val cu|p = 1\n}",
            "A.kt" to "fun f() = a.cu|p", "A.kt" to "fun f() = g(cu|p = 1)", "A.kt" to "fun cu|p() = 1", "A.kt" to "val a = object : B {\n    val cu|p = 1\n}",
            "A.java" to "class A {\n    int cu|p;\n}", "A.java" to "record A(int cu|p) { }", "A.java" to "class A {\n    void cu|p() { }\n}",
            "A.cs" to "class A {\n    int Cu|p { get; }\n}", "A.cs" to "class A {\n    bool Cu|p => true;\n}", "A.cs" to "class A<T>(int cu|p) { }", "A.cs" to "class A {\n    void F(List<(int Cu|p, int B)> a) { }\n}", "a.go" to "package a\n\nvar cu|p = 1\n", "a.py" to "cu|p = 1\n", "a.py" to "class A:\n    cu|p = 1\n",
            "a.ts" to "const cu|p = 1", "a.ts" to "class A {\n    constructor(private cu|p: number) {}\n}", "a.js" to "function f() {\n    return { cu|p: 1 }\n}",
        )) assertEquals(no, renamed(file, code, "mug"), code)
        assertEquals("cup is known outside of this function as well", renamed("a.py", "def f():\n    global cup\n    cu|p = 1\n", "mug"))
        assertEquals("No name here", renamed("A.kt", "fun f() = |1", "mug"))
    }

    @Test
    fun theNewNameHasToFit() {
        val code = "fun f(cu|p: Int, pot: Int) {\n    val jug = cup + lid\n}\n\nfun g(kettle: Int) = kettle"
        assertEquals("pot is already declared here", renamed("A.kt", code, "pot"))
        assertEquals("jug already means something here", renamed("A.kt", code, "jug"))
        assertEquals("lid already means something here", renamed("A.kt", code, "lid"))
        assertEquals("val is not a name here", renamed("A.kt", code, "val"))
        assertEquals("a b is not a name here", renamed("A.kt", code, "a b"))
        assertEquals("1a is not a name here", renamed("A.kt", code, "1a"))
        assertEquals("fun f(kettle: Int, pot: Int) {\n    val jug = kettle + lid\n}\n\nfun g(kettle: Int) = kettle", renamed("A.kt", code, "kettle"))
        assertEquals("mug already means something here", renamed("A.kt", "fun f(cu|p: Int) = \"\$mug\"", "mug"))
        assertEquals("Calls of boil say size, and there is more than one boil", renamed("A.kt", "fun boil(si|ze: Int) = 1\nfun boil(size: Long) = 2\nval a = boil(size = 3)", "many"))
    }

    @Test
    fun javaAndCSharp() {
        check(
            "A.java", "mug", "class A {\n    /** @param cup one */\n    int f(int c|up) {\n        cup();\n        return this.cup + cup + map(cup -> cup + 1);\n    }\n}",
            "class A {\n    /** @param mug one */\n    int f(int mug) {\n        cup();\n        return this.cup + mug + map(cup -> cup + 1);\n    }\n}",
        )
        check("A.java", "mug", "class A {\n    void f() {\n        for (int c|up = 0; cup < 3; cup++) g(cup);\n        for (int cup : cups) g(cup);\n    }\n}", "class A {\n    void f() {\n        for (int mug = 0; mug < 3; mug++) g(mug);\n        for (int cup : cups) g(cup);\n    }\n}")
        check(
            "A.cs", "mug", "class A {\n    string F(int c|up) {\n        G(cup: cup);\n        var a = new { cup, b = cup };\n        var t = (cup, 1);\n        return $\"{{cup}} {cup:cup} {cup + 1}\";\n    }\n    string b = F(cup: 1);\n}",
            "class A {\n    string F(int mug) {\n        G(cup: mug);\n        var a = new { cup = mug, b = mug };\n        var t = (cup: mug, 1);\n        return $\"{{cup}} {mug:cup} {mug + 1}\";\n    }\n    string b = F(mug: 1);\n}",
        )
        check("A.cs", "mug", "class A {\n    int F(int c|up) => cup + 1;\n    int b = F(cup: 1);\n}", "class A {\n    int F(int mug) => mug + 1;\n    int b = F(mug: 1);\n}")
        check("A.cs", "mug", "class A {\n    void F(object a) {\n        switch (a, 1) {\n            case (Cup c|up, 1): G(cup); break;\n        }\n    }\n}", "class A {\n    void F(object a) {\n        switch (a, 1) {\n            case (Cup mug, 1): G(mug); break;\n        }\n    }\n}")
        // Known above its place too.
        check("A.cs", "Brew", "class A {\n    void F() {\n        Boil();\n        void Bo|il() { Boil(); }\n    }\n}", "class A {\n    void F() {\n        Brew();\n        void Brew() { Brew(); }\n    }\n}")
    }

    @Test
    fun scripts() {
        check("a.js", "mug", "function f({ c|up, a: b }) {\n    return { cup, b: cup, cup() { return cup } }\n}", "function f({ cup: mug, a: b }) {\n    return { cup: mug, b: mug, cup() { return mug } }\n}")
        check("a.ts", "mug", "function f() {\n    const { cup = 1 } = pot\n    g(`\${c|up} cup \${`\${cup}`} \${{ cup }}`)\n}", "function f() {\n    const { cup: mug = 1 } = pot\n    g(`\${mug} cup \${`\${mug}`} \${{ cup: mug }}`)\n}")
        // Known in all of its block, `var` in all of the function.
        check("a.ts", "mug", "function f() {\n    const a = () => cup\n    let c|up = 1\n    if (a) { let cup = 2; g(cup) }\n}", "function f() {\n    const a = () => mug\n    let mug = 1\n    if (a) { let cup = 2; g(cup) }\n}")
        check("a.js", "mug", "function f() {\n    for (var c|up = 0; cup < 3; cup++) g(cup)\n    for (var cup = 0; cup < 3; cup++) g(cup)\n}", "function f() {\n    for (var mug = 0; mug < 3; mug++) g(mug)\n    for (var mug = 0; mug < 3; mug++) g(mug)\n}")
        check("a.tsx", "mug", "function F(c|up: string) {\n    return <A cup={cup}>cup</A>\n}", "function F(mug: string) {\n    return <A cup={mug}>cup</A>\n}")
        check("a.tsx", "mug", "function F(c|up: string) {\n    return <A a=\"1\"><B cup />cup {cup} <b>cup</b> cup</A> + cup\n}", "function F(mug: string) {\n    return <A a=\"1\"><B cup />cup {mug} <b>cup</b> cup</A> + mug\n}")
        // On one line, as a minifier writes it, and a function that only knows itself.
        check("a.js", "mug", "function f(){function a(){}function c|up(){}return cup()}", "function f(){function a(){}function mug(){}return mug()}")
        check("a.js", "mug", "function f() {\n    g(function c|up() { cup() })\n    cup()\n}", "function f() {\n    g(function mug() { mug() })\n    cup()\n}")
        check("a.ts", "mug", "function f(c|up: number) {\n    const a: { cup: number; b: string } = { cup: cup, b: '' }\n}", "function f(mug: number) {\n    const a: { cup: number; b: string } = { cup: mug, b: '' }\n}")
    }

    @Test
    fun go() {
        check("a.go", "mug", "package a\n\nfunc f(c|up int) {\n\ta := Cup{cup: cup}\n\tif cup := g(cup); cup > 1 {\n\t\th(cup)\n\t}\n}\n", "package a\n\nfunc f(mug int) {\n\ta := Cup{cup: mug}\n\tif cup := g(mug); cup > 1 {\n\t\th(cup)\n\t}\n}\n")
        // The second `:=` gives the same variable a value; a type is no variable.
        check("a.go", "why", "package a\n\nfunc f() {\n\ta, e|rr := g()\n\tb, err := h(a)\n\treturn b, err\n}\n", "package a\n\nfunc f() {\n\ta, why := g()\n\tb, why := h(a)\n\treturn b, why\n}\n")
        check("a.go", "to", "package a\n\nfunc f(u|rl url.URL) {\n\tg(url)\n}\n", "package a\n\nfunc f(to url.URL) {\n\tg(to)\n}\n")
    }

    @Test
    fun python() {
        check(
            "a.py", "mug", "def f(cup, a=cup):\n    \"\"\"Boils.\n\n    :param cup: one\n    \"\"\"\n    b = [cup for cup in c|up]\n    return g(cup=cup) + f\"{cup} {{cup}} {cup:cup}{cup!r}\"\n\nf(cup=1)\n",
            "def f(mug, a=cup):\n    \"\"\"Boils.\n\n    :param mug: one\n    \"\"\"\n    b = [cup for cup in mug]\n    return g(cup=mug) + f\"{mug} {{cup}} {mug:cup}{mug!r}\"\n\nf(mug=1)\n",
        )
        // Known in the whole function, also in those further in.
        check("a.py", "mug", "def f():\n    if a:\n        c|up = 1\n    else:\n        cup = 2\n    def g():\n        return cup\n    def h(cup):\n        return cup\n    return self.cup + cup\n", "def f():\n    if a:\n        mug = 1\n    else:\n        mug = 2\n    def g():\n        return mug\n    def h(cup):\n        return cup\n    return self.cup + mug\n")
        // Twice in one pattern, and what a decorator begins with.
        check("a.py", "x", "def f(a):\n    return {b for b, _|, _ in a}\n", "def f(a):\n    return {b for b, x, x in a}\n")
        check("a.py", "tools", "def f(a):\n    import functools as c|up\n    @cup.wraps(a)\n    def g(): pass\n", "def f(a):\n    import functools as tools\n    @tools.wraps(a)\n    def g(): pass\n")
        check("a.py", "x", "def f(a):\n    return map(lambda c|up, b=cup: cup + b, a)\n", "def f(a):\n    return map(lambda x, b=cup: x + b, a)\n")
    }
}
