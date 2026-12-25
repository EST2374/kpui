package dev.kpui.editor.web

import dev.kpui.editor.model.lsp.Json
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What is known of a repository that was opened: where it is from, and which state of it is here. */
internal class RepositoryAbout(
    val server: String,
    val path: String,
    val host: RepositoryHost,
    /** The branch, tag or commit that was asked for; empty for the newest state of its main branch. */
    val ref: String,
    /** The commit whose files these are. */
    val commit: String,
) {
    /** Where the newest state of it can be asked for. */
    val address: RepositoryAddress get() = RepositoryAddress(server, path, ref, host)

    /** As a person would say where it is. */
    val title: String get() = "$server/$path" + if (ref.isEmpty()) "" else " ($ref)"

    /** Whether its server has a list of the files and each of them for itself, or else everything in one archive. */
    val isListed: Boolean get() = host != RepositoryHost.Forgejo

    fun isSame(other: RepositoryAbout): Boolean =
        server == other.server && path.equals(other.path, ignoreCase = true) && ref == other.ref

    /** Whether [address] may mean it: all that can be said without the server. */
    fun isMeantBy(address: RepositoryAddress): Boolean =
        server == address.server && path.equals(address.path, ignoreCase = true) && address.refs().any { it.first == ref }

    fun encode(): String = Json.write(mapOf("server" to server, "path" to path, "host" to host.name, "ref" to ref, "commit" to commit))

    companion object {
        fun decode(text: String): RepositoryAbout? {
            val fields = runCatching { Json.parse(text) }.getOrNull() as? Map<*, *> ?: return null
            fun field(name: String) = fields[name] as? String
            return RepositoryAbout(
                field("server") ?: return null,
                field("path") ?: return null,
                RepositoryHost.entries.firstOrNull { it.name == field("host") } ?: return null,
                field("ref") ?: return null,
                field("commit") ?: return null,
            )
        }
    }
}

/**
 * A public repository at one commit, only to be read. What was fetched of it is on a shelf of the
 * browser's ([BrowserWeb.put]) and stays there for later visits, with or without a network.
 *
 * GitHub and GitLab give a list of the files, and each file when it is asked for: one is fetched
 * when it is opened first. Forgejo gives everything in one archive.
 */
internal class Repository(val about: RepositoryAbout, private val shelf: String, private val web: BrowserWeb) {
    private class Contents(paths: Collection<String>, val archive: TarFiles?) {
        /** What is in each folder: the names, and whether each is a folder itself. */
        val folders = HashMap<String, LinkedHashMap<String, Boolean>>()

        init {
            folders[""] = LinkedHashMap()
            for (path in paths) add(path, isFolder = false)
        }

        private fun add(path: String, isFolder: Boolean) {
            val parent = path.substringBeforeLast('/', "")
            if (parent !in folders) add(parent, isFolder = true)
            if (isFolder) folders.getOrPut(path) { LinkedHashMap() }
            folders.getValue(parent)[path.substringAfterLast('/')] = isFolder
        }
    }

    private var contents: Contents? = null
    private val loading = Mutex()

    // The files that were read already, where they come one by one; what the browser would not keep is in memory.
    private val here = HashMap<String, JsAny?>()

    private suspend fun contents(): Contents = contents ?: loading.withLock {
        contents ?: load().also { contents = it }
    }

    private suspend fun load(): Contents {
        if (about.isListed) {
            val paths = web.take(shelf, FILES).value() ?: gone()
            for (key in elements(web.keys(shelf).value()!!)) asText(key).let { if (it.startsWith(FILE)) here[it.removePrefix(FILE)] = null }
            return Contents((Json.parse(textOf(paths)) as List<*>).map { it as String }, archive = null)
        }
        return opened(web.take(shelf, ARCHIVE).value() ?: gone())
    }

    private suspend fun opened(packed: JsAny): Contents {
        val archive = TarFiles(web.unpack(packed, MAX_UNPACKED).value()!!, about.server)
        return Contents(archive.paths, archive)
    }

    private fun gone(): Nothing = throw BrowserFilesException("the browser has let go of it. Open ${about.address} by its address again")

