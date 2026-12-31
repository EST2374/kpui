package dev.kpui.editor.model.language

import dev.kpui.editor.model.SymbolKind
import dev.kpui.editor.model.lsp.Json

/**
 * A [LanguageDescription] as a file of the user's: JSON whose keys are the description's own
 * names, so that a language the editor does not know gets its colours, comments, folding and
 * outline without a new build of the editor.
 *
 * ```json
 * {
 *   "name": "Oak",
 *   "endings": ["oak"],
 *   "lineComments": ["#"],
 *   "strings": ["\"", {"open": "'", "escape": null}],
 *   "keywords": "fn let if else return",
 *   "declares": {"fn": "function", "let": "property"}
 * }
 * ```
 *
 * Words may be a list or one text with spaces between them. `"like": "Lua"` takes everything
 * that the file leaves out from a language the editor knows. A file may hold a list of such
 * objects. What a file says wrongly is told in words for the one who wrote it ([Read.problems])
 * and left out; the rest of the language still counts, for a slip in one key should not take all
 * colours away.
 */
object LanguageFile {
    /** What a file gave: the [languages] that could be read, and what is wrong in it, each of the [problems] one sentence. */
    class Read(val languages: List<LanguageDescription>, val problems: List<String>)

    /** The end of such a file's name. */
    const val ENDING = ".json"

    /** A file with more characters than this is not read: no language needs as many, and every one is kept in memory. */
    const val LONGEST = 2_000_000

    /**
     * Reads [text], the file called [fileName], whose name without the ending is its language's
     * name where it gives none. [known] finds the language that `like` names; by default those the
     * editor has itself.
     */
    fun read(text: String, fileName: String, known: (name: String) -> LanguageDescription? = Languages::called): Read {
        val problems = ArrayList<String>()
        if (text.length > LONGEST) return Read(emptyList(), listOf("It is longer than $LONGEST characters."))
        val value = try {
            Json.parse(text)
        } catch (failure: IllegalArgumentException) {
            return Read(emptyList(), listOf("It is no JSON: " + withLine(failure.message.orEmpty(), text)))
        }
        val objects = if (value is List<*>) value else listOf(value)
        val languages = ArrayList<LanguageDescription>()
        val fallback = fileName.substringAfterLast('/').let { if (it.endsWith(ENDING, ignoreCase = true)) it.dropLast(ENDING.length) else it }
        objects.forEachIndexed { index, each ->
            // Problems of the third language of a list say so.
            val at = if (value is List<*>) "Language ${index + 1}: " else ""
            @Suppress("UNCHECKED_CAST")
            val fields = (each as? Map<String, Any?>)
            if (fields == null) {
                problems += at + "A language is written between { and }."
            } else {
                Fields(fields, fallback, known) { problems += at + it }.language()?.let { languages += it }
            }
        }
        return Read(languages, problems)
    }

    // "Unexpected 'x' at 120" names a place that nobody counts to: the line it is in.
    private fun withLine(message: String, text: String): String {
        val at = Regex(""" at (\d+)""").findAll(message).lastOrNull() ?: return message
        val offset = at.groupValues[1].toIntOrNull()?.coerceIn(0, text.length) ?: return message
        var line = 1
        for (i in 0 until offset) if (text[i] == '\n') line++
        return message.replaceRange(at.range, " in line $line")
    }

    private val KEYS = setOf(
        "name", "like", "endings", "fileNames", "programs", "lineComments", "firstComments", "blockComments", "strings", "quotes", "pairQuotes", "hereDocument",
        "hereHoles", "hasPatterns", "spansPatterns", "keywords", "types", "constants", "functions", "declares", "namedFunctions", "assigned", "signature", "ignoresCase",
        "nameCharacters", "nameEndings", "variableMarks", "variableSigns", "annotationMarks", "hasSymbols", "callsInBrackets", "callsWithoutBrackets", "hasCapitalTypes", "signs",
        "blockWords", "blockWithin", "blockTails", "blockEnds", "isFoldedByIndentation", "isIndentedByBrackets", "indentation",
    )

    /** The keys a language can have in a file, for completion and for the documentation. */
    val keys: Set<String> get() = KEYS

