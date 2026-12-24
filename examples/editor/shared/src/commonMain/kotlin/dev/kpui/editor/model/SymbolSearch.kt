package dev.kpui.editor.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * A declaration somewhere in the project: its [name] and [kind], the [file] it is in, the
 * [offset] of its name there, and the class it is declared in ([container]), if any.
 */
class ProjectSymbol(
    val file: FileIndex.File,
    val name: String,
    val kind: SymbolKind,
    val offset: Int,
    val container: String?,
) {
    /** A class, an interface, an object or an enum: what IntelliJ's Go to Class lists. */
    val isClass: Boolean
        get() = kind == SymbolKind.Class || kind == SymbolKind.Interface || kind == SymbolKind.Object || kind == SymbolKind.Enum
}

/**
 * A match of a search for a declaration: the symbol, how good the match is (higher is
 * better), and which characters of its name matched, to mark them.
 */
class SymbolMatch(val symbol: ProjectSymbol, val score: Int, val positions: IntArray)

/**
 * The declarations of a whole project, for IntelliJ's Go to Class (Ctrl+N) and Go to Symbol
 * (Ctrl+Alt+Shift+N): every file the editor reads an [Outline] of, without a language server,
 * so it is there at once and for a project no server was started for. It knows what
 * [Outline] knows: classes, functions and properties of Kotlin, Java, C#, C and C++, not what a function
 * declares inside its body.
 */
object ProjectSymbols {
    /** A file longer than this is generated or data: its declarations are left out. */
    const val MAX_FILE_CHARS = 1_000_000

    /** Whether files named [name] have declarations to list. */
    fun reads(name: String): Boolean {
        val tokenizer = Tokenizer.forFile(name)
        return tokenizer === KotlinTokenizer || tokenizer === JavaTokenizer || tokenizer === CSharpTokenizer || tokenizer === CTokenizer
    }

    /** The declarations of [rope], the text of [file]. */
    fun of(file: FileIndex.File, rope: Rope): List<ProjectSymbol> {
        val outline = Outline.of(rope, Tokenizer.forFile(file.name))
        if (outline.isEmpty()) return emptyList()
        val out = ArrayList<ProjectSymbol>(outline.size)
        // The names the entry being read is inside of, by depth.
        val around = ArrayList<String>()
        for (symbol in outline) {
            while (around.size > symbol.depth) around.removeAt(around.lastIndex)
            // A namespace is where a file's classes are, not what one looks for.
            if (symbol.kind != SymbolKind.Namespace) {
                out.add(ProjectSymbol(file, symbol.name, symbol.kind, symbol.offset, symbol.owner ?: around.lastOrNull()?.takeIf { it.isNotEmpty() }))
            }
            while (around.size < symbol.depth) around.add("")
            around.add(symbol.name)
        }
        return out
    }

    /**
     * The declarations of [files], file by file. The texts come from [read], which gives an
     * open file's text as it is in its editor; a file that cannot be read is left out. Checks
     * for cancellation between files.
     */
    suspend fun scan(files: List<FileIndex.File>, read: suspend (String) -> Rope?): List<ProjectSymbol> {
        val out = ArrayList<ProjectSymbol>()
        for (file in files) {
            if (!reads(file.name)) continue
            currentCoroutineContext().ensureActive()
            val rope = try {
                read(file.path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            } ?: continue
            if (rope.length > MAX_FILE_CHARS) continue
            out.addAll(of(file, rope))
        }
        return out
    }

    /**
     * The best [limit] matches of [query] among [symbols], best first; with [classes], only
     * classes, interfaces, objects and enums. The letters of the query appear in the name in
     * order, as in [FileSearch]: "KM" finds `KeyboardModel`, a capital typed asks for a capital.
     * `Outer.inner` looks for `inner` in a class that matches `Outer`. Nothing for an empty query.
     */
    fun find(query: String, symbols: List<ProjectSymbol>, classes: Boolean = false, limit: Int = 50): List<SymbolMatch> {
        val wanted = query.filterNot { it.isWhitespace() }
        val dot = wanted.lastIndexOf('.')
        val name = if (dot >= 0) wanted.substring(dot + 1) else wanted
        val within = if (dot > 0) wanted.substring(0, dot).substringAfterLast('.') else ""
        if (name.isEmpty()) return emptyList()
        val scored = ArrayList<SymbolMatch>()
        for (symbol in symbols) {
            if (classes && !symbol.isClass) continue
            if (within.isNotEmpty() && (symbol.container == null || FileSearch.matchText(within, symbol.container) == null)) continue
            val (score, positions) = FileSearch.matchText(name, symbol.name) ?: continue
            // The whole name typed is what was meant; then the shorter name, as for files.
            val exact = (if (symbol.name.length == name.length) 500 else 0) + (if (symbol.name == name) 1 else 0)
            scored.add(SymbolMatch(symbol, score + exact - symbol.name.length, positions))
        }
        // Equal scores: a class before its members, then by name and by where it is.
        scored.sortWith(
            compareByDescending<SymbolMatch> { it.score }
                .thenBy { if (it.symbol.isClass) 0 else 1 }
                .thenBy { it.symbol.name }
                .thenBy { it.symbol.file.relative }
                .thenBy { it.symbol.offset },
        )
        return if (scored.size > limit) scored.subList(0, limit) else scored
    }
}
