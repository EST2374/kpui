package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** Reading, adding, finding and tidying imports in Kotlin, C#, C and C++. */
class ImportsTest {
    private fun apply(rope: Rope, changes: List<TextChange>): String {
        var text = rope.toString()
        for (c in changes.sortedByDescending { it.start }) text = text.substring(0, c.start) + c.text + text.substring(c.end)
        return text
    }

    private fun missing(text: String, language: ImportLanguage, path: String = "/p/src/File", project: ProjectImports = ProjectImports.None): Map<String, List<String>> =
        Imports.missing(Rope.of(text), language, { project.targets(language, it, path) }, project.implicitNamespaces).associate { it.name to it.targets }

    @Test
    fun kotlinImportsSortAsIntellijSortsThem() {
        val rope = Rope.of("package a.b\n\nimport java.io.File\nimport kotlin.math.max\n\nclass A\n")
        assertEquals(
            "package a.b\n\nimport kotlinx.coroutines.launch\nimport java.io.File\nimport java.time.LocalDate\nimport kotlin.math.max\n\nclass A\n",
            apply(rope, Imports.add(rope, ImportLanguage.Kotlin, listOf("java.time.LocalDate", "kotlinx.coroutines.launch", "java.io.File"))),
        )
        val bare = Rope.of("package a.b\n\nclass A\n")
        assertEquals("package a.b\n\nimport java.io.File\n\nclass A\n", apply(bare, Imports.add(bare, ImportLanguage.Kotlin, listOf("java.io.File"))))
        val none = Rope.of("// Licence\n\nfun main() {}\n")
        assertEquals("// Licence\n\nimport java.io.File\n\nfun main() {}\n", apply(none, Imports.add(none, ImportLanguage.Kotlin, listOf("java.io.File"))))
    }

    @Test
    fun csharpUsingsGoBeforeTheNamespaceSystemFirstAndKeepTheBomAndCrlf() {
        val rope = Rope.of("\uFEFFnamespace Plf.Model;\r\n\r\npublic class A { }\r\n")
        assertEquals(
            "\uFEFFusing System;\r\nusing Microsoft.EntityFrameworkCore;\r\n\r\nnamespace Plf.Model;\r\n\r\npublic class A { }\r\n",
            apply(rope, Imports.add(rope, ImportLanguage.CSharp, listOf("Microsoft.EntityFrameworkCore", "System"))),
        )
        val some = Rope.of("using Microsoft.EntityFrameworkCore;\nusing Plf.Model;\n\nnamespace X;\n")
        assertEquals(
            "using System.Linq;\nusing Microsoft.EntityFrameworkCore;\nusing Plf.Model;\nusing Xunit;\n\nnamespace X;\n",
            apply(some, Imports.add(some, ImportLanguage.CSharp, listOf("Xunit", "System.Linq"))),
        )
    }

    @Test
    fun includesGoAfterTheGuardOrAmongTheOthers() {
        val header = Rope.of("#pragma once\n\nclass Shape {};\n")
        assertEquals("#pragma once\n\n#include <string>\n\nclass Shape {};\n", apply(header, Imports.add(header, ImportLanguage.Cpp, listOf("<string>"))))
        val source = Rope.of("#include <iostream>\n#include \"shape.h\"\n\nint main() {}\n")
        assertEquals(
            "#include <iostream>\n#include <vector>\n#include \"shape.h\"\n\nint main() {}\n",
            apply(source, Imports.add(source, ImportLanguage.Cpp, listOf("<vector>", "<iostream>"))),
        )
    }

    @Test
    fun missingNamesAreTheUsedOnesNobodyImportedOrDeclared() {
        assertEquals(
            mapOf("File" to listOf("java.io.File"), "LocalDate" to listOf("java.time.LocalDate"), "launch" to listOf("kotlinx.coroutines.launch")),
            missing(
                """
                |package a
                |
                |import java.util.*
                |
                |class Report(val path: File) {
                |    // A Duration in a comment, "a Path in a string".
                |    fun day(): LocalDate = LocalDate.now()
                |    val id = UUID.randomUUID()
                |    fun run() = launch { path.exists() }
                |    fun max(a: Int) = a
                |    val m = max(1)
                |}
                """.trimMargin(),
                ImportLanguage.Kotlin,
            ),
        )
    }

