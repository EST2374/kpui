package dev.kpui.editor.model.language

import dev.kpui.editor.model.SymbolKind.Class
import dev.kpui.editor.model.SymbolKind.Enum
import dev.kpui.editor.model.SymbolKind.Function
import dev.kpui.editor.model.SymbolKind.Interface
import dev.kpui.editor.model.SymbolKind.Namespace
import dev.kpui.editor.model.SymbolKind.Object
import dev.kpui.editor.model.SymbolKind.Property
import kotlin.concurrent.Volatile

/** The languages that a [LanguageDescription] is enough for, and which files are theirs. */
object Languages {
    private fun words(text: String): Set<String> = text.split(' ', '\n').filterTo(LinkedHashSet()) { it.isNotEmpty() }

    private val C_COMMENT = BlockComment("/*", "*/")
    private val NESTED_COMMENT = BlockComment("/*", "*/", nests = true)
    private val DOUBLE = StringRule("\"")
    private val SINGLE = StringRule("'")
    private const val RUBY_SIGNS = "_!@&.,;:/\\?<>'\"`~+*$=|-0"
    private val CHARACTER = StringRule("'", isCharacter = true)

    val Lua = LanguageDescription(
        "Lua", words("lua luau rockspec"), programs = words("lua luajit luau"),
        lineComments = listOf("--"), blockComments = listOf(BlockComment("--[[", "]]", isLong = true)),
        strings = listOf(DOUBLE, SINGLE, StringRule("[[", "]]", escape = null, spans = true, isLong = true)),
        keywords = words("and break do else elseif end for function goto if in local not or repeat return then until while"),
        constants = words("true false nil"),
        functions = words("assert collectgarbage dofile error getmetatable ipairs load loadfile next pairs pcall print rawequal rawget rawlen rawset require select self setmetatable tonumber tostring type xpcall"),
        declares = mapOf("function" to Function), assigned = mapOf("function" to Function),
        blockWithin = words("function"), blockTails = words("then do else repeat"), blockEnds = words("end until"),
    )

    val Ruby = LanguageDescription(
        "Ruby", words("rb rake gemspec ru podspec jbuilder"), words("gemfile rakefile podfile fastfile appfile brewfile vagrantfile guardfile"), words("ruby jruby"),
        lineComments = listOf("#"), blockComments = listOf(BlockComment("=begin", "=end", isOwnLines = true)),
        strings = listOf(StringRule("\"", spans = true, holes = listOf(Hole("#{", "}"))), StringRule("'", spans = true), StringRule("`", holes = listOf(Hole("#{", "}")))),
        quotes = words("%w %W %i %I %q %Q %r %s %x %"), hereDocument = "<<", hereHoles = listOf(Hole("#{", "}")), hasPatterns = true, spansPatterns = true,
        keywords = words("alias and begin break case class def defined? do else elsif end ensure for if in module next not or redo rescue retry return self super then undef unless until when while yield __FILE__ __LINE__ __method__"),
        constants = words("true false nil"),
        functions = words("attr_accessor attr_reader attr_writer catch extend format freeze include lambda loop new p prepend print printf private proc protected public puts raise rand require require_relative sleep throw"),
        declares = mapOf("class" to Class, "module" to Namespace, "def" to Function),
        nameEndings = "?!", variableMarks = "$@", variableSigns = RUBY_SIGNS, hasSymbols = true, signs = listOf(":/", ":%", ":`", "?'", "?\"", "?`", "?#", "?/", "?%"),
        blockWords = words("class module if unless while until for case begin else elsif when rescue ensure in"), blockWithin = words("def"), blockTails = words("do |"), blockEnds = words("end"), indentation = "  ", callsWithoutBrackets = true,
    )

    /** PHP's code; a file of it is a page, which [PhpTokenizer] reads. */
    val Php = LanguageDescription(
        "PHP", words("php phtml php3 php4 php5 phps"), programs = words("php"),
        lineComments = listOf("//", "#"), blockComments = listOf(C_COMMENT),
        strings = listOf(StringRule("\"", spans = true, holes = listOf(Hole("{$", "}", shared = 1), Hole("\${", "}"), Hole("$"))), StringRule("'", spans = true), StringRule("`")),
        hereDocument = "<<<", hereHoles = listOf(Hole("{$", "}", shared = 1), Hole("\${", "}"), Hole("$")),
        keywords = words(
            """abstract and as break callable case catch class clone const continue declare default do echo else elseif empty enddeclare endfor endforeach endif endswitch
            endwhile enum extends final finally fn for foreach function global goto if implements include include_once instanceof insteadof interface isset list match namespace new or
            print private protected public readonly require require_once return static switch throw trait try unset use var while xor yield""",
        ),
        types = words("array bool float int iterable mixed never object string void self parent"), constants = words("true false null TRUE FALSE NULL __CLASS__ __DIR__ __FILE__ __FUNCTION__ __LINE__ __METHOD__ __NAMESPACE__"),
        functions = words("array_filter array_key_exists array_keys array_map array_merge array_values count date die explode exit file_get_contents implode in_array json_decode json_encode preg_match preg_replace printf sprintf str_replace strlen strtolower strtoupper substr trim var_dump"),
        declares = mapOf("class" to Class, "interface" to Interface, "trait" to Interface, "enum" to Enum, "function" to Function, "namespace" to Namespace, "const" to Property),
        variableMarks = "$", signs = listOf("#["),
    )

    val Swift = LanguageDescription(
        "Swift", words("swift swiftinterface"), programs = words("swift"),
        lineComments = listOf("//"), blockComments = listOf(NESTED_COMMENT),
        strings = listOf(
            StringRule("\"\"\"", spans = true, holes = listOf(Hole("\\(", ")"))), StringRule("\"", holes = listOf(Hole("\\(", ")"))),
            StringRule("#\"\"\"", "\"\"\"#", escape = null, spans = true, holes = listOf(Hole("\\#(", ")"))), StringRule("#\"", "\"#", escape = null, holes = listOf(Hole("\\#(", ")"))),
        ),
        keywords = words(
            """actor any as associatedtype async await borrowing break case catch class consuming continue convenience default defer deinit didSet distributed do dynamic each else enum extension fallthrough fileprivate final
            for func get guard if import in indirect infix init inout internal is isolated lazy let macro mutating nonisolated nonmutating open operator optional override postfix precedencegroup prefix
            private protocol public repeat required rethrows return self Self set some static struct subscript super switch throw throws try typealias unowned var weak where while willSet""",
        ),
        types = words("Any Bool Character Double Float Int Int8 Int16 Int32 Int64 String UInt UInt8 UInt16 UInt32 UInt64 Void"), constants = words("true false nil"),
        functions = words("abs assert fatalError map max min precondition print stride zip"),
        declares = mapOf(
            "class" to Class, "struct" to Class, "actor" to Class, "enum" to Enum, "protocol" to Interface, "extension" to Class, "func" to Function, "macro" to Function,
            "typealias" to Class, "associatedtype" to Class, "let" to Property, "var" to Property,
        ),
        namedFunctions = words("init deinit subscript"), variableMarks = "$", annotationMarks = "@#", isIndentedByBrackets = false,
    )

