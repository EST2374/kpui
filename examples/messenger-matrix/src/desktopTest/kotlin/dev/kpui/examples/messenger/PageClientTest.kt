package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.createTrixnityDefaultModuleFactories
import de.connect2x.trixnity.client.notification.createNotificationModule
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** What a page's client is made of; `examples/messenger-web` plays it in a browser. */
class PageClientTest {
    @Test
    fun aPagesClientLacksOnlyThePartThatWorksOutNotifications() {
        val all = createTrixnityDefaultModuleFactories()
        val rest = withoutNotifications(all)
        assertEquals(all.size - 1, rest.size)
        assertFalse(rest.any { it == ::createNotificationModule })
        assertEquals(all.filter { it in rest }, rest, "the others keep their order: a later one may replace what an earlier one gives")
    }

    @Test
    fun aTrixnityWithoutThatPartIsNotTakenForOneWithIt() {
        val rest = withoutNotifications(createTrixnityDefaultModuleFactories())
        assertFailsWith<IllegalStateException> { withoutNotifications(rest) }
    }

    @Test
    fun aClientThatEndsByItselfIsAFailure() = runBlocking<Unit> {
        val life = Job()
        launch { life.cancel() }
        assertFailsWith<ClientEnded> { failWhenOver(life) }
    }
}
