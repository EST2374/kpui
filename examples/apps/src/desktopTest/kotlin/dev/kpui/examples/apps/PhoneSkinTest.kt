package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.phone.AudioRoute
import dev.kpui.examples.apps.phone.AudioRouteKind
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallParty
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.CallView
import dev.kpui.examples.apps.phone.PhoneContract
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.SampleCallControl
import dev.kpui.examples.apps.phone.callThemes
import dev.kpui.examples.apps.phone.phoneManifests
import dev.kpui.examples.apps.phone.phoneSkins
import dev.kpui.examples.apps.phone.phoneThemes
import dev.kpui.skin.*
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The phone in its skins (docs/SKINS.md): the dial pad and a call do the same in each. */
class PhoneSkinTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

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

    private val validator = SkinValidator(PhoneContract)
    private val asker = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    private fun SkinHost.choose(name: String) = choose(skins.first { it.name == name })

    private fun open(width: Int = 390, height: Int = 800, view: () -> View): HeadlessWindow {
        host?.dispose()
        return HeadlessWindow(width, height, clock = VirtualClock(), root = view).also { host = it; it.renderFrame() }
    }

    private fun HeadlessWindow.labels() = semantics().nodes.mapNotNull { it.label }

    private fun HeadlessWindow.largeEnough(slots: List<ActionSlot>, skin: ResolvedSkin) {
        for (slot in slots) {
            val box = boundsOf(slot.id)
            assertTrue(box.width >= SkinValidator.TOUCH && box.height >= SkinValidator.TOUCH, "${skin.name}: $slot $box")
            assertTrue(slot.label in labels(), "${skin.name}: ${slot.label} in ${labels()}")
        }
    }

    @Test
    fun theSkinsThatComeWithTheAppAndItsOwnLookAreClean() {
        assertEquals("", validator.check(PhoneContract.defaultSkin).issues.joinToString("\n"))
        for (text in phoneManifests) assertEquals("", validator.check(text).issues.joinToString("\n"))
        assertEquals(listOf("kpui", "Paper", "Handset", "Board"), phoneSkins().skins.map { it.name })
        // The call page's own colours are none of the themes the validator knows.
        val call = PhoneContract.defaultSkin.wear(callThemes().dark)
        for (role in listOf("name", "about", "hint", "caption", "party", "typed", "tone", "quiet")) {
            assertTrue(contrast(call.look(role).text, call.theme.palette.window) >= SMALL_TEXT, role)
        }
        val toggle = call.look("toggle")
        assertTrue(contrast(toggle.text, toggle.fill!!) >= SMALL_TEXT && contrast(toggle.textOn!!, toggle.fillOn!!) >= SMALL_TEXT)
    }

    @Test
    fun theDocumentNamesAllThereIsToUse() {
        val document = java.io.File("../../docs/SKINS.md").readText()
        for (name in PhoneContract.roles + PhoneContract.screens.map { it.id }) assertTrue("`$name`" in document, "the document says nothing of $name")
        for (slot in PhoneContract.slots) {
            val name = slot.id.replace(Regex("(dial\\.key|call\\.tone)\\.\\d"), "$1.0")
            assertTrue("`$name`" in document, "the document says nothing of $slot")
        }
    }

    @Test
    fun everySkinDialsTheSameOnTheSmallestPhone() {
        val skins = phoneSkins()
        for (skin in skins.skins) for ((width, height) in listOf(360 to 640 - 72, 640 to 360 - 24)) {
            skins.choose(skin)
            val model = PhoneModel(asker)
            val window = open(width, height) { PhoneView(model, phoneThemes(ThemeMode.Light), skins = skins) }
            model.resume()
            for (key in PhoneContract.keys) window.click(key.slot.id)
            assertEquals("123456789*0#", model.dial.typed, skin.name)
            window.largeEnough(PhoneContract.keys.map { it.slot } + PhoneContract.call + PhoneContract.backspace, skin)
            window.click("dial.backspace")
            assertEquals("123456789*0", model.dial.typed, skin.name)
            model.release()
        }
    }

    /** Everything a call can do, in every skin, on the smallest phone both ways. */
    @Test
    fun everySkinHasAllOfACall() {
        val skins = phoneSkins()
        for (skin in skins.skins) for ((width, height) in listOf(360 to 640 - 72, 640 to 360 - 24, 390 to 800)) {
            skins.choose(skin)
            val name = "${skin.name} $width"
            val model = CallModel(SampleDates())
            val control = SampleCallControl()
            val window = open(width, height) { CallView(model, skins = skins) }
            model.show(control, "0650 1234567", "Anna Berg", CallPhase.Ringing)
            window.settle()
            window.largeEnough(listOf(PhoneContract.accept, PhoneContract.decline), skin)
            // Far enough from each other, wherever they are.
            val (accept, decline) = window.boundsOf("call.accept") to window.boundsOf("call.decline")
            assertTrue(maxOf(accept.x - decline.right, decline.x - accept.right, accept.y - decline.bottom, decline.y - accept.bottom) >= SkinValidator.APART - 0.5f, "$name: $accept $decline")
            window.click("call.accept")

            model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = SampleDates.DEC_6_2026_NOON - 83_000, canAdd = true)
            window.settle()
            assertEquals(1, window.find { it.text == "1:23" }.size, name)
            window.largeEnough(with(PhoneContract) { listOf(mute, keypad, audio, add, hold, end) }, skin)
            for (button in listOf("mute", "audio", "hold", "add")) window.click("call.$button")
            window.click("call.keypad")
            window.settle()
            window.largeEnough(PhoneContract.tones.map { it.slot } + PhoneContract.closeKeypad + PhoneContract.end, skin)
            window.click("call.tone.7")
            window.click("call.tone.hash")
            window.click("call.keypad-close")
            window.settle()

            // A second call: both can be ended, and the two buttons are others now.
            val other = SampleCallControl()
            model.show(
                control, "0660 7654321", "Ben Huber", CallPhase.Active, connectedAt = SampleDates.DEC_6_2026_NOON - 83_000, canMerge = true,
                others = listOf(CallParty(other, "0650 1234567", "Anna Berg", CallPhase.Holding)),
            )
            window.settle()
            val row = window.boundsOf("call-other-0")
            assertTrue(row.height >= 40f && window.boundsOf("call-parties").bottom <= window.boundsOf("call.mute").y.let { if (width > height) height.toFloat() else it } + 0.5f, "$name: $row")
            window.click("call-other-0-end")
            assertEquals(listOf("hang up"), other.asked, name)
            window.click("call.merge")
            window.click("call.end")
            assertEquals(listOf("answer", "mute on", "route Speaker", "hold on", "add call", "tone 7", "tone #", "merge", "hang up"), control.asked, name)
            model.release()
        }
    }

    @Test
    fun switchingInTheMiddleOfANumberAndOfACallLosesNothing() {
        val settings = SettingsStore.inMemory()
        val skins = phoneSkins(settings)
        val model = PhoneModel(asker)
        val window = open { PhoneView(model, phoneThemes(ThemeMode.Light), skins = skins) }
        model.resume()
        for (key in "0151") window.click("dial.key.$key")
        val places = PhoneContract.keys.map { window.boundsOf(it.slot.id) }
        // The way there is the app's own, on a page that no skin arranges.
        window.click("tab-recents")
        window.settle()
        window.click("phone-more")
        window.settle()
        window.click("phone-look")
        window.settle()
        window.click("skin-dev.kpui.board")
        window.settle()
        window.window.keyDown(Keys.Escape)
        window.settle()
        window.click("tab-keypad")
        window.settle()
        assertEquals("Board", skins.current.name)
        assertEquals("0151", model.dial.typed)
        assertNotEquals(places, PhoneContract.keys.map { window.boundsOf(it.slot.id) })
        window.click("dial.key.2")
        assertEquals("01512", model.dial.typed)
        assertEquals("Board", phoneSkins(settings).current.name)

        // The call page has the same choice, and takes another while the call goes on.
        val call = CallModel(SampleDates())
        val control = SampleCallControl()
        val page = open { CallView(call, skins = skins) }
        call.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = SampleDates.DEC_6_2026_NOON - 83_000, muted = true)
        call.keypadOpen = true
        for (key in "42") call.tone(key)
        page.settle()
        for (name in listOf("Handset", "Paper", "kpui", "Board")) {
            skins.choose(name)
            page.settle()
            assertTrue(call.muted && call.keypadOpen, name)
            assertTrue(page.find { it.text == "42" }.isNotEmpty(), name)
        }
        assertEquals(listOf("tone 4", "tone 2"), control.asked)
        model.release()
        call.release()
    }

    @Test
    fun whatAButtonSaysFollowsTheCallInEverySkin() {
        val skins = phoneSkins()
        val model = CallModel(SampleDates())
        val window = open { CallView(model, skins = skins) }
        val buds = AudioRoute("bt:1", AudioRouteKind.Bluetooth, "Galaxy Buds")
        model.show(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = SampleDates.DEC_6_2026_NOON - 83_000)
        model.showAudio(listOf(AudioRoute.Earpiece, buds, AudioRoute.Speaker), buds)
        for (skin in skins.skins) {
            skins.choose(skin)
            window.settle()
            assertTrue("Heard on Galaxy Buds. Change" in window.labels(), skin.name)
            assertEquals(1, window.find { it.text == "Galaxy Buds" }.size, skin.name)
        }
        // Once it has ended there is nothing left to press.
        model.show(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Ended)
        for (skin in skins.skins) {
            skins.choose(skin)
            window.settle()
            assertTrue(window.find { it.text == "Call ended" }.isNotEmpty(), skin.name)
            assertEquals(emptyList(), PhoneContract.slots.filterIsInstance<ActionSlot>().filter { slot -> window.find { it.key == slot.id }.isNotEmpty() }, skin.name)
        }
        model.release()
    }

    /** A skin dropped onto the phone is shown with the dial pad and a call, and a call that rings then is in it. */
    @Test
    fun aSkinFromAFileIsInTheNextCall() {
        val settings = SettingsStore.inMemory()
        val skins = phoneSkins(settings)
        val text = """{ "format": 1, "app": "phone", "contract": 1, "id": "test", "name": "Test", "tokens": { "corners": "square" } }"""
        val window = open { PhoneView(PhoneModel(asker), phoneThemes(), skins = skins) }
        window.dropFiles("dial.key.5", files = listOf(PickedFile("test.json", null) { text.encodeToByteArray() }))
        window.settle()
        assertTrue("How Test looks" in window.labels(), window.labels().toString())
        window.click("skin-add")
        window.settle()
        assertEquals("test", skins.current.id)
        // Android may start the app for a call, which has to be there at once.
        assertEquals("test", phoneSkins(settings).current.id)
        val call = CallModel(SampleDates())
        val ringing = open { CallView(call, skins = phoneSkins(settings)) }
        call.show(SampleCallControl(), "0650 1234567", "Ben", CallPhase.Ringing)
        ringing.settle()
        ringing.largeEnough(listOf(PhoneContract.accept, PhoneContract.decline), skins.current)
    }

    @Test
    fun theContactsAppHasNoSkins() {
        val model = PhoneModel(asker, contactsOnly = true)
        val window = open { PhoneView(model) }
        model.resume()
        window.settle()
        assertFalse(window.find { it.key == "phone-more" }.isNotEmpty())
        assertEquals(PhoneTab.Contacts, model.tab)
        model.release()
    }
}