    val Dart = LanguageDescription(
        "Dart", words("dart"), programs = words("dart"),
        lineComments = listOf("//"), blockComments = listOf(NESTED_COMMENT),
        strings = listOf("\"\"\"", "'''", "\"", "'").flatMap { listOf(StringRule(it, spans = it.length > 1, holes = listOf(Hole("\${", "}"), Hole("$"))), StringRule("r$it", it, escape = null, spans = it.length > 1)) },
        keywords = words(
            """abstract as assert async await base break case catch class const continue covariant default deferred do else enum export extends extension external factory final finally for
            get hide if implements import in interface is late library mixin new on operator part required rethrow return sealed set show static super switch sync this throw try typedef var when while with yield""",
        ),
        types = words("bool double dynamic int num void Function Never Null Object String"), constants = words("true false null"),
        functions = words("identical main print"),
        declares = mapOf("class" to Class, "mixin" to Class, "extension" to Class, "enum" to Enum, "typedef" to Class),
        annotationMarks = "@#", indentation = "  ",
    )

    val Zig = LanguageDescription(
        "Zig", words("zig zon"), lineComments = listOf("//"),
        strings = listOf(DOUBLE, CHARACTER, StringRule("\\\\", "", escape = null)),
        keywords = words(
            """addrspace align allowzero and anyframe anytype asm async await break callconv catch comptime const continue defer else enum errdefer error export extern fn for if inline linksection
            noalias noinline nosuspend opaque or orelse packed pub resume return struct suspend switch test threadlocal try union unreachable usingnamespace var volatile while""",
        ),
        types = words(
            """anyerror anyopaque bool c_char c_int c_long c_longlong c_short c_uint c_ulong c_ulonglong c_ushort comptime_float comptime_int f16 f32 f64 f80 f128 i8 i16 i32 i64 i128 isize noreturn type
            u1 u8 u16 u32 u64 u128 usize void""",
        ),
        constants = words("true false null undefined"),
        declares = mapOf("fn" to Function, "const" to Property, "var" to Property, "test" to Function), assigned = mapOf("struct" to Class, "enum" to Enum, "union" to Class, "opaque" to Class, "error" to Enum),
        annotationMarks = "@", indentation = "    ",
    )

    val Scala = LanguageDescription(
        "Scala", words("scala sc sbt mill"), programs = words("scala scala-cli"),
        lineComments = listOf("//"), blockComments = listOf(NESTED_COMMENT),
        strings = listOf("s", "f", "raw").flatMap { listOf(StringRule("$it\"\"\"", "\"\"\"", escape = null, spans = true, holes = listOf(Hole("\${", "}"), Hole("$"))), StringRule("$it\"", "\"", holes = listOf(Hole("\${", "}"), Hole("$")))) } +
            listOf(StringRule("\"\"\"", escape = null, spans = true), DOUBLE, CHARACTER),
        keywords = words(
            """abstract case catch class def derives do else end enum export extends extension final finally for forSome given if implicit import inline lazy macro match new object opaque open
            override package private protected return sealed super then this throw trait transparent try type using val var while with yield""",
        ),
        types = words("Any AnyRef Boolean Byte Char Double Float Int Long Nothing Short String Unit"), constants = words("true false null"),
        functions = words("None Nil Some assert println require"),
        declares = mapOf(
            "class" to Class, "trait" to Interface, "object" to Object, "enum" to Enum, "def" to Function, "val" to Property, "var" to Property, "type" to Class,
        ),
        annotationMarks = "@", blockTails = words("then do else match try yield = : =>"), indentation = "  ",
    )

    val Groovy = LanguageDescription(
        "Groovy", words("groovy gradle gvy jenkinsfile"), words("jenkinsfile"), words("groovy"),
        lineComments = listOf("//"), blockComments = listOf(C_COMMENT),
        strings = listOf(
            StringRule("\"\"\"", spans = true, holes = listOf(Hole("\${", "}"), Hole("$"))), StringRule("'''", spans = true),
            StringRule("\"", holes = listOf(Hole("\${", "}"), Hole("$"))), SINGLE, StringRule("$/", "/$", escape = '$', spans = true),
        ),
        hasPatterns = true,
        keywords = words(
            """abstract as assert break case catch class continue def default do else enum extends final finally for if implements import in instanceof interface native new package private
            protected public record return sealed static strictfp super switch synchronized this throw throws trait transient try var volatile while""",
        ),
        types = words("boolean byte char double float int long short void"), constants = words("true false null"),
        functions = words("dependencies implementation plugins println repositories task"),
        declares = mapOf("class" to Class, "interface" to Interface, "trait" to Interface, "enum" to Enum, "record" to Class, "def" to Property, "task" to Function),
        annotationMarks = "@",
    )

    val Haskell = LanguageDescription(
        "Haskell", words("hs lhs hsc hs-boot"), programs = words("runghc runhaskell stack"),
        lineComments = listOf("--"), blockComments = listOf(BlockComment("{-", "-}", nests = true)), strings = listOf(DOUBLE, CHARACTER),
        keywords = words("as case class data default deriving do else family forall foreign hiding if import in infix infixl infixr instance let mdo module newtype of pattern proc qualified rec then type where"),
        constants = words("True False otherwise"),
        functions = words("concat concatMap const drop elem error filter flip fmap foldl foldr fst head id length lookup map mapM mapM_ maybe mconcat not null pure print putStrLn read return reverse sequence show snd tail take traverse undefined unwords words zip zipWith"),
        declares = mapOf("data" to Class, "newtype" to Class, "type" to Class, "class" to Interface, "module" to Namespace), signature = "::",
        nameCharacters = "'", signs = listOf("-->", "|--"), blockTails = words("= do of where let then else ->"), indentation = "  ", callsWithoutBrackets = true,
    )

