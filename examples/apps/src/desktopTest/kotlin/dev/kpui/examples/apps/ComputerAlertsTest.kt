package dev.kpui.examples.apps

import dev.kpui.SettingsStore
import dev.kpui.examples.apps.chat.AlertWay
import dev.kpui.examples.apps.chat.ComputerAlerts
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whether the chat goes on without its window on a computer (MESSENGER-ROADMAP C8). */
class ComputerAlertsTest {
    @Test
    fun theProgramGoesOnOnlyWhenTheUserSaysSo() = runBlocking {
        val settings = SettingsStore.inMemory()
        val alerts = ComputerAlerts(settings)
        assertNull(alerts.state.value.way)
        assertEquals(listOf<AlertWay>(AlertWay.Connection), alerts.state.value.ways)
        assertFalse(alerts.stays, "nobody was asked yet")
        alerts.choose(AlertWay.Connection)
        assertTrue(alerts.stays)
        assertTrue(ComputerAlerts(settings).stays, "at the next start too")
        alerts.choose(AlertWay.Off)
        assertFalse(alerts.stays)
        assertEquals(AlertWay.Off, ComputerAlerts(settings).state.value.way)
    }
}
