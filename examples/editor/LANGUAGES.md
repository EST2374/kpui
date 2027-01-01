# Describing a language of your own

The editor colours a language, folds it, lists its declarations and writes its comments from a
description: what begins a comment, what a string looks like, which words are the language's own.
Most languages the editor knows are such descriptions (`Languages.kt`), and you can add one
without building the editor, as a JSON file.

- **For a project:** one file per language in the project's folder `.kpui-editor/languages/`,
  as `.kpui-editor/languages/oak.json`. Commit it, and everyone who opens the project has the
  language, also on a phone and in the browser.
- **For every project:** "Languages for every project…" in the File menu opens
  `~/.config/kpui-editor/languages.json`, which holds a list of them (`[{...}, {...}]`).

"Describe a language…" in the File menu asks for the end of the files' names, proposes the one of
the file in front and opens the description, made from an example. For a language the editor
already describes (Lua, Ruby, Terraform, ...) the new file starts with everything the editor
knows of it, to be changed.

Saving a description colours the open files anew at once. What is wrong in a file is said in the
status bar (`oak.json: "keywrds" is no key of a language; "keywords" is one.`); the rest of the
file still counts. Where a project's language and one of yours read the same files, the
project's counts, and both come before the editor's own: a file for `kt` replaces the editor's
Kotlin colours for this project.

## A small one

```json
{
  "name": "Oak",
  "endings": ["oak"],
  "lineComments": ["#"],
  "blockComments": [{"open": "/*", "close": "*/"}],
  "strings": ["\"", {"open": "'", "escape": null}],
  "keywords": "if else for while return fn let",
  "types": "int text",
  "constants": "true false none",
  "functions": "print",
  "declares": {"fn": "function", "let": "property"}
}
```

Lists of words are written as a list (`["if", "else"]`) or as one text with spaces between the
words (`"if else"`).

## Like a language the editor knows

`like` takes everything that the file leaves out from one of the editor's described languages,
by its name:

```json
{
  "name": "Oak",
  "like": "Lua",
  "endings": ["oak"],
  "keywords": "and break do else elseif end for function if in local not or return then while grow"
}
```

A key that is given replaces the other language's value as a whole. Without `endings`,
`fileNames` and `programs` the file describes that language itself anew, for its own files:

```json
{
  "like": "Lua",
  "functions": "print require log trace"
}
```

## The keys

Which files:

| Key | What it says |
| --- | --- |
| `name` | What the language is called. Without it, the file's name. |
| `like` | A described language of the editor to start from, as `"Lua"`. |
| `endings` | The ends of the files' names, as `["oak"]`. |
| `fileNames` | Whole names of files, as `["Oakfile"]`. |
| `programs` | The programs that run its scripts, which a first line `#!/usr/bin/env oak` names. |

Comments and strings:

| Key | What it says |
| --- | --- |
| `lineComments` | What begins a comment up to the end of the line. Ctrl+/ writes the first. |
| `firstComments` | Those that begin one only as the first thing on their line, as a batch file's `rem`. |
| `blockComments` | Comments with a beginning and an end: `{"open": "/*", "close": "*/"}` or `["/*", "*/"]`. `"nests": true` where one may stand inside another; `"isOwnLines": true` where both stand at the start of lines of their own, as Ruby's `=begin`; `"isLong": true` for Lua's `--[==[`. |
| `strings` | Each one the sign that opens and closes it (`"\""`), or `{"open": ..., "close": ..., "escape": ..., "spans": ..., "holes": ..., "kept": ..., "isCharacter": ..., "isLong": ...}`. `close` is `open` unless given, and empty for a text to the end of its line. `escape` is `\` unless given, `null` for none. `"spans": true` lets it go on over lines. `holes` hold code (below). `kept` are signs that belong to the text as a whole, as `''` in SQL. `"isCharacter": true` is one whose sign means something else too, and which is a text only around a single character, as Rust's `'a'`. |
| `holes` (in a string) | Code in a text: `{"open": "${", "close": "}"}`, or the sign in front of a name alone, as `"$"`. |
| `quotes` | Words and signs behind which any sign may quote a text, as Ruby's `%w`. |
| `pairQuotes` | Those with a second text behind the first, as Perl's `s` in `s/a/b/`. |
| `hereDocument` | What begins a text up to the line with its word, as `<<`. |
| `hereHoles` | The holes in such a text. |
| `hasPatterns` | `true` where `/a+/` is a regular expression. |
| `spansPatterns` | `true` where one may go on over lines. |

Words and names:

| Key | What it says |
| --- | --- |
| `keywords` | The language's own words. |
| `types` | Its own types; coloured as keywords, but they may be called like functions. |
| `constants` | Words such as `true` and `nil`. |
| `functions` | Functions that are always there; completion proposes them. |
| `ignoresCase` | `true` where `If` and `if` are the same word. |
| `nameCharacters` | What belongs to a name beside letters, digits and `_`, as `"-"`. |
| `nameEndings` | What a name may end in, as `"?!"` for Ruby's `empty?`. |
| `variableMarks` | The signs in front of a variable's name, as `"$@"`. |
| `variableSigns` | The signs that are a variable's name behind a `$`, as Perl's `$!`. |
| `annotationMarks` | The signs in front of an annotation or a macro, as `"@"`. |
| `hasSymbols` | `true` where `:name` is a value of its own. |
| `hasCapitalTypes` | `false` where a name with a capital letter in front is no type. |
| `callsInBrackets` | `true` where a call has its function behind the bracket, `(add 1 2)`. |
| `callsWithoutBrackets` | `true` where a function is called without brackets, `puts name`. |
| `signs` | Signs that would begin a comment or a string if they were not read as a whole. |

The outline (File structure, Go to Symbol) and folding:

| Key | What it says |
| --- | --- |
| `declares` | The words that declare what is named behind them, each with what that is: `namespace`, `class`, `interface`, `object`, `enum`, `function` or `property`. List a word under `keywords` too if it is to be coloured as one. |
| `namedFunctions` | Words that are a function's name themselves, as `init`. |
| `assigned` | Words that make the name in front of a `=` something else than a value, as `{"function": "function"}` for Lua's `f = function()`. |
| `signature` | What follows a function's name at the very start of a line where no word declares it, as Haskell's `::`. |
| `blockWords` | Words at the start of a line behind which a block follows, up to one of `blockEnds`. |
| `blockWithin` | Those that open a block wherever they stand, as Lua's `function`. |
| `blockTails` | Words and signs at the end of a line behind which a block follows, as `do`. |
| `blockEnds` | The words that end a block, as `end`. |
| `isFoldedByIndentation` | Whether lines further in are a block that folds. `true` by itself with block words. |
| `isIndentedByBrackets` | Whether brackets alone say how far in a line is, so that Reformat Code may indent anew. `false` by itself with block words. |
| `indentation` | One level, where all code of the language has the same: a number of spaces, or `"tab"`. |

## Limits

A description is read by one tokenizer for all such languages. It does not know what a word means
from where it stands, so a language whose code changes its meaning from place to place (a page
with scripts in it, a Makefile) needs a tokenizer in the editor. What begins a comment or a
string begins with a character of ASCII. A language has at most 30 kinds of strings and 8 of
block comments. Described languages have no language server by themselves; `--lsp=` gives the
editor one.
