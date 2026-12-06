package dev.kpui.desktop

import dev.kpui.Element
import dev.kpui.Entity
import dev.kpui.Kpui
import dev.kpui.PermissionAnswer
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.RoleRequest
import dev.kpui.View
import dev.kpui.VirtualClock
import dev.kpui.Window
import dev.kpui.div
import dev.kpui.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Job

private const val CONTACTS = "android.permission.READ_CONTACTS"
private const val SMS = "android.app.role.SMS"

/** Asks for contacts and the SMS role, as the apps of APPS-ROADMAP.md's U1 do. */
private class Asking : Entity() {
    lateinit var window: Window
    var status by state("unknown")
    var smsApp by state(false)
    var job: Job? = null

    fun askContacts() {
        status = "asking"
        job = launch {
            val answer = window.ask(PermissionRequest(listOf(CONTACTS)))
            status = when (answer[CONTACTS]) {
                PermissionState.Granted -> "allowed"
                PermissionState.Denied -> "refused"
                PermissionState.DeniedForGood -> "open settings"
            }
        }
    }

    fun askRole() {
        launch { smsApp = window.ask(RoleRequest(SMS)) }
    }
}

private class AskingView(val model: Asking) : View() {
    override fun render(): Element = div {
        text("Contacts: ${model.status}")
        text(if (model.smsApp) "Default SMS app" else "Not the SMS app")
    }
}

class PlatformRequestTest {
    @AfterTest
    fun reset() {
        Kpui.hostDispatcher = null
    }

    private fun window(model: Asking) =
        HeadlessWindow(240, 120, clock = VirtualClock()) { AskingView(model) }.also { model.window = it.window }

    @Test
    fun withoutAnAnswerOfItsOwnTheWindowAnswersAsTheDesktop() {
        val model = Asking()
        val window = window(model)
        try {
            model.askContacts()
            model.askRole()
            window.advance(0)
            assertTrue(window.shows("Contacts: allowed"))
            assertTrue(window.shows("Not the SMS app"))
            assertEquals(listOf(PermissionRequest(listOf(CONTACTS)).toString(), RoleRequest(SMS).toString()),
                window.requests.map { it.toString() })
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aTestAnswersWhatTheUserWould() {
        val model = Asking()
        val window = window(model)
        window.answerRequests = { request ->
            when (request) {
                is PermissionRequest -> PermissionAnswer(request.permissions.associateWith { PermissionState.DeniedForGood })
                is RoleRequest -> true
                else -> request.fallback
            }
        }
        try {
            model.askContacts()
            model.askRole()
            window.advance(0)
            assertTrue(window.shows("Contacts: open settings"))
            assertTrue(window.shows("Default SMS app"))
        } finally {
            window.dispose()
        }
    }

    @Test
    fun anOpenRequestWaitsForTheTestAndTheNextWaitsForIt() {
        val model = Asking()
        val window = window(model)
        window.answerRequests = null
        try {
            model.askContacts()
            model.askRole()
            window.advance(0)
            assertTrue(window.shows("Contacts: asking"))
            // One question at a time: the role is asked only after the permission is answered.
            val open = window.openRequests.single()
            assertTrue(open is PermissionRequest)
            window.answer(open, PermissionAnswer(mapOf(CONTACTS to PermissionState.Denied)))
            assertTrue(window.shows("Contacts: refused"))
            val role = window.openRequests.single() as RoleRequest
            assertEquals(SMS, role.role)
            window.answer(role, true)
            assertTrue(window.shows("Default SMS app"))
            assertTrue(window.openRequests.isEmpty())
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aCancelledAskDropsItsAnswerAndFreesTheWindow() {
        val model = Asking()
        val window = window(model)
        window.answerRequests = null
        try {
            model.askContacts()
            window.advance(0)
            val first = window.openRequests.single() as PermissionRequest
            model.job!!.cancel()
            window.answer(first, first.fallback)
            assertTrue(window.shows("Contacts: asking"))
            // The cancelled one no longer holds the window: the next question is asked.
            model.askRole()
            window.advance(0)
            assertTrue(window.openRequests.single() is RoleRequest)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun anAnswerTellsWhatWasFound() {
        val answer = PermissionAnswer(mapOf("a" to PermissionState.Granted, "b" to PermissionState.DeniedForGood))
        assertFalse(answer.allGranted)
        assertTrue(answer.anyDeniedForGood)
        assertEquals(PermissionState.Denied, answer["c"])
        assertTrue(PermissionRequest(listOf("a", "b")).fallback.allGranted)
        assertFalse(RoleRequest(SMS).fallback)
    }
}
