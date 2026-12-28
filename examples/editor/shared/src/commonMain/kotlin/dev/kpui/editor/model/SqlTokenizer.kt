package dev.kpui.editor.model

/**
 * Splits a line of SQL into [Tokens]; its words count in either case. The state tells whether
 * the line starts in a block comment ([IN_COMMENT]) or in a string ([IN_STRING]).
 */
object SqlTokenizer : Tokenizer {
    private const val IN_COMMENT = 1
    private const val IN_STRING = 2

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        if (state == IN_COMMENT) i = Scan.comment(line, 0, "*/", out)
        // A quote in a string is written twice, which reads as two strings side by side.
        if (state == IN_STRING) i = Scan.string(line, 0, "'", out, escapes = false)
        if (i < 0) return state
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '-' && i + 1 < n && line[i + 1] == '-' -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '/' && i + 1 < n && line[i + 1] == '*' -> {
                    i = Scan.comment(line, i + 2, "*/", out, i)
                    if (i < 0) return IN_COMMENT
                }
                c == '\'' -> {
                    i = Scan.string(line, i + 1, "'", out, i, escapes = false)
                    if (i < 0) return IN_STRING
                }
                // A name in quotes: "order" or, in MySQL, `order`.
                c == '"' || c == '`' -> i = Scan.string(line, i + 1, c.toString(), out, i, escapes = false, kind = TokenKind.Property).let { if (it < 0) n else it }
                Scan.isNumber(line, i) -> {
                    i = Scan.number(line, i)
                    out.add(start, i, TokenKind.Number)
                }
                (c == '@' || c == ':' || c == '$') && i + 1 < n && Scan.isWord(line[i + 1]) && (i == 0 || line[i - 1] != ':') -> {
                    i = Scan.word(line, i + 1)
                    out.add(start, i, TokenKind.Parameter)
                }
                Scan.isWordStart(c) -> {
                    i = Scan.word(line, i, "$")
                    val isMember = start > 0 && line[start - 1] == '.'
                    out.add(
                        start, i,
                        when {
                            !isMember && line.subSequence(start, i).toString().lowercase() in WORDS -> TokenKind.Keyword
                            i < n && line[i] == '(' -> TokenKind.Function
                            else -> TokenKind.Identifier
                        },
                    )
                }
                c in "()[],;" -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                }
                else -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                }
            }
        }
        return 0
    }

    private val WORDS: Set<String> = hashSetOf(
        "add", "all", "alter", "analyze", "and", "any", "as", "asc", "autoincrement", "begin", "between", "bigint", "blob", "boolean",
        "by", "cascade", "case", "cast", "char", "check", "column", "commit", "conflict", "constraint", "create", "cross", "current_date",
        "current_timestamp", "database", "date", "decimal", "declare", "default", "delete", "desc", "distinct", "do", "double", "drop",
        "else", "end", "except", "exists", "explain", "false", "fetch", "first", "float", "for", "foreign", "from", "full", "function",
        "grant", "group", "having", "if", "ignore", "ilike", "in", "index", "inner", "insert", "int", "integer", "intersect", "interval",
        "into", "is", "join", "json", "jsonb", "key", "language", "last", "left", "like", "limit", "materialized", "natural", "not",
        "nothing", "null", "nulls", "numeric", "offset", "on", "only", "or", "order", "outer", "over", "partition", "pragma", "precision",
        "primary", "procedure", "real", "recursive", "references", "rename", "replace", "restrict", "returning", "returns", "revoke",
        "right", "rollback", "row", "rows", "schema", "select", "serial", "set", "smallint", "table", "temporary", "text", "then", "time",
        "timestamp", "timestamptz", "to", "transaction", "trigger", "true", "truncate", "union", "unique", "update", "using", "uuid",
        "vacuum", "values", "varchar", "view", "when", "where", "window", "with",
    )

    override val keywords: Set<String> get() = WORDS

    override val lineComment: String get() = "--"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    override val isIndentedByBrackets: Boolean get() = false
}
