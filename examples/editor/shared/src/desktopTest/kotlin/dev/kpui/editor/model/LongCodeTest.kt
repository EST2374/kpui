package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * Files nobody writes, but that are in a project: generated, cut off, or made to hold the editor
 * up. Each of these ended it with the end of the stack or took from seconds to a quarter of an
 * hour, where it reads every file of the project for its names or one of them for its classes.
 *
 * With the desktop's tests: what is told here is how long the JVM takes, and a browser ends a
 * test of this size after its two seconds whatever the code does.
 */
class LongCodeTest {
    @Test
    fun wordsBeforeADeclarationWithoutEndAreNoDeclaration() {
        // The patterns went one call deeper with every such word.
        val words = "public ".repeat(6_000)
        assertEquals(emptyList(), KotlinCode.classes(Rope.of(words)))
        assertEquals(emptyList(), KotlinCode.classes(Rope.of("class A {\n    ${words}val a = 1\n    constructor()\n}")).single().members)
        assertEquals(emptyList(), ImportSymbols.scan("/p/A.kt", Rope.of("package p\n${words}class A")))
        assertEquals(emptyList(), CppCode.classes(Rope.of("class A {\n${"inline ".repeat(6_000)}A();\n};")).single().constructors)
        // As many as anyone writes are read as before.
        assertEquals("A", KotlinCode.classes(Rope.of("public abstract sealed class A")).single().name)
        assertEquals(listOf("p.A", "p.f"), ImportSymbols.scan("/p/A.kt", Rope.of("package p\npublic data class A(val a: Int)\ninternal inline fun f() {}")).map { it.target })
        val shape = CppCode.classes(Rope.of("class Circle : public virtual  Shape {\npublic:\n    explicit constexpr Circle(double r);\n};")).single()
        assertEquals("Shape", shape.baseClass)
        assertEquals(listOf(listOf(CsParameter("double", "r"))), shape.constructors)
    }

    @Test
    fun aHeaderOfEmptyLinesIsScannedAtOnce() {
        val header = "#ifndef SHAPE_H\n#define SHAPE_H\n" + "\n".repeat(40_000) + "  #  define MAX_SHAPES 10\nstruct Point { int x; };\n#endif\n"
        var names = emptyList<String>()
        val took = measureTime { names = ImportSymbols.scan("/p/shape.h", Rope.of(header)).map { it.name } }
        assertEquals(listOf("Point", "MAX_SHAPES"), names)
        assertTrue(took < 5.seconds, "took $took")
        // A name on the next line is not the macro's.
        assertEquals(listOf("Point"), ImportSymbols.scan("/p/a.h", Rope.of("#define\nstruct Point { int x; };\n")).map { it.name })
    }

    @Test
    fun aStatementOfColonsInAClassIsReadAtOnce() {
        var classes = emptyList<CsClass>()
        val took = measureTime { classes = CppCode.classes(Rope.of("class A {\n" + "::".repeat(30_000) + "\n}\n")) }
        assertEquals(listOf("A"), classes.map { it.name })
        assertTrue(took < 5.seconds, "took $took")
        measureTime { CppCode.classes(Rope.of("class A : B<".repeat(5_000))) }.let { assertTrue(it < 5.seconds, "took $it") }
        // The labels are still read where they stand, with space before the colon too.
        fun publicAtEnd(body: String) = CppCode.classes(Rope.of("class A {\n$body\n};")).single().publicAtEnd
        assertEquals(true, publicAtEnd("int a;\npublic:\n    int b;"))
        assertEquals(false, publicAtEnd("public:\n    int b;\nprotected :\n    int c;"))
        assertEquals(true, publicAtEnd("private:\n    int b;\n  public\n  :"))
        assertEquals(false, publicAtEnd("int republic;\n    int b = a ? republic : 2;"))
        assertEquals(listOf("a", "b"), CppCode.classes(Rope.of("struct P {\nprivate:\n    int a;\npublic:\n    std::string b;\n};")).single().members.map { it.name })
    }

    @Test
    fun aLineOfOneSignIsColouredAtOnce() {
        val tokens = Tokens()
        fun kinds(line: String): List<String> {
            CSharpTokenizer.tokenize(line, CSharpTokenizer.NORMAL, tokens)
            return (0 until tokens.count).filter { tokens.kind(it) != TokenKind.Whitespace }.map { "${tokens.kind(it)}:${line.substring(tokens.start(it), tokens.end(it))}" }
        }
        val took = measureTime {
            CSharpTokenizer.tokenize("@".repeat(200_000), CSharpTokenizer.NORMAL, tokens)
            CSharpTokenizer.tokenize("$@".repeat(100_000), CSharpTokenizer.NORMAL, tokens)
            CSharpTokenizer.tokenize("A<".repeat(100_000), CSharpTokenizer.NORMAL, tokens)
            CSharpTokenizer.tokenize("A<B,".repeat(50_000), CSharpTokenizer.NORMAL, tokens)
        }
        assertTrue(took < 10.seconds, "took $took")
        // Signs before a string are still its prefix, and those before nothing are not.
        assertTrue(kinds("$@\"a\";").let { it.first().startsWith("String:$@\"") && it.dropLast(1).all { kind -> kind.startsWith("String:") } && it.last() == "Punctuation:;" })
        assertEquals("String", kinds("@$\"a\" + @\"b\"").first().substringBefore(':'))
        assertEquals(listOf("Identifier:@class", "Operator:=", "Number:1", "Punctuation:;"), kinds("@class = 1;"))
        assertEquals("String", kinds("@@@ $$\"a\"").last().substringBefore(':'))
        assertEquals("Function:Max", kinds("var m = Math.Max<Dictionary<string, List<int?[]>>, int>(a);")[5])
    }

    @Test
    fun namesAreLookedForInALineOfNamesAtOnce() {
        val took = measureTime { Imports.missing(Rope.of("a,".repeat(100_000)), ImportLanguage.CSharp, { emptyList() }) }
        assertTrue(took < 10.seconds, "took $took")
        // An attribute is still told from an index.
        val asked = ArrayList<String>()
        Imports.missing(Rope.of("class A {\n    [Key] public int Id { get; set; }\n    int F() => list[Index];\n}"), ImportLanguage.CSharp, { asked += it; emptyList() })
        assertTrue("[Key" in asked && "Index" in asked && "[Index" !in asked, "$asked")
    }

    @Test
    fun everyFoldOfBracketsThatNothingClosesIsFoundAtOnce() {
        val rope = Rope.of("fun f() {\n".repeat(20_000))
        var folds = listOf(Fold(0, 0))
        val took = measureTime { folds = Folding.all(rope, Highlighter(rope, KotlinTokenizer)) }
        assertEquals(emptyList(), folds)
        assertTrue(took < 10.seconds, "took $took")
    }

    @Test
    fun aFileOfBracketsThatOnlyOpenIsReformattedWithinTheMemory() {
        val rope = Rope.of("{\n".repeat(20_000))
        val (_, texts) = Reformat.edits(rope, Highlighter(rope, KotlinTokenizer), "    ")
        // Each line a level deeper was two hundred million blanks.
        assertTrue(texts.sumOf { it.length } < 10_000_000)
    }
}
