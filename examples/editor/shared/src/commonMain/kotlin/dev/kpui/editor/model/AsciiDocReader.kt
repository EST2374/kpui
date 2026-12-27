package dev.kpui.editor.model

/**
 * Reads AsciiDoc as Asciidoctor shows it into blocks: the title and its attributes, sections,
 * lists of every kind with what is attached to them, delimited blocks, notes, tables, pictures,
 * callouts, cross references, and what stands under a condition (`ifdef::`). A file that is
 * included is named and linked, not read.
 */
internal class AsciiDocReader(text: String) {
    private class Line(val text: String, val number: Int)

    // What stands over a block in square brackets, and its title.
    private class Head {
        val positions = ArrayList<String>()
        val names = HashMap<String, String>()
        val options = HashSet<String>()
        var anchor: String? = null
        var title: String? = null
        val style: String get() = positions.firstOrNull()?.takeWhile { it != '%' && it != '#' && it != '.' }?.trim()?.lowercase().orEmpty()
    }

    private val attributes = HashMap<String, String>()
    private val anchors = HashMap<String, Int>()
    private val lines = conditioned(text.lineSequence().mapIndexed { i, line -> Line(line.trimEnd(), i) }.toList())

    fun read(): List<PageBlock> {
        val out = ArrayList<PageBlock>()
        var i = 0
        while (i < lines.size && (lines[i].text.isEmpty() || isComment(lines[i].text) || setAttribute(lines[i].text))) i++
        val first = lines.getOrNull(i)
        if (first != null && (first.text.startsWith("= ") || first.text.startsWith("# "))) {
            i++
            val below = ArrayList<String>()
            // The authors, the version, and attributes, up to the first empty line. They count for the title too.
            while (i < lines.size && lines[i].text.isNotEmpty()) {
                val text = lines[i].text
                if (!isComment(text) && !setAttribute(text)) below.add(text)
                i++
            }
            heading(first.number, 1, first.text.drop(2), null, out)
            if (below.isNotEmpty()) out.add(PageBlock.Paragraph(first.number, inline(below.joinToString(" · ") { it.replace(";", ",") })))
        }
        blocks(lines.subList(i, lines.size), out, 0)
        return out
    }

    // Leaves out the lines whose condition does not hold. An attribute that is set further up counts.
    private fun conditioned(all: List<Line>): List<Line> {
        if (all.none { it.text.startsWith("ifdef::") || it.text.startsWith("ifndef::") || it.text.startsWith("ifeval::") }) return all
        val known = HashSet<String>()
        val out = ArrayList<Line>()
        var depth = 0
        // At which depth the condition was that failed; nothing counts until it ends.
        var failed = 0
        for (line in all) {
            val text = line.text
            val asks = text.startsWith("ifdef::") || text.startsWith("ifndef::")
            if (asks || text.startsWith("ifeval::")) {
                val names = text.substringAfter("::").substringBefore('[')
                val holds = !asks || (if ('+' in names) names.split('+').all { it in known } else names.split(',').any { it in known }) == text.startsWith("ifdef::")
                val inside = text.substringAfter('[', "").removeSuffix("]")
                if (asks && inside.isNotEmpty()) {
                    if (failed == 0 && holds) out.add(Line(inside, line.number))
                } else {
                    depth++
                    if (failed == 0 && !holds) failed = depth
                }
            } else if (text.startsWith("endif::")) {
                if (failed == depth) failed = 0
                if (depth > 0) depth--
            } else if (failed == 0) {
                attributeOf(text)?.let { (name, value) -> if (value == null) known -= name else known += name }
                out.add(line)
            }
        }
        return out
    }