    // What a tokenizer can keep apart in the state of a line (DescribedTokenizer's QUOTED and COMMENTS).
    private const val MOST_STRINGS = 30
    private const val MOST_COMMENTS = 8

    private val KINDS: Map<String, SymbolKind> = SymbolKind.entries.associateBy { it.name.lowercase() }

    // One language's keys, read one by one; [problem] takes what is wrong with them.
    private class Fields(val fields: Map<String, Any?>, val fallback: String, known: (String) -> LanguageDescription?, val problem: (String) -> Unit) {
        val base: LanguageDescription? = (fields["like"] as? String)?.let { name -> known(name) ?: null.also { problem("\"like\" names \"$name\", which is no language the editor knows.") } }

        init {
            if ("like" in fields && fields["like"] !is String) problem("\"like\" is the name of a language, as \"Lua\".")
            for (key in fields.keys) if (key !in KEYS) problem("\"$key\" is no key of a language" + (nearest(key)?.let { "; \"$it\" is one." } ?: "."))
        }

        private fun nearest(key: String): String? = KEYS.minByOrNull { distance(key.lowercase(), it.lowercase()) }?.takeIf { distance(key.lowercase(), it.lowercase()) <= 2 }

        // How many characters have to be changed, added or left out to make [a] into [b].
        private fun distance(a: String, b: String): Int {
            var row = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val next = IntArray(b.length + 1)
                next[0] = i
                for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                row = next
            }
            return row[b.length]
        }

        fun language(): LanguageDescription? {
            val default = base ?: EMPTY
            val name = (text("name") ?: fallback).trim().ifEmpty { fallback }
            // Which files are its own is said as a whole: a language "like Lua" for `.oak` does not take Lua's scripts along.
            val saysFiles = "endings" in fields || "fileNames" in fields || "programs" in fields
            val endings = if (saysFiles) words("endings", emptySet()).mapTo(LinkedHashSet()) { it.removePrefix(".").lowercase() } else default.endings
            val fileNames = if (saysFiles) words("fileNames", emptySet()).mapTo(LinkedHashSet()) { it.lowercase() } else default.fileNames
            val programs = if (saysFiles) words("programs", emptySet()).mapTo(LinkedHashSet()) { it.lowercase() } else default.programs
            if (endings.isEmpty() && fileNames.isEmpty() && programs.isEmpty()) {
                problem("It does not say which files are written in $name: \"endings\", as [\"oak\"], \"fileNames\" or \"programs\".")
                return null
            }
            val blockWords = words("blockWords", default.blockWords)
            val blockWithin = words("blockWithin", default.blockWithin)
            val blockTails = words("blockTails", default.blockTails)
            // What follows from the block words follows from the new ones, unless the file says it.
            val saysBlocks = "blockWords" in fields || "blockWithin" in fields || "blockTails" in fields
            val folded = flag("isFoldedByIndentation", if (saysBlocks || base == null) blockWords.isNotEmpty() || blockTails.isNotEmpty() || blockWithin.isNotEmpty() else default.isFoldedByIndentation)
            return LanguageDescription(
                name = name,
                endings = endings,
                fileNames = fileNames,
                programs = programs,
                lineComments = opens("lineComments", default.lineComments),
                firstComments = opens("firstComments", default.firstComments),
                blockComments = blockComments(default.blockComments),
                strings = strings(default.strings),
                quotes = opens("quotes", default.quotes.toList()).toCollection(LinkedHashSet()),
                pairQuotes = opens("pairQuotes", default.pairQuotes.toList()).toCollection(LinkedHashSet()),
                hereDocument = if ("hereDocument" in fields) opens("hereDocument", emptyList()).firstOrNull() else default.hereDocument,
                hereHoles = if ("hereHoles" in fields) holes("hereHoles", fields["hereHoles"]) else default.hereHoles,
                hasPatterns = flag("hasPatterns", default.hasPatterns),
                spansPatterns = flag("spansPatterns", default.spansPatterns),
                keywords = words("keywords", default.keywords),
                types = words("types", default.types),
                constants = words("constants", default.constants),
                functions = words("functions", default.functions),
                declares = kinds("declares", default.declares),
                namedFunctions = words("namedFunctions", default.namedFunctions),
                assigned = kinds("assigned", default.assigned),
                signature = if ("signature" in fields) text("signature")?.takeIf { it.isNotEmpty() } else default.signature,
                ignoresCase = flag("ignoresCase", default.ignoresCase),
                nameCharacters = signs("nameCharacters", default.nameCharacters),
                nameEndings = signs("nameEndings", default.nameEndings),
                variableMarks = signs("variableMarks", default.variableMarks),
                variableSigns = signs("variableSigns", default.variableSigns),
                annotationMarks = signs("annotationMarks", default.annotationMarks),
                hasSymbols = flag("hasSymbols", default.hasSymbols),
                callsInBrackets = flag("callsInBrackets", default.callsInBrackets),
                callsWithoutBrackets = flag("callsWithoutBrackets", default.callsWithoutBrackets),
                hasCapitalTypes = flag("hasCapitalTypes", default.hasCapitalTypes),
                signs = opens("signs", default.signs),
                blockWords = blockWords,
                blockWithin = blockWithin,
                blockTails = blockTails,
                blockEnds = words("blockEnds", default.blockEnds),
                isFoldedByIndentation = folded,
                isIndentedByBrackets = flag("isIndentedByBrackets", if (saysBlocks || "isFoldedByIndentation" in fields || base == null) !folded else default.isIndentedByBrackets),
                indentation = indentation(default.indentation),
            )
        }

