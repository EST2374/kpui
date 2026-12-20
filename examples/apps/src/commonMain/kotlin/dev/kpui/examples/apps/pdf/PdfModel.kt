package dev.kpui.examples.apps.pdf

import dev.kpui.Entity
import dev.kpui.Nav
import dev.kpui.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The reader's screens: the pages one at a time, and all of them small to choose from. */
enum class PdfScreen { Reader, Pages }

/** Where the reader stands with its document. */
sealed interface PdfStatus {
    /** Started without a document: the app's own icon was tapped. */
    data object Empty : PdfStatus

    data object Opening : PdfStatus

    /** The document wants a password; [wrong] after one was tried. */
    data class Locked(val wrong: Boolean) : PdfStatus

    data class Failed(val reason: String) : PdfStatus

    class Open(val document: PdfDocument) : PdfStatus
}

/**
 * The PDF reader of APPS-ROADMAP.md (W7): a document from [PdfSource] (a file another app
 * sent, or one chosen with [picker]), the page shown, a jump to a page by its number, and a
 * search through the text where the platform can read it.
 *
 * The page a document was left at is kept in [settings] (U2) under the document's
 * [PdfDocument.id], so it opens there the next time.
 */
class PdfModel(
    source: PdfSource? = null,
    private val settings: SettingsStore = SettingsStore.inMemory(),
    private val picker: PdfPicker? = null,
) : Entity() {
    val nav = Nav(PdfScreen.Reader)

    var status: PdfStatus by state(if (source == null) PdfStatus.Empty else PdfStatus.Opening)
        private set

    /** The open document, or `null` while there is none. */
    val document: PdfDocument? get() = (status as? PdfStatus.Open)?.document

    /** The page shown, counted from 0. */
    var page: Int by state(0)
        private set

    /** Whether the platform can choose a document: the start then offers it. */
    val canPick: Boolean get() = picker != null

    /** Whether the "go to page" dialog is open, with [jumpText] typed into it. */
    var jumping: Boolean by state(false)
        private set

    var jumpText: String by state("")

    /** Whether the search bar shows. */
    var searching: Boolean by state(false)
        private set

    /** What is searched for. */
    var query: String by state("")
        private set

    /** What the search found; `null` while nothing is typed and until an answer has come. */
    var matches: List<PdfMatch>? by state(null)
        private set

    /** Which of [matches] the reader stands at. */
    var found: Int by state(0)
        private set

    /** The match the reader stands at, drawn stronger than the others. */
    val match: PdfMatch? get() = matches?.getOrNull(found)

    private var source: PdfSource? = source
    private var openJob: Job? = null
    private var searchJob: Job? = null
    private var started = false

    /** Opens the document the reader was made with; the host calls it once its window is up. */
    fun start() {
        if (started) return
        started = true
        if (source != null) load(null)
    }

    /** Shows [source] in place of what is open: another app sent another document. */
    fun open(source: PdfSource) {
        started = true
        closeDocument()
        this.source = source
        status = PdfStatus.Opening
        load(null)
    }

    /** Lets the user choose a document. */
    fun pick() {
        val picker = picker ?: return
        launch { picker.pick()?.let(::open) }
    }

    /** Tries [password] on a locked document. */
    fun unlock(password: String) {
        if (status !is PdfStatus.Locked || password.isEmpty()) return
        status = PdfStatus.Opening
        load(password)
    }

    private fun load(password: String?) {
        val from = source ?: return
        openJob?.cancel()
        openJob = launch {
            val result = try {
                from.open(password)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PdfOpening.Failed("It could not be read.")
            }
            status = when (result) {
                is PdfOpening.Opened -> when {
                    result.document.pages.isEmpty() -> {
                        result.document.close()
                        PdfStatus.Failed("It has no pages.")
                    }
                    else -> {
                        page = remembered(result.document)
                        PdfStatus.Open(result.document)
                    }
                }
                PdfOpening.Locked -> PdfStatus.Locked(wrong = password != null)
                is PdfOpening.Failed -> PdfStatus.Failed(result.reason)
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Pages
    // -----------------------------------------------------------------------------------------

    /** Shows page [index], kept inside the document. */
    fun show(index: Int) {
        val document = document ?: return
        val next = index.coerceIn(0, document.pages.lastIndex)
        if (next == page) return
        page = next
        remember(document, next)
    }

    /** Turns [by] pages on, or back. */
    fun step(by: Int) = show(page + by)

    /** Opens the "go to page" dialog. */
    fun openJump() {
        if (document == null) return
        jumpText = ""
        jumping = true
    }

    fun closeJump() {
        jumping = false
    }

    /** The page [jumpText] names (people count from 1), or `null` while it names none. */
    val jumpTarget: Int? get() {
        val count = document?.pages?.size ?: return null
        return jumpText.trim().toIntOrNull()?.takeIf { it in 1..count }?.minus(1)
    }

    /** Goes to the page typed, if it is one. */
    fun jump() {
        val target = jumpTarget ?: return
        jumping = false
        show(target)
    }

    /** Shows every page small, to choose one. */
    fun openPages() {
        if (document != null && nav.top != PdfScreen.Pages) nav.push(PdfScreen.Pages)
    }

    /** A page chosen among all: shows it and returns to the reader. */
    fun choose(index: Int) {
        show(index)
        nav.pop()
    }

    // -----------------------------------------------------------------------------------------
    // Search
    // -----------------------------------------------------------------------------------------

    fun openSearch() {
        if (document != null) searching = true
    }

    fun closeSearch() {
        searchJob?.cancel()
        searching = false
        query = ""
        matches = null
        found = 0
    }

    /**
     * Searches the document for [text], a moment after the last keystroke, and goes to the
     * first place at or after the page shown.
     */
    fun search(text: String) {
        query = text
        searchJob?.cancel()
        matches = null
        found = 0
        val document = document ?: return
        val words = text.trim()
        if (words.isEmpty()) return
        searchJob = launch {
            delay(SEARCH_DELAY_MILLIS)
            val result = try {
                document.search(words)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            matches = result
            found = result.indexOfFirst { it.page >= page }.coerceAtLeast(0)
            result.getOrNull(found)?.let { show(it.page) }
        }
    }

    /** Goes [by] matches on (or back), around the ends. */
    fun stepMatch(by: Int) {
        val all = matches?.takeIf { it.isNotEmpty() } ?: return
        found = ((found + by) % all.size + all.size) % all.size
        show(all[found].page)
    }

    /** The matches on page [index], for the page to mark. */
    fun matchesOn(index: Int): List<PdfMatch> = matches?.filter { it.page == index } ?: emptyList()

    // -----------------------------------------------------------------------------------------

    /** Back: closes the dialog, the overview and the search, in that order; `false` leaves the app. */
    fun back(): Boolean {
        if (jumping) {
            jumping = false
            return true
        }
        if (nav.pop()) return true
        if (searching) {
            closeSearch()
            return true
        }
        return false
    }

    /** Closes the document; the reader is done. */
    override fun release() {
        openJob?.cancel()
        closeDocument()
        super.release()
    }

    private fun closeDocument() {
        searchJob?.cancel()
        val open = document
        nav.popTo { it == PdfScreen.Reader }
        jumping = false
        searching = false
        query = ""
        matches = null
        found = 0
        page = 0
        status = PdfStatus.Empty
        open?.close()
    }

    // The pages documents were left at, newest first, as "page<tab>id"; the oldest fall out.
    private fun remembered(document: PdfDocument): Int {
        val line = settings.lines(PLACES).firstOrNull { it.substringAfter('\t') == document.id } ?: return 0
        return (line.substringBefore('\t').toIntOrNull() ?: 0).coerceIn(0, document.pages.lastIndex)
    }

    private fun remember(document: PdfDocument, index: Int) {
        val others = settings.lines(PLACES).filter { it.substringAfter('\t') != document.id }
        settings.setLines(PLACES, (listOf("$index\t${document.id}") + others).take(MAX_PLACES))
    }

    companion object {
        /** How long the search waits after a keystroke before it reads the document. */
        const val SEARCH_DELAY_MILLIS = 300L

        private const val PLACES = "places"
        private const val MAX_PLACES = 40
    }
}