    // `:name: value`, or `:!name:` with no value.
    private fun attributeOf(text: String): Pair<String, String?>? {
        if (text.length < 3 || text[0] != ':') return null
        val end = text.indexOf(':', 1)
        if (end < 2 || end + 1 < text.length && text[end + 1] != ' ') return null
        val name = text.substring(1, end)
        if (!name.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '!' }) return null
        return name.trim('!').lowercase() to if ('!' in name) null else text.substring(end + 1).trim()
    }

    private fun setAttribute(text: String): Boolean {
        val (name, value) = attributeOf(text) ?: return false
        if (value == null) attributes -= name else attributes[name] = filled(value)
        return true
    }

    private fun isComment(text: String) = text.startsWith("//") && !text.startsWith("///")

    // With the values of the attributes it names. One that is not known stays as it is written.
    private fun filled(text: String): String {
        if ('{' !in text) return text
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '{' && text.getOrNull(i - 1) != '\\') {
                var end = i + 1
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '-' || text[end] == '_')) end++
                if (end > i + 1 && text.getOrNull(end) == '}') {
                    val name = text.substring(i + 1, end).lowercase()
                    val value = attributes[name] ?: given[name]
                    if (value != null && out.length < LONGEST) {
                        out.append(value)
                        i = end + 1
                        continue
                    }
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun blocks(body: List<Line>, out: MutableList<PageBlock>, depth: Int) {
        var i = 0
        var head = Head()
        while (i < body.size) {
            val text = body[i].text
            if (text.isEmpty()) { i++; continue }
            if (isComment(text) || setAttribute(text) || text == "<<<" || text.startsWith("toc::") || text == "+") { i++; continue }
            if (readHead(text, head)) { i++; continue }
            i = block(body, i, head, out, depth)
            head = Head()
        }
    }

    // Whether [text] says something about the block below it, which is put into [head].
    private fun readHead(text: String, head: Head): Boolean {
        if (text.startsWith("[[") && text.endsWith("]]")) {
            head.anchor = text.substring(2, text.length - 2).substringBefore(',')
            return true
        }
        if (text.startsWith("[") && text.endsWith("]") && text.length > 2 && !text.startsWith("[ ]")) {
            var at = 0
            for (part in listed(text.substring(1, text.length - 1))) {
                val equals = part.indexOf('=')
                if (equals > 0 && part.substring(0, equals).all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                    val name = part.substring(0, equals).lowercase()
                    val value = part.substring(equals + 1).trim().trim('"', '\'')
                    if (name == "options" || name == "opts") value.split(',').forEach { head.options += it.trim() } else head.names[name] = value
                    if (name == "id") head.anchor = value
                } else {
                    head.positions.add(part)
                    if (at == 0) {
                        // `style#anchor.role%option`
                        part.split('%').drop(1).forEach { option -> head.options += option.takeWhile { it != '#' && it != '.' && it != '%' } }
                        if ('#' in part) head.anchor = part.substringAfter('#').takeWhile { it != '.' && it != '%' }
                    }
                }
                at++
            }
            return true
        }
        if (text.length > 1 && text[0] == '.' && text[1] != '.' && text[1] != ' ') {
            head.title = text.drop(1)
            return true
        }
        return false
    }

    // The parts of `a, "b, c", d=e`.
    private fun listed(text: String): List<String> {
        val out = ArrayList<String>()
        val part = StringBuilder()
        var quote = '\u0000'
        for (c in text) {
            when {
                quote != '\u0000' -> { if (c == quote) quote = '\u0000'; part.append(c) }
                c == '"' -> { quote = c; part.append(c) }
                c == ',' -> { out.add(part.toString().trim()); part.clear() }
                else -> part.append(c)
            }
        }
        out.add(part.toString().trim())
        return out
    }

    private fun block(body: List<Line>, from: Int, head: Head, out: MutableList<PageBlock>, depth: Int): Int {
        val line = body[from]
        val text = line.text
        val level = headingLevel(text)
        if (level > 0) {
            heading(line.number, level, text.substring(level).trim(), head.anchor, out)
            return from + 1
        }
        if (text == "'''" || text == "---" || text == "***" || text == "- - -") {
            out.add(PageBlock.Rule(line.number))
            return from + 1
        }
        val fence = delimiter(text)
        if (fence != null) return delimited(body, from, fence, head, out, depth)
        if (text.startsWith("image::") && text.endsWith("]")) {
            val inside = listed(text.substringAfter('[').dropLast(1))
            val source = filled(text.substring(7).substringBefore('['))
            title(head, line.number, out)
            val names = inside.filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim().trim('"') }
            val width = (names["width"] ?: inside.getOrNull(1))?.toIntOrNull()?.takeIf { it in 1..10_000 }
            val alt = inside[0].takeIf { '=' !in it }?.trim('"').orEmpty().ifEmpty { names["alt"] ?: source.substringAfterLast('/') }
            out.add(PageBlock.Pictures(line.number, listOf(PagePicture(pictured(source), alt, names["link"] ?: head.names["link"], width)), (names["align"] ?: head.names["align"]) == "center"))
            return from + 1
        }
        for (name in linked) if (text.startsWith(name) && text.endsWith("]") && '[' in text) {
            val target = filled(text.substring(name.length).substringBefore('['))
            title(head, line.number, out)
            out.add(PageBlock.Paragraph(line.number, PageText(target, listOf(PageSpan(0, target.length, PageStyle.Link, target)))))
            return from + 1
        }
        if (depth < PAGE_DEPTH) {
            if (markerOf(text) != null) {
                title(head, line.number, out)
                return list(body, from, out, depth, emptyList())
            }
        }
        // Text that is moved in is taken as it stands.
        if (text[0] == ' ' || text[0] == '\t') {
            var i = from
            while (i < body.size && body[i].text.isNotEmpty()) i++
            title(head, line.number, out)
            out.add(PageBlock.Code(line.number, body.subList(from, i).joinToString("\n") { it.text }.trimIndent(), ""))
            return i
        }
        var i = from + 1
        while (i < body.size && !endsText(body[i].text)) i++
        val said = body.subList(from, i).filter { !isComment(it.text) }.map { it.text }
        val style = head.style
        val kind = noteKinds[style.uppercase()]
        when {
            style == "source" || style == "listing" || style == "literal" -> {
                title(head, line.number, out)
                out.add(PageBlock.Code(line.number, said.joinToString("\n"), language(head)))
            }
            style == "quote" || style == "verse" -> {
                val words = if (style == "verse") inline(said.joinToString(" +\n")) else inline(said.joinToString("\n"))
                out.add(PageBlock.Quote(line.number, listOf(PageBlock.Paragraph(line.number, words)), by(head)))
            }
            kind != null -> out.add(PageBlock.Note(line.number, kind, head.title?.let { inline(it) }, listOf(PageBlock.Paragraph(line.number, inline(said.joinToString("\n"))))))
            else -> {
                val name = text.substringBefore(": ", "")
                val spoken = noteKinds[name]
                if (spoken != null) {
                    val rest = said.joinToString("\n").substring(name.length + 2)
                    out.add(PageBlock.Note(line.number, spoken, head.title?.let { inline(it) }, listOf(PageBlock.Paragraph(line.number, inline(rest)))))
                } else {
                    title(head, line.number, out)
                    val hard = "hardbreaks" in head.options || "hardbreaks" in attributes
                    add(line.number, inline(said.joinToString(if (hard) " +\n" else "\n")), out)
                }
            }
        }
        return i
    }

    private fun add(line: Int, text: PageText, out: MutableList<PageBlock>) {
        val pictures = onlyPictures(text)
        if (pictures != null) out.add(PageBlock.Pictures(line, pictures)) else if (!text.isBlank) out.add(PageBlock.Paragraph(line, text))
    }

    private fun title(head: Head, line: Int, out: MutableList<PageBlock>) {
        head.title?.let { out.add(PageBlock.Caption(line, inline(it))) }
        head.title = null
    }

    private fun by(head: Head) = inline(head.positions.drop(1).filter { it.isNotEmpty() }.joinToString(", ") { it.trim('"') })

    private fun language(head: Head): String = when (head.style) {
        "source", "" -> head.names["language"] ?: head.positions.getOrNull(1).orEmpty().ifEmpty { attributes["source-language"].orEmpty() }
        else -> ""
    }

    private fun pictured(source: String): String {
        val folder = attributes["imagesdir"]?.trimEnd('/')
        return if (folder.isNullOrEmpty() || "://" in source || source.startsWith("/")) source else "$folder/$source"
    }

    private fun heading(line: Int, level: Int, text: String, own: String?, out: MutableList<PageBlock>) {
        var shown = inline(text)
        // `== Title [[name]]`
        var anchor = own
        if (text.endsWith("]]") && "[[" in text) {
            anchor = text.substringAfterLast("[[").dropLast(2)
            shown = inline(text.substringBeforeLast("[["))
        }
        out.add(PageBlock.Heading(line, level, shown, anchor ?: anchor(shown.text)))
    }

    // As Asciidoctor makes them: `_a_title`, and a number behind the second of the same name.
    private fun anchor(text: String): String {
        val name = StringBuilder(attributes["idprefix"] ?: "_")
        val between = attributes["idseparator"] ?: "_"
        for (c in text.lowercase()) {
            if (c.isLetterOrDigit() || c == '_') name.append(c)
            else if ((c == ' ' || c == '-' || c == '.') && between.isNotEmpty() && !name.endsWith(between)) name.append(between)
        }
        val whole = if (between.isEmpty()) name.toString() else name.toString().removeSuffix(between)
        val before = anchors[whole] ?: 0
        anchors[whole] = before + 1
        return if (before == 0) whole else "$whole$between${before + 1}"
    }

    private fun headingLevel(text: String): Int {
        val sign = text[0]
        if (sign != '=' && sign != '#') return 0
        var level = 0
        while (level < text.length && text[level] == sign) level++
        return if (level in 1..6 && level < text.length && text[level] == ' ') level else 0
    }

    // The line that opens and closes a block, or null for another one.
    private fun delimiter(text: String): String? {
        if (text == "--") return text
        if (text.startsWith("```")) return "```"
        if (text == "|===" || text == "!===" || text == ",===" || text == ":===") return text
        if (text.length < 4 || text[0] !in "-.=*_+/") return null
        return if (text.all { it == text[0] }) text else null
    }

    private fun endsText(text: String): Boolean =
        text.isEmpty() || text == "+" || delimiter(text) != null || text.startsWith("[") && text.endsWith("]") && !text.startsWith("[[") && '<' !in text && blockStyle(text)

    // Whether a line in brackets is there for a block, and is not a sentence in brackets.
    private fun blockStyle(text: String) = text.substring(1).takeWhile { it.isLetter() }.lowercase() in styles || text.startsWith("[%") || text.startsWith("[#") || text.startsWith("[cols")

    private fun delimited(body: List<Line>, from: Int, fence: String, head: Head, out: MutableList<PageBlock>, depth: Int): Int {
        var end = from + 1
        while (end < body.size && body[end].text != fence) end++
        val inside = body.subList(from + 1, end)
        val after = minOf(end + 1, body.size)
        val line = body[from].number
        val style = head.style
        val kind = noteKinds[style.uppercase()]
        fun raw() = inside.joinToString("\n") { it.text }
        fun parts(): List<PageBlock> = if (depth >= PAGE_DEPTH) listOf(PageBlock.Code(line, raw(), "")) else ArrayList<PageBlock>().also { blocks(inside, it, depth + 1) }
        when {
            fence[0] == '/' -> Unit
            fence.endsWith("===") && fence.length == 4 && fence[0] != '=' -> {
                title(head, line, out)
                table(inside, line, fence[0], head, out)
            }
            fence == "```" -> {
                title(head, line, out)
                out.add(PageBlock.Code(line, raw(), body[from].text.drop(3).trim().ifEmpty { language(head) }))
            }
            fence[0] == '-' && fence.length > 2 || fence[0] == '.' || fence == "--" && (style == "source" || style == "listing") -> {
                title(head, line, out)
                out.add(PageBlock.Code(line, raw(), if (fence[0] == '.' && style.isEmpty()) "" else language(head)))
            }
            fence[0] == '+' -> Unit
            kind != null -> out.add(PageBlock.Note(line, kind, head.title?.let { inline(it) }, parts()))
            fence[0] == '_' && style == "verse" -> out.add(PageBlock.Quote(line, listOf(PageBlock.Paragraph(line, inline(raw().replace("\n", " +\n")))), by(head)))
            fence[0] == '_' || style == "quote" -> out.add(PageBlock.Quote(line, parts(), by(head)))
            fence == "--" -> { title(head, line, out); out.addAll(parts()) }
            else -> { title(head, line, out); out.add(PageBlock.Box(line, parts())) }
        }
        return after
    }

    // What a line of a list begins with: the marker as it is written says which list it is in.
    private class Marker(val kind: String, val shown: String, val rest: String, val term: String? = null)

    private fun markerOf(line: String): Marker? {
        val text = line.trimStart()
        val c = text.firstOrNull() ?: return null
        if (c == '*' || c == '.') {
            var count = 0
            while (count < text.length && text[count] == c) count++
            if (count <= 6 && text.getOrNull(count) == ' ') return Marker(text.substring(0, count), if (c == '*') "•" else "", text.substring(count + 1).trim())
        }
        if (c == '-' && text.length > 1 && text[1] == ' ') return Marker("-", "•", text.substring(2).trim())
        if (c == '<') {
            val end = text.indexOf('>')
            val number = if (end in 2..4) text.substring(1, end) else ""
            if (number == "." || number.isNotEmpty() && number.all { it in '0'..'9' }) if (text.getOrNull(end + 1) == ' ') return Marker("<", if (number == ".") "" else number, text.substring(end + 2).trim())
        }
        var digits = 0
        while (digits < text.length && digits < 9 && text[digits] in '0'..'9') digits++
        if (digits > 0 && text.getOrNull(digits) == '.' && text.getOrNull(digits + 1) == ' ') return Marker("1.", text.substring(0, digits + 1), text.substring(digits + 2).trim())
        // `term:: what it is`
        val end = text.indexOf("::").takeIf { it > 0 } ?: return null
        var signs = 2
        while (text.getOrNull(end + signs) == ':') signs++
        val behind = text.getOrNull(end + signs)
        if (signs > 4 || behind != null && behind != ' ' || line[0] == ' ' && '`' in text.substring(end)) return null
        return Marker(":".repeat(signs), "", text.substring(end + signs).trim(), text.substring(0, end))
    }

    // Reads the items of one list; those of a list in it end the item only when their marker is one of [around].
    private fun list(body: List<Line>, from: Int, out: MutableList<PageBlock>, depth: Int, around: List<String>): Int {
        val kind = markerOf(body[from].text)!!.kind
        var i = from
        var number = 0
        while (i < body.size) {
            val line = body[i]
            val marker = markerOf(line.text)
            if (marker == null || marker.kind != kind) break
            number++
            val inside = ArrayList<PageBlock>()
            var words = marker.rest
            var checked: Boolean? = null
            if (words.length > 3 && words[0] == '[' && words[2] == ']' && words[3] == ' ' && marker.shown == "•") {
                checked = when (words[1]) { ' ' -> false; 'x', 'X', '*' -> true; else -> null }
                if (checked != null) words = words.drop(4)
            }
            i++
            val said = StringBuilder(words)
            while (i < body.size && !endsText(body[i].text) && markerOf(body[i].text) == null) {
                val next = body[i].text
                if (!isComment(next)) { if (said.isNotEmpty()) said.append('\n'); said.append(next.trim()) }
                i++
            }
            if (said.isNotEmpty()) add(line.number, inline(said.toString()), inside)
            // What belongs to the item: lists of another kind, and blocks behind a `+`.
            while (i < body.size) {
                var next = i
                while (next < body.size && body[next].text.isEmpty()) next++
                // A comment behind an empty line is how two lists are kept apart.
                if (next > i && next < body.size && isComment(body[next].text)) break
                // Remarks to a piece of code hold no list that comes after them.
                if (next > i && kind == "<") {
                    if (next < body.size && markerOf(body[next].text)?.kind == kind) i = next
                    break
                }
                val text = body.getOrNull(next)?.text ?: break
                val inner = markerOf(text)
                if (text == "+") {
                    var at = next + 1
                    val head = Head()
                    while (at < body.size && body[at].text.isNotEmpty() && readHead(body[at].text, head)) at++
                    if (at >= body.size || body[at].text.isEmpty()) { i = at; break }
                    i = block(body, at, head, inside, depth + 1)
                } else if (inner != null && inner.kind != kind && inner.kind !in around && depth + 1 < PAGE_DEPTH) {
                    i = list(body, next, inside, depth + 1, around + kind)
                } else if (inner == null && marker.term != null && inside.isEmpty() && !endsText(text)) {
                    // What a term means may stand below an empty line.
                    i = block(body, next, Head(), inside, depth + 1)
                } else {
                    // An empty line between two items does not end the list.
                    if (inner != null) i = next
                    break
                }
            }
            if (marker.term != null) out.add(PageBlock.Term(line.number, inline(marker.term), inside))
            else out.add(PageBlock.Item(line.number, marker.shown.ifEmpty { "$number." }, checked, inside))
        }
        return i
    }

    // ----- Tables -----

    private class Cell(val text: StringBuilder, val line: Int, val times: Int, val columns: Int, val heads: Boolean)

    private fun table(inside: List<Line>, line: Int, sign: Char, head: Head, out: MutableList<PageBlock>) {
        val format = head.names["format"]?.lowercase()
        val separator = when {
            sign == ',' || format == "csv" -> ','
            sign == ':' || format == "dsv" -> ':'
            else -> head.names["separator"]?.singleOrNull() ?: sign
        }
        val cells = ArrayList<Cell>()
        val rows = inside.filter { !isComment(it.text) }
        // How many cells the first line with any has: so many columns where nothing says it.
        var first = 0
        for (row in rows) {
            if (separator == ',' || separator == ':') {
                if (row.text.isEmpty()) continue
                for (part in if (separator == ',') listed(row.text) else row.text.split(':')) cells.add(Cell(StringBuilder(part.trim('"')), row.number, 1, 1, false))
            } else split(row, separator, cells)
            if (first == 0) first = cells.sumOf { it.times * it.columns }
        }
        val specs = head.names["cols"]?.let { columns(it) }
        val count = specs?.size ?: first
        if (count == 0) return
        val all = ArrayList<List<PageText>>()
        var row = ArrayList<PageText>()
        for (cell in cells) {
            val text = inline(cell.text.toString().trim().let { if (cell.heads && it.isNotEmpty()) "*$it*" else it })
            repeat(minOf(cell.times, MOST_COLUMNS)) {
                row.add(text)
                repeat(minOf(cell.columns, count) - 1) { row.add(PageText.Empty) }
                if (row.size >= count) { all.add(row); row = ArrayList() }
            }
        }
        if (row.isNotEmpty()) all.add(row)
        // The first line alone with an empty one behind it is the header, as is one that is named so.
        val apart = rows.size > 1 && rows[0].text.isNotEmpty() && rows[1].text.isEmpty() && first == count
        val header = all.isNotEmpty() && ("header" in head.options || apart && "noheader" !in head.options)
        val align = specs ?: List(count) { ColumnAlign.Start }
        out.add(PageBlock.Table(line, if (header) all[0] else emptyList(), if (header) all.drop(1) else all, align))
    }

    // `1,2`, `3*`, `<,^,>`, `2*,>1a`
    private fun columns(text: String): List<ColumnAlign> {
        val out = ArrayList<ColumnAlign>()
        for (part in text.split(',', ';')) {
            val times = if ('*' in part) part.substringBefore('*').trim().toIntOrNull() ?: 1 else 1
            val align = if ('^' in part.replace(".^", "")) ColumnAlign.Center else if ('>' in part.replace(".>", "")) ColumnAlign.End else ColumnAlign.Start
            repeat(times.coerceIn(1, MOST_COLUMNS)) { if (out.size < MOST_COLUMNS) out.add(align) }
        }
        return out
    }

    // Takes a line of a table apart at its bars; what stands before the first goes on with the cell above.
    private fun split(row: Line, bar: Char, cells: MutableList<Cell>) {
        val text = row.text
        var from = 0
        var spec = ""
        var begun = false
        fun end(to: Int) {
            val part = text.substring(from, to).replace("\\$bar", bar.toString())
            if (!begun) {
                val before = cells.lastOrNull() ?: return
                before.text.append('\n').append(part.trim())
            } else {
                val times = if ('*' in spec) spec.substringBefore('*').toIntOrNull() ?: 1 else 1
                val columns = if ('+' in spec) spec.substringBefore('+').substringBefore('.').toIntOrNull() ?: 1 else 1
                cells.add(Cell(StringBuilder(part.trim()), row.number, times.coerceIn(1, MOST_COLUMNS), columns.coerceIn(1, MOST_COLUMNS), spec.endsWith("h")))
            }
        }
        var i = 0
        while (i < text.length) {
            if (text[i] == bar && text.getOrNull(i - 1) != '\\') {
                // What stands right before a bar says how the cell behind it is.
                var start = i
                while (start > from && text[start - 1].let { it in '0'..'9' || it in ".+*<>^aehlmsdv" }) start--
                val own = text.substring(start, i)
                val isSpec = own.isNotEmpty() && (start == from || text[start - 1] == ' ') && specLike(own)
                val to = if (isSpec) start else i
                if (begun || to > from && text.substring(from, to).isNotBlank()) end(to)
                spec = if (isSpec) own else ""
                begun = true
                from = i + 1
            }
            i++
        }
        if (begun || text.isNotBlank()) end(text.length) else cells.lastOrNull()?.text?.append("\n")
    }

    private fun specLike(text: String): Boolean {
        val bare = if (text.last().isLetter()) text.dropLast(1) else text
        return bare.none { it.isLetter() } && (bare.isEmpty() || bare.any { it in "+*<>^" })
    }

    // ----- Inside a text -----

    private fun inline(source: String): PageText {
        val out = PageTextBuilder()
        formatted(filled(source), out, 0)
        return out.build()
    }

    private fun isWord(c: Char?) = c != null && (c.isLetterOrDigit() || c == '_')

    private fun formatted(text: String, out: PageTextBuilder, depth: Int) {
        // For which signs nothing closes any more from here on.
        val unclosed = HashSet<String>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val before = text.getOrNull(i - 1)
            if (c == '\\' && i + 1 < text.length && text[i + 1] in "*_`#^~{<[\\") {
                // The sign behind it is only a sign, with the one that would close it.
                out.append(text[i + 1])
                i += 2
                continue
            }
            if (c == '\n') {
                // " +" at the end of a line keeps its break.
                out.append(' ')
                i++
                continue
            }
            if (c == ' ' && text.startsWith(" +\n", i)) { out.append('\n'); i += 3; continue }
            val style = when (c) {
                '*' -> PageStyle.Bold
                '_' -> PageStyle.Italic
                '`' -> PageStyle.Code
                '#' -> PageStyle.Highlight
                else -> null
            }
            if (style != null && depth < PAGE_DEPTH) {
                val end = closing(text, i, c, unclosed)
                if (end != null) {
                    val wide = if (text.getOrNull(i + 1) == c && text.startsWith("$c$c", end)) 2 else 1
                    val start = out.length
                    // `` `+text+` `` is text as it stands.
                    val inside = text.substring(i + wide, end)
                    if (c == '`' && inside.length > 2 && inside.startsWith('+') && inside.endsWith('+')) out.append(inside.substring(1, inside.length - 1))
                    else formatted(inside, out, depth + 1)
                    out.mark(start, style)
                    i = end + wide
                    continue
                }
            }
            val next = when (c) {
                '^', '~' -> raised(text, i, c, out)
                '+' -> literal(text, i, out)
                '"', '\'' -> quoted(text, i, c, out, depth)
                '<' -> reference(text, i, out)
                '[' -> bracket(text, i, out, depth)
                '-' -> if (text.startsWith("--", i) && text.getOrNull(i + 2) != '-' && before != '-' && (before == ' ' && text.getOrNull(i + 2) == ' ' || isWord(before) && isWord(text.getOrNull(i + 2)))) { out.append('—'); i + 2 }
                else if (text.startsWith("->", i)) { out.append('→'); i + 2 } else i
                '=' -> if (text.startsWith("=>", i)) { out.append('⇒'); i + 2 } else i
                '.' -> if (text.startsWith("...", i)) { out.append('…'); i + 3 } else i
                '(' -> when {
                    text.startsWith("(C)", i) -> { out.append('©'); i + 3 }
                    text.startsWith("(R)", i) -> { out.append('®'); i + 3 }
                    text.startsWith("(TM)", i) -> { out.append('™'); i + 4 }
                    // An entry of the index: two brackets show it, three hide it.
                    text.startsWith("(((", i) -> text.indexOf(")))", i).let { if (it < 0) i else it + 3 }
                    else -> i
                }
                '&' -> {
                    var stop = i + 1
                    while (stop < text.length && stop < i + 10 && text[stop] != ';') stop++
                    val stands = if (text.getOrNull(stop) == ';') entity(text.substring(i + 1, stop)) else null
                    if (stands != null) { out.append(stands); stop + 1 } else i
                }
                else -> if (c.isLetter() && !isWord(before)) macro(text, i, out, depth) else i
            }
            if (next > i) i = next else { out.append(c); i++ }
        }
    }

    // Where the sign [c] at [at] is closed: two of them anywhere, one only around whole words.
    private fun closing(text: String, at: Int, c: Char, unclosed: MutableSet<String>): Int? {
        if (text.getOrNull(at + 1) == c) {
            val two = "$c$c"
            if (two !in unclosed) {
                val end = text.indexOf(two, at + 3)
                if (end > 0) return end
                unclosed += two
            }
            return null
        }
        val one = c.toString()
        val first = text.getOrNull(at + 1)
        if (one in unclosed || first == null || first.isWhitespace() || isWord(text.getOrNull(at - 1))) return null
        var i = at + 2
        while (i < text.length) {
            if (text[i] == c && !text[i - 1].isWhitespace() && text[i - 1] != '\\' && !isWord(text.getOrNull(i + 1)) && text.getOrNull(i + 1) != c) return i
            i++
        }
        unclosed += one
        return null
    }

    // Small letters above and below have no size of their own here: digits have signs for it, others stay on the line.
    private fun raised(text: String, at: Int, c: Char, out: PageTextBuilder): Int {
        var end = at + 1
        while (end < text.length && end < at + 40 && text[end] != c && !text[end].isWhitespace()) end++
        if (end == at + 1 || text.getOrNull(end) != c) return at
        val signs = if (c == '^') "⁰¹²³⁴⁵⁶⁷⁸⁹" else "₀₁₂₃₄₅₆₇₈₉"
        for (i in at + 1 until end) out.append(if (text[i] in '0'..'9') signs[text[i] - '0'] else text[i])
        return end + 1
    }

    private fun literal(text: String, at: Int, out: PageTextBuilder): Int {
        val sign = if (text.startsWith("+++", at)) "+++" else if (text.startsWith("++", at)) "++" else "+"
        if (sign == "+" && (isWord(text.getOrNull(at - 1)) || text.getOrNull(at + 1)?.isWhitespace() != false)) return at
        var end = at + sign.length
        while (end < text.length && end < at + LONGEST && !text.startsWith(sign, end)) end++
        if (end >= text.length || end >= at + LONGEST || sign == "+" && isWord(text.getOrNull(end + 1))) return at
        out.append(text.substring(at + sign.length, end))
        return end + sign.length
    }

    // "`words`" and '`words`' have round quotes.
    private fun quoted(text: String, at: Int, c: Char, out: PageTextBuilder, depth: Int): Int {
        if (text.getOrNull(at + 1) != '`' || depth >= PAGE_DEPTH) {
            if (c == '\'' && isWord(text.getOrNull(at - 1)) && isWord(text.getOrNull(at + 1))) { out.append('’'); return at + 1 }
            return at
        }
        var end = at + 2
        while (end < text.length && end < at + LONGEST && !(text[end] == '`' && text.getOrNull(end + 1) == c)) end++
        if (end >= text.length || end >= at + LONGEST) return at
        out.append(if (c == '"') '“' else '‘')
        formatted(text.substring(at + 2, end), out, depth + 1)
        out.append(if (c == '"') '”' else '’')
        return end + 2
    }

    // `<<name,words>>`, an address in angle brackets, or the number of a remark in code.
    private fun reference(text: String, at: Int, out: PageTextBuilder): Int {
        if (inLink) return at
        var end = at + 1
        while (end < text.length && end < at + LONGEST && text[end] != '>') end++
        if (text.getOrNull(end) != '>') return at
        if (text.startsWith("<<", at)) {
            if (text.getOrNull(end + 1) != '>') return at
            val inside = text.substring(at + 2, end)
            val name = inside.substringBefore(',').trim()
            link(inside.substringAfter(',', "").trim(), named(name), nameOf(name), out)
            return end + 2
        }
        val inside = text.substring(at + 1, end)
        if (!inside.startsWith("http://") && !inside.startsWith("https://")) return at
        link(inside, inside, inside, out)
        return end + 1
    }

    // Where a cross reference leads: into this file, or another one.
    private fun named(name: String): String = when {
        '#' in name -> name
        name.endsWith(".adoc") || name.endsWith(".asciidoc") -> name
        else -> "#$name"
    }

    private fun nameOf(name: String) = name.removePrefix("#").removePrefix("_").replace('_', ' ')

    // Whether the words of a link are being read: there is none in them.
    private var inLink = false

    private fun link(words: String, target: String, otherwise: String, out: PageTextBuilder) {
        val start = out.length
        // `text^` opens another window, `text,role=...` says more about the link.
        val shown = words.trim('"').removeSuffix("^").substringBefore(",role=").substringBefore(",window=")
        if (shown.isEmpty()) out.append(otherwise) else {
            inLink = true
            formatted(shown, out, 1)
            inLink = false
        }
        out.mark(start, PageStyle.Link, target)
    }

    // `[[name]]` is a place, `[.role]#words#` says how the words look.
    private fun bracket(text: String, at: Int, out: PageTextBuilder, depth: Int): Int {
        var end = at + 1
        while (end < text.length && end < at + 200 && text[end] != ']') end++
        if (text.getOrNull(end) != ']') return at
        if (text.startsWith("[[", at) && text.getOrNull(end + 1) == ']') return end + 2
        if (text.getOrNull(end + 1) != '#' || text.getOrNull(at + 1).let { it != '.' && it != '#' } || depth >= PAGE_DEPTH) return at
        val close = closing(text, end + 1, '#', HashSet()) ?: return at
        val wide = if (text.getOrNull(end + 2) == '#') 2 else 1
        val role = text.substring(at + 1, end)
        val start = out.length
        formatted(text.substring(end + 1 + wide, close), out, depth + 1)
        if ("line-through" in role || "strike" in role) out.mark(start, PageStyle.Strike)
        return close + wide
    }

    private fun macro(text: String, at: Int, out: PageTextBuilder, depth: Int): Int {
        val name = macros.firstOrNull { text.startsWith(it, at) } ?: return at
        if (inLink && name in links) return at
        if (name.startsWith("http") || name == "mailto:") {
            var stop = at
            while (stop < text.length && !text[stop].isWhitespace() && text[stop] != '[' && text[stop] != '<') stop++
            if (text.getOrNull(stop) == '[' && stop > at + name.length) {
                val end = closingBracket(text, stop)
                if (end > 0) {
                    val target = text.substring(at, stop)
                    link(text.substring(stop + 1, end), target, target.removePrefix("mailto:"), out)
                    return end + 1
                }
            }
            if (name == "mailto:") return at
            val address = WebAddresses.find(text.substring(at, stop)).firstOrNull()?.takeIf { it.start == 0 } ?: return at
            link(address.url, address.url, address.url, out)
            return at + address.end
        }
        var open = at + name.length
        while (open < text.length && open < at + LONGEST && text[open] != '[' && (name == "menu:" || !text[open].isWhitespace())) open++
        if (text.getOrNull(open) != '[') return at
        val end = closingBracket(text, open)
        if (end < 0) return at
        val target = text.substring(at + name.length, open)
        val inside = text.substring(open + 1, end)
        val start = out.length
        when (name) {
            "link:" -> link(inside, target, target, out)
            "xref:" -> link(inside, named(target), nameOf(target), out)
            "image:" -> {
                out.append(listed(inside)[0].takeIf { '=' !in it }?.trim('"').orEmpty().ifEmpty { target.substringAfterLast('/') })
                out.mark(start, PageStyle.Picture, pictured(target))
            }
            "kbd:", "btn:" -> { out.append(inside); out.mark(start, PageStyle.Code) }
            "menu:" -> { out.append((listOf(target) + inside.split('>')).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" › ")); out.mark(start, PageStyle.Bold) }
            "footnote:", "footnoteref:" -> if (inside.isNotEmpty() && depth < PAGE_DEPTH) { out.append(" ("); formatted(inside, out, depth + 1); out.append(')') }
            "pass:", "stem:", "latexmath:", "asciimath:" -> out.append(inside)
            // `icon:`, `indexterm:` and `anchor:` show nothing.
            else -> Unit
        }
        return end + 1
    }

    private fun closingBracket(text: String, open: Int): Int {
        for (i in open + 1 until minOf(text.length, open + LONGEST)) if (text[i] == ']' && text[i - 1] != '\\') return i
        return -1
    }

    private companion object {
        /** No address, link or value is longer; what is, is text. */
        const val LONGEST = 4000

        /** How many columns a table has at most, and how often a cell is repeated. */
        const val MOST_COLUMNS = 64

        val linked = listOf("include::", "video::", "audio::")
        val styles = setOf(
            "source", "listing", "literal", "quote", "verse", "note", "tip", "important", "warning", "caution", "example", "sidebar", "abstract",
            "horizontal", "qanda", "discrete", "appendix", "stem", "options", "opts", "id", "role", "start", "loweralpha", "upperalpha", "square",
        )
        val noteKinds = mapOf(
            "NOTE" to NoteKind.Note, "TIP" to NoteKind.Tip, "IMPORTANT" to NoteKind.Important, "WARNING" to NoteKind.Warning, "CAUTION" to NoteKind.Caution,
        )
        val macros = listOf(
            "https://", "http://", "mailto:", "link:", "xref:", "image:", "kbd:", "btn:", "menu:", "footnote:", "footnoteref:", "pass:",
            "stem:", "latexmath:", "asciimath:", "icon:", "indexterm:", "indexterm2:", "anchor:",
        )

        val links = setOf("https://", "http://", "mailto:", "link:", "xref:")

        /** Attributes that are there without being set. */
        val given = mapOf(
            "nbsp" to "\u00A0", "zwsp" to "\u200B", "sp" to " ", "empty" to "", "lt" to "<", "gt" to ">", "amp" to "&", "plus" to "+",
            "asterisk" to "*", "vbar" to "|", "startsb" to "[", "endsb" to "]", "backslash" to "\\", "caret" to "^", "tilde" to "~",
            "apos" to "'", "quot" to "\"", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "deg" to "°", "cpp" to "C++", "brvbar" to "¦",
        )
    }
}
