package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.createTrixnityDefaultModuleFactories
import de.connect2x.trixnity.client.notification.createNotificationModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** `PageClientTest` of `examples/messenger-matrix`, where it counts: the page finds the part by what it is. */
class PageClientWebTest {
    @Test
    fun aPagesClientLacksOnlyThePartThatWorksOutNotifications() {
        val all = createTrixnityDefaultModuleFactories()
        val rest = withoutNotifications(all)
        assertEquals(all.size - 1, rest.size)
        assertFalse(rest.any { it == ::createNotificationModule })
    }
}