        private fun text(key: String): String? {
            val value = fields[key] ?: return null
            return value as? String ?: null.also { problem("\"$key\" is a text between quotes.") }
        }

        private fun flag(key: String, default: Boolean): Boolean {
            val value = fields[key] ?: return default
            return value as? Boolean ?: default.also { problem("\"$key\" is true or false, without quotes.") }
        }

        // Signs written one behind the other, as "?!".
        private fun signs(key: String, default: String): String = if (key in fields) text(key).orEmpty() else default

        // Words as a list, or as one text with spaces between them; `null` for something else.
        private fun listed(key: String, value: Any?): List<String>? = when (value) {
            is String -> value.split(' ', '\n', '\t').filter { it.isNotEmpty() }
            is List<*> -> if (value.all { it is String }) value.map { it as String }.filter { it.isNotEmpty() } else null
            else -> null
        } ?: null.also { problem("\"$key\" is a list of words, as [\"if\", \"else\"] or \"if else\".") }

        private fun words(key: String, default: Set<String>): Set<String> {
            if (key !in fields) return default
            return listed(key, fields[key])?.toCollection(LinkedHashSet()) ?: default
        }

        // Words that begin something in the code. The tokenizer finds them by their first character in a table of ASCII.
        private fun opens(key: String, default: List<String>): List<String> {
            if (key !in fields) return default
            if (fields[key] == null) return emptyList()
            val all = listed(key, fields[key]) ?: return default
            return all.filter { begins(key, it) }.distinct()
        }

        private fun begins(key: String, open: String): Boolean {
            if (open.isEmpty()) return false.also { problem("In \"$key\" something begins with nothing.") }
            if (open[0].code >= ASCII || open[0].isWhitespace()) return false.also { problem("\"$open\" in \"$key\" begins with a character the editor cannot look for: only those of ASCII, and no space.") }
            return true
        }

        private fun kinds(key: String, default: Map<String, SymbolKind>): Map<String, SymbolKind> {
            if (key !in fields) return default
            val given = fields[key] as? Map<*, *> ?: return default.also { problem("\"$key\" says what each word declares, as {\"def\": \"function\"}.") }
            val out = LinkedHashMap<String, SymbolKind>()
            for ((word, kind) in given) {
                val found = (kind as? String)?.let { KINDS[it.lowercase()] }
                if (found == null) problem("\"$word\" in \"$key\" declares one of ${KINDS.keys.joinToString(", ")}.") else if (word.toString().isNotEmpty()) out[word.toString()] = found
            }
            return out
        }

