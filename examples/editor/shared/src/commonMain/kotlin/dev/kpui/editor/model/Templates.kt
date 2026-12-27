package dev.kpui.editor.model

/**
 * A live template, as IntelliJ has them: typing its [abbreviation] and Tab writes [body].
 * In the body `${1:Name}` is the first stop, filled with `Name`, `$2` the second, empty, and
 * `$0` where the caret ends; `\n` starts a line at the indentation of the first and `\t` is one
 * level more. `$CLASS$` is the name of the class around the caret.
 */
data class Template(val abbreviation: String, val description: String, val body: String)

/** A template written out: its [text], its stops in the order Tab visits them, and where the caret ends. */
data class Expansion(val text: String, val stops: List<IntRange>, val end: Int)

/** The live templates of each language, and their expansion. */
object Templates {
    /** The templates of the language [tokenizer] reads; none for plain text. */
    fun of(tokenizer: Tokenizer): List<Template> = when (tokenizer) {
        CSharpTokenizer -> CSHARP
        KotlinTokenizer -> KOTLIN
        JavaTokenizer -> JAVA
        CTokenizer -> C_CPP
        else -> emptyList()
    }

    /** The template of [tokenizer]'s language whose abbreviation is [word], or null. */
    fun find(tokenizer: Tokenizer, word: String): Template? = of(tokenizer).firstOrNull { it.abbreviation == word }

    /**
     * [template] written out for a line indented with [indent], [indentUnit] a level, lines
     * ending with [lineBreak], `$CLASS$` replaced by [className].
     */
    fun expand(template: Template, indent: String, indentUnit: String, lineBreak: String = "\n", className: String = "Name"): Expansion {
        val out = StringBuilder()
        val stops = HashMap<Int, IntRange>()
        var end = -1
        val body = template.body.replace("\$CLASS\$", className)
        var i = 0
        while (i < body.length) {
            val c = body[i]
            when {
                c == '\n' -> out.append(lineBreak).append(indent)
                c == '\t' -> out.append(indentUnit)
                c == '$' && i + 1 < body.length && body[i + 1] == '{' -> {
                    val close = body.indexOf('}', i)
                    val colon = body.indexOf(':', i)
                    val number = body.substring(i + 2, colon).toInt()
                    val text = body.substring(colon + 1, close)
                    val at = out.length
                    out.append(text)
                    stops[number] = at until out.length
                    i = close
                }
                c == '$' && i + 1 < body.length && body[i + 1].isDigit() -> {
                    val number = body[i + 1].digitToInt()
                    if (number == 0) end = out.length else stops[number] = out.length until out.length
                    i++
                }
                else -> out.append(c)
            }
            i++
        }
        return Expansion(out.toString(), stops.keys.sorted().map { stops.getValue(it) }, if (end < 0) out.length else end)
    }

    private val CSHARP = listOf(
        Template("prop", "Property with get and set", "public \${1:string} \${2:Name} { get; set; }$0"),
        Template("propg", "Property with a private setter", "public \${1:string} \${2:Name} { get; private set; }$0"),
        Template("propi", "Property with get and init", "public \${1:string} \${2:Name} { get; init; }$0"),
        Template("ctor", "Constructor", "public \$CLASS\$($1)\n{\n\t$0\n}"),
        Template(
            "efctor", "Protected constructor for EF Core",
            "#pragma warning disable CS8618 // Non-nullable field must contain a non-null value when exiting constructor.\n" +
                "protected \$CLASS\$() { }\n#pragma warning restore CS8618$0",
        ),
        Template("class", "Class", "public class \${1:Name}\n{\n\t$0\n}"),
        Template("record", "Record", "public record \${1:Name}($2);$0"),
        Template("enum", "Enum", "public enum \${1:Name}\n{\n\t$0\n}"),
        Template("fact", "xUnit test", "[Fact]\npublic void \${1:Test}()\n{\n\t$0\n}"),
        Template("throws", "Assert that code throws", "Assert.Throws<\${1:Exception}>(() => $2);$0"),
        Template("ex", "Throw an exception", "throw new \${1:InvalidOperationException}(\"$2\");$0"),
        Template("cw", "Console.WriteLine", "Console.WriteLine($1);$0"),
        Template("foreach", "foreach loop", "foreach (var \${1:item} in \${2:collection})\n{\n\t$0\n}"),
        Template("for", "for loop", "for (int i = 0; i < \${1:length}; i++)\n{\n\t$0\n}"),
        Template("if", "if statement", "if ($1)\n{\n\t$0\n}"),
        Template("try", "try and catch", "try\n{\n\t$1\n}\ncatch (\${2:Exception} e)\n{\n\t$0\n}"),
        Template("unique", "EF Core: a unique index", "modelBuilder.Entity<\${1:Entity}>().HasIndex(e => \${2:e.Property}).IsUnique();$0"),
        Template("owns", "EF Core: a value object", "modelBuilder.Entity<\${1:Entity}>().OwnsOne(e => e.\${2:Property});$0"),
        Template(
            "conv", "EF Core: a rich type stored as its value",
            "modelBuilder.Entity<\${1:Entity}>().Property(e => e.\${2:Property}).HasConversion(v => v.Value, v => new \${3:Type}(v));$0",
        ),
        Template(
            "disc", "EF Core: a discriminator and its values",
            "modelBuilder.Entity<\${1:Base}>().HasDiscriminator<string>(\"\${2:Type}\")\n\t.HasValue<\${3:Derived}>(\"\${4:Value}\");$0",
        ),
    )

