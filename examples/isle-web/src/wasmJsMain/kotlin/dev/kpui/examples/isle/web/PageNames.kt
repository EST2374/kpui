// The names of the page's contacts in its made-up messages and calls, as a phone has them.
package dev.kpui.examples.isle.web

import dev.kpui.Subscription
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.messages.Conversation
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.Person
import dev.kpui.examples.apps.phone.CallEntry
import dev.kpui.examples.apps.phone.CallSource

/** The messages of [store] with everybody named as in [contacts], and by their number who is not among them. */
internal class NamedMessages(private val store: MessageStore, private val contacts: ContactSource) : MessageStore by store {
    override suspend fun conversations(): List<Conversation> {
        val known = contacts.contacts()
        return store.conversations().map { known.name(it) }
    }

    override suspend fun conversation(id: Long): Conversation? = store.conversation(id)?.let { contacts.contacts().name(it) }

    override suspend fun conversationWith(address: String): Conversation = contacts.contacts().name(store.conversationWith(address))

    override suspend fun messages(id: Long): List<Message> {
        val known = contacts.contacts()
        return store.messages(id).map { message -> message.copy(from = message.from?.let { known.name(it) }) }
    }

    override fun observe(onChange: () -> Unit): Subscription = both(store.observe(onChange), contacts.observe(onChange))

    private fun List<Contact>.name(conversation: Conversation) = conversation.copy(people = conversation.people.map { name(it) })

    private fun List<Contact>.name(person: Person) = person.copy(name = nameOf(person.number))
}

/** The calls of [source] with everybody named as in [contacts]. */
internal class NamedCalls(private val source: CallSource, private val contacts: ContactSource) : CallSource {
    override suspend fun calls(): List<CallEntry> {
        val known = contacts.contacts()
        return source.calls().map { it.copy(name = known.nameOf(it.number)) }
    }

    override fun observe(onChange: () -> Unit): Subscription = both(source.observe(onChange), contacts.observe(onChange))
}

private fun List<Contact>.nameOf(number: String): String? =
    firstOrNull { contact -> contact.numbers.any { PhoneNumbers.sameAnywhere(it.number, number) } }?.name

private fun both(one: Subscription, other: Subscription) = Subscription {
    one.cancel()
    other.cancel()
}