        private fun blockComments(default: List<BlockComment>): List<BlockComment> {
            val key = "blockComments"
            if (key !in fields) return default
            if (fields[key] == null) return emptyList()
            val given = fields[key] as? List<*> ?: return default.also { problem("\"$key\" is a list, as [{\"open\": \"/*\", \"close\": \"*/\"}].") }
            val out = ArrayList<BlockComment>()
            for (each in given) {
                // The short way: ["/*", "*/"].
                val pair = (each as? List<*>)?.takeIf { it.size == 2 && it.all { part -> part is String } }
                val rule = each as? Map<*, *>
                val open = pair?.get(0) as? String ?: rule?.get("open") as? String
                val close = pair?.get(1) as? String ?: rule?.get("close") as? String
                if (open == null || close == null) {
                    problem("A comment in \"$key\" has an \"open\" and a \"close\", as {\"open\": \"/*\", \"close\": \"*/\"}.")
                    continue
                }
                if (rule != null) others(rule, key, "open", "close", "nests", "isOwnLines", "isLong")
                if (!begins(key, open)) continue
                if (close.isEmpty()) {
                    problem("The comment \"$open\" in \"$key\" needs something that closes it.")
                    continue
                }
                out += BlockComment(open, close, truth(rule, key, "nests"), truth(rule, key, "isOwnLines"), truth(rule, key, "isLong"))
            }
            if (out.size > MOST_COMMENTS) problem("\"$key\" has more than $MOST_COMMENTS comments; the rest is left out.")
            return out.take(MOST_COMMENTS)
        }

        private fun strings(default: List<StringRule>): List<StringRule> {
            val key = "strings"
            if (key !in fields) return default
            if (fields[key] == null) return emptyList()
            val given = fields[key] as? List<*> ?: return default.also { problem("\"$key\" is a list, as [\"\\\"\", {\"open\": \"'\", \"escape\": null}].") }
            val out = ArrayList<StringRule>()
            for (each in given) {
                val rule = each as? Map<*, *>
                val open = each as? String ?: rule?.get("open") as? String
                if (open == null) {
                    problem("A string in \"$key\" is the sign that opens it, or has an \"open\", as {\"open\": \"'\"}.")
                    continue
                }
                if (rule != null) others(rule, key, "open", "close", "escape", "spans", "holes", "kept", "isCharacter", "isLong")
                if (!begins(key, open)) continue
                val close = if (rule != null && "close" in rule) rule["close"] as? String ?: "".also { problem("The \"close\" of the string \"$open\" is a text; an empty one ends it with its line.") } else open
                var escape: Char? = '\\'
                if (rule != null && "escape" in rule) {
                    val given = rule["escape"]
                    escape = (given as? String)?.singleOrNull()
                    if (given != null && given != "" && escape == null) problem("The \"escape\" of the string \"$open\" is one character, or null for none.")
                }
                val kept = if (rule != null && "kept" in rule) listed("kept", rule["kept"]).orEmpty() else emptyList()
                out += StringRule(open, close, escape, truth(rule, key, "spans"), if (rule != null && "holes" in rule) holes("holes", rule["holes"]) else emptyList(), kept, truth(rule, key, "isCharacter"), truth(rule, key, "isLong"))
            }
            if (out.size > MOST_STRINGS) problem("\"$key\" has more than $MOST_STRINGS strings; the rest is left out.")
            return out.take(MOST_STRINGS)
        }

        private fun holes(key: String, value: Any?): List<Hole> {
            if (value == null) return emptyList()
            val given = value as? List<*> ?: return emptyList<Hole>().also { problem("\"$key\" is a list, as [{\"open\": \"\${\", \"close\": \"}\"}, \"$\"].") }
            val out = ArrayList<Hole>()
            for (each in given) {
                val rule = each as? Map<*, *>
                val open = each as? String ?: rule?.get("open") as? String
                if (open.isNullOrEmpty()) {
                    problem("A hole in \"$key\" is the sign in front of a name, as \"$\", or has an \"open\" and a \"close\".")
                    continue
                }
                if (rule != null) others(rule, key, "open", "close", "shared")
                val close = rule?.get("close") as? String ?: ""
                val shared = (rule?.get("shared") as? Long)?.toInt() ?: 0
                if (rule != null && "shared" in rule && (rule["shared"] !is Long || shared !in 0 until open.length)) {
                    problem("The \"shared\" of the hole \"$open\" counts the last characters of its \"open\" that are code already: less than all of them.")
                    continue
                }
                out += Hole(open, close, shared)
            }
            return out
        }

