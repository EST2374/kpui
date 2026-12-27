package dev.kpui.editor.model.language

import dev.kpui.editor.model.SymbolKind

/**
 * What the editor needs to know of a language to colour it, to list its declarations and to
 * indent it, as data: a [DescribedTokenizer] reads any language that is written down this way.
 * A language whose code means something else from place to place, as a page's, has a tokenizer
 * of its own instead.
 */
class LanguageDescription(
    /** What the language is called, as `Ruby`. */
    val name: String,
    /** The ends of its files' names behind the last dot, in small letters; a fence in a Markdown text goes by them, too. */
    val endings: Set<String>,
    /** Whole names of files, in small letters, as `gemfile`. */
    val fileNames: Set<String> = emptySet(),
    /** The programs that run its scripts, which a first line `#!/usr/bin/env ruby` names. */
    val programs: Set<String> = emptySet(),
    /** What starts a comment up to the end of the line; the first is the one that Ctrl+/ writes. */
    val lineComments: List<String> = emptyList(),
    /** Those that start one only as the first thing on their line, as a batch file's `rem`. */
    val firstComments: List<String> = emptyList(),
    val blockComments: List<BlockComment> = emptyList(),
    val strings: List<StringRule> = emptyList(),
    /** Words and signs behind which any sign may quote a text, as Ruby's `%w[a b]` or Perl's `qq{a}`. */
    val quotes: Set<String> = emptySet(),
    /** Those of [quotes] with a second text behind the first, as Perl's `s/a/b/`. */
    val pairQuotes: Set<String> = emptySet(),
    /** What starts a text up to the line with its word, as `<<` in `<<END`. */
    val hereDocument: String? = null,
    /** The holes in the text of such a one. */
    val hereHoles: List<Hole> = emptyList(),
    /** Whether `/a+/` is a regular expression where a value is expected. */
    val hasPatterns: Boolean = false,
    /** Whether such a one may go on over lines. */
    val spansPatterns: Boolean = false,
    val keywords: Set<String> = emptySet(),
    /** The types that belong to the language; they read as keywords do, but may be called like functions. */
    val types: Set<String> = emptySet(),
    val constants: Set<String> = emptySet(),
    /** Functions that are always there, which completion proposes without a language server. */
    val functions: Set<String> = emptySet(),
    /** The words that declare what is named behind them, as `def` or `class`. */
    val declares: Map<String, SymbolKind> = emptyMap(),
    /** The words that are a function's name themselves, as `init`. */
    val namedFunctions: Set<String> = emptySet(),
    /** The words that make the name in front of a `=` something other than a value, as `function` in Lua's `f = function()`. */
    val assigned: Map<String, SymbolKind> = emptyMap(),
    /** What follows a function's name at the very start of a line where no word declares it, as Haskell's `::`. */
    val signature: String? = null,
    /** Whether `If` and `if` are the same word. */
    val ignoresCase: Boolean = false,
    /** What belongs to a name beside letters, digits and `_`, though not as its first character. */
    val nameCharacters: String = "",
    /** What a name may end in, as Ruby's `empty?`. */
    val nameEndings: String = "",
    /** The signs in front of a variable's name, as `$` and `@`. */
    val variableMarks: String = "",
    /** The signs that are a variable's name behind a `$`, as Perl's `$!`. */
    val variableSigns: String = "",
    /** The signs in front of an annotation, a macro or what a compiler is told. */
    val annotationMarks: String = "",
    /** Whether `:name` is a value of its own. */
    val hasSymbols: Boolean = false,
    /** Whether a call has its function behind the bracket, `(add 1 2)`. */
    val callsInBrackets: Boolean = false,
    /** Whether a function is called without brackets, `puts name`, so that the ones that are always there ([functions]) are told by their names. */
    val callsWithoutBrackets: Boolean = false,
    /** Whether a name with a capital letter in front is a type. */
    val hasCapitalTypes: Boolean = true,
    /** Signs that would begin a comment or a string if they were not read as a whole. */
    val signs: List<String> = emptyList(),
    /** The words at the start of a line behind which a block follows, until one of [blockEnds]. */
    val blockWords: Set<String> = emptySet(),
    /** Those that open one wherever they stand, as Lua's `function`. */
    val blockWithin: Set<String> = emptySet(),
    /** The words and signs at the end of a line behind which one follows, as `do`. */
    val blockTails: Set<String> = emptySet(),
    val blockEnds: Set<String> = emptySet(),
    /** Whether lines further in are a block, which folds: where not every block stands in brackets. */
    val isFoldedByIndentation: Boolean = blockWords.isNotEmpty() || blockTails.isNotEmpty() || blockWithin.isNotEmpty(),
    /** Whether brackets alone say how far in a line is, so that the editor may indent the code anew. */
    val isIndentedByBrackets: Boolean = !isFoldedByIndentation,
    /** One level of indentation, where all of the language's code has the same. */
    val indentation: String? = null,
)

/** A comment from [open] to [close]; one inside another counts where it [nests]. One that [isOwnLines] begins and ends at the very start of a line and takes all of it. Between the brackets of one that [isLong] there may be any number of `=`, as in `--[==[`, and as many end it. */
class BlockComment(val open: String, val close: String, val nests: Boolean = false, val isOwnLines: Boolean = false, val isLong: Boolean = false)

/**
 * A text from [open] to [close], or to the end of the line where [close] is empty. It goes on
 * over lines only where it [spans] them. [escape] takes the character behind it into the text,
 * [kept] are signs that do the same as a whole, and [holes] hold code. One that [isCharacter]
 * is a text only when a single character is in it, for its sign means something else too. [isLong] is that of [BlockComment].
 */
class StringRule(
    val open: String,
    val close: String = open,
    val escape: Char? = '\\',
    val spans: Boolean = false,
    val holes: List<Hole> = emptyList(),
    val kept: List<String> = emptyList(),
    val isCharacter: Boolean = false,
    val isLong: Boolean = false,
)

/** Code in a text, from [open] to [close]; a name alone, as in `"$name"`, where [close] is empty. The last [shared] characters of [open] are code already, as the `$` of PHP's `{$name}`. */
class Hole(val open: String, val close: String = "", val shared: Int = 0)