    val OCaml = LanguageDescription(
        "OCaml", words("ml mli mll mly"), programs = words("ocaml"),
        blockComments = listOf(BlockComment("(*", "*)", nests = true)), strings = listOf(DOUBLE, CHARACTER, StringRule("{|", "|}", escape = null, spans = true)),
        keywords = words(
            """and as assert asr begin class constraint do done downto else end exception external for fun function functor if in include inherit initializer land lazy let lor lsl lsr lxor match
            method mod module mutable new nonrec object of open or private rec sig struct then to try type val virtual when while with""",
        ),
        types = words("array bool bytes char exn float int int32 int64 list option result string unit"), constants = words("true false"),
        functions = words("failwith fst ignore invalid_arg not print_endline print_string printf raise ref snd sprintf"),
        declares = mapOf("let" to Property, "and" to Property, "type" to Class, "module" to Namespace, "class" to Class, "val" to Property, "external" to Function, "exception" to Class, "method" to Function),
        nameCharacters = "'", signs = listOf("(*)"), blockTails = words("= do begin struct sig then else with -> function in object"), blockEnds = words("end done"), isFoldedByIndentation = true, indentation = "  ", callsWithoutBrackets = true,
    )

    val FSharp = LanguageDescription(
        "F#", words("fs fsi fsx fsscript"), programs = words("fsi"),
        lineComments = listOf("//"), blockComments = listOf(BlockComment("(*", "*)", nests = true)),
        strings = listOf(
            StringRule("$\"\"\"", "\"\"\"", escape = null, spans = true, holes = listOf(Hole("{", "}"))), StringRule("\"\"\"", escape = null, spans = true),
            StringRule("$\"", "\"", holes = listOf(Hole("{", "}")), kept = listOf("{{")), StringRule("@\"", "\"", escape = null, spans = true, kept = listOf("\"\"")), StringRule("\"", spans = true), CHARACTER,
        ),
        keywords = words(
            """abstract and as assert async base begin class default delegate do done downcast downto elif else end exception extern finally fixed for fun function global if in inherit inline
            interface internal lazy let match member module mutable namespace new not null of open or override private public rec return seq static struct task then to try type upcast use val void when while with yield""",
        ),
        types = words("array bool byte char decimal double float float32 int int16 int64 list obj option sbyte seq string uint uint64 unit"), constants = words("true false null"),
        functions = words("failwith fst id ignore not printf printfn raise ref snd sprintf"),
        declares = mapOf("let" to Property, "type" to Class, "module" to Namespace, "namespace" to Namespace, "member" to Function, "override" to Function, "exception" to Class),
        nameCharacters = "'", signs = listOf("(*)"), blockTails = words("= do begin then else with -> function try finally"), isFoldedByIndentation = true, indentation = "    ", callsWithoutBrackets = true,
    )

    val Elixir = LanguageDescription(
        "Elixir", words("ex exs heex eex leex"), programs = words("elixir"),
        lineComments = listOf("#"),
        strings = listOf(StringRule("~S\"\"\"", "\"\"\"", escape = null, spans = true)) + listOf("~H\"\"\"", "~s\"\"\"", "\"\"\"").map { StringRule(it, "\"\"\"", spans = true, holes = listOf(Hole("#{", "}"))) } +
            listOf(StringRule("'''", spans = true, holes = listOf(Hole("#{", "}"))), StringRule("\"", spans = true, holes = listOf(Hole("#{", "}"))), StringRule("'", holes = listOf(Hole("#{", "}")))),
        quotes = words("~r ~R ~s ~S ~w ~W ~c ~C ~D ~T ~N ~U ~p"),
        keywords = words(
            """after alias and case catch cond def defdelegate defexception defguard defguardp defimpl defmacro defmacrop defmodule defoverridable defp defprotocol defstruct do else end fn for if
            import in not or quote raise receive require rescue super throw try unless unquote unquote_splicing use when with""",
        ),
        constants = words("true false nil __MODULE__ __DIR__ __ENV__"),
        functions = words("abs apply assert elem hd inspect is_atom is_binary is_function is_integer is_list is_map is_nil length map_size max min put_in rem round self send spawn tl to_string update_in"),
        declares = mapOf("defmodule" to Namespace, "defprotocol" to Interface, "defimpl" to Class, "def" to Function, "defp" to Function, "defmacro" to Function, "defmacrop" to Function, "test" to Function, "describe" to Namespace),
        nameEndings = "?!", annotationMarks = "@", hasSymbols = true,
        blockWords = words("else rescue catch after"), blockTails = words("do fn ->"), blockEnds = words("end"), indentation = "  ", callsWithoutBrackets = true,
    )

    val Erlang = LanguageDescription(
        "Erlang", words("erl hrl escript"), words("rebar.config"), words("escript"),
        lineComments = listOf("%"), strings = listOf(StringRule("\"\"\"", escape = null, spans = true), StringRule("\"", spans = true), SINGLE),
        keywords = words("after and andalso band begin bnot bor bsl bsr bxor case catch cond div else end fun if let maybe not of or orelse receive rem try when xor"),
        constants = words("true false undefined"),
        functions = words("atom_to_list element erlang exit hd is_atom is_binary is_integer is_list is_tuple length list_to_binary self spawn throw tl tuple_size"),
        signature = "(", hasCapitalTypes = false, blockTails = words("-> of begin receive try after catch if"), blockEnds = words("end"), indentation = "    ",
    )

    val Gleam = LanguageDescription(
        "Gleam", words("gleam"), lineComments = listOf("//"), strings = listOf(StringRule("\"", spans = true)),
        keywords = words("as assert auto case const delegate derive echo else fn if implement import let macro opaque panic pub test todo type use"),
        constants = words("True False Nil"),
        declares = mapOf("fn" to Function, "type" to Class, "const" to Property), annotationMarks = "@", indentation = "  ",
    )

