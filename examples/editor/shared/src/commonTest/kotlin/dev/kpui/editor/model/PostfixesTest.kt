package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** Postfix templates: which value stands before the dot, and what becomes of it. */
class PostfixesTest {
    // What Tab makes of [code], in which `|` is the caret, as is where it ends up; null for nothing.
    private fun write(file: String, code: String): String? {
        val caret = code.indexOf('|')
        val rope = Rope.of(code.removeRange(caret, caret + 1))
        val dot = rope.toString().lastIndexOf('.', caret - 1)
        val name = rope.substring(dot + 1, caret)
        val use = Postfixes.at(Highlighter(rope, Tokenizer.forFile(file)), dot, caret).firstOrNull { it.postfix.name == name } ?: return null
        val indent = rope.line(rope.lineOf(use.from)).takeWhile { it == ' ' }
        val made = use.expand(indent, "    ")
        val at = made.stops.firstOrNull()?.first ?: made.end
        return rope.substring(0, use.from) + made.text.substring(0, at) + "|" + made.text.substring(at) + rope.substring(use.until, rope.length)
    }

    private fun names(file: String, code: String): List<String> {
        val caret = code.indexOf('|')
        val rope = Rope.of(code.removeRange(caret, caret + 1))
        return Postfixes.at(Highlighter(rope, Tokenizer.forFile(file)), rope.toString().lastIndexOf('.', caret - 1), caret).map { it.postfix.name }
    }

    @Test
    fun aStatementOfKotlinBecomesWhatTheNameSays() {
        fun kt(code: String) = write("A.kt", code)
        assertEquals("fun f() {\n    if (user.isAdmin) {\n        |\n    }\n}", kt("fun f() {\n    user.isAdmin.if|\n}"))
        assertEquals("val |user = repository.getUser(1)", kt("repository.getUser(1).val|"))
        assertEquals("for (|user in users) {\n    \n}", kt("users.for|"))
        assertEquals("for (|city in map.cities.values()[0].cities) {\n    \n}", kt("map.cities.values()[0].cities.for|"))
        assertEquals("if (a == b && !c) {\n    |\n}", kt("a == b && !c.if|"))
        assertEquals("if (!(a == b)) {\n    |\n}", kt("a == b.else|"))
        assertEquals("if (!ready) {\n    |\n}", kt("ready.else|"))
        assertEquals("if ((a ?: b) == null) {\n    |\n}", kt("a ?: b.null|"))
        assertEquals("println(\"a \${b.c} \\n\")|", kt("\"a \${b.c} \\n\".sout|"))
        assertEquals("val |name = a + b", kt("a + b.val|"))
        // What is known to be there no longer needs its question mark.
        assertEquals("return user|", kt("user?.return|"))
        assertEquals("return user!!|", kt("user!!.return|"))
        assertEquals("for (|i in 0 until 10) {\n    \n}", kt("10.fori|"))
        assertEquals("for (|i in 0 until (a + 1)) {\n    \n}", kt("a + 1.fori|"))
    }

    @Test
    fun aStatementGoesOverSeveralLines() {
        assertEquals(
            "val a = 1\nfor (|item in list\n    .filter { it.a }\n    .map {\n        it.b\n    }) {\n    \n}",
            write("A.kt", "val a = 1\nlist\n    .filter { it.a }\n    .map {\n        it.b\n    }\n    .for|"),
        )
        assertEquals("a();\nreturn b\n    && c;|", write("A.java", "a();\nb\n    && c.return|"))
        assertEquals("x = 1\nreturn y|", write("a.py", "x = 1\ny.return|"))
        assertEquals("return \"\"\"a\n\n  b\"\"\"|", write("A.kt", "\"\"\"a\n\n  b\"\"\".return|"))
        // A comment between two statements is none of them.
        assertEquals("a()\n// b.\nreturn c|", write("A.kt", "a()\n// b.\nc.return|"))
    }

