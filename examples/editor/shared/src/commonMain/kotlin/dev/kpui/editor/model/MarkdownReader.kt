package dev.kpui.editor.model

/**
 * Reads Markdown as GitHub shows it into blocks: CommonMark's headings, lists, quotes, code,
 * links and pictures, with tables, tasks, notes (`> [!TIP]`), struck out text and footnotes, and
 * of HTML what READMEs use (`<p align="center">`, `<img>`, `<br>`, `<kbd>`, `<details>`).
 *
 * Every line is looked at once for each list or quote it is in, and a search inside a line that
 * found nothing is not made again, so a text of any shape takes the time of its length.
 */
internal class MarkdownReader(text: String) {
    // A line without what the lists and quotes around it need of it, and which one of the file it is.
    private class Line(val text: String, val number: Int, val lazy: Boolean = false)

    private val lines = text.lineSequence().mapIndexed { i, line -> Line(untabbed(line.removeSuffix("\r")), i) }.toList()
    private val references = HashMap<String, String>()
    private val anchors = HashMap<String, Int>()
    private val widths = HashMap<String, Int>()

    fun read(): List<PageBlock> {
        val out = ArrayList<PageBlock>()
        var from = 0
        // What programs read stands before the text, between two lines of dashes.
        if (lines.firstOrNull()?.text?.trimEnd() == "---") {
            val end = (1 until lines.size).firstOrNull { lines[it].text.trimEnd().let { line -> line == "---" || line == "..." } }
            if (end != null && end > 1) {
                out.add(PageBlock.Code(0, lines.subList(1, end).joinToString("\n") { it.text }, "yaml"))
                from = end + 1
            }
        }
        val body = lines.subList(from, lines.size)
        collectReferences(body)
        blocks(body, out, 0)
        return out
    }

    // `[name]: address` may stand anywhere, also after the links that use it.
    private fun collectReferences(body: List<Line>) {
        var fence: String? = null
        for (line in body) {
            val text = line.text.trimStart()
            val open = fence
            if (open != null) {
                if (closesFence(text, open)) fence = null
                continue
            }
            fence = fenceOf(text)
            if (fence == null) reference(text)?.let { (name, address) -> if (name !in references) references[name] = address }
        }
    }

    private fun reference(text: String): Pair<String, String>? {
        if (!text.startsWith("[") || text.startsWith("[^")) return null
        val close = text.indexOf("]:")
        if (close < 2) return null
        val address = text.substring(close + 2).trim().removePrefix("<").takeWhile { !it.isWhitespace() }.removeSuffix(">")
        return if (address.isEmpty()) null else label(text.substring(1, close)) to address
    }

    private fun label(text: String) = text.trim().lowercase()

    private fun blocks(body: List<Line>, out: MutableList<PageBlock>, depth: Int) {
        var i = 0
        while (i < body.size) {
            val line = body[i]
            val text = line.text
            val indent = indentOf(text)
            if (indent == text.length) { i++; continue }
            if (indent >= 4 && !line.lazy) {
                i = indentedCode(body, i, out)
                continue
            }
            val rest = text.substring(indent)
            val fence = fenceOf(rest)
            i = when {
                fence != null -> fenced(body, i, indent, fence, out)
                headingLevel(rest) > 0 -> {
                    val level = headingLevel(rest)
                    heading(line.number, level, rest.substring(level).trim().let { closed(it) }, out)
                    i + 1
                }
                rest.startsWith(">") && depth < PAGE_DEPTH -> quote(body, i, out, depth)
                isRule(rest) -> { out.add(PageBlock.Rule(line.number)); i + 1 }
                itemOf(rest) != null && depth < PAGE_DEPTH -> item(body, i, indent, out, depth)
                rest.startsWith("<!--") -> comment(body, i)
                rest.startsWith("[^") && rest.indexOf("]:") > 2 && depth < PAGE_DEPTH -> footnote(body, i, rest, out, depth)
                reference(rest) != null -> i + 1
                isTable(body, i) -> table(body, i, out)
                startsHtml(rest) -> html(body, i, out)
                else -> paragraph(body, i, out, depth)
            }
        }
    }

    private fun heading(line: Int, level: Int, text: String, out: MutableList<PageBlock>) {
        val shown = inline(text)
        out.add(PageBlock.Heading(line, level, shown, anchor(shown.text)))
    }