    val R = LanguageDescription(
        "R", words("r rprofile"), programs = words("rscript r"),
        lineComments = listOf("#"),
        strings = listOf(StringRule("\"", spans = true), StringRule("'", spans = true), StringRule("`", escape = null), StringRule("r\"(", ")\"", escape = null, spans = true), StringRule("R\"(", ")\"", escape = null, spans = true)),
        keywords = words("break else for function if in next repeat return while"), constants = words("TRUE FALSE NULL NA NA_integer_ NA_real_ NA_character_ Inf NaN T F"),
        functions = words("apply c cat data.frame factor lapply length library list matrix mean paste paste0 plot print rep require rnorm sapply seq stop sum summary unlist vapply warning which"),
        assigned = mapOf("function" to Function), nameCharacters = ".", hasCapitalTypes = false, indentation = "  ",
    )

    val Julia = LanguageDescription(
        "Julia", words("jl"), programs = words("julia"),
        lineComments = listOf("#"), blockComments = listOf(BlockComment("#=", "=#", nests = true)),
        strings = listOf(StringRule("raw\"", "\"", escape = null), StringRule("r\"", "\""), StringRule("\"\"\"", spans = true, holes = listOf(Hole("$(", ")"), Hole("$"))), StringRule("\"", spans = true, holes = listOf(Hole("$(", ")"), Hole("$"))), StringRule("`", spans = true), CHARACTER),
        keywords = words("abstract baremodule begin break catch const continue do else elseif end export finally for function global if import in isa let local macro module mutable primitive public quote return struct try type using where while"),
        types = words("Any Bool Char Float16 Float32 Float64 Int Int8 Int16 Int32 Int64 Nothing Number Real String Symbol UInt8 UInt16 UInt32 UInt64"), constants = words("true false nothing missing Inf NaN pi"),
        functions = words("collect error filter haskey isempty length map ones print println push! rand reduce sum throw typeof zeros"),
        declares = mapOf("function" to Function, "macro" to Function, "struct" to Class, "type" to Class, "module" to Namespace, "const" to Property),
        nameEndings = "!", annotationMarks = "@", hasSymbols = true,
        blockWords = words("function macro struct mutable module baremodule if elseif else for while let try catch finally begin quote"), blockTails = words("do begin quote let"), blockEnds = words("end"), indentation = "    ",
    )

    val Perl = LanguageDescription(
        "Perl", words("pl pm t psgi cgi"), words("cpanfile"), words("perl"),
        lineComments = listOf("#"), blockComments = words("=pod =head =over =item =begin =for =encoding =back").map { BlockComment(it, "=cut", isOwnLines = true) },
        strings = listOf(StringRule("\"", spans = true, holes = listOf(Hole("\${", "}"), Hole("@{", "}"), Hole("$"), Hole("@"))), StringRule("'", spans = true), StringRule("`")),
        quotes = words("q qq qw qr qx m"), pairQuotes = words("s tr y"), hereDocument = "<<", hereHoles = listOf(Hole("\${", "}"), Hole("@{", "}"), Hole("$")), hasPatterns = true,
        keywords = words("and cmp continue do else elsif eq for foreach ge given goto gt if last le local lt my ne next no not or our package redo require return say state sub unless until use when while x xor BEGIN END"),
        constants = words("undef __FILE__ __LINE__ __PACKAGE__"),
        functions = words("bless chomp close defined delete die each eof eval exists grep join keys length lc map open pop print printf push ref reverse shift sort splice split sprintf substr uc unshift values wantarray warn"),
        declares = mapOf("sub" to Function, "package" to Namespace), variableMarks = "$@%&", variableSigns = RUBY_SIGNS + "[]^", callsWithoutBrackets = true,
    )

    val Terraform = LanguageDescription(
        "HCL", words("tf tfvars hcl tofu nomad"), words(".terraformrc"),
        lineComments = listOf("#", "//"), blockComments = listOf(C_COMMENT), strings = listOf(StringRule("\"", holes = listOf(Hole("\${", "}"), Hole("%{", "}")), kept = listOf("$\${", "%%{"))),
        hereDocument = "<<", hereHoles = listOf(Hole("\${", "}"), Hole("%{", "}")),
        keywords = words("check data dynamic else endfor endif ephemeral for if import in locals module moved output provider removed resource terraform variable"),
        types = words("any bool list map number object set string tuple"), constants = words("true false null"),
        functions = words("coalesce concat contains file flatten format join jsondecode jsonencode keys length lookup merge replace split templatefile tolist tomap toset try values"),
        declares = mapOf("resource" to Class, "data" to Class, "module" to Namespace, "provider" to Object, "variable" to Property, "output" to Property, "check" to Function),
        nameCharacters = "-", indentation = "  ",
    )

    val Nix = LanguageDescription(
        "Nix", words("nix"), programs = words("nix"),
        lineComments = listOf("#"), blockComments = listOf(C_COMMENT),
        strings = listOf(StringRule("''", escape = null, spans = true, holes = listOf(Hole("\${", "}")), kept = listOf("'''", "''$", "''\\")), StringRule("\"", spans = true, holes = listOf(Hole("\${", "}")), kept = listOf("$$"))),
        keywords = words("assert else if in inherit let or rec then with"), constants = words("true false null"),
        functions = words("abort baseNameOf builtins derivation dirOf fetchTarball import isNull map removeAttrs throw toString"),
        nameCharacters = "-'", isIndentedByBrackets = false, indentation = "  ", callsWithoutBrackets = true,
    )

    val CMake = LanguageDescription(
        "CMake", words("cmake"), words("cmakelists.txt"), programs = words("cmake"),
        lineComments = listOf("#"), blockComments = listOf(BlockComment("#[[", "]]", isLong = true)),
        strings = listOf(StringRule("\"", spans = true, holes = listOf(Hole("\${", "}"), Hole("\$ENV{", "}"))), StringRule("[[", "]]", escape = null, spans = true, isLong = true)),
        keywords = words("block break continue else elseif endblock endforeach endfunction endif endmacro endwhile foreach function if include macro return while and or not defined exists matches strequal equal less greater version_less version_greater version_equal in_list"),
        constants = words("on off true false"),
        functions = words(
            """add_compile_options add_custom_command add_custom_target add_executable add_library add_subdirectory add_test cmake_minimum_required configure_file enable_testing execute_process
            fetchcontent_declare fetchcontent_makeavailable file find_library find_package find_path get_filename_component install list message option project set string target_compile_definitions
            target_compile_features target_compile_options target_include_directories target_link_libraries target_sources""",
        ),
        declares = mapOf("function" to Function, "macro" to Function), ignoresCase = true, nameCharacters = "-.+", hasCapitalTypes = false,
        blockWords = words("if elseif else foreach while function macro block"), blockEnds = words("endif endforeach endwhile endfunction endmacro endblock"),
    )