        private fun truth(rule: Map<*, *>?, key: String, name: String): Boolean {
            val value = rule?.get(name) ?: return false
            return value as? Boolean ?: false.also { problem("\"$name\" in \"$key\" is true or false, without quotes.") }
        }

        private fun others(rule: Map<*, *>, key: String, vararg known: String) {
            for (name in rule.keys) if (name !in known) problem("\"$name\" is nothing that \"$key\" knows; it knows ${known.joinToString(", ")}.")
        }

        // One level, written out, as a number of spaces or as "tab".
        private fun indentation(default: String?): String? {
            val key = "indentation"
            if (key !in fields) return default
            return when (val value = fields[key]) {
                null -> null
                is Long -> if (value in 1..MOST_SPACES) " ".repeat(value.toInt()) else default.also { problem("\"$key\" is 1 to $MOST_SPACES spaces.") }
                "tab" -> "\t"
                is String -> if (value.isNotEmpty() && value.length <= MOST_SPACES && value.all { it == ' ' || it == '\t' }) value else default.also { problem("\"$key\" is a number of spaces, as 2, or \"tab\".") }
                else -> default.also { problem("\"$key\" is a number of spaces, as 2, or \"tab\".") }
            }
        }
    }

    private const val ASCII = 128
    private const val MOST_SPACES = 16
    private val EMPTY = LanguageDescription("", emptySet())

    /**
     * [language] as a file: every key that says something, in the order of [LanguageDescription],
     * so that a language the editor has can be the start of one's own. [read] gives it back.
     */
    fun write(language: LanguageDescription): String {
        val out = StringBuilder("{\n")
        var first = true

        fun key(name: String, value: String) {
            if (!first) out.append(",\n")
            first = false
            out.append("  ").append(Json.write(name)).append(": ").append(value)
        }

        fun words(name: String, value: Collection<String>) {
            if (value.isNotEmpty()) key(name, list(value.map { Json.write(it) }))
        }

        fun flag(name: String, value: Boolean, default: Boolean) {
            if (value != default) key(name, value.toString())
        }

        fun signs(name: String, value: String) {
            if (value.isNotEmpty()) key(name, Json.write(value))
        }

        fun kinds(name: String, value: Map<String, SymbolKind>) {
            if (value.isNotEmpty()) key(name, "{" + value.entries.joinToString(", ") { Json.write(it.key) + ": " + Json.write(it.value.name.lowercase()) } + "}")
        }

        key("name", Json.write(language.name))
        words("endings", language.endings)
        words("fileNames", language.fileNames)
        words("programs", language.programs)
        words("lineComments", language.lineComments)
        words("firstComments", language.firstComments)
        if (language.blockComments.isNotEmpty()) key("blockComments", list(language.blockComments.map { written(it) }))
        if (language.strings.isNotEmpty()) key("strings", list(language.strings.map { written(it) }))
        words("quotes", language.quotes)
        words("pairQuotes", language.pairQuotes)
        language.hereDocument?.let { key("hereDocument", Json.write(it)) }
        if (language.hereHoles.isNotEmpty()) key("hereHoles", list(language.hereHoles.map { written(it) }))
        flag("hasPatterns", language.hasPatterns, false)
        flag("spansPatterns", language.spansPatterns, false)
        words("keywords", language.keywords)
        words("types", language.types)
        words("constants", language.constants)
        words("functions", language.functions)
        kinds("declares", language.declares)
        words("namedFunctions", language.namedFunctions)
        kinds("assigned", language.assigned)
        language.signature?.let { key("signature", Json.write(it)) }
        flag("ignoresCase", language.ignoresCase, false)
        signs("nameCharacters", language.nameCharacters)
        signs("nameEndings", language.nameEndings)
        signs("variableMarks", language.variableMarks)
        signs("variableSigns", language.variableSigns)
        signs("annotationMarks", language.annotationMarks)
        flag("hasSymbols", language.hasSymbols, false)
        flag("callsInBrackets", language.callsInBrackets, false)
        flag("callsWithoutBrackets", language.callsWithoutBrackets, false)
        flag("hasCapitalTypes", language.hasCapitalTypes, true)
        words("signs", language.signs)
        words("blockWords", language.blockWords)
        words("blockWithin", language.blockWithin)
        words("blockTails", language.blockTails)
        words("blockEnds", language.blockEnds)
        val folded = language.blockWords.isNotEmpty() || language.blockTails.isNotEmpty() || language.blockWithin.isNotEmpty()
        flag("isFoldedByIndentation", language.isFoldedByIndentation, folded)
        flag("isIndentedByBrackets", language.isIndentedByBrackets, !language.isFoldedByIndentation)
        language.indentation?.let { key("indentation", if (it == "\t") "\"tab\"" else if (it.all { c -> c == ' ' }) it.length.toString() else Json.write(it)) }
        return out.append("\n}\n").toString()
    }

    // A list on one line where it fits, and on lines of its own otherwise, as a person would write it.
    private fun list(items: List<String>): String {
        val inLine = items.joinToString(", ", "[", "]")
        if (inLine.length <= WIDTH) return inLine
        val out = StringBuilder("[\n    ")
        var column = 0
        items.forEachIndexed { i, item ->
            if (column > 0 && column + item.length > WIDTH) {
                out.append("\n    ")
                column = 0
            } else if (column > 0) {
                out.append(' ')
            }
            out.append(item)
            if (i < items.lastIndex) out.append(',')
            column += item.length + 2
        }
        return out.append("\n  ]").toString()
    }

    private const val WIDTH = 100

    private fun written(comment: BlockComment): String = fields(
        "open" to Json.write(comment.open), "close" to Json.write(comment.close), "nests" to comment.nests.takeIf { it }, "isOwnLines" to comment.isOwnLines.takeIf { it }, "isLong" to comment.isLong.takeIf { it },
    )

    private fun written(string: StringRule): String {
        val isPlain = string.close == string.open && string.escape == '\\' && !string.spans && string.holes.isEmpty() && string.kept.isEmpty() && !string.isCharacter && !string.isLong
        if (isPlain) return Json.write(string.open)
        return fields(
            "open" to Json.write(string.open),
            "close" to Json.write(string.close).takeIf { string.close != string.open },
            "escape" to (string.escape?.let { Json.write(it.toString()) } ?: "null").takeIf { string.escape != '\\' },
            "spans" to string.spans.takeIf { it },
            "holes" to string.holes.takeIf { it.isNotEmpty() }?.joinToString(", ", "[", "]") { written(it) },
            "kept" to string.kept.takeIf { it.isNotEmpty() }?.joinToString(", ", "[", "]") { Json.write(it) },
            "isCharacter" to string.isCharacter.takeIf { it },
            "isLong" to string.isLong.takeIf { it },
        )
    }

    private fun written(hole: Hole): String =
        if (hole.close.isEmpty() && hole.shared == 0) Json.write(hole.open) else fields("open" to Json.write(hole.open), "close" to Json.write(hole.close), "shared" to hole.shared.takeIf { it != 0 })

    // The fields that have a value, between brackets.
    private fun fields(vararg fields: Pair<String, Any?>): String = fields.filter { it.second != null }.joinToString(", ", "{", "}") { Json.write(it.first) + ": " + it.second }

    /**
     * A file to begin a language with, for files that end in [ending]: the keys most languages
     * need, filled in so that the file colours something at once and shows how each is written.
     */
    fun sample(name: String, ending: String): String = """
        {
          "name": ${Json.write(name)},
          "endings": [${Json.write(ending)}],
          "lineComments": ["#"],
          "blockComments": [{"open": "/*", "close": "*/"}],
          "strings": ["\"", {"open": "'", "escape": null}],
          "keywords": "if else for while return fn let",
          "types": "int text",
          "constants": "true false none",
          "functions": "print",
          "declares": {"fn": "function", "let": "property"}
        }
    """.trimIndent() + "\n"
}