    // As GitHub makes them: letters, digits, `-` and `_` in small letters, spaces as `-`, and a
    // number behind the second of the same name.
    private fun anchor(text: String): String {
        val name = buildString {
            for (c in text.lowercase()) if (c.isLetterOrDigit() || c == '-' || c == '_') append(c) else if (c == ' ') append('-')
        }
        val before = anchors[name] ?: 0
        anchors[name] = before + 1
        return if (before == 0) name else "$name-$before"
    }

    private fun indentedCode(body: List<Line>, from: Int, out: MutableList<PageBlock>): Int {
        var end = from
        var i = from
        while (i < body.size) {
            val text = body[i].text
            val indent = indentOf(text)
            if (indent == text.length) { i++; continue }
            if (indent < 4) break
            i++
            end = i
        }
        out.add(PageBlock.Code(body[from].number, body.subList(from, end).joinToString("\n") { it.text.drop(4) }, ""))
        return end
    }

    private fun fenced(body: List<Line>, from: Int, indent: Int, fence: String, out: MutableList<PageBlock>): Int {
        val language = body[from].text.trim().dropWhile { it == fence[0] }.trim().trimStart('{', '.').takeWhile { !it.isWhitespace() && it != ',' && it != '}' }
        var i = from + 1
        val text = ArrayList<String>()
        while (i < body.size) {
            val line = body[i].text
            if (closesFence(line.trimStart(), fence)) { i++; break }
            text.add(line.drop(minOf(indent, indentOf(line))))
            i++
        }
        out.add(PageBlock.Code(body[from].number, text.joinToString("\n"), language))
        return i
    }

    private fun quote(body: List<Line>, from: Int, out: MutableList<PageBlock>, depth: Int): Int {
        val inside = ArrayList<Line>()
        var i = from
        // Whether the last line may go on without its `>`, as running text may.
        var running = false
        while (i < body.size) {
            val line = body[i]
            val text = line.text.trimStart()
            if (text.startsWith(">")) {
                val rest = text.substring(1).removePrefix(" ")
                inside.add(Line(rest, line.number))
                val bare = rest.trimStart()
                running = bare.isNotEmpty() && fenceOf(bare) == null && headingLevel(bare) == 0 && !isRule(bare)
            } else {
                if (!running || text.isEmpty() || startsBlock(text)) break
                inside.add(Line(text, line.number, lazy = true))
            }
            i++
        }
        val first = inside[0].text.trim()
        val kind = if (first.startsWith("[!")) noteKinds[first.substring(2).substringBefore(']').uppercase()] else null
        val blocks = ArrayList<PageBlock>()
        blocks(if (kind == null) inside else inside.subList(1, inside.size), blocks, depth + 1)
        val line = body[from].number
        if (kind == null) out.add(PageBlock.Quote(line, blocks))
        else out.add(PageBlock.Note(line, kind, first.substringAfter(']', "").trim().ifEmpty { null }?.let { inline(it) }, blocks))
        return i
    }

    // What a line of a list begins with: its marker and how wide that is.
    private class Marker(val text: String, val width: Int, val sign: Char)

    private fun itemOf(rest: String): Marker? {
        val c = rest[0]
        if (c == '-' || c == '*' || c == '+') return if (rest.length == 1 || rest[1] == ' ' || rest[1] == '\t') Marker("•", 1, c) else null
        var digits = 0
        while (digits < rest.length && digits < 10 && rest[digits] in '0'..'9') digits++
        if (digits == 0 || digits > 9 || digits >= rest.length) return null
        val sign = rest[digits]
        if (sign != '.' && sign != ')') return null
        if (digits + 1 < rest.length && rest[digits + 1] != ' ' && rest[digits + 1] != '\t') return null
        return Marker(rest.substring(0, digits + 1), digits + 1, sign)
    }

