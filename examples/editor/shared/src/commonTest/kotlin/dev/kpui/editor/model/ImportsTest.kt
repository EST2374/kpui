package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