    @Test
    fun csharpKnowsNamespacesExtensionsAndWhatEveryFileHas() {
        val project = ProjectImports(listOf(ImportSymbol("Patient", "Plf.Model", ImportLanguage.CSharp)), setOf("System.Linq"))
        val text = """
            |namespace Plf.Infrastructure;
            |
            |public class AppointmentContext : DbContext
            |{
            |    public DbSet<Patient> Patients => Set<Patient>();
            |    public DateTime Created { get; set; }
            |    public List<string> Names() => Patients.Where(p => true).Select(p => "").ToList();
            |    public async Task<int> Count() => await Patients.CountAsync();
            |}
        """.trimMargin()
        assertEquals(
            mapOf(
                "DbContext" to listOf("Microsoft.EntityFrameworkCore"), "DbSet" to listOf("Microsoft.EntityFrameworkCore"), "Patient" to listOf("Plf.Model"), "DateTime" to listOf("System"),
                "List" to listOf("System.Collections.Generic"), "Task" to listOf("System.Threading.Tasks"),
                ".CountAsync" to listOf("Microsoft.EntityFrameworkCore"),
            ),
            missing(text, ImportLanguage.CSharp, project = project),
        )
        // A namespace around the file's own counts as imported.
        assertEquals(emptyMap(), missing("namespace Plf.Model.Sub;\nclass A { Patient p; }", ImportLanguage.CSharp, project = project))
    }

    @Test
    fun cAndCppTakeTheirHeaders() {
        assertEquals(
            mapOf("printf" to listOf("<stdio.h>"), "malloc" to listOf("<stdlib.h>")),
            missing("#include <string.h>\nint main(void) {\n    char *s = malloc(4);\n    printf(\"%zu\", strlen(s));\n}\n", ImportLanguage.C),
        )
        val project = ProjectImports(listOf(ImportSymbol("Shape", "/p/include/shape.h", ImportLanguage.Cpp)))
        assertEquals(
            mapOf("std::vector" to listOf("<vector>"), "std::cout" to listOf("<iostream>"), "Shape" to listOf("\"../include/shape.h\""), "printf" to listOf("<cstdio>")),
            missing(
                "int main() {\n    std::vector<Shape> all;\n    std::cout << all.size();\n    printf(\"x\");\n}\n",
                ImportLanguage.Cpp, "/p/src/main.cpp", project,
            ),
        )
        assertEquals(
            mapOf("std::string" to listOf("<string>")),
            missing("#include <iostream>\nusing namespace std;\nint main() { string s; cout << s; }\n", ImportLanguage.Cpp),
        )
    }

    @Test
    fun optimizingTakesOutWhatIsUnusedAndSorts() {
        val kotlin = Rope.of("package a\n\nimport kotlin.math.max\nimport java.io.File\nimport a.b.C\nimport java.io.File\nimport x.getValue\n\nval f: File? = null\nval c = C()\n")
        val tidy = Imports.optimize(kotlin, ImportLanguage.Kotlin)!!
        assertEquals("package a\n\nimport a.b.C\nimport x.getValue\nimport java.io.File\n\nval f: File? = null\nval c = C()\n", apply(kotlin, listOf(tidy)))
        assertNull(Imports.optimize(Rope.of(apply(kotlin, listOf(tidy))), ImportLanguage.Kotlin))
        val csharp = Rope.of("using Xunit;\nusing System;\nusing Xunit;\n\nnamespace T;\n")
        assertEquals("using System;\nusing Xunit;\n\nnamespace T;\n", apply(csharp, listOfNotNull(Imports.optimize(csharp, ImportLanguage.CSharp))))
        val unused = Rope.of("import java.io.File\n\nfun main() {}\n")
        assertEquals("fun main() {}\n", apply(unused, listOfNotNull(Imports.optimize(unused, ImportLanguage.Kotlin))))
    }

    @Test
    fun aLongBlankStretchTakesNoTime() {
        // What a comment says is blank here, and one that is still open goes to the end of the file.
        val source = Rope.of("int /*" + "x".repeat(60_000) + "*/; char *name;")
        val took = measureTime { Imports.uses(source, ImportLanguage.Cpp) }
        assertTrue(took.inWholeMilliseconds < 1_000, "$took")
        assertEquals(false, Imports.uses(source, ImportLanguage.Cpp).has("name", member = false), "declared behind a star")
    }