    private fun item(body: List<Line>, from: Int, indent: Int, out: MutableList<PageBlock>, depth: Int): Int {
        val line = body[from]
        val marker = itemOf(line.text.substring(indent))!!
        val after = line.text.substring(indent + marker.width)
        val spaces = indentOf(after)
        // Five spaces and more are one space and code.
        val inner = indent + marker.width + if (spaces == after.length || spaces > 4) 1 else spaces
        val inside = ArrayList<Line>()
        inside.add(Line(line.text.drop(inner), line.number))
        var i = from + 1
        var blank = after.isBlank()
        var running = !blank
        while (i < body.size) {
            val next = body[i]
            val own = indentOf(next.text)
            if (own == next.text.length) {
                inside.add(Line("", next.number))
                // A marker alone with an empty line behind it is an empty item.
                if (i == from + 1 && after.isBlank()) { i++; break }
                blank = true
                running = false
                i++
                continue
            }
            if (own >= inner) {
                val text = next.text.drop(inner)
                inside.add(Line(text, next.number))
                running = fenceOf(text.trimStart()) == null
            } else {
                // Text that simply goes on belongs to the item, however far it is indented.
                val rest = next.text.trimStart()
                if (blank || !running || startsBlock(rest) || itemOf(rest) != null) break
                inside.add(Line(rest, next.number, lazy = true))
            }
            blank = false
            i++
        }
        val first = inside[0].text
        val checked = if (first.length >= 3 && first[0] == '[' && first[2] == ']' && (first.length == 3 || first[3] == ' ')) when (first[1]) {
            ' ' -> false
            'x', 'X' -> true
            else -> null
        } else null
        if (checked != null) inside[0] = Line(first.drop(4), line.number)
        val blocks = ArrayList<PageBlock>()
        blocks(inside, blocks, depth + 1)
        out.add(PageBlock.Item(line.number, marker.text, checked, blocks))
        return i
    }

    private fun footnote(body: List<Line>, from: Int, rest: String, out: MutableList<PageBlock>, depth: Int): Int {
        val close = rest.indexOf("]:")
        val inside = arrayListOf(Line(rest.substring(close + 2).trimStart(), body[from].number))
        var i = from + 1
        while (i < body.size && body[i].text.isNotBlank() && !startsBlock(body[i].text.trimStart()) && !body[i].text.startsWith("[^")) {
            inside.add(Line(body[i].text.trimStart(), body[i].number))
            i++
        }
        val blocks = ArrayList<PageBlock>()
        blocks(inside, blocks, depth + 1)
        out.add(PageBlock.Item(body[from].number, "${rest.substring(2, close)}.", null, blocks))
        return i
    }

    private fun comment(body: List<Line>, from: Int): Int {
        for (i in from until body.size) if ("-->" in body[i].text) return i + 1
        return body.size
    }

    private fun isTable(body: List<Line>, at: Int): Boolean {
        val under = body.getOrNull(at + 1)?.text ?: return false
        if ('-' !in under || '|' !in body[at].text || !under.all { it == '-' || it == '|' || it == ':' || it == ' ' }) return false
        return cells(body[at].text).size == cells(under).size
    }

    private fun table(body: List<Line>, from: Int, out: MutableList<PageBlock>): Int {
        val header = cells(body[from].text)
        val align = cells(body[from + 1].text).map {
            when {
                it.startsWith(":") && it.endsWith(":") -> ColumnAlign.Center
                it.endsWith(":") -> ColumnAlign.End
                else -> ColumnAlign.Start
            }
        }
        val rows = ArrayList<List<PageText>>()
        var i = from + 2
        while (i < body.size && body[i].text.isNotBlank() && !startsBlock(body[i].text.trimStart())) {
            rows.add(cells(body[i].text).take(header.size).map { inline(it) })
            i++
        }
        out.add(PageBlock.Table(body[from].number, header.map { inline(it) }, rows, align))
        return i
    }

