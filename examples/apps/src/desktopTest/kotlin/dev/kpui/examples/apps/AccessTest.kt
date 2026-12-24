package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhonePermissions
import dev.kpui.examples.apps.phone.PhoneView
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * U1 of APPS-ROADMAP.md: an app asks for what it needs only from its own button, explains a
 * refusal, sends the user to the settings after a refusal for good, and notices on coming back
 * what changed there. The platform is a made-up one whose answers the test sets, as the user
 * would in the system's dialog.
 */
class AccessTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    /** What the made-up platform answers per permission; changed by the "user" in the test. */
    private val states = HashMap<String, PermissionState>()

    /** What the system's dialog turns a [PermissionState.Denied] into when it is shown. */
    private var userAnswers = PermissionState.Denied

    private var rolesHeld = HashSet<String>()
    private var settingsOpened = 0

    /** What the user does on the app's page in the settings. */
    private var inSettings: () -> Unit = {}

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun answer(request: PlatformRequest<*>): Any? = when (request) {
        is PermissionRequest -> {
            if (request.ask) for (name in request.permissions) {
                if (states[name] != PermissionState.Granted && states[name] != PermissionState.DeniedForGood) states[name] = userAnswers
            }
            PermissionAnswer(request.permissions.associateWith { states[it] ?: PermissionState.Denied })
        }
        is RoleRequest -> {
            if (request.ask && userAnswers == PermissionState.Granted) rolesHeld += request.role
            request.role in rolesHeld
        }
        else -> request.fallback
    }

    /** The phone app at phone width, with an asker that knows a settings page. */
    private fun openPhone(): Pair<HeadlessWindow, PhoneModel> {
        // The asker reaches the window lazily: the window shows the model's view, so it is made last.
        lateinit var window: HeadlessWindow
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {
                settingsOpened++
                inSettings()
            }
        }
        val model = PhoneModel(asker)
        model.tab = PhoneTab.Contacts
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { PhoneView(model) }
        window.answerRequests = ::answer
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.asksShown(): List<PermissionRequest> =
        requests.filterIsInstance<PermissionRequest>().filter { it.ask }

    @Test
    fun theAppExplainsAndAsksNothingByItself() {
        val (window, model) = openPhone()
        assertEquals(Access.Denied, model.access.access)
        assertTrue(window.shows("Your contacts and calls"))
        assertTrue(window.shows("Allow"))
        // Opening and coming back only look.
        model.resume()
        window.advance(0)
        assertEquals(emptyList(), window.asksShown())
    }

    @Test
    fun aRefusalKeepsTheExplanationAndNoError() {
        val (window, model) = openPhone()
        window.clickText("Allow")
        assertEquals(1, window.asksShown().size)
        assertEquals(Access.Denied, model.access.access)
        assertTrue(window.shows("Your contacts and calls"))
        assertTrue(window.shows("Allow"))
        assertFalse(window.shows("Open settings"))
    }

    @Test
    fun allowingShowsTheAppAtOnce() {
        val (window, model) = openPhone()
        userAnswers = PermissionState.Granted
        window.clickText("Allow")
        assertEquals(Access.Granted, model.access.access)
        assertTrue(window.shows("Anna Berg"))
        assertFalse(window.shows("Your contacts and calls"))
    }

    @Test
    fun whileTheDialogIsUpTheButtonWaits() {
        val (window, model) = openPhone()
        window.answerRequests = null
        window.clickText("Allow")
        assertEquals(Access.Asking, model.access.access)
        window.clickText("Allow")
        assertEquals(1, window.openRequests.size)
        val open = window.openRequests.single() as PermissionRequest
        window.answer(open, PermissionAnswer(open.permissions.associateWith { PermissionState.Granted }))
        assertEquals(Access.Granted, model.access.access)
    }

    @Test
    fun grantedInTheSettingsLaterLoadsWithoutARestart() {
        val (window, model) = openPhone()
        window.clickText("Allow")
        assertEquals(Access.Denied, model.access.access)
        // The user leaves, allows both in the system's settings and comes back.
        states[PhonePermissions.ReadContacts] = PermissionState.Granted
        states[PhonePermissions.ReadCallLog] = PermissionState.Granted
        model.resume()
        window.advance(0)
        assertTrue(window.shows("Anna Berg"))
    }

    @Test
    fun comingBackFromTheDialogKeepsARefusalForGood() {
        val (window, model) = openPhone()
        userAnswers = PermissionState.DeniedForGood
        window.clickText("Allow")
        assertEquals(Access.DeniedForGood, model.access.access)
        // Android resumes the activity after the dialog, and a look without asking says only
        // "denied", as on the phone.
        states[PhonePermissions.ReadContacts] = PermissionState.Denied
        states[PhonePermissions.ReadCallLog] = PermissionState.Denied
        model.resume()
        window.advance(0)
        assertTrue(window.shows("Open settings"))
    }

    @Test
    fun refusedForGoodSendsTheUserToTheSettings() {
        states[PhonePermissions.ReadContacts] = PermissionState.DeniedForGood
        val (window, model) = openPhone()
        assertEquals(Access.DeniedForGood, model.access.access)
        assertTrue(window.shows("Open settings"))
        inSettings = {
            states[PhonePermissions.ReadContacts] = PermissionState.Granted
            states[PhonePermissions.ReadCallLog] = PermissionState.Granted
        }
        window.clickText("Open settings")
        assertEquals(1, settingsOpened)
        // No dialog: the system would show none.
        assertEquals(emptyList(), window.asksShown())
        assertTrue(window.shows("Anna Berg"))
    }

    @Test
    fun anAppLosesItsAccessWhileAwayAndExplainsAgain() {
        states[PhonePermissions.ReadContacts] = PermissionState.Granted
        states[PhonePermissions.ReadCallLog] = PermissionState.Granted
        val (window, model) = openPhone()
        assertTrue(window.shows("Anna Berg"))
        states[PhonePermissions.ReadCallLog] = PermissionState.Denied
        model.resume()
        window.advance(0)
        assertTrue(window.shows("Your contacts and calls"))
    }

    @Test
    fun allowedInPartTheAppWorksAndOffersTheRest() {
        lateinit var model: AccessModel
        val window = HeadlessWindow(390, 600, clock = VirtualClock()) {
            object : View() {
                override fun render(): Element = div {
                    col(); size(Fraction(1f))
                    accessGate(model, "Your photos", "To show them.") { text("Photos") }
                }
            }
        }
        host = window
        window.answerRequests = ::answer
        model = AccessModel(Need(listOf("images"), partly = listOf("selected")), window.window.asker())
        states["selected"] = PermissionState.Granted
        model.check()
        window.advance(0)
        assertEquals(Access.Partly, model.access)
        assertTrue(window.shows("Photos"))
        assertTrue(window.shows("You allowed only some of it."))
        userAnswers = PermissionState.Granted
        window.clickText("Allow all")
        assertEquals(Access.Granted, model.access)
        assertFalse(window.shows("You allowed only some of it."))
    }

    @Test
    fun whoAsksHearsHowItEnded() {
        val window = HeadlessWindow(100, 100, clock = VirtualClock()) { object : View() { override fun render(): Element = div {} } }
        host = window
        window.answerRequests = null
        val access = AccessModel(Need(listOf("contacts")), window.window.asker())
        val heard = ArrayList<Access>()
        access.check { heard += it }
        window.advance(0)
        window.answer(window.openRequests.single() as PermissionRequest, PermissionAnswer(mapOf("contacts" to PermissionState.Denied)))
        window.advance(0)
        assertEquals(listOf(Access.Denied), heard)

        access.request { heard += it }
        window.advance(0)
        // While the dialog is up, neither another tap nor a look hears anything.
        access.request { heard += it }
        access.check { heard += it }
        window.advance(1_000)
        assertEquals(1, heard.size)
        window.answer(window.openRequests.single() as PermissionRequest, PermissionAnswer(mapOf("contacts" to PermissionState.Granted)))
        window.advance(0)
        assertEquals(listOf(Access.Denied, Access.Granted), heard)
        assertEquals(Access.Granted, access.access, "and the state says the same")
    }

    @Test
    fun aRoleIsNoticedWhenTheAppComesBack() {
        val window = HeadlessWindow(100, 100, clock = VirtualClock()) { object : View() { override fun render(): Element = div {} } }
        host = window
        window.answerRequests = ::answer
        val role = RoleModel("android.app.role.SMS", window.window.asker())
        role.check()
        window.advance(0)
        assertEquals(false, role.held)
        userAnswers = PermissionState.Granted
        role.request()
        window.advance(0)
        assertEquals(true, role.held)
        // The user picks another SMS app in the settings meanwhile.
        rolesHeld.clear()
        role.check()
        window.advance(0)
        assertEquals(false, role.held)
    }
}