    @Test
    fun aProjectsFilesOfferTheirNames() {
        val kt = ImportSymbols.scan("/p/a/Model.kt", Rope.of("package a.model\n\nclass Patient\nprivate class Hidden\nfun String.ext() = 1\nfun helper() {\n    class Local\n}\n"))
        assertEquals(listOf("Patient", "helper"), kt.map { it.name })
        assertEquals("a.model.Patient", kt[0].target)
        val cs = ImportSymbols.scan("/p/Model/Patient.cs", Rope.of("namespace Plf.Model\n{\n    public class Patient { }\n    public enum State { A }\n}\n"))
        assertEquals(listOf("Patient" to "Plf.Model", "State" to "Plf.Model"), cs.map { it.name to it.target })
        val h = ImportSymbols.scan(
            "/p/include/shape.h",
            Rope.of("#ifndef SHAPE_H\n#define SHAPE_H\n#define MAX_SHAPES 10\nstruct Point { int x; };\ntypedef struct { int r; } Circle;\ndouble area(const Circle *c);\n#endif\n"),
        )
        assertEquals(setOf("Point", "Circle", "area", "MAX_SHAPES"), h.map { it.name }.toSet())
        assertEquals("../include/shape.h", ProjectImports.relativePath("/p/src/main.c", "/p/include/shape.h"))
        assertEquals("shape.h", ProjectImports.relativePath("/p/src/main.c", "/p/src/shape.h"))
        assertEquals(setOf("System", "System.IO", "System.Collections.Generic", "System.Linq", "System.Net.Http", "System.Threading", "System.Threading.Tasks", "Xunit"),
            ImportSymbols.implicitUsings("<PropertyGroup><ImplicitUsings>enable</ImplicitUsings></PropertyGroup><ItemGroup><Using Include=\"Xunit\" /></ItemGroup>"))
    }

    // ---------------------------------------------------------------------------------------
    // What a person meets (sprint 4): names that only look as if they needed an import
    // ---------------------------------------------------------------------------------------

    @Test
    fun whatTheFileDeclaresItselfIsNotMissing() {
        // The entries of an enum, the name after `enum class` and `record struct`, a type parameter with a bound.
        assertEquals(
            emptyMap(),
            missing("package a\n\nenum class E(val n: Int) { File(1), @Deprecated(\"x\") Path(2), Date(3); fun f() = 1 }\nval e = E.File\nfun <T, Duration : Any> g(p: Duration, t: T) = p\n", ImportLanguage.Kotlin),
        )
        assertEquals(
            emptyMap(),
            missing("namespace A;\npublic enum Kind { File, Path }\npublic record struct Guid(int A);\npublic class T { Guid g; Kind k = Kind.File; }\n", ImportLanguage.CSharp),
        )
        assertEquals(emptyMap(), missing("enum { read, write, close };\nint main(void) { return read; }\n", ImportLanguage.C))
        // A label is no name.
        assertEquals(emptyMap(), missing("package a\n\nclass File2 { inner class I { fun f() = this@File2 } }\nfun g() = listOf(1).forEach { return@forEach }\n", ImportLanguage.Kotlin))
    }

    @Test
    fun aNameTwoLibrariesHaveIsOfferedWithBoth() {
        val kotlin = missing("package a\n\nval r = Random.nextInt()\nclass T { @Test fun x() {} }\nval i: Instant? = null\n", ImportLanguage.Kotlin)
        assertEquals(listOf("java.util.Random", "kotlin.random.Random"), kotlin["Random"])
        assertEquals(listOf("kotlin.test.Test", "org.junit.jupiter.api.Test", "org.junit.Test"), kotlin["Test"])
        assertEquals(listOf("java.time.Instant", "kotlin.time.Instant"), kotlin["Instant"])
        // Every file has kotlin.jvm's Transient.
        assertEquals(emptyMap(), missing("package a\n\nclass T { @Transient var x = 1 }\n", ImportLanguage.Kotlin))
        assertEquals(
            mapOf("Timer" to listOf("System.Timers", "System.Threading")),
            missing("namespace A;\npublic class T { Timer t; }\n", ImportLanguage.CSharp),
        )
    }

    @Test
    fun aCsharpAttributeIsOneOnlyBetweenItsBrackets() {
        // Range and Index are System's types where a type stands, and annotations in brackets.
        assertEquals(
            mapOf("Range" to listOf("System"), "Collection" to listOf("System.Collections.ObjectModel")),
            missing("namespace A;\npublic class T\n{\n    Range r = 1..3;\n    Collection<int> c = new();\n    int[] a = [Key, Required];\n    int b = a[Fact];\n}\n", ImportLanguage.CSharp),
        )
        assertEquals(
            mapOf(
                "[Key" to listOf("System.ComponentModel.DataAnnotations"), "[Range" to listOf("System.ComponentModel.DataAnnotations"),
                "[Index" to listOf("Microsoft.EntityFrameworkCore"), "[Fact" to listOf("Xunit"), "[FromBody" to listOf("Microsoft.AspNetCore.Mvc"),
                "[Audit" to listOf("App.Tools"),
            ),
            missing(
                "namespace A;\n\n[Index(nameof(Name))]\npublic class T\n{\n    [Key, Range(1, 5)]\n    public int Id { get; set; }\n    public string Name { get; set; }\n" +
                    "    [Fact]\n    [Audit]\n    public void X([FromBody] T t) { }\n}\n",
                ImportLanguage.CSharp,
                project = ProjectImports(listOf(ImportSymbol("AuditAttribute", "App.Tools", ImportLanguage.CSharp))),
            ),
        )
    }