    /** Takes what a [RepositoryServers] fetched. It is there for this visit even where the browser keeps nothing. */
    suspend fun fill(fetched: FetchedRepository) {
        contents = fetched.paths?.let { Contents(it, archive = null) } ?: opened(fetched.archive!!)
        try {
            web.clear(shelf).value()
            val content = fetched.paths?.let { bytesOf(Json.write(it)) } ?: fetched.archive!!
            web.put(shelf, if (fetched.paths != null) FILES else ARCHIVE, content).value()
            // Last: a shelf without it is none, and is cleared at the next visit.
            web.put(shelf, ABOUT, bytesOf(about.encode())).value()
        } catch (failure: BrowserFilesException) {
            runCatching { web.clear(shelf).value() }
        }
    }

    /** Whether its files can be shown, which they cannot once the browser made room by letting go of them. */
    suspend fun isWhole(): Boolean = try {
        contents()
        true
    } catch (failure: BrowserFilesException) {
        false
    }

    /** The names in the folder at [path], and whether each is a folder. */
    suspend fun list(path: String): Map<String, Boolean> =
        contents().folders[path] ?: throw BrowserFilesException("it is not there", "NotFoundError")

    /** Whether a folder is at [path] (true), a file (false) or nothing (null). */
    suspend fun isFolder(path: String): Boolean? {
        val folders = contents().folders
        if (path in folders) return true
        return folders[path.substringBeforeLast('/', "")]?.get(path.substringAfterLast('/'))
    }

    /** Whether [read] has the file at [path] without asking the server. */
    fun isHere(path: String): Boolean = !about.isListed || path in here

    suspend fun read(path: String): String {
        val contents = contents()
        if (isFolder(path) != false) throw BrowserFilesException("it is not there", "NotFoundError")
        if (contents.archive != null) return textOf(contents.archive.read(path)!!)
        if (path in here) (here[path] ?: web.take(shelf, FILE + path).value())?.let { return textOf(it) }
        val bytes = RepositoryServers(web).file(about, path)
        val isKept = try {
            web.put(shelf, FILE + path, bytes).value()
            true
        } catch (failure: BrowserFilesException) {
            false
        }
        here[path] = bytes.takeUnless { isKept }
        return textOf(bytes)
    }

    /** Lets the browser forget it. */
    suspend fun clear() {
        web.clear(shelf).value()
    }

    companion object {
        private const val ABOUT = "about"
        private const val FILES = "files"
        private const val ARCHIVE = "archive"
        private const val FILE = "file/"
        private const val MAX_UNPACKED = 400_000_000

        /** The repositories of earlier visits, by the names of their shelves. */
        suspend fun kept(web: BrowserWeb): Map<String, Repository> {
            val found = LinkedHashMap<String, Repository>()
            for (shelf in elements(web.shelves().value()!!).map(::asText)) {
                val about = web.take(shelf, ABOUT).value()?.let { RepositoryAbout.decode(textOf(it)) }
                if (about != null) found[shelf] = Repository(about, shelf, web) else web.clear(shelf).value()
            }
            return found
        }
    }
}

/** What a server gave: a list of [paths] or everything in an [archive], or neither where the commit was known already. */
internal class FetchedRepository(
    val about: RepositoryAbout,
    val paths: List<String>?,
    val archive: JsAny?,
    /** The file or folder in it that the address meant, or empty. */
    val inside: String,
    /** Whether files are missing in the list: GitHub ends it after a hundred thousand, and GitLab would be asked too often. */
    val isCut: Boolean = false,
)

/** No answer came: there is no network, or no such server, or it does not let web pages ask it. */
internal class NoAnswerException(server: String) :
    BrowserFilesException("No answer from $server. There is no network, or the server does not let web pages ask it.")

/**
 * Asks the servers for public repositories, without a login. What each lets a web page have
 * decides what is asked:
 *
 * - GitHub: the list of files in one request, of which it answers 60 an hour, and single files,
 *   which come from another server of its own. Its archives are closed to pages.
 * - GitLab, on every server: the list of files a hundred at a time, and single files. It refuses
 *   archives to pages (with the error 406, by what a browser says about each request).
 * - Forgejo and Gitea (Codeberg): an archive, where the server was set up to let pages ask it.
 */
internal class RepositoryServers(private val web: BrowserWeb) {
    private class Answer(val status: Int, val bytes: JsAny, val left: String?, val again: String?) {
        val isOk get() = status in 200..299

        fun json(): Map<*, *>? = runCatching { Json.parse(textOf(bytes)) }.getOrNull() as? Map<*, *>
    }