    // The cells of a row; `\|` and a bar inside code belong to the cell they are in.
    private fun cells(row: String): List<String> {
        val text = row.trim()
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var i = if (text.startsWith("|")) 1 else 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length && text[i + 1] == '|') { cell.append('|'); i += 2; continue }
            if (c == '|') { out.add(cell.toString().trim()); cell.clear() } else cell.append(c)
            i++
        }
        if (cell.isNotBlank() || out.isEmpty()) out.add(cell.toString().trim())
        return out
    }

    private fun startsHtml(rest: String): Boolean {
        if (rest.length < 3 || rest[0] != '<') return false
        val from = if (rest[1] == '/') 2 else 1
        var to = from
        while (to < rest.length && (rest[to].isLetterOrDigit())) to++
        return rest.substring(from, to).lowercase() in htmlBlocks
    }

    // Up to the next empty line. The tags themselves are read by [inline].
    private fun html(body: List<Line>, from: Int, out: MutableList<PageBlock>): Int {
        var i = from
        while (i < body.size && body[i].text.isNotBlank()) i++
        val line = body[from].number
        val text = body.subList(from, i).joinToString("\n") { it.text.trim() }
        val start = text.lowercase()
        if (start.startsWith("<pre")) {
            val code = StringBuilder()
            for (n in from until i) {
                if (n > from) code.append('\n')
                code.append(body[n].text)
            }
            out.add(PageBlock.Code(line, withoutTags(code.toString()).trim('\n'), ""))
            return i
        }
        // What only a browser reads.
        if (start.startsWith("<script") || start.startsWith("<style")) return i
        val centered = "\"center\"" in start || "'center'" in start || start.startsWith("<center")
        val level = if (start.length > 3 && start[1] == 'h' && start[2] in '1'..'6') start[2] - '0' else 0
        val shown = inline(text, breaks = false)
        when {
            shown.isBlank -> Unit
            level > 0 -> out.add(PageBlock.Heading(line, level, shown, anchor(shown.text)))
            else -> add(line, shown, out, centered)
        }
        return i
    }

    private fun withoutTags(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val end = if (text[i] == '<') tagEnd(text, i) else -1
            if (end > 0) { i = end; continue }
            val stop = if (text[i] == '&') text.near(';', i, 10).takeIf { it > i + 1 } else null
            val stands = stop?.let { entity(text.substring(i + 1, it)) }
            if (stands != null) { out.append(stands); i = stop + 1 } else out.append(text[i++])
        }
        return out.toString()
    }

    private fun paragraph(body: List<Line>, from: Int, out: MutableList<PageBlock>, depth: Int): Int {
        val text = StringBuilder(body[from].text.trimStart())
        var i = from + 1
        while (i < body.size) {
            val line = body[i]
            val rest = line.text.trimStart()
            if (rest.isEmpty()) break
            if (!line.lazy) {
                // A line of `=` or `-` under the text makes it a heading.
                val under = rest.trimEnd()
                val sign = under[0]
                if ((sign == '=' || sign == '-') && under.all { it == sign } && indentOf(line.text) < 4) {
                    heading(body[from].number, if (sign == '=') 1 else 2, text.toString(), out)
                    return i + 1
                }
                if (startsBlock(rest) || isTable(body, i)) break
            }
            text.append('\n').append(rest)
            i++
        }
        add(body[from].number, inline(text.toString()), out, centered = false)
        return i
    }

    private fun add(line: Int, text: PageText, out: MutableList<PageBlock>, centered: Boolean) {
        val pictures = onlyPictures(text, widths)
        if (pictures != null) out.add(PageBlock.Pictures(line, pictures, centered))
        else if (!text.isBlank) out.add(PageBlock.Paragraph(line, text, centered))
    }

    // Whether [rest], a line without its spaces, ends the text before it.
    private fun startsBlock(rest: String): Boolean {
        if (rest.isEmpty()) return false
        if (rest[0] == '>' || headingLevel(rest) > 0 || fenceOf(rest) != null || isRule(rest) || rest.startsWith("<!--")) return true
        val marker = itemOf(rest) ?: return startsHtml(rest)
        // A number at the start of a line is mostly no list, unless it begins with 1.
        return rest.length > marker.width && (marker.text == "•" || marker.text.dropLast(1) == "1")
    }

    private fun headingLevel(rest: String): Int {
        var level = 0
        while (level < rest.length && rest[level] == '#') level++
        return if (level in 1..6 && (level == rest.length || rest[level] == ' ' || rest[level] == '\t')) level else 0
    }

    // `# Title #` is "Title", `# C#` is "C#".
    private fun closed(text: String): String {
        val bare = text.trimEnd('#')
        return if (bare.isEmpty() || bare.endsWith(' ')) bare.trimEnd() else text
    }

    private fun isRule(rest: String): Boolean {
        val sign = rest[0]
        if (sign != '-' && sign != '*' && sign != '_') return false
        var count = 0
        for (c in rest) if (c == sign) count++ else if (c != ' ') return false
        return count >= 3
    }

    private fun fenceOf(rest: String): String? {
        val sign = rest.firstOrNull() ?: return null
        if (sign != '`' && sign != '~') return null
        var count = 0
        while (count < rest.length && rest[count] == sign) count++
        if (count < 3 || sign == '`' && rest.indexOf('`', count) >= 0) return null
        return rest.substring(0, count)
    }

    private fun closesFence(rest: String, fence: String): Boolean {
        val bare = rest.trimEnd()
        return bare.length >= fence.length && bare.all { it == fence[0] }
    }

    // ----- Inside a text -----

    // One piece of a text: characters, or a run of `*`, `_` or `~` that may open and close.
    private class Piece(var text: String, val sign: Char = '\u0000', val opens: Boolean = false, val closes: Boolean = false) {
        var left = if (sign == '\u0000') 0 else text.length
        // Which styles begin and end here, the outer ones first and last.
        var begins: ArrayList<Pair<PageStyle, String?>>? = null
        var ends: ArrayList<PageStyle>? = null

        fun begin(style: PageStyle, target: String? = null) { (begins ?: ArrayList<Pair<PageStyle, String?>>().also { begins = it }).add(0, style to target) }
        fun end(style: PageStyle) { (ends ?: ArrayList<PageStyle>().also { ends = it }).add(style) }
    }

    private fun inline(source: String, breaks: Boolean = true): PageText {
        val pieces = ArrayList<Piece>()
        val plain = StringBuilder()
        // The brackets that are open, by the piece that stands for each.
        val open = ArrayList<Int>()
        // Lengths of runs of backticks that nothing closes from here on.
        val unclosed = HashSet<Int>()
        fun flush() {
            if (plain.isNotEmpty()) { pieces.add(Piece(plain.toString())); plain.clear() }
        }
        fun styled(text: String, style: PageStyle, target: String? = null) {
            flush()
            pieces.add(Piece(text).also { it.begin(style, target); it.end(style) })
        }
        var i = 0
        while (i < source.length) {
            val c = source[i]
            when (c) {
                '\\' -> {
                    val next = source.getOrNull(i + 1)
                    when {
                        next == '\n' -> plain.append('\n')
                        next != null && !next.isLetterOrDigit() && !next.isWhitespace() -> plain.append(next)
                        else -> { plain.append(c); i-- }
                    }
                    i += 2
                }
                '\n' -> {
                    // Two spaces at the end of a line keep its break.
                    val hard = breaks && plain.endsWith("  ")
                    while (plain.isNotEmpty() && plain.last() == ' ') plain.setLength(plain.length - 1)
                    plain.append(if (hard) '\n' else ' ')
                    i++
                }
                '`' -> {
                    var run = 1
                    while (i + run < source.length && source[i + run] == '`') run++
                    val end = if (run in unclosed) -1 else closingTicks(source, i + run, run)
                    if (end < 0) {
                        unclosed += run
                        repeat(run) { plain.append('`') }
                        i += run
                    } else {
                        var code = source.substring(i + run, end).replace('\n', ' ')
                        if (code.length > 2 && code.startsWith(' ') && code.endsWith(' ') && code.isNotBlank()) code = code.substring(1, code.length - 1)
                        styled(code, PageStyle.Code)
                        i = end + run
                    }
                }
                '*', '_', '~' -> {
                    var run = 1
                    while (i + run < source.length && source[i + run] == c) run++
                    val before = source.getOrElse(i - 1) { ' ' }
                    val after = source.getOrElse(i + run) { ' ' }
                    val left = !after.isWhitespace() && (!isSign(after) || before.isWhitespace() || isSign(before))
                    val right = !before.isWhitespace() && (!isSign(before) || after.isWhitespace() || isSign(after))
                    if (c == '~' && run > 2) plain.append(source, i, i + run)
                    else {
                        flush()
                        // Inside a word `_` is a character like others.
                        pieces.add(
                            if (c == '_') Piece(source.substring(i, i + run), c, left && (!right || isSign(before)), right && (!left || isSign(after)))
                            else Piece(source.substring(i, i + run), c, left, right),
                        )
                    }
                    i += run
                }
                '!' -> {
                    if (source.getOrNull(i + 1) == '[') {
                        flush()
                        open.add(pieces.size)
                        pieces.add(Piece("!["))
                        i += 2
                    } else { plain.append(c); i++ }
                }
                '[' -> {
                    val foot = if (source.getOrNull(i + 1) == '^') source.near(']', i, 40).takeIf { it > i + 2 } else null
                    if (foot != null) {
                        plain.append('[').append(source, i + 2, foot).append(']')
                        i = foot + 1
                    } else {
                        flush()
                        open.add(pieces.size)
                        pieces.add(Piece("["))
                        i++
                    }
                }
                ']' -> {
                    flush()
                    val at = open.removeLastOrNull()
                    val opener = at?.let { pieces[it] }
                    val picture = opener?.text == "!["
                    val target = if (opener == null) null else targetAt(source, i, pieces, at)
                    if (opener == null || target == null || opener.text == TAKEN) {
                        plain.append(']')
                        i++
                    } else {
                        resolve(pieces, at + 1)
                        opener.text = ""
                        if (picture) {
                            // Of a picture only its description is shown, as one piece.
                            val alt = StringBuilder()
                            for (n in at + 1 until pieces.size) alt.append(pieces[n].text)
                            while (pieces.size > at) pieces.removeAt(pieces.size - 1)
                            pieces.add(Piece(alt.toString().ifBlank { nameOf(target.first) }).also { it.begin(PageStyle.Picture, target.first); it.end(PageStyle.Picture) })
                        } else {
                            opener.begin(PageStyle.Link, target.first)
                            pieces.add(Piece("").also { it.end(PageStyle.Link) })
                            // A link has no link in it.
                            for (n in open) if (pieces[n].text == "[") pieces[n].text = TAKEN
                        }
                        i = target.second
                    }
                }
                '<' -> {
                    val end = tagEnd(source, i)
                    val inside = if (end > 0) source.substring(i + 1, end - 1) else ""
                    when {
                        source.startsWith("<!--", i) -> {
                            val stop = source.indexOf("-->", i)
                            i = if (stop < 0) source.length else stop + 3
                        }
                        end < 0 -> { plain.append(c); i++ }
                        "://" in inside && inside.none { it.isWhitespace() } || inside.startsWith("mailto:") -> {
                            styled(inside.removePrefix("mailto:"), PageStyle.Link, inside)
                            i = end
                        }
                        '@' in inside && inside.none { it.isWhitespace() || it == '=' } -> { styled(inside, PageStyle.Link, "mailto:$inside"); i = end }
                        else -> { flush(); tag(inside, pieces); i = end }
                    }
                }
                '&' -> {
                    val stop = source.near(';', i, 10).takeIf { it > i + 1 }
                    val stands = stop?.let { entity(source.substring(i + 1, it)) }
                    if (stands != null) { plain.append(stands); i = stop + 1 } else { plain.append(c); i++ }
                }
                'h' -> {
                    // An address that stands in the text by itself.
                    val begins = open.isEmpty() && !source.getOrElse(i - 1) { ' ' }.isLetterOrDigit() && (source.startsWith("https://", i) || source.startsWith("http://", i))
                    var stop = i
                    if (begins) while (stop < source.length && !source[stop].isWhitespace() && source[stop] != '<') stop++
                    val address = if (begins) WebAddresses.find(source.substring(i, stop)).firstOrNull()?.takeIf { it.start == 0 } else null
                    if (address != null) { styled(address.url, PageStyle.Link, address.url); i += address.end } else { plain.append(c); i++ }
                }
                else -> { plain.append(c); i++ }
            }
        }
        flush()
        resolve(pieces, 0)
        val out = PageTextBuilder()
        val begun = ArrayList<Triple<PageStyle, Int, String?>>()
        for (piece in pieces) {
            piece.begins?.forEach { (style, target) -> begun.add(Triple(style, out.length, target)) }
            when {
                piece.sign != '\u0000' -> repeat(piece.left) { out.append(piece.sign) }
                piece.text == TAKEN -> out.append('[')
                // Spaces follow each other where a tag was.
                piece.text.startsWith(' ') && out.last.isWhitespace() && piece.begins == null -> out.append(piece.text.trimStart(' '))
                else -> out.append(piece.text)
            }
            piece.ends?.forEach { style ->
                val at = begun.indexOfLast { it.first == style }
                if (at >= 0) begun.removeAt(at).let { out.mark(it.second, style, it.third) }
            }
        }
        return out.build()
    }

    private fun isSign(c: Char) = !c.isLetterOrDigit() && !c.isWhitespace() && c.code < 0x2070 && !c.isSurrogate()

    private fun closingTicks(source: String, from: Int, run: Int): Int {
        var i = from
        while (i < source.length) {
            if (source[i] != '`') { i++; continue }
            var count = 1
            while (i + count < source.length && source[i + count] == '`') count++
            if (count == run) return i
            i += count
        }
        return -1
    }

    // Where the bracket that closes at [at] leads, and where the text goes on after that.
    private fun targetAt(source: String, at: Int, pieces: List<Piece>, opener: Int): Pair<String, Int>? {
        when (source.getOrNull(at + 1)) {
            '(' -> {
                var i = at + 2
                while (i < source.length && source[i].isWhitespace()) i++
                val address = StringBuilder()
                if (source.getOrNull(i) == '<') {
                    val end = source.near('>', i, LONGEST).takeIf { it > 0 } ?: return null
                    address.append(source, i + 1, end)
                    i = end + 1
                } else {
                    var round = 0
                    while (i < source.length && address.length < LONGEST) {
                        val c = source[i]
                        if (c.isWhitespace() || c == ')' && round == 0) break
                        if (c == '(') round++ else if (c == ')') round--
                        if (c == '\\' && source.getOrNull(i + 1).let { it == '(' || it == ')' }) i++
                        address.append(source[i])
                        i++
                    }
                }
                // A title in quotes may follow; it is not shown.
                while (i < source.length && source[i].isWhitespace()) i++
                val quote = source.getOrNull(i)
                if (quote == '"' || quote == '\'') {
                    val end = source.near(quote, i + 1, LONGEST).takeIf { it > 0 } ?: return null
                    i = end + 1
                    while (i < source.length && source[i].isWhitespace()) i++
                }
                return if (source.getOrNull(i) == ')') address.toString() to i + 1 else null
            }
            '[' -> {
                val end = source.near(']', at + 2, LONGEST).takeIf { it > 0 }
                if (end != null) {
                    val name = source.substring(at + 2, end).ifBlank { textOf(pieces, opener) }
                    references[label(name)]?.let { return it to end + 1 }
                }
            }
        }
        if (references.isEmpty()) return null
        return references[label(textOf(pieces, opener))]?.let { it to at + 1 }
    }

    private fun textOf(pieces: List<Piece>, opener: Int): String = buildString {
        for (n in opener + 1 until pieces.size) {
            append(pieces[n].text)
            if (length > LONGEST) break
        }
    }

    private fun nameOf(source: String) = source.substringAfterLast('/').ifEmpty { "Picture" }

    // Pairs the runs of `*`, `_` and `~` from piece [from] on, as CommonMark does.
    private fun resolve(pieces: ArrayList<Piece>, from: Int) {
        // For each sign the runs that may still open something, the latest last.
        val openers = HashMap<Char, ArrayList<Int>>()
        for (at in from until pieces.size) {
            val closer = pieces[at]
            if (closer.sign == '\u0000') continue
            val waiting = openers.getOrPut(closer.sign) { ArrayList() }
            if (closer.closes) {
                while (closer.left > 0 && waiting.isNotEmpty()) {
                    val opener = pieces[waiting.last()]
                    val both = opener.closes || closer.opens
                    if (both && (opener.text.length + closer.text.length) % 3 == 0 && opener.text.length % 3 != 0) break
                    if (closer.sign == '~' && opener.left != closer.left) break
                    val two = opener.left >= 2 && closer.left >= 2
                    val style = if (closer.sign == '~') PageStyle.Strike else if (two) PageStyle.Bold else PageStyle.Italic
                    opener.begin(style)
                    closer.end(style)
                    val used = if (two) 2 else 1
                    opener.left -= used
                    closer.left -= used
                    // What opened in between and was not closed stays the characters it is.
                    val index = waiting.last()
                    for (others in openers.values) while (others.isNotEmpty() && others.last() > index) others.removeAt(others.size - 1)
                    if (opener.left == 0) waiting.removeAt(waiting.size - 1)
                }
            }
            if (closer.opens && closer.left > 0) waiting.add(at)
        }
        // Whatever is around them has nothing to do with these any more.
        for (at in from until pieces.size) {
            val piece = pieces[at]
            if (piece.sign == '\u0000') continue
            if (piece.left > 0 || piece.begins != null || piece.ends != null) {
                val shown = piece.sign.toString().repeat(piece.left)
                pieces[at] = Piece(shown).also { it.begins = piece.begins; it.ends = piece.ends }
            } else pieces[at] = Piece("")
        }
    }

    // What a tag does to the text around it; one that is not known does nothing.
    private fun tag(inside: String, pieces: ArrayList<Piece>) {
        val closes = inside.startsWith("/")
        val name = inside.removePrefix("/").takeWhile { it.isLetterOrDigit() }.lowercase()
        val style = when (name) {
            "b", "strong", "summary", "th" -> PageStyle.Bold
            "i", "em", "cite", "var" -> PageStyle.Italic
            "code", "kbd", "samp", "tt" -> PageStyle.Code
            "s", "del", "strike" -> PageStyle.Strike
            "mark" -> PageStyle.Highlight
            "a" -> PageStyle.Link
            else -> null
        }
        when {
            name == "br" || name == "tr" && closes || name == "li" && closes || name == "summary" && closes || name == "p" && closes || name == "div" && closes ->
                pieces.add(Piece("\n").also { if (style != null) it.end(style) })
            (name == "td" || name == "th") && closes -> pieces.add(Piece("  ").also { if (style != null) it.end(style) })
            name == "li" -> pieces.add(Piece("• "))
            name == "img" -> {
                val source = attribute(inside, "src") ?: return
                attribute(inside, "width")?.removeSuffix("px")?.toIntOrNull()?.takeIf { it in 1..10_000 }?.let { widths[source] = it }
                pieces.add(Piece(attribute(inside, "alt")?.ifBlank { null } ?: nameOf(source)).also { it.begin(PageStyle.Picture, source); it.end(PageStyle.Picture) })
            }
            name == "a" && !closes -> attribute(inside, "href")?.let { address -> pieces.add(Piece("").also { it.begin(PageStyle.Link, address) }) }
            style != null -> pieces.add(Piece("").also { if (closes) it.end(style) else it.begin(style) })
        }
    }

    private fun attribute(tag: String, name: String): String? {
        var at = tag.indexOf(name, ignoreCase = true)
        while (at >= 0) {
            var i = at + name.length
            if (tag[at - 1].isWhitespace()) {
                while (i < tag.length && tag[i].isWhitespace()) i++
                if (tag.getOrNull(i) == '=') {
                    i++
                    while (i < tag.length && tag[i].isWhitespace()) i++
                    val quote = tag.getOrNull(i) ?: return null
                    val value = if (quote == '"' || quote == '\'') tag.substring(i + 1).substringBefore(quote) else tag.substring(i).takeWhile { !it.isWhitespace() }
                    return withoutTags(value)
                }
            }
            at = tag.indexOf(name, at + 1, ignoreCase = true)
        }
        return null
    }

    // Behind the `>` of the tag or address that begins at [at], or -1 where none does.
    private fun tagEnd(text: String, at: Int): Int {
        val first = text.getOrNull(at + 1) ?: return -1
        if (!first.isLetter() && first != '/') return -1
        var quote = '\u0000'
        for (i in at + 1 until minOf(text.length, at + LONGEST)) {
            val c = text[i]
            when {
                quote != '\u0000' -> if (c == quote) quote = '\u0000'
                (c == '"' || c == '\'') && text[i - 1] == '=' -> quote = c
                c == '<' -> return -1
                c == '>' -> return i + 1
            }
        }
        return -1
    }

    private companion object {
        /** No address or tag is longer; what is, is text. */
        const val LONGEST = 4000

        /** The text of a bracket that began around a link and can be none itself. */
        const val TAKEN = "[\u0000"

        // The place of [char] from [from] on, no more than [most] characters away, or -1.
        fun String.near(char: Char, from: Int, most: Int): Int {
            for (i in from until minOf(length, from + most)) if (this[i] == char) return i
            return -1
        }

        val noteKinds = mapOf(
            "NOTE" to NoteKind.Note, "TIP" to NoteKind.Tip, "IMPORTANT" to NoteKind.Important, "WARNING" to NoteKind.Warning, "CAUTION" to NoteKind.Caution,
        )

        val htmlBlocks = setOf(
            "address", "article", "aside", "blockquote", "center", "details", "dd", "div", "dl", "dt", "figure", "figcaption", "footer", "form",
            "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "iframe", "li", "main", "nav", "ol", "p", "picture", "pre", "script", "section",
            "style", "summary", "table", "tbody", "td", "tfoot", "th", "thead", "tr", "ul", "video",
        )

        fun indentOf(text: String): Int {
            var i = 0
            while (i < text.length && text[i] == ' ') i++
            return i
        }

        // Tabs before the text count to the next fourth column.
        fun untabbed(line: String): String {
            if ('\t' !in line) return line
            val out = StringBuilder()
            var i = 0
            while (i < line.length && (line[i] == ' ' || line[i] == '\t')) {
                if (line[i] == '\t') do out.append(' ') while (out.length % 4 != 0) else out.append(' ')
                i++
            }
            return out.append(line, i, line.length).toString()
        }
    }
}
