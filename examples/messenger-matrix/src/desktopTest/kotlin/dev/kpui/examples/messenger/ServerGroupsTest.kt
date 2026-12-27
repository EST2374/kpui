package dev.kpui.examples.messenger

import dev.kpui.PickedFile
import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.Person
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The C9 check, with the Matrix server of [ServerSignInTest]: several users of one group, and how they see each other. */
class ServerGroupsTest {
    private val address = checkNotNull(System.getenv("KPUI_MATRIX_URL")) { "KPUI_MATRIX_URL is not set, see ServerSignInTest" }
    private val open = ArrayList<MatrixChats>()

    @AfterTest
    fun close() = open.forEach { it.close() }

    private suspend fun signedIn(user: String, vault: MemoryVault = MemoryVault()): MatrixChats {
        val chats = MatrixChats(FakeChatBackend().dates, Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault()), vault = vault).also { open += it }
        chats.signIn(ChatServer("probe.test", address, password = true, browser = false), user, TEST_PASSWORD)
        chats.until("the chats") { it.chatsKnown }
        chats.keyed()
        return chats
    }

    /** Users who chose the [names], all signed in. */
    private suspend fun people(vararg names: String): List<MatrixChats> = coroutineScope {
        names.map { name -> name to account(address, name.lowercase()) }.map { (name, user) -> async { signedIn(user).also { it.rename(name) } } }.awaitAll()
    }

    private val MatrixChats.me get() = state.value.me

    private suspend fun MatrixChats.join(id: String) {
        accept(until("the invite") { state -> state.invites.any { it.id == id } }.invites.first { it.id == id })
    }

    private suspend fun MatrixChats.said(id: String, note: String): Chat = chat(id, "“$note”") { it.notes.any { one -> one.text == note } }

    private fun Chat.names(): List<String> = people.map { it.name }

    private fun picture(name: String) = redAndBlue(900, 600).let { PickedFile(name, it.size.toLong(), "image/jpeg") { it } }

    @Test
    fun aGroupChangesAndSaysSo() = runBlocking<Unit> {
        val (anna, ben, cleo) = people("Anna", "Ben", "Cleo")
        val id = anna.newGroup("Hikers", listOf(ben.me, cleo.me))
        val made = anna.chat(id, "whom she asked") { it.asked.size == 2 }
        assertEquals(listOf("Ben", "Cleo"), made.asked.map(Person::name))
        assertEquals(emptyList(), made.people)
        assertEquals(listOf("You made this group", "You asked Ben and Cleo to join"), anna.said(id, "You asked Ben and Cleo to join").notes.map { it.text })
        ben.join(id)
        cleo.join(id)
        assertEquals(listOf("Ben", "Cleo"), anna.chat(id, "both") { it.people.size == 2 && it.asked.isEmpty() }.names())
        val rights = assertNotNull(anna.chat(id, "her rights") { it.rights?.below?.size == 2 }.rights)
        assertTrue(rights.change && rights.add && rights.appoint && rights.above)
        assertEquals(setOf(anna.me.address), rights.admins)
        val his = assertNotNull(ben.chat(id, "his rights") { it.rights?.admins?.isNotEmpty() == true }.rights)
        assertFalse(his.change || his.appoint)
        assertEquals(emptySet(), his.below)
        assertEquals("The server does not allow this.", assertFailsWith<ChatProblem> { ben.renameGroup(id, "Ben's") }.message)
        ben.said(id, "Anna made this group")

        anna.send(id, NewMessage("Where to?"))
        ben.message(id, "Where to?")
        anna.renameGroup(id, "Climbers")
        assertEquals("Climbers", anna.state.value.chats.single().name, "at once")
        assertEquals("Climbers", ben.said(id, "Anna called the group “Climbers”").name)
        anna.setGroupPicture(id, picture("peak.jpg"))
        val shown = assertNotNull(ben.said(id, "Anna changed the group's picture").picture)
        assertEquals(anna.state.value.chats.single().picture, shown)
        assertNotNull(ben.face(shown, 96))
        anna.setGroupPicture(id, null)
        assertNull(ben.said(id, "Anna took the group's picture away").picture)

        // Whoever is appointed can do the same, and the one who appointed them is still above.
        anna.setAdmin(id, ben.me, true)
        val now = assertNotNull(ben.said(id, "Anna made you an admin").rights)
        assertTrue(now.change && now.appoint)
        assertFalse(now.above)
        assertEquals(setOf(anna.me.address, ben.me.address), now.admins)
        ben.renameGroup(id, "Climbing club")
        cleo.said(id, "Ben called the group “Climbing club”")
        anna.setAdmin(id, ben.me, false)
        assertFalse(ben.said(id, "You are no longer an admin").rights!!.change)

        anna.removePerson(id, cleo.me)
        assertEquals(listOf("Ben"), anna.state.value.chats.single().names())
        cleo.until("no group") { it.chats.isEmpty() }
        ben.said(id, "Anna removed Cleo")
        ben.leave(id)
        assertEquals(emptyList(), anna.said(id, "Ben left").people)
    }

    @Test
    fun aModeratorKeepsOrderAndWhoeverIsRemovedForGoodStaysOut() = runBlocking<Unit> {
        val (anna, ben, cleo) = people("Anna", "Ben", "Cleo")
        val id = anna.newGroup("Hikers", listOf(ben.me, cleo.me))
        ben.join(id)
        cleo.join(id)
        val hers = assertNotNull(anna.chat(id, "her rights") { it.rights?.keepsOut?.size == 2 }.rights)
        assertEquals(emptySet(), hers.moderators)
        assertEquals(emptySet(), assertNotNull(ben.chat(id, "his rights") { it.rights?.admins?.isNotEmpty() == true }.rights).keepsOut)

        anna.setModerator(id, ben.me, true)
        assertEquals(setOf(ben.me.address), anna.state.value.chats.single().rights!!.moderators, "at once")
        val his = assertNotNull(ben.said(id, "Anna made you a moderator").rights)
        assertEquals(setOf(ben.me.address), his.moderators)
        assertEquals(setOf(anna.me.address), his.admins)
        assertFalse(his.appoint)
        assertEquals(setOf(cleo.me.address), his.below, "not the admin")
        assertEquals(setOf(cleo.me.address), his.keepsOut)
        assertEquals(setOf(ben.me.address), cleo.said(id, "Anna made Ben a moderator").rights!!.moderators)

        ben.keepOut(id, cleo.me)
        assertEquals(listOf("Cleo"), ben.state.value.chats.single().keptOut.map(Person::name))
        assertEquals(emptyList(), ben.state.value.chats.single().people.filter { it.address == cleo.me.address })
        cleo.until("no group") { it.chats.isEmpty() }
        anna.said(id, "Ben removed Cleo for good")
        val out = anna.chat(id, "who is out") { it.keptOut.size == 1 && cleo.me.address in it.rights!!.keepsOut }
        assertEquals(listOf("Ben"), out.names())
        assertEquals("The server does not allow this.", assertFailsWith<ChatProblem> { anna.addPeople(id, listOf(cleo.me)) }.message)

        anna.letIn(id, cleo.me)
        assertEquals(emptyList(), anna.state.value.chats.single().keptOut)
        ben.said(id, "Anna allowed Cleo back")
        anna.addPeople(id, listOf(cleo.me))
        cleo.join(id)
        assertEquals(listOf("Ben", "Cleo"), anna.chat(id, "both again") { it.people.size == 2 }.names())
        anna.setModerator(id, ben.me, false)
        val plain = assertNotNull(ben.said(id, "You are no longer a moderator").rights)
        assertEquals(emptySet(), plain.moderators)
        assertEquals(emptySet(), plain.keepsOut)
    }

    @Test
    fun whoeverHasTheLinkOfAnOpenGroupComesIn() = runBlocking<Unit> {
        val (anna, ben, dora) = people("Anna", "Ben", "Dora")
        val id = anna.newGroup("Hikers", listOf(ben.me))
        ben.join(id)
        val closed = anna.chat(id, "her rights") { it.rights?.opens == true }
        assertNull(closed.link)
        assertFalse(ben.chat(id, "his rights") { it.rights?.admins?.isNotEmpty() == true }.rights!!.opens)
        val made = "https://matrix.to/#/$id?via=probe.test"
        assertTrue(dora.isGroupLink(made))
        assertEquals("This group takes only whom it asks. Ask somebody who is in it.", assertFailsWith<ChatProblem> { dora.join(made) }.message)

        anna.setOpen(id, true)
        assertEquals(made, anna.state.value.chats.single().link, "at once")
        assertEquals(made, ben.said(id, "Anna turned on joining by link").link, "for him to pass on")
        anna.send(id, NewMessage("Before she came"))
        ben.message(id, "Before she came")
        assertEquals(id, dora.join(made))
        val hers = dora.said(id, "You joined")
        assertEquals("Hikers", hers.name)
        assertEquals(listOf("Anna", "Ben", "Dora"), (anna.chat(id, "three") { it.people.size == 2 }.names() + "Anna").sorted())
        ben.said(id, "Dora joined")
        anna.send(id, NewMessage("Welcome"))
        assertEquals("Welcome", dora.message(id, "Welcome").text)
        assertTrue(dora.state.value.chats.single().messages.none { it.text == "Before she came" }, "what was written before is not hers")
        assertEquals(id, dora.join(made), "again is no harm")

        anna.setOpen(id, false)
        assertNull(dora.said(id, "Anna turned off joining by link").link)
        val (eli) = people("Eli")
        assertFailsWith<ChatProblem> { eli.join(made) }
        assertEquals("There is no group behind this link.", assertFailsWith<ChatProblem> { eli.join("https://example.org/") }.message)
    }

    @Test
    fun whoeverHasTheLinkOfAGroupThatAsksFirstWaitsToBeLetIn() = runBlocking<Unit> {
        val (anna, ben, dora, eli) = people("Anna", "Ben", "Dora", "Eli")
        val id = anna.newGroup("Hikers", listOf(ben.me))
        ben.join(id)
        anna.chat(id, "her rights") { it.rights?.opens == true }
        anna.setOpen(id, open = true, asksFirst = true)
        val opened = anna.state.value.chats.single()
        assertTrue(opened.asksFirst, "at once")
        val link = assertNotNull(opened.link)
        assertEquals(link, ben.said(id, "Anna turned on asking to join by link").link, "for him to pass on")

        assertNull(dora.join(link))
        val request = dora.state.value.requests.single()
        assertEquals("Hikers", request.group)
        assertEquals(emptyList(), dora.state.value.chats)
        assertNull(dora.join(link), "again is no harm")
        assertEquals(listOf(request), dora.state.value.requests)
        assertNull(eli.join(link))

        val asks = ben.chat(id, "both who ask") { it.knocking.size == 2 }
        assertEquals(listOf("Dora", "Eli"), asks.knocking.map(Person::name))
        assertEquals(listOf("Anna"), asks.names())
        assertTrue(asks.rights!!.add, "he may let them in")
        assertEquals(emptySet(), asks.rights!!.below, "and not send them away")
        assertEquals(2, anna.chat(id, "both who ask") { it.knocking.size == 2 }.rights!!.below.count { it != ben.me.address })

        // Whoever asked needs no second yes, and nothing of what was written before.
        anna.send(id, NewMessage("Before she came"))
        ben.message(id, "Before she came")
        ben.addPeople(id, listOf(dora.me))
        val hers = dora.said(id, "You joined")
        assertEquals("Hikers", hers.name)
        dora.until("no request") { it.requests.isEmpty() && it.invites.isEmpty() }
        anna.said(id, "Ben let Dora in")
        anna.chat(id, "her") { chat -> chat.people.any { it.name == "Dora" } }
        ben.chat(id, "her") { chat -> chat.people.any { it.name == "Dora" } }
        ben.send(id, NewMessage("Welcome"))
        dora.message(id, "Welcome")
        assertTrue(dora.state.value.chats.single().messages.none { it.text == "Before she came" })

        anna.removePerson(id, eli.me)
        assertEquals(emptyList(), anna.state.value.chats.single().knocking)
        eli.until("no request") { it.requests.isEmpty() }
        ben.said(id, "Anna did not let Eli in")

        // They may ask again, and take it back. Somebody who asks them in after that waits for a yes.
        assertNull(eli.join(link))
        ben.chat(id, "him again") { it.knocking.size == 1 }
        eli.takeBack(eli.state.value.requests.single())
        assertEquals(emptyList(), eli.state.value.requests)
        assertEquals(emptyList(), ben.said(id, "Eli stopped asking to be let in").knocking)
        ben.addPeople(id, listOf(eli.me))
        assertEquals("Hikers", eli.until("the invite") { it.invites.isNotEmpty() }.invites.single().group)
        assertEquals(emptyList(), eli.state.value.chats)

        // With the door open again nobody asks, and closed nobody can.
        anna.setOpen(id, true)
        assertFalse(anna.state.value.chats.single().asksFirst)
        val (finn) = people("Finn")
        assertEquals(id, finn.join(link))
        anna.setOpen(id, false)
        val (gina) = people("Gina")
        assertEquals("This group takes only whom it asks. Ask somebody who is in it.", assertFailsWith<ChatProblem> { gina.join(link) }.message)
        assertEquals(emptyList(), gina.state.value.requests)
    }

    @Test
    fun aGroupHasItsPictureFromTheStart() = runBlocking<Unit> {
        val (anna, ben) = people("Anna", "Ben")
        val id = anna.newGroup("Hikers", listOf(ben.me), picture("peak.jpg"))
        val shown = assertNotNull(anna.chat(id, "the picture") { it.picture != null }.picture)
        assertEquals(listOf("You made this group", "You asked Ben to join"), anna.said(id, "You asked Ben to join").notes.map { it.text })
        ben.join(id)
        assertEquals(shown, ben.chat(id, "the picture") { it.picture != null }.picture)
        assertNotNull(ben.face(shown, 96))
        assertFailsWith<ChatProblem> { anna.newGroup("Swimmers", listOf(ben.me), PickedFile("notes.txt", 1, "text/plain") { byteArrayOf(1) }) }
        assertEquals(listOf(id), anna.state.value.chats.map { it.id }, "no group is left without its picture")
    }

    @Test
    fun whoeverComesLaterSeesOnlyWhatIsWrittenFromThenOn() = runBlocking<Unit> {
        val (anna, ben, dora) = people("Anna", "Ben", "Dora")
        val id = anna.newGroup("Hikers", listOf(ben.me))
        ben.join(id)
        for (n in 1..5) anna.send(id, NewMessage("Before $n"))
        ben.message(id, "Before 5")
        ben.addAndMeet(dora, id)
        anna.send(id, NewMessage("Welcome"))
        dora.message(id, "Welcome")
        var rounds = 0
        while (dora.state.value.chats.single().older && rounds++ < 5) dora.loadOlder(id)
        val hers = dora.chat(id, "an end of the older ones") { !it.older }
        assertEquals(listOf("Soon there are more of us", "Welcome"), hers.messages.map { it.text }, "nothing that can't be read, and no word of it")
        assertEquals("You joined", hers.notes.last().text)
        assertEquals("Hikers", hers.name)
        assertEquals(listOf("Anna", "Ben"), hers.names())
        dora.send(id, NewMessage("Thanks"))
        assertEquals("Dora", ben.message(id, "Thanks").sender?.name)

        // Asked and taken back: nobody is left waiting.
        val (eli) = people("Eli")
        anna.addPeople(id, listOf(eli.me))
        val invited = eli.until("the invite") { it.invites.isNotEmpty() }.invites.single()
        assertEquals("Hikers", invited.group)
        anna.removePerson(id, eli.me)
        assertEquals(emptyList(), anna.state.value.chats.single().asked)
        eli.until("no invite") { it.invites.isEmpty() }
        ben.said(id, "Anna took back the invite for Eli")
    }

    private suspend fun MatrixChats.addAndMeet(one: MatrixChats, id: String) {
        addPeople(id, listOf(one.me))
        assertEquals(listOf(one.me.name), state.value.chats.single { it.id == id }.asked.map(Person::name))
        // They can read this already: they have been asked.
        send(id, NewMessage("Soon there are more of us"))
        message(id, "Soon there are more of us")
        one.join(id)
        one.said(id, "You joined")
        said(id, "You asked ${one.me.name} to join")
        chat(id, "${one.me.name} here") { chat -> chat.people.any { it.address == one.me.address } && chat.asked.isEmpty() }
    }

    @Test
    fun aPictureOfOnesOwnIsSeenByTheOthers() = runBlocking<Unit> {
        val vault = MemoryVault()
        val name = account(address, "anna")
        val anna = signedIn(name, vault)
        val (ben) = people("Ben")
        val id = anna.meet(ben)
        assertNull(anna.me.picture)
        anna.setPicture(picture("me.jpg"))
        val mine = assertNotNull(anna.me.picture)
        val seen = ben.chat(id, "her picture") { it.picture != null }
        assertEquals(mine, seen.picture)
        assertEquals(mine, seen.people.single().picture)
        val small = assertNotNull(ben.face(mine, 96))
        assertTrue(small.width in 90..300, "${small.width}")
        assertEquals(mine, ben.findPeople(name).single { it.address == anna.me.address }.picture)
        // Another device of hers knows it, and one that starts again before the server answered.
        assertEquals(mine, signedIn(name).until("the picture") { it.me.picture != null }.me.picture)
        assertEquals(mine, MatrixSession.read(vault.read(MatrixChats.SESSION)!!)!!.picture)

        anna.setPicture(null)
        assertNull(anna.me.picture)
        ben.chat(id, "no picture") { it.picture == null }
        assertEquals("me.txt can't be shown here. Choose another picture.", assertFailsWith<ChatProblem> { anna.setPicture(PickedFile("me.txt", null) { "no".encodeToByteArray() }) }.message)
    }
}