    /** Fetches what [address] means. [known] tells whether a state is here already, whose files are not fetched again then. */
    suspend fun fetch(address: RepositoryAddress, known: suspend (RepositoryAbout) -> Boolean): FetchedRepository = when (address.host) {
        RepositoryHost.GitHub -> fromGitHub(address, known)
        RepositoryHost.GitLab -> fromGitLab(address, known) ?: notThere(address)
        RepositoryHost.Forgejo -> fromForgejo(address, known) ?: notThere(address)
        null -> fromUnknown(address, known)
    }

    private fun notThere(address: RepositoryAddress): Nothing = throw BrowserFilesException(
        if (address.inside.isEmpty()) "There is no public repository at $address." else "There is no public repository at $address, or nothing in it is called ${address.inside}.",
    )

    private suspend fun fromGitHub(address: RepositoryAddress, known: suspend (RepositoryAbout) -> Boolean): FetchedRepository {
        for ((ref, inside) in address.refs()) {
            val name = ref.ifEmpty { "HEAD" }.split('/').joinToString("/", transform = ::encoded)
            val answer = ask("https://api.github.com/repos/${pathIn(address)}/git/trees/$name?recursive=1", address.server, MAX_LIST)
            when (answer.status) {
                404, 422 -> continue
                409 -> throw BrowserFilesException("There is nothing in $address yet.")
            }
            check(answer, address.server)
            val tree = answer.json() ?: unreadable(address)
            val about = RepositoryAbout(address.server, address.path, RepositoryHost.GitHub, ref, tree["sha"] as? String ?: unreadable(address))
            if (known(about)) return FetchedRepository(about, null, null, inside)
            val entries = (tree["tree"] as? List<*> ?: unreadable(address)).mapNotNull { it as? Map<*, *> }
            return FetchedRepository(about, filesIn(entries), null, inside, isCut = tree["truncated"] == true)
        }
        notThere(address)
    }

    /** The file at [path] of a repository that [RepositoryAbout.isListed]. */
    suspend fun file(about: RepositoryAbout, path: String): JsAny {
        val url = if (about.host == RepositoryHost.GitHub) {
            "https://raw.githubusercontent.com/" + "${about.path}/${about.commit}/$path".split('/').joinToString("/", transform = ::encoded)
        } else {
            "${gitLabProject(about.server, about.path)}/files/${encoded(path)}/raw?ref=${about.commit}"
        }
        val answer = ask(url, about.server, MAX_FILE)
        if (answer.status == 404) throw BrowserFilesException("it is not on ${about.server} any more", "NotFoundError")
        check(answer, about.server)
        return answer.bytes
    }

    // A link is a file to Git, with the way to its target as the text.
    private fun filesIn(entries: List<Map<*, *>>): List<String> =
        entries.filter { it["type"] == "blob" && it["mode"] != "120000" }.mapNotNull { it["path"] as? String }

    private fun gitLabProject(server: String, path: String) = "https://$server/api/v4/projects/${encoded(path)}/repository"

    private suspend fun fromGitLab(address: RepositoryAddress, known: suspend (RepositoryAbout) -> Boolean): FetchedRepository? {
        val project = gitLabProject(address.server, address.path)
        for ((ref, inside) in address.refs()) {
            val answer = ask("$project/commits/${encoded(ref.ifEmpty { "HEAD" })}", address.server, MAX_LIST)
            if (answer.status == 404) continue
            check(answer, address.server)
            val commit = answer.json()?.get("id") as? String ?: return null
            val about = RepositoryAbout(address.server, address.path, RepositoryHost.GitLab, ref, commit)
            if (known(about)) return FetchedRepository(about, null, null, inside)
            val entries = ArrayList<Map<*, *>>()
            // How many pages there are is not said for large projects, so some are asked for at a time until one is not full.
            for (first in 1..GITLAB_PAGES step GITLAB_AT_ONCE) {
                val pages = coroutineScope {
                    List(GITLAB_AT_ONCE) { async { gitLabPage("$project/tree?ref=$commit&recursive=true&per_page=$GITLAB_PAGE&page=${first + it}", address) } }.awaitAll()
                }
                pages.forEach(entries::addAll)
                if (pages.last().size < GITLAB_PAGE) return FetchedRepository(about, filesIn(entries), null, inside)
            }
            return FetchedRepository(about, filesIn(entries), null, inside, isCut = true)
        }
        return null
    }