    val Protobuf = LanguageDescription(
        "Protocol Buffers", words("proto"), lineComments = listOf("//"), blockComments = listOf(C_COMMENT), strings = listOf(DOUBLE, SINGLE),
        keywords = words("edition enum extend extensions group import map message oneof option optional package public repeated required reserved returns rpc service stream syntax to weak"),
        types = words("bool bytes double fixed32 fixed64 float int32 int64 sfixed32 sfixed64 sint32 sint64 string uint32 uint64"), constants = words("true false inf nan max"),
        declares = mapOf("message" to Class, "service" to Interface, "enum" to Enum, "rpc" to Function, "oneof" to Property, "package" to Namespace), indentation = "  ",
    )

    val GraphQL = LanguageDescription(
        "GraphQL", words("graphql graphqls gql"), lineComments = listOf("#"), strings = listOf(StringRule("\"\"\"", escape = null, spans = true), DOUBLE),
        keywords = words("directive enum extend fragment implements input interface mutation on query repeatable scalar schema subscription type union"),
        types = words("Boolean Float ID Int String"), constants = words("true false null"),
        declares = mapOf("type" to Class, "input" to Class, "interface" to Interface, "enum" to Enum, "union" to Class, "scalar" to Class, "query" to Function, "mutation" to Function, "subscription" to Function, "fragment" to Function),
        variableMarks = "$", annotationMarks = "@", indentation = "  ",
    )

    val PowerShell = LanguageDescription(
        "PowerShell", words("ps1 psm1 psd1"), programs = words("pwsh powershell"),
        lineComments = listOf("#"), blockComments = listOf(BlockComment("<#", "#>")),
        strings = listOf(
            StringRule("@\"", "\"@", escape = '`', spans = true, holes = listOf(Hole("$(", ")"), Hole("\${", "}"), Hole("$"))), StringRule("@'", "'@", escape = null, spans = true),
            StringRule("\"", escape = '`', spans = true, holes = listOf(Hole("$(", ")"), Hole("\${", "}"), Hole("$"))), StringRule("'", escape = null, spans = true),
        ),
        keywords = words("begin break catch class continue data do dynamicparam else elseif end enum exit filter finally for foreach from function hidden if in param process return static switch throw trap try until using while"),
        constants = words("\$true \$false \$null"),
        functions = words(
            """Add-Content Copy-Item ForEach-Object Get-ChildItem Get-Content Get-Item Get-Process Get-Service Import-Module Invoke-RestMethod Invoke-WebRequest Join-Path New-Item New-Object
            Out-File Remove-Item Select-Object Set-Content Set-Location Sort-Object Start-Process Test-Path Where-Object Write-Error Write-Host Write-Output""",
        ),
        declares = mapOf("function" to Function, "filter" to Function, "class" to Class, "enum" to Enum), ignoresCase = true, nameCharacters = "-", variableMarks = "$", variableSigns = "_?^$", hasCapitalTypes = false, callsWithoutBrackets = true,
    )

    val Batch = LanguageDescription(
        "Batch", words("bat cmd"), lineComments = emptyList(), firstComments = listOf("rem", "::", "@rem"), strings = listOf(StringRule("\"", escape = null)),
        keywords = words("call cd cls copy defined del do echo else endlocal equ errorlevel exist exit for geq goto gtr if in leq lss md mkdir move neq not off on pause popd pushd rd ren rmdir set setlocal shift start title type"),
        ignoresCase = true, hasCapitalTypes = false, isIndentedByBrackets = false,
    )

    private const val SHADER_TYPES = """bool bvec2 bvec3 bvec4 double float half int ivec2 ivec3 ivec4 mat2 mat3 mat4 sampler2D sampler3D samplerCube uint uvec2 uvec3 uvec4 vec2 vec3 vec4 void
        float2 float3 float4 float3x3 float4x4 half2 half3 half4 int2 int3 int4 uint2 uint3 uint4 Texture2D SamplerState"""

    /** GLSL, HLSL and Metal, which are C with vectors. */
    val Shader = LanguageDescription(
        "Shader", words("glsl vert frag geom comp tesc tese vs hlsl fx metal shader compute"), lineComments = listOf("//"), blockComments = listOf(C_COMMENT), strings = listOf(DOUBLE),
        keywords = words(
            """attribute break buffer case cbuffer centroid const constant continue default device discard do else flat for fragment highp if in inout invariant kernel layout lowp mediump namespace out
            precision readonly register return shared smooth static struct switch thread threadgroup typedef uniform using varying vertex while writeonly""",
        ),
        types = words(SHADER_TYPES), constants = words("true false"),
        functions = words("abs clamp cos cross distance dot exp floor fract length lerp max min mix normalize pow reflect saturate sin smoothstep sqrt step texture"), annotationMarks = "#",
    )

    val Wgsl = LanguageDescription(
        "WGSL", words("wgsl"), lineComments = listOf("//"), blockComments = listOf(NESTED_COMMENT), strings = listOf(DOUBLE),
        keywords = words("alias break case const const_assert continue continuing default diagnostic discard else enable fn for function if let loop override private read read_write requires return storage struct switch uniform var while workgroup write"),
        types = words("array atomic bool f16 f32 i32 u32 mat2x2 mat3x3 mat4x4 mat2x2f mat3x3f mat4x4f ptr sampler texture_2d vec2 vec3 vec4 vec2f vec3f vec4f vec2i vec3i vec4i vec2u vec3u vec4u"),
        constants = words("true false"),
        functions = words("abs all any clamp cos cross distance dot exp floor fract length max min mix normalize pow select sin smoothstep sqrt step textureLoad textureSample"),
        declares = mapOf("fn" to Function, "struct" to Class, "alias" to Class, "var" to Property, "const" to Property, "override" to Property), annotationMarks = "@",
    )

