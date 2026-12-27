package dev.kpui.editor.web

/** The programs that keep repositories on a server, each with its own way of telling a page what is in one. */
internal enum class RepositoryHost { GitHub, GitLab, Forgejo }

/**
 * Where a repository is, read from what a person has at hand: the address of its page or of a
 * file in it, what `git clone` takes, or `owner/name` for one on GitHub.
 *
 * [inside] is what the address says after the repository: a branch, a tag or a commit, and the way
 * to a file or folder there. Both are one string, since a branch may have a `/` in its name and only
 * the server knows where it ends ([refs]).
 */
internal class RepositoryAddress(
    /** The server, as `gitlab.com`, with a port where the address has one. */
    val server: String,
    /** The owner and the name; on GitLab there may be groups between them. */
    val path: String,
    val inside: String = "",
    /** What runs on the server, or null where neither its name nor the address tells. */
    val host: RepositoryHost? = hostOf(server),
) {
    /** The repository's name alone. */
    val name: String get() = path.substringAfterLast('/')

    /** The ways to read [inside]: each a branch (tag, commit) and the path in it, the shortest branch first. Empty means the newest state. */
    fun refs(): List<Pair<String, String>> {
        if (inside.isEmpty()) return listOf("" to "")
        val parts = inside.split('/')
        // Git's own name for the newest state.
        if (parts[0] == "HEAD") return listOf("" to parts.drop(1).joinToString("/"))
        return (1..minOf(parts.size, MAX_REF_PARTS)).map { parts.take(it).joinToString("/") to parts.drop(it).joinToString("/") }
    }

    override fun toString(): String = "$server/$path"

    companion object {
        private const val MAX_REF_PARTS = 4

        private val SCHEME = Regex("^(https?|ssh|git)://", RegexOption.IGNORE_CASE)
        private val FOR_SSH = Regex("^[\\w.-]+@([\\w.-]+):(?=[^/])")
        private val SERVER = Regex("^[\\p{L}\\d]([\\p{L}\\d.-]*[\\p{L}\\d])?(:\\d+)?$")
        private val IN_FORGEJO = setOf("branch", "tag", "commit")
        private val IN_GITHUB = setOf("tree", "blob", "blame", "raw", "commits", "edit")

        private fun hostOf(server: String): RepositoryHost? = when (server) {
            "github.com" -> RepositoryHost.GitHub
            "gitlab.com" -> RepositoryHost.GitLab
            "codeberg.org" -> RepositoryHost.Forgejo
            else -> null
        }

        /** Reads [text], or returns null where it is no address of a repository. */
        fun parse(text: String): RepositoryAddress? {
            var rest = text.trim().substringBefore('#').substringBefore('?')
            val scheme = SCHEME.find(rest)?.value?.lowercase()
            when {
                scheme != null -> rest = rest.drop(scheme.length)
                FOR_SSH.containsMatchIn(rest) -> rest = FOR_SSH.replace(rest, "$1/")
                // Nobody on GitHub has a dot in the name, and every server has one.
                '.' !in rest.substringBefore('/') -> rest = "github.com/$rest"
            }
            var server = rest.substringBefore('/').substringAfterLast('@').lowercase().removePrefix("www.")
            // The port for ssh is not the one of the pages.
            if (scheme == "ssh://" || scheme == "git://") server = server.substringBefore(':')
            if (!SERVER.matches(server)) return null
            val parts = rest.substringAfter('/', "").split('/').filter { it.isNotEmpty() }.map(::decoded)
            if (parts.size < 2 || parts.any { it == "." || it == ".." }) return null

            val dash = parts.indexOf("-")
            val inGitLab = dash >= 2
            val inForgejo = parts.size > 4 && parts[2] == "src" && parts[3] in IN_FORGEJO
            val host = hostOf(server) ?: if (inGitLab) RepositoryHost.GitLab else if (inForgejo) RepositoryHost.Forgejo else null
            val (path, inside) = when (host) {
                RepositoryHost.GitHub -> parts.take(2) to if (parts.getOrNull(2) in IN_GITHUB) parts.drop(3) else emptyList()
                RepositoryHost.Forgejo -> parts.take(2) to if (inForgejo) parts.drop(4) else emptyList()
                RepositoryHost.GitLab -> if (inGitLab) parts.take(dash) to if (parts.getOrNull(dash + 1) in IN_GITHUB) parts.drop(dash + 2) else emptyList() else parts to emptyList()
                null -> parts to emptyList()
            }
            val whole = path.joinToString("/").removeSuffix(".git")
            if (whole.endsWith('/')) return null
            return RepositoryAddress(server, whole, inside.joinToString("/"), host)
        }
    }
}

/** The part of an address without its `%20`; as it is where that makes no text. */
private fun decoded(part: String): String = js("(() => { try { return decodeURIComponent(part); } catch (e) { return part; } })()")

/** [part] as one part of an address, with a `/` in it written out. */
internal fun encoded(part: String): String = js("encodeURIComponent(part)")