    @Test
    fun aCFunctionIsMeantWhereItIsCalled() {
        // Variables, members, labels and somebody's own functions that are named like the library's.
        assertEquals(
            emptyMap(),
            missing(
                "struct tm *signal;\nNode *next; char *read;\nShape *remove2(int);\nFoo close(void);\n" +
                    "int main(void) { int time = 0; Foo write; goto exit; exit: return time; }\n",
                ImportLanguage.C,
            ),
        )
        assertEquals(
            mapOf("malloc" to listOf("<stdlib.h>"), "strlen" to listOf("<string.h>"), "FILE" to listOf("<stdio.h>"), "uint8_t" to listOf("<stdint.h>")),
            // size_t comes with the headers that are coming anyway.
            missing("int main(void) { char *p = malloc(8); size_t n = strlen(p); FILE *f; uint8_t b; return sizeof(n); }\n", ImportLanguage.C),
        )
        // Under `using namespace std` a name of the library where a type or a call stands, not a variable of that name.
        assertEquals(
            mapOf("std::vector" to listOf("<vector>"), "std::sort" to listOf("<algorithm>")),
            missing("#include <iostream>\nusing namespace std;\nint main() { Counter count; vector<int> v; sort(v.begin(), v.end()); count++; cout << count; }\n", ImportLanguage.Cpp),
        )
    }

    @Test
    fun aHeaderIsThereUnderAnotherSpellingToo() {
        assertEquals(
            emptyMap(),
            missing("#include <stdlib.h>\n# include \"stdio.h\"\n#include <string.h>\nint main() { malloc(1); printf(\"\"); size_t n = strlen(\"\"); }\n", ImportLanguage.Cpp),
        )
        // A stream comes with <iostream>.
        assertEquals(emptyMap(), missing("#include <iostream>\nvoid f(std::ostream &o) { o << std::endl; }\n", ImportLanguage.Cpp))
    }

    @Test
    fun aStarImportOfAnUnknownPackageLeavesDoubt() {
        val project = ProjectImports(listOf(ImportSymbol("Thing", "app.model.Thing", ImportLanguage.Kotlin)))
        fun certain(text: String) = Imports.missing(Rope.of(text), ImportLanguage.Kotlin, { project.targets(ImportLanguage.Kotlin, it, "/p/A.kt") }, emptySet(), project::knowsPackage)
            .associate { it.name to it.certain }
        // dev.kpui may have a File of its own; the project's packages and the JDK's are known.
        assertEquals(mapOf("File" to false), certain("package a\n\nimport dev.kpui.*\n\nval f = File(\"x\")\n"))
        assertEquals(mapOf("File" to true), certain("package a\n\nimport app.model.*\nimport java.util.*\n\nval f = File(\"x\")\n"))
    }

    @Test
    fun aNewImportKeepsToTheFilesOrder() {
        // Aliases stay last, as IntelliJ sorts them.
        val aliases = Rope.of("package a\n\nimport a.Z\nimport java.io.File\nimport a.B as C\n\nclass A\n")
        assertEquals(
            "package a\n\nimport a.Z\nimport java.io.File\nimport kotlin.math.max\nimport a.B as C\n\nclass A\n",
            apply(aliases, Imports.add(aliases, ImportLanguage.Kotlin, listOf("kotlin.math.max"))),
        )
        // A package without a line break after it, and a script's first line.
        val bare = Rope.of("package a")
        assertEquals("package a\n\nimport java.io.File\n", apply(bare, Imports.add(bare, ImportLanguage.Kotlin, listOf("java.io.File"))))
        val script = Rope.of("#!/usr/bin/env kotlin\n\nprintln(1)\n")
        assertEquals("#!/usr/bin/env kotlin\n\nimport java.io.File\n\nprintln(1)\n", apply(script, Imports.add(script, ImportLanguage.Kotlin, listOf("java.io.File"))))
        // C#: usings sorted by name alone stay so; inside a namespace block they are indented; static and aliases stay last.
        val byName = Rope.of("using Microsoft.EntityFrameworkCore;\nusing System.Linq;\n\nnamespace A;\n")
        assertEquals(
            "using Microsoft.EntityFrameworkCore;\nusing System;\nusing System.Linq;\nusing Xunit;\n\nnamespace A;\n",
            apply(byName, Imports.add(byName, ImportLanguage.CSharp, listOf("Xunit", "System"))),
        )
        val block = Rope.of("namespace A\n{\n    using System;\n\n    public class T { }\n}\n")
        assertEquals(
            "namespace A\n{\n    using System;\n    using System.Text;\n\n    public class T { }\n}\n",
            apply(block, Imports.add(block, ImportLanguage.CSharp, listOf("System.Text"))),
        )
        val kinds = Rope.of("using System;\nusing static System.Math;\nusing IO = System.IO;\n\nnamespace A;\n")
        assertEquals(
            "using System;\nusing System.Text;\nusing Bogus;\nusing static System.Math;\nusing IO = System.IO;\n\nnamespace A;\n",
            apply(kinds, Imports.add(kinds, ImportLanguage.CSharp, listOf("System.Text", "Bogus"))),
        )
        val untidy = Rope.of("using Xunit;\nusing IO = System.IO;\nusing static System.Math;\nusing System;\n\nnamespace A;\n")
        assertEquals(
            "using System;\nusing Xunit;\nusing static System.Math;\nusing IO = System.IO;\n\nnamespace A;\n",
            apply(untidy, listOf(Imports.optimize(untidy, ImportLanguage.CSharp)!!)),
        )
    }