    val VisualBasic = LanguageDescription(
        "Visual Basic", words("vb vbs bas"), lineComments = listOf("'"), firstComments = listOf("rem"), strings = listOf(StringRule("$\"", "\"", escape = null, holes = listOf(Hole("{", "}"))), StringRule("\"", escape = null)),
        keywords = words(
            """addhandler addressof alias and andalso as async await byref byval call case catch class const continue declare default delegate dim directcast do each else elseif end enum erase error event
            exit finally for friend function get gettype global goto handles if implements imports in inherits interface is isnot let lib like loop me mod module mustinherit mustoverride mybase
            namespace narrowing new next not notinheritable of on operator option optional or orelse overloads overridable overrides paramarray partial private property protected public raiseevent
            readonly redim removehandler resume return select set shadows shared static step stop structure sub synclock then throw to try trycast typeof until using wend when while widening with
            withevents writeonly xor yield""",
        ),
        types = words("boolean byte char date decimal double integer long object sbyte short single string uinteger ulong ushort"), constants = words("true false nothing"),
        declares = mapOf("class" to Class, "module" to Class, "structure" to Class, "interface" to Interface, "enum" to Enum, "namespace" to Namespace, "sub" to Function, "function" to Function, "property" to Property),
        ignoresCase = true, hasCapitalTypes = false,
        blockWords = words("for while do select try catch finally else elseif case using synclock with"), blockWithin = words("sub function class module structure interface enum namespace"), blockTails = words("then"),
        blockEnds = words("end next loop wend"), indentation = "    ",
    )

    val Clojure = LanguageDescription(
        "Clojure", words("clj cljs cljc edn bb"), programs = words("bb clojure"), lineComments = listOf(";"), strings = listOf(StringRule("\"", spans = true)),
        keywords = words("case catch cond cond-> cond->> condp def defmacro defmethod defmulti defn defn- defonce defprotocol defrecord deftype do doseq dotimes extend-protocol finally fn for if if-let if-not import let letfn loop new ns quote recur reify require throw try use var when when-let when-not"),
        constants = words("true false nil"),
        functions = words("apply assoc assoc-in atom comp concat conj count deref dissoc filter first get get-in group-by into keys map mapv merge nth partial print println range reduce remove reset! rest select-keys seq some str swap! update vals vec"),
        declares = mapOf("defn" to Function, "defn-" to Function, "defmacro" to Function, "defmulti" to Function, "def" to Property, "defonce" to Property, "defprotocol" to Interface, "defrecord" to Class, "deftype" to Class, "ns" to Namespace),
        nameCharacters = "-*+!?<>='./&", hasSymbols = true, callsInBrackets = true, hasCapitalTypes = false, isFoldedByIndentation = true, indentation = "  ",
    )

    val Lisp = LanguageDescription(
        "Lisp", words("lisp lsp cl el scm ss rkt sld asd"), words(".emacs"), words("sbcl clisp guile racket"),
        lineComments = listOf(";"), blockComments = listOf(BlockComment("#|", "|#", nests = true)), strings = listOf(StringRule("\"", spans = true)),
        keywords = words(
            """and begin case catch cond declare defclass defconst defcustom define define-record-type define-syntax defgeneric defgroup defmacro defmethod defmodule defpackage defparameter defstruct defun defvar
            delay do dolist dotimes else flet if in-package import interactive labels lambda let let* letrec loop module or progn provide quasiquote quote require return setf setq syntax-rules unless
            unwind-protect when while with-open-file""",
        ),
        constants = words("nil t"),
        functions = words("append apply assoc car cdr concat cons eq equal format funcall length list mapcar member message not null princ print reverse"),
        declares = mapOf("defun" to Function, "defmacro" to Function, "defgeneric" to Function, "defmethod" to Function, "define" to Function, "defvar" to Property, "defconst" to Property, "defcustom" to Property, "defparameter" to Property, "defclass" to Class, "defstruct" to Class),
        nameCharacters = "-*+!?<>=/.%&", hasSymbols = true, callsInBrackets = true, hasCapitalTypes = false, isFoldedByIndentation = true, indentation = "  ",
    )

    val Solidity = LanguageDescription(
        "Solidity", words("sol"), lineComments = listOf("//"), blockComments = listOf(C_COMMENT), strings = listOf(DOUBLE, SINGLE),
        keywords = words(
            """abstract anonymous as assembly break calldata case catch constant constructor continue contract delete do else emit enum error event external fallback for from function if immutable import
            indexed interface internal is library mapping memory modifier new override payable pragma private public pure receive return returns revert storage struct switch throw try type unchecked using view virtual while""",
        ),
        types = words("address bool bytes bytes4 bytes20 bytes32 int int8 int128 int256 string uint uint8 uint16 uint32 uint64 uint96 uint128 uint160 uint256 var"), constants = words("true false this super wei gwei ether seconds minutes hours days"),
        functions = words("abi assert block keccak256 msg require selfdestruct tx"),
        declares = mapOf("contract" to Class, "library" to Class, "interface" to Interface, "struct" to Class, "enum" to Enum, "function" to Function, "modifier" to Function, "event" to Property, "error" to Property), namedFunctions = words("constructor fallback receive"), indentation = "    ",
    )

    val Nim = LanguageDescription(
        "Nim", words("nim nims nimble"), lineComments = listOf("#"), blockComments = listOf(BlockComment("#[", "]#", nests = true)),
        strings = listOf(StringRule("\"\"\"", escape = null, spans = true), StringRule("r\"", "\"", escape = null), StringRule("&\"", "\"", holes = listOf(Hole("{", "}"))), DOUBLE, CHARACTER),
        keywords = words(
            """addr and as asm bind block break case cast concept const continue converter defer discard distinct div do elif else end enum except export finally for from func if import in include interface
            is isnot iterator let macro method mixin mod nil not notin object of or out proc ptr raise ref return shl shr static template try tuple type using var when while xor yield""",
        ),
        types = words("bool char cstring float float32 float64 int int8 int16 int32 int64 seq string uint uint8 uint16 uint32 uint64 void"), constants = words("true false"),
        functions = words("add assert echo high inc len low newSeq quit result"),
        declares = mapOf("proc" to Function, "func" to Function, "method" to Function, "iterator" to Function, "template" to Function, "macro" to Function, "converter" to Function),
        blockTails = words("= :"), blockWords = words("type const let var"), indentation = "  ", callsWithoutBrackets = true,
    )

