package dev.kpui.editor.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RepositoryAddressTest {
    private fun read(text: String): String? = RepositoryAddress.parse(text)?.let { "${it.host} $it" + if (it.inside.isEmpty()) "" else " ${it.inside}" }

    @Test
    fun whatAPersonHasAtHand() {
        for (text in listOf(
            "owner/name",
            "github.com/owner/name",
            " https://github.com/owner/name/ ",
            "https://www.github.com/owner/name.git",
            "http://GitHub.com/owner/name?tab=readme#install",
            "git@github.com:owner/name.git",
            "ssh://git@github.com:22/owner/name.git",
            "git://github.com/owner/name",
            "https://user@github.com/owner/name",
            "https://github.com/owner/name/issues/12",
        )) assertEquals("GitHub github.com/owner/name", read(text), text)
    }

    @Test
    fun aPlaceInsideIt() {
        assertEquals("GitHub github.com/o/n feat/x/src/a b.kt", read("https://github.com/o/n/blob/feat/x/src/a%20b.kt#L12"))
        assertEquals("GitHub github.com/o/n main", read("https://github.com/o/n/tree/main/"))
        assertEquals("GitLab gitlab.com/group/sub/n v1/docs", read("https://gitlab.com/group/sub/n/-/tree/v1/docs?ref_type=tags"))
        assertEquals("GitLab gitlab.com/group/n", read("https://gitlab.com/group/n/-/issues/3"))
        assertEquals("Forgejo codeberg.org/o/n main/README.md", read("https://codeberg.org/o/n/src/branch/main/README.md"))
        assertEquals("Forgejo codeberg.org/o/n", read("codeberg.org/o/n/issues"))
    }

    @Test
    fun serversOfTheirOwn() {
        assertEquals("null git.example.org/o/n", read("https://git.example.org/o/n.git"))
        assertEquals("null git.example.org:8443/a/b/c", read("git.example.org:8443/a/b/c"))
        assertEquals("null git.example.org/o/n", read("git@git.example.org:o/n.git"))
        assertEquals("GitLab git.example.org/a/b/c main", read("https://git.example.org/a/b/c/-/tree/main"))
        assertEquals("Forgejo git.example.org/o/n v1", read("https://git.example.org/o/n/src/tag/v1"))
    }

    @Test
    fun noAddress() {
        for (text in listOf("", "kpui", "github.com", "github.com/owner", "https://", "a b.org/o/n", "github.com/../n", "github.com/o/.git")) assertNull(read(text), text)
    }

    @Test
    fun aBranchMayHaveASlash() {
        assertEquals(listOf("" to "a/b"), RepositoryAddress("github.com", "o/n", "HEAD/a/b").refs())
        assertEquals(listOf("" to ""), RepositoryAddress("github.com", "o/n").refs())
        assertEquals(listOf("a" to "b/c", "a/b" to "c", "a/b/c" to ""), RepositoryAddress("github.com", "o/n", "a/b/c").refs())
    }
}