    private suspend fun gitLabPage(url: String, address: RepositoryAddress): List<Map<*, *>> {
        val answer = ask(url, address.server, MAX_LIST)
        check(answer, address.server)
        val page = runCatching { Json.parse(textOf(answer.bytes)) }.getOrNull() as? List<*> ?: unreadable(address)
        return page.mapNotNull { it as? Map<*, *> }
    }

    private suspend fun fromForgejo(address: RepositoryAddress, known: suspend (RepositoryAbout) -> Boolean): FetchedRepository? {
        if (address.path.count { it == '/' } != 1) return null
        val project = "https://${address.server}/api/v1/repos/${pathIn(address)}"
        for ((ref, inside) in address.refs()) {
            val answer = ask("$project/git/commits/${encoded(ref.ifEmpty { "HEAD" })}?stat=false&verification=false&files=false", address.server, MAX_LIST)
            if (answer.status == 404 || answer.status == 422) continue
            check(answer, address.server)
            val commit = answer.json()?.get("sha") as? String ?: return null
            val about = RepositoryAbout(address.server, address.path, RepositoryHost.Forgejo, ref, commit)
            return FetchedRepository(about, null, if (known(about)) null else archive("$project/archive/$commit.tar.gz", address), inside)
        }
        return null
    }

    private suspend fun archive(url: String, address: RepositoryAddress): JsAny {
        val answer = ask(url, address.server, MAX_ARCHIVE)
        check(answer, address.server)
        return answer.bytes
    }

    // Each program answers a question meant for the other with "not found", or not at all.
    private suspend fun fromUnknown(address: RepositoryAddress, known: suspend (RepositoryAbout) -> Boolean): FetchedRepository {
        if (address.server == "bitbucket.org") {
            throw BrowserFilesException("Bitbucket does not give a web page all files of a repository, so the editor cannot open one from there here.")
        }
        var silent: NoAnswerException? = null
        for (ask in listOf(::fromGitLab, ::fromForgejo)) {
            try {
                ask(address, known)?.let { return it }
            } catch (failure: NoAnswerException) {
                silent = failure
            }
        }
        throw silent ?: BrowserFilesException("There is no public repository at $address, or neither GitLab nor Forgejo runs there.")
    }

    private fun pathIn(address: RepositoryAddress) = address.path.split('/').joinToString("/", transform = ::encoded)

    private suspend fun ask(url: String, server: String, limit: Int): Answer {
        val answer = try {
            web.get(url, limit).value()!!
        } catch (failure: BrowserFilesException) {
            throw when (failure.name) {
                "TooLarge" -> BrowserFilesException("It is too large to be opened in a page: more than ${limit / 1_000_000} MB.")
                "TypeError" -> NoAnswerException(server)
                else -> failure
            }
        }
        return Answer(statusOf(answer), bytesIn(answer), leftOf(answer), againOf(answer))
    }

    private fun check(answer: Answer, server: String) {
        if (answer.isOk) return
        val used = answer.status == 429 || answer.status == 403 && answer.left == "0"
        throw BrowserFilesException(
            when {
                used && answer.again != null -> "$server answers only so many questions an hour without a login, and they are used up. It goes on at ${clock(answer.again)}."
                used -> "$server answers only so many questions in a while without a login. Try it again in some minutes."
                answer.status == 401 || answer.status == 403 -> "$server does not show this to everyone."
                else -> "$server answered with the error ${answer.status}."
            },
        )
    }

    private fun unreadable(address: RepositoryAddress): Nothing = throw BrowserFilesException("${address.server} gave an answer that the editor does not understand.")

    private companion object {
        const val MAX_LIST = 60_000_000
        const val MAX_FILE = 50_000_000
        const val MAX_ARCHIVE = 60_000_000

        // Twelve thousand files and folders: gitlab.com answers 500 questions a minute.
        const val GITLAB_PAGES = 120
        const val GITLAB_PAGE = 100
        const val GITLAB_AT_ONCE = 6
    }
}

private fun statusOf(answer: JsAny): Int = js("answer.status")

private fun bytesIn(answer: JsAny): JsAny = js("answer.bytes")

private fun leftOf(answer: JsAny): String? = js("answer.left")

private fun againOf(answer: JsAny): String? = js("answer.again")

/** The time of day at [seconds] since 1970, as the user's browser writes it. */
private fun clock(seconds: String): String = js("new Date(seconds * 1000).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })")