    val Pascal = LanguageDescription(
        "Pascal", words("pas pp dpr dpk lpr"), lineComments = listOf("//"), blockComments = listOf(BlockComment("{", "}"), BlockComment("(*", "*)")), strings = listOf(StringRule("'", escape = null)),
        keywords = words(
            """and array as asm begin case class const constructor destructor div do downto else end except exports file finalization finally for function goto if implementation implements in inherited
            initialization inline interface is label library mod not object of on operator or out overload override packed private procedure program property protected public published raise record
            repeat set shl shr then threadvar to try type unit until uses var virtual while with xor""",
        ),
        types = words("ansistring boolean byte cardinal char double extended int64 integer longint longword pchar pointer real shortint single smallint string tobject word"), constants = words("true false nil"),
        functions = words("dec exit freeandnil high inc length low readln setlength writeln"),
        declares = mapOf("procedure" to Function, "function" to Function, "constructor" to Function, "destructor" to Function, "program" to Namespace, "unit" to Namespace), assigned = mapOf("class" to Class, "record" to Class, "interface" to Interface),
        ignoresCase = true, hasCapitalTypes = false,
        blockWords = words("type const var uses interface implementation private protected public published try except finally repeat"), blockTails = words("begin then do else of record class"), blockEnds = words("end until"), indentation = "  ",
    )

    val Fortran = LanguageDescription(
        "Fortran", words("f90 f95 f03 f08 f for f77"), lineComments = listOf("!"), strings = listOf(StringRule("\"", escape = null), StringRule("'", escape = null)),
        keywords = words(
            """abstract allocatable allocate associate call case class close common contains continue cycle data deallocate default dimension do elemental else elseif end enddo endif exit extends external
            final function goto if implicit import in inout inquire intent interface intrinsic module namelist none nullify only open optional out parameter pointer private procedure program protected
            public pure read recursive result return save select stop subroutine target then type use value where while write""",
        ),
        types = words("character complex double integer logical precision real"), declares = mapOf("program" to Namespace, "module" to Namespace, "subroutine" to Function, "function" to Function),
        ignoresCase = true, hasCapitalTypes = false, blockWords = words("program module subroutine do else elseif select case interface contains associate"), blockWithin = words("function"), blockTails = words("then"), blockEnds = words("end enddo endif"), indentation = "  ",
    )

    val Crystal = LanguageDescription(
        "Crystal", words("cr ecr"), programs = words("crystal"), lineComments = listOf("#"),
        strings = listOf(StringRule("\"", spans = true, holes = listOf(Hole("#{", "}"))), CHARACTER, StringRule("`", holes = listOf(Hole("#{", "}")))),
        quotes = words("%w %i %q %Q %r %x %"), hereDocument = "<<", hereHoles = listOf(Hole("#{", "}")), hasPatterns = true, spansPatterns = true,
        keywords = words(
            """abstract alias annotation as begin break case class def do else elsif end ensure enum extend for fun if in include instance_sizeof lib macro module next of out pointerof private protected
            require rescue return select self sizeof struct super then type typeof uninitialized union unless until verbatim when while with yield""",
        ),
        types = words("Array Bool Char Float32 Float64 Hash Int32 Int64 Nil String Symbol UInt8 UInt32 UInt64"), constants = words("true false nil"), functions = words("getter loop p pp print property puts raise setter spawn"),
        declares = mapOf("class" to Class, "module" to Namespace, "struct" to Class, "enum" to Enum, "lib" to Namespace, "def" to Function, "macro" to Function, "fun" to Function),
        nameEndings = "?!", variableMarks = "$@", variableSigns = "~?!", hasSymbols = true, signs = listOf("{%", "%}"),
        blockWords = words("class module struct enum lib if unless while until case begin else elsif when rescue ensure in abstract"), blockWithin = words("def macro"), blockTails = words("do |"), blockEnds = words("end"), indentation = "  ", callsWithoutBrackets = true,
    )

    val D = LanguageDescription(
        "D", words("d di"), programs = words("rdmd"), lineComments = listOf("//"), blockComments = listOf(C_COMMENT, BlockComment("/+", "+/", nests = true)),
        strings = listOf(StringRule("r\"", "\"", escape = null, spans = true), StringRule("`", escape = null, spans = true), StringRule("\"", spans = true), CHARACTER),
        keywords = words(
            """abstract alias align asm assert auto body break case cast catch class const continue debug default delegate delete deprecated do else enum export extern final finally for foreach
            foreach_reverse function goto if immutable import in inout interface invariant is lazy macro mixin module new nothrow out override package pragma private protected public pure ref return
            scope shared static struct super switch synchronized template this throw try typeid typeof union unittest version while with""",
        ),
        types = words("bool byte char dchar double float int long real short string ubyte uint ulong ushort void wchar"), constants = words("true false null"),
        declares = mapOf("class" to Class, "struct" to Class, "interface" to Interface, "enum" to Enum, "template" to Class, "module" to Namespace, "alias" to Class), annotationMarks = "@",
    )

    val GdScript = LanguageDescription(
        "GDScript", words("gd"), lineComments = listOf("#"), strings = listOf(StringRule("\"\"\"", spans = true), StringRule("'''", spans = true), DOUBLE, SINGLE),
        keywords = words("and as assert await break breakpoint class class_name const continue elif else enum extends for func if in is match not or pass return self signal static super var when while"),
        types = words("Array Dictionary String Vector2 Vector3 bool float int void"), constants = words("true false null PI TAU INF NAN"), functions = words("clamp emit_signal lerp load preload print push_error queue_free randf randi range"),
        declares = mapOf("func" to Function, "class" to Class, "class_name" to Class, "enum" to Enum, "signal" to Property, "var" to Property, "const" to Property),
        annotationMarks = "@", variableMarks = "$", blockTails = words(":"), indentation = "\t",
    )

    val Tcl = LanguageDescription(
        "Tcl", words("tcl tk"), programs = words("tclsh wish"), lineComments = listOf("#"), strings = listOf(StringRule("\"", spans = true, holes = listOf(Hole("$")))),
        keywords = words("append array break catch continue dict else elseif error eval expr for foreach global if incr lappend list namespace package proc puts return set source string switch then upvar uplevel variable while"),
        declares = mapOf("proc" to Function), nameCharacters = ":", variableMarks = "$", hasCapitalTypes = false, callsWithoutBrackets = true,
    )

