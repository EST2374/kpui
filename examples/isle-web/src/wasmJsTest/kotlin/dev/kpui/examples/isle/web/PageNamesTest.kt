package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.phone.SampleCalls
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Who is renamed, added or deleted in the page's contacts is so in its messages and calls. */
class PageNamesTest {
    private val contacts = SampleContacts()

    private suspend fun rename(name: String, to: String) {
        val id = contacts.contacts().first { it.name == name }.id
        contacts.save(contacts.draft(id)!!.copy(name = to))
    }

    @Test
    fun messagesNamePeopleAsTheContactsDo() = runTest {
        val messages = NamedMessages(SampleMessages(), contacts)
        assertEquals(SampleMessages().conversations().map { it.title }, messages.conversations().map { it.title })
        var told = 0
        val watching = messages.observe { told++ }

        rename("Mia Schneider", "Mia Lang")
        contacts.delete(contacts.contacts().first { it.name == "Luca Romano" }.id)
        assertEquals(2, told)
        val group = messages.conversations().first { it.group }
        assertEquals("+49 89 12345, Mia Lang, +39 347 1234567", group.title)
        assertEquals(group, messages.conversation(group.id))
        assertEquals(setOf(null, "Mia Lang", "+39 347 1234567"), messages.messages(group.id).map { it.from?.shown }.toSet())
        assertEquals("Mia Lang", messages.conversationWith("0160 5550123").title)

        // What is written still goes to the store, which tells of it; nobody is told after the end.
        messages.send(group.id, "", "Ciao")
        assertTrue(messages.messages(group.id).last().text == "Ciao" && told == 3, "$told")
        watching.cancel()
        rename("Mia Lang", "Mia")
        messages.send(group.id, "", "Ciao")
        assertEquals(3, told)
    }

    @Test
    fun callsNamePeopleAsTheContactsDo() = runTest {
        val calls = NamedCalls(SampleCalls(), contacts)
        assertEquals(SampleCalls().calls(), calls.calls())
        rename("Anna Berg", "Anna Berger")
        assertEquals(listOf("Anna Berger", "Anna Berger", "Jonas Anders", null), calls.calls().take(4).map { it.name })
    }
}