    @Test
    fun anIncludeKeepsOutOfConditionsAndBehindTheFilesOwnHeader() {
        // Not into an #ifdef block, whose includes still count as there.
        val conditional = Rope.of("#include <stdio.h>\n#ifdef _WIN32\n#include <windows.h>\n#else\n#include <unistd.h>\n#endif\n\nint main(void) { return 0; }\n")
        assertEquals(
            "#include <stdio.h>\n#include <stdlib.h>\n#ifdef _WIN32\n#include <windows.h>\n#else\n#include <unistd.h>\n#endif\n\nint main(void) { return 0; }\n",
            apply(conditional, Imports.add(conditional, ImportLanguage.C, listOf("<stdlib.h>", "<unistd.h>"))),
        )
        val guarded = Rope.of("#ifndef S_H\n#define S_H\n\n#include <stddef.h>\n\nstruct S { size_t w; };\n\n#ifdef __cplusplus\n#include <string>\n#endif\n\n#endif\n")
        assertEquals(
            "#ifndef S_H\n#define S_H\n\n#include <stddef.h>\n#include <stdint.h>\n\nstruct S { size_t w; };\n\n#ifdef __cplusplus\n#include <string>\n#endif\n\n#endif\n",
            apply(guarded, Imports.add(guarded, ImportLanguage.C, listOf("<stdint.h>"))),
        )
        // shape.cpp includes shape.hpp first, and that stays so.
        val source = Rope.of("#include \"../include/geo/shape.hpp\"\n\nnamespace geo {}\n")
        assertEquals(
            "#include \"../include/geo/shape.hpp\"\n\n#include <cstdio>\n#include <string>\n\nnamespace geo {}\n",
            apply(source, Imports.add(source, ImportLanguage.Cpp, listOf("<string>", "<cstdio>"), "/p/src/shape.cpp")),
        )
        // In another file the same header is one of the project's, after the system's.
        assertEquals(
            "#include <string>\n#include \"../include/geo/shape.hpp\"\n\nnamespace geo {}\n",
            apply(source, Imports.add(source, ImportLanguage.Cpp, listOf("<string>"), "/p/src/main.cpp")),
        )
    }

    @Test
    fun blanksAndTabsInAHeadersLineAreReadAsOne() {
        fun read(text: String, language: ImportLanguage) = Imports.read(Rope.of(text), language).map { listOfNotNull(it.target, it.alias).joinToString(" as ") }
        assertEquals(listOf("a.b.C", "a.b.D as E", "a.*"), read("package  a . b\nimport   a .\tb . C\nimport a.b.D   as\t E ;\nimport\ta.*\nclass X\n", ImportLanguage.Kotlin))
        assertEquals("a.b", Imports.ownerOf(Rope.of("package \t a .  b ;\n"), ImportLanguage.Kotlin))
        assertEquals(listOf("static a.B.*", "a.b.C"), read("package a;\nimport   static\ta . B . * ;\nimport  a.b .C\t;\nclass X {}\n", ImportLanguage.Java))
        assertEquals(listOf("System.Linq", "static System.Math", "System.Text as T"), read("using   System . Linq ;\nusing\tstatic   System.Math;\nusing T  =  System.Text ;\nnamespace A;\n", ImportLanguage.CSharp))
    }
}
