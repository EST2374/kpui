package dev.kpui.examples.messenger

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GroupLinkTest {
    private fun link(room: String, vararg via: String) = GroupLink(room, via.toSet())

    @Test
    fun aLinkIsReadAsTheAppsWriteIt() {
        val written = GroupLink.to("!abc:example.org", "example.org")
        assertEquals("https://matrix.to/#/!abc:example.org?via=example.org", written)
        assertEquals(link("!abc:example.org", "example.org"), GroupLink.parse(written))
        assertEquals(link("!abc:example.org", "example.org"), GroupLink.parse("  $written\n"), "as it is pasted")
        // A browser's address bar, a link to one message, a name, the newer form, and a bare address.
        assertEquals(link("!abc:example.org", "a.org", "b.org:8448"), GroupLink.parse("https://matrix.to/#/%21abc%3Aexample.org?via=a.org&via=b.org%3A8448"))
        assertEquals(link("!abc:example.org", "a.org"), GroupLink.parse("https://matrix.to/#/!abc:example.org/\$event:example.org?via=a.org"))
        assertEquals(link("#hikers:example.org"), GroupLink.parse("https://matrix.to/#/#hikers:example.org"))
        assertEquals(link("#hikers:example.org"), GroupLink.parse("https://matrix.to/#/%23hikers:example.org"))
        assertEquals(link("!abc:example.org", "example.org"), GroupLink.parse("matrix:roomid/abc:example.org?action=join&via=example.org"))
        assertEquals(link("#hikers:example.org"), GroupLink.parse("matrix:r/hikers:example.org"))
        assertEquals(link("!abc:example.org"), GroupLink.parse("!abc:example.org"))
        assertEquals(link("!31hneApxJ_1o-63DmFrpeqnkFfWppnzWso1JvH3ogLM", "example.org"), GroupLink.parse("https://matrix.to/#/!31hneApxJ_1o-63DmFrpeqnkFfWppnzWso1JvH3ogLM?via=example.org"), "the newest rooms name no server")
        assertEquals(true, GroupLink.parse("#hikers:example.org")!!.named)
        assertEquals(false, GroupLink.parse(written)!!.named)
    }

    @Test
    fun whatIsNoLinkToAGroupIsNotFollowed() {
        for (text in listOf(
            "", "hikers", "https://example.org/#/!abc:example.org", "https://matrix.to/#/@anna:example.org", "https://matrix.to/#/", "https://matrix.to/#/!",
            "matrix:u/anna:example.org", "#hikers", "!abc def:example.org", "https://matrix.to/#/%2", "https://matrix.to/#/%ZZabc:example.org", "https://matrix.to/#/%FFabc:example.org",
            "https://matrix.to/#/!" + "a".repeat(300) + ":example.org",
        )) assertNull(GroupLink.parse(text), text)
    }

    @Test
    fun onlyServersAreAskedForTheWay() {
        val read = GroupLink.parse("https://matrix.to/#/!abc:example.org?via=a.org&via=http://evil/&via=b.org&x=1&via=[::1]:8448&via=c.org&via=&via=a b")
        assertEquals(link("!abc:example.org", "a.org", "b.org", "[::1]:8448"), read, "three at most, and nothing that is no server's name")
    }
}