    private val KOTLIN = listOf(
        Template("main", "main function", "fun main() {\n\t$0\n}"),
        Template("fun", "Function", "fun \${1:name}($2) {\n\t$0\n}"),
        Template("sout", "println", "println($1)$0"),
        Template("for", "for loop", "for (\${1:item} in \${2:items}) {\n\t$0\n}"),
        Template("if", "if statement", "if ($1) {\n\t$0\n}"),
        Template("test", "kotlin.test test", "@Test\nfun \${1:name}() {\n\t$0\n}"),
        Template("fori", "for loop over indices", "for (i in 0 until \${1:count}) {\n\t$0\n}"),
        Template("while", "while loop", "while ($1) {\n\t$0\n}"),
        Template("when", "when expression", "when (\${1:value}) {\n\t$2 -> $0\n\telse -> {}\n}"),
        Template("class", "Class", "class \${1:Name}($2) {\n\t$0\n}"),
        Template("data", "Data class", "data class \${1:Name}(val \${2:name}: \${3:String})$0"),
        Template("obj", "Object", "object \${1:Name} {\n\t$0\n}"),
        Template("todo", "TODO()", "TODO(\"$1\")$0"),
        Template("try", "try and catch", "try {\n\t$1\n} catch (e: \${2:Exception}) {\n\t$0\n}"),
        Template("lazy", "Property by lazy", "val \${1:name} by lazy { $2 }$0"),
    )

    private val JAVA = listOf(
        Template("main", "main method", "public static void main(String[] args) {\n\t$0\n}"),
        Template("psvm", "main method", "public static void main(String[] args) {\n\t$0\n}"),
        Template("sout", "System.out.println", "System.out.println($1);$0"),
        Template("souf", "System.out.printf", "System.out.printf(\"\${1:%s}%n\", $2);$0"),
        Template("serr", "System.err.println", "System.err.println($1);$0"),
        Template("ctor", "Constructor", "public \$CLASS\$($1) {\n\t$0\n}"),
        Template("fori", "for loop over indices", "for (int i = 0; i < \${1:count}; i++) {\n\t$0\n}"),
        Template("for", "for loop over a collection", "for (\${1:var} \${2:item} : \${3:items}) {\n\t$0\n}"),
        Template("iter", "for loop over a collection", "for (\${1:var} \${2:item} : \${3:items}) {\n\t$0\n}"),
        Template("while", "while loop", "while ($1) {\n\t$0\n}"),
        Template("if", "if statement", "if ($1) {\n\t$0\n}"),
        Template("ifn", "if it is null", "if (\${1:value} == null) {\n\t$0\n}"),
        Template("inn", "if it is not null", "if (\${1:value} != null) {\n\t$0\n}"),
        Template("switch", "switch statement", "switch (\${1:value}) {\n\tcase $2 -> $0\n\tdefault -> {}\n}"),
        Template("try", "try and catch", "try {\n\t$1\n} catch (\${2:Exception} e) {\n\t$0\n}"),
        Template("class", "Class", "public class \${1:Name} {\n\t$0\n}"),
        Template("record", "Record", "public record \${1:Name}($2) {}$0"),
        Template("enum", "Enum", "public enum \${1:Name} {\n\t$0\n}"),
        Template("interface", "Interface", "public interface \${1:Name} {\n\t$0\n}"),
        Template("test", "JUnit test", "@Test\nvoid \${1:name}() {\n\t$0\n}"),
        Template("psf", "public static final", "public static final \${1:String} \${2:NAME} = $0;"),
    )

    // C and C++ share their tokenizer, and so their templates; the C++ ones say so.
    private val C_CPP = listOf(
        Template("main", "main function", "int main() {\n\t$0\n\treturn 0;\n}"),
        Template("mainargs", "main with arguments", "int main(int argc, char *argv[]) {\n\t$0\n\treturn 0;\n}"),
        Template("inc", "#include of a standard header", "#include <\${1:stdio.h}>$0"),
        Template("incl", "#include of a project header", "#include \"\${1:header.h}\"$0"),
        Template("for", "for loop", "for (int i = 0; i < \${1:n}; i++) {\n\t$0\n}"),
        Template("forr", "C++: range-based for loop", "for (const auto& \${1:item} : \${2:items}) {\n\t$0\n}"),
        Template("while", "while loop", "while ($1) {\n\t$0\n}"),
        Template("if", "if statement", "if ($1) {\n\t$0\n}"),
        Template("else", "else branch", "else {\n\t$0\n}"),
        Template("switch", "switch statement", "switch (\${1:value}) {\n\tcase $2:\n\t\t$0\n\t\tbreak;\n\tdefault:\n\t\tbreak;\n}"),
        Template("pf", "printf", "printf(\"\${1:%d}\\n\", $2);$0"),
        Template("cout", "C++: std::cout", "std::cout << $1 << std::endl;$0"),
        Template("cin", "C++: std::cin", "std::cin >> $1;$0"),
        Template("struct", "struct", "struct \${1:Name} {\n\t$0\n};"),
        Template("class", "C++: class", "class \${1:Name} {\npublic:\n\t$0\n};"),
        Template("guard", "Include guard", "#ifndef \${1:NAME_H}\n#define \${2:NAME_H}\n\n$0\n\n#endif"),
        Template("once", "#pragma once", "#pragma once\n$0"),
        Template("try", "C++: try and catch", "try {\n\t$1\n} catch (const \${2:std::exception}& e) {\n\t$0\n}"),
    )
}