    val Vim = LanguageDescription(
        "Vim script", words("vim vimrc"), words("_vimrc"), firstComments = listOf("\""), strings = listOf(DOUBLE, StringRule("'", escape = null)),
        keywords = words("augroup autocmd break call catch colorscheme command continue def echo echom else elseif enddef endfor endfunction endif endtry endwhile execute export finally finish for function highlight if import in inoremap let map nnoremap noremap normal return set setlocal silent source syntax throw try unlet vim9script vnoremap while"),
        declares = mapOf("function" to Function, "def" to Function), nameCharacters = ":#", variableMarks = "&", hasCapitalTypes = false,
        blockWords = words("if elseif else for while function def try catch finally"), blockEnds = words("endif endfor endwhile endfunction enddef endtry"),
    )

    val Prisma = LanguageDescription(
        "Prisma", words("prisma"), lineComments = listOf("//"), strings = listOf(DOUBLE), keywords = words("datasource enum generator model type view"),
        types = words("BigInt Boolean Bytes DateTime Decimal Float Int Json String"), constants = words("true false null"),
        declares = mapOf("model" to Class, "enum" to Enum, "type" to Class, "view" to Class, "datasource" to Object, "generator" to Object), annotationMarks = "@", indentation = "  ",
    )

    val Awk = LanguageDescription(
        "AWK", words("awk gawk"), programs = words("awk gawk mawk"), lineComments = listOf("#"), strings = listOf(DOUBLE), hasPatterns = true,
        keywords = words("BEGIN END break continue delete do else exit for func function getline if in next nextfile print printf return while"), constants = words("FILENAME FNR FS NF NR OFS ORS RS"),
        functions = words("gsub index length match split sprintf sub substr tolower toupper"), declares = mapOf("function" to Function, "func" to Function), variableMarks = "$", hasCapitalTypes = false,
    )

    val Assembly = LanguageDescription(
        "Assembly", words("asm s nasm"), lineComments = listOf(";", "#", "//"), blockComments = listOf(C_COMMENT), strings = listOf(DOUBLE, SINGLE),
        keywords = words("add and call cmp db dd dec div dq dw equ extern global imul inc int ja jb je jg jge jl jle jmp jne jnz jz lea loop mov movzx mul neg nop not or pop push ret section segment shl shr sub syscall test xor bl b ldr str stp ldp adr adrp svc cbz cbnz"),
        annotationMarks = ".%", ignoresCase = true, hasCapitalTypes = false, isIndentedByBrackets = false, indentation = "    ",
    )

    /** All of them, in the order of the names. */
    val all: List<LanguageDescription> = listOf(
        Lua, Ruby, Php, Swift, Dart, Zig, Scala, Groovy, Haskell, OCaml, FSharp, Elixir, Erlang, Gleam, R, Julia, Perl, Terraform, Nix, CMake, Protobuf, GraphQL, PowerShell, Batch, Shader, Wgsl,
        VisualBasic, Clojure, Lisp, Solidity, Nim, Pascal, Fortran, Crystal, D, GdScript, Tcl, Vim, Prisma, Awk, Assembly,
    ).sortedBy { it.name.lowercase() }

    // Made when a file asks for it: most projects need few of them.
    private val tokenizers: Map<LanguageDescription, Lazy<DescribedTokenizer>> = all.associateWith { lazy { DescribedTokenizer(it) } }

    private val byEnding: Map<String, LanguageDescription> = by(all) { it.endings }
    private val byName: Map<String, LanguageDescription> = by(all) { it.fileNames }
    private val byProgram: Map<String, LanguageDescription> = by(all) { it.programs }
    private val byTitle: Map<String, LanguageDescription> = (all + Php).associateBy { it.name.lowercase() }

    private fun by(languages: List<LanguageDescription>, keys: (LanguageDescription) -> Set<String>): Map<String, LanguageDescription> =
        HashMap<String, LanguageDescription>().apply { for (language in languages) for (key in keys(language)) if (key !in this) put(key, language) }

    /**
     * The languages a user described in files ([LanguageFile]), with what reads them. They come
     * before the editor's own wherever both would read a file, so that one of them can also be
     * described anew. Made as a whole and never changed: files are read on other threads while a
     * new set takes this one's place.
     */
    class Own(val languages: List<LanguageDescription>) {
        internal val tokenizers: Map<LanguageDescription, DescribedTokenizer> = languages.associateWith { DescribedTokenizer(it) }
        internal val byEnding = by(languages) { it.endings }
        internal val byName = by(languages) { it.fileNames }
        internal val byProgram = by(languages) { it.programs }
        internal val numbered: List<DescribedTokenizer> by lazy { if (languages.isEmpty()) numberedOwn else numberedOwn + tokenizers.values }

        /** What reads the file called [name], in small letters, if one of these languages does. */
        fun named(name: String): DescribedTokenizer? = (byName[name] ?: byEnding[name.substringAfterLast('.')])?.let { tokenizers.getValue(it) }

        /** What reads the scripts that [program] runs, if one of these languages does. */
        fun program(program: String): DescribedTokenizer? = byProgram[program]?.let { tokenizers.getValue(it) }
    }

    /** The user's own languages; none until [use] gives some. */
    @Volatile
    var own: Own = Own(emptyList())
        private set

    /**
     * Makes [languages] the user's own, in place of those before. Files that are open keep the
     * tokenizer they have until they ask again ([dev.kpui.editor.model.Tokenizer.forFile]).
     */
    fun use(languages: List<LanguageDescription>) {
        own = Own(languages)
    }

    // The editor's own, each at a place that never changes.
    private val numberedOwn: List<DescribedTokenizer> by lazy { all.map { of(it) } }

    /**
     * Every described language's tokenizer at a place of its own, for where one is kept as a
     * number: the editor's first, then the user's.
     */
    internal val numbered: List<DescribedTokenizer> get() = own.numbered

    /** What reads [language], one of the editor's or of [own], one for all of its files. */
    fun of(language: LanguageDescription): DescribedTokenizer = tokenizers[language]?.value ?: own.tokenizers.getValue(language)

    /** The language of the editor's own that is called [name], however its letters are written, or `null`. */
    fun called(name: String): LanguageDescription? = byTitle[name.lowercase()]

    /** What reads the files that end in [ending], in small letters and without the dot, or `null`. */
    fun ending(ending: String): DescribedTokenizer? = byEnding[ending]?.let { of(it) }

    /** What reads the files that are called [name], in small letters, or `null`. */
    fun named(name: String): DescribedTokenizer? = byName[name]?.let { of(it) }

    /** What reads the scripts that [program] runs, or `null`. */
    fun program(program: String): DescribedTokenizer? = byProgram[program]?.let { of(it) }
}