    @Test
    fun onlyAnExpressionOfItsOwnBecomesAStatement() {
        fun kt(code: String) = write("A.kt", code)
        for (code in listOf("val a = b.if|", "f(b.if|)", "f(1, b.if|)", "b.if| + 1", "return b.val|", "import a.b.if|", "package a.not|", ".if|", "x = .if|", "f(.not|)")) {
            assertEquals(null, kt(code), code)
        }
        assertEquals("val a = { b -> return c| }", kt("val a = { b -> c.return| }"))
        assertEquals("list.forEach { println(it)| }", kt("list.forEach { it.sout| }"))
        assertEquals("if (a) return b|", kt("if (a) b.return|"))
        assertEquals("if (a) b else return c|", kt("if (a) b else c.return|"))
        assertEquals(null, write("A.java", "String name.sout|"))
        assertEquals(null, write("a.txt", "name.if|"))
    }

    @Test
    fun aValueInTheMiddleIsTakenAlone() {
        fun kt(code: String) = write("A.kt", code)
        assertEquals("if (a && !b.c()|)", kt("if (a && b.c().not|)"))
        assertEquals("val x = f(1, (a + b)|)", kt("val x = f(1, a + b.par|)"))
        assertEquals("val x = a + |function(b[1].c { it })", kt("val x = a + b[1].c { it }.arg|"))
        assertEquals("val x = a + |function(listOf<Int>(1))", kt("val x = a + listOf<Int>(1).arg|"))
        assertEquals("val x = a + |function(\"b\".c)", kt("val x = a + \"b\".c.arg|"))
        assertEquals("int x = ((|Type) list.get(0)).y", write("A.java", "int x = list.get(0).cast|.y"))
        assertEquals("x = !p->ready()|;", write("a.cpp", "x = p->ready().not|;"))
    }

    @Test
    fun eachLanguageWritesItsOwn() {
        assertEquals("System.out.println(user);|", write("A.java", "user.sout|"))
        // Its semicolon is there already.
        assertEquals("System.out.println(user);|", write("A.java", "user.sout|;"))
        assertEquals("for (|var user : getUsers()) {\n    \n}", write("A.java", "getUsers().for|;"))
        assertEquals("if (user is not null)\n{\n    |\n}", write("A.cs", "user.nn|"))
        assertEquals("var |name = await client.LoadOrder(\$\"a {id} b\");", write("A.cs", "await client.LoadOrder(\$\"a {id} b\").var|"))
        assertEquals("for (const auto& |item : p->items()) {\n    \n}", write("a.cpp", "p->items().for|"))
        assertEquals("const |name = `a \${b + 1} c`;", write("a.ts", "`a \${b + 1} c`.const|"))
        assertEquals("a()\nb()\nc()\nd()\nconsole.log(e)|", write("a.js", "a()\nb()\nc()\nd()\ne.log|"))
        assertEquals("|open, err := os.Open(name)\nif err != nil {\n    return \n}", write("a.go", "os.Open(name).varerr|"))
        assertEquals("let |read = read()?;", write("a.rs", "read()?.let|"))
        assertEquals("if not (a or b):\n    |", write("a.py", "a or b.else|"))
        assertEquals("for |item in f:\n    ", write("a.py", "f.for|"))
    }

    @Test
    fun theListHasWhatStartsWithWhatIsTyped() {
        assertEquals(listOf("for", "fori"), names("A.kt", "users.fo|"))
        assertEquals(emptyList(), names("A.kt", "f(users.fo|)"))
        assertEquals(listOf("not", "nn", "null").sorted(), names("A.kt", "user.n|").sorted())
        for (file in listOf("A.kt", "A.java", "A.cs", "a.cpp", "a.ts", "a.go", "a.rs", "a.py")) {
            val all = Postfixes.of(Tokenizer.forFile(file)).map { it.name }
            assertEquals(all.distinct(), all, file)
        }
    }

    @Test
    fun aNameSaysWhatTheValueIs() {
        for ((value, name) in listOf("getUser()" to "user", "a.to_text(b.c)" to "text", "User(1)" to "user", "a.b" to "b", "b" to "name", "\"a\"" to "name", "a.class" to "name", "f[1]" to "f")) {
            assertEquals(name, Postfixes.nameFor(value), value)
        }
        for ((value, name) in listOf("users" to "user", "a.getCities()" to "city", "boxes" to "box", "userList" to "user", "address" to "item", "a.b" to "item")) {
            assertEquals(name, Postfixes.itemOf(value), value)
        }
    }
}
