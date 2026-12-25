package dev.kpui.examples.apps

import dev.kpui.SettingsStore
import dev.kpui.examples.apps.chat.AlertWay
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.PhoneAlerts
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How messages reach a closed app on a phone (MESSENGER-ROADMAP C8). */
class PhoneAlertsTest {
    private val ntfy = AlertWay.Through("io.ntfy", "ntfy")
    private val other = AlertWay.Through("org.other", "Other")
    private val said = ArrayList<String>()
    private var installed = listOf(ntfy, other)
    private var allowed = true
    private var connected = false
    private var pushes: String? = null
    private var serverSays: String? = null
    private var words = 0
    private val settings = SettingsStore.inMemory()
    private val phone = object : PhoneAlerts.Phone {
        override fun wakingApps() = installed
        override fun register(app: String, word: String) { said += "register $app $word" }
        override fun unregister(app: String, word: String) { said += "unregister $app $word" }
        override fun stayConnected(on: Boolean) { connected = on }
        override suspend fun mayNotify() = allowed
    }
    private var alerts = made()

    private fun made() = PhoneAlerts(settings, phone, { "word${++words}" }) { address ->
        if (address != pushes) serverSays?.let { throw ChatProblem(it) }
        pushes = address
    }

    private val now get() = alerts.state.value

    // Chooses [way], and has its app answer with [address].
    private fun choose(way: AlertWay.Through, address: String) = runBlocking {
        val choice = launch(start = CoroutineStart.UNDISPATCHED) { alerts.choose(way) }
        alerts.gave("word$words", address)
        choice.join()
    }

    @Test
    fun anotherAppWakesThisOne() = runBlocking {
        assertNull(now.way)
        assertEquals(listOf(ntfy, other, AlertWay.Connection), now.ways)
        alerts.signedIn(true)
        choose(ntfy, "https://push/1")
        assertEquals(ntfy, now.way)
        assertEquals("https://push/1", pushes)
        assertFalse(connected)
        assertTrue(alerts.knows("word1"))
        assertFalse(alerts.knows("word2"), "any app can send a word")
        assertFalse(alerts.knows(null))

        // The next start has it still, and asks again: the address may have changed.
        said.clear()
        alerts = made()
        assertEquals(ntfy, now.way)
        alerts.look()
        assertEquals(listOf("register io.ntfy word1"), said)
        alerts.gave("evil", "https://evil/1")
        assertEquals("https://push/1", pushes)
        alerts.gave("word1", "https://push/2")
        assertEquals("https://push/2", pushes)
    }

    @Test
    fun onlyOneWayAtATime() = runBlocking {
        alerts.signedIn(true)
        choose(ntfy, "https://push/1")
        said.clear()
        choose(other, "https://other/1")
        assertEquals("https://other/1", pushes)
        assertEquals(listOf("register org.other word2", "unregister io.ntfy word1"), said)
        // Which it confirms, and that is no trouble.
        alerts.ended("word1")
        assertNull(now.trouble)

        alerts.choose(AlertWay.Connection)
        assertTrue(connected)
        assertNull(pushes)
        assertFalse(alerts.knows("word2"))
        assertTrue(PhoneAlerts.staysConnected(settings))
        alerts.choose(AlertWay.Off)
        assertFalse(connected)
        assertFalse(PhoneAlerts.staysConnected(settings))
    }

    @Test
    fun whatDoesNotWorkIsNotChosen() = runBlocking {
        alerts.signedIn(true)
        alerts.choose(AlertWay.Connection)

        allowed = false
        assertContains(assertFailsWith<ChatProblem> { alerts.choose(ntfy) }.message, "may not show notifications")
        allowed = true

        val refused = async(start = CoroutineStart.UNDISPATCHED) { assertFailsWith<ChatProblem> { alerts.choose(ntfy) } }
        alerts.refused("word1", PhoneAlerts.Refusal.NeedsUser)
        assertContains(refused.await().message, "ntfy needs you first")

        serverSays = "It takes no messages from chat servers."
        val rejected = async(start = CoroutineStart.UNDISPATCHED) { assertFailsWith<ChatProblem> { alerts.choose(ntfy) } }
        alerts.gave("word2", "https://push/1")
        assertEquals(serverSays, rejected.await().message)

        assertEquals("unregister io.ntfy word2", said.last())
        assertEquals(AlertWay.Connection, now.way)
        assertTrue(connected)
        assertFalse(alerts.knows("word2"))
    }

    @Test
    fun troubleIsSaidAndGoesAgain() = runBlocking {
        alerts.signedIn(true)
        choose(ntfy, "https://push/1")
        alerts.paused("word1")
        assertContains(now.trouble!!, "ntfy has no connection")
        alerts.gave("word1", "https://push/1")
        assertNull(now.trouble)

        // The user removed this app in the other one: the server has nobody to tell.
        alerts.ended("word1")
        assertContains(now.trouble!!, "does not wake this app any more")
        assertNull(pushes)
        // The next look at this app asks for it again, as it is still what the user chose.
        alerts.look()
        alerts.gave("word1", "https://push/3")
        assertNull(now.trouble)
        assertEquals("https://push/3", pushes)

        installed = emptyList()
        alerts.look()
        assertContains(now.trouble!!, "no longer on this phone")
        assertEquals(listOf<AlertWay>(AlertWay.Connection), now.ways)
        // Choosing the same way with trouble tries it once more.
        installed = listOf(ntfy)
        choose(ntfy, "https://push/4")
        assertNull(now.trouble)
        assertEquals("https://push/4", pushes)
    }

    @Test
    fun aNewSessionIsToldAgain() = runBlocking {
        alerts.signedIn(true)
        choose(ntfy, "https://push/1")
        // The server forgets it with the session.
        alerts.signedIn(false)
        pushes = null
        alerts.signedIn(true)
        assertEquals("https://push/1", pushes)

        alerts.choose(AlertWay.Connection)
        assertTrue(connected)
        alerts.signedIn(false)
        assertFalse(connected, "there is nothing to be connected to")
        alerts.signedIn(true)
        assertTrue(connected)
    }

    @Test
    fun aServerThatCannotBeToldIsTrouble() = runBlocking {
        alerts.signedIn(true)
        choose(ntfy, "https://push/1")
        serverSays = "The server can't be reached."
        alerts.gave("word1", "https://push/2")
        assertEquals(serverSays, now.trouble)
        serverSays = null
        alerts.look()
        assertNull(now.trouble)
        assertEquals("https://push/2", pushes)
        // Nobody is woken by what it says any more, so that is none.
        serverSays = "The server can't be reached."
        alerts.choose(AlertWay.Off)
        assertNull(now.trouble)
        assertEquals(AlertWay.Off, now.way)
    }
}
