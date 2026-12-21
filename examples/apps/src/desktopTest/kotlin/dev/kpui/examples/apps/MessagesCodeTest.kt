package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.oneTimeCode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S1 of APPS-ROADMAP.md: a one-time code in a message is copied with one tap, as in Google's Messages. */
class MessagesCodeTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    @Test
    fun codesAreFoundInRealLookingMessages() {
        val codes = mapOf(
            "Your verification code is 481 516. Do not share it." to "481516",
            "G-482913 is your Google verification code." to "482913",
            "123456 is your Microsoft account security code" to "123456",
            "Dein WhatsApp-Code: 123-456" to "123456",
            "WhatsApp code 384-221. Don't share this code with others" to "384221",
            "Ihr Bestätigungscode lautet 8273. Gültig für 10 Minuten." to "8273",
            "Amazon: Ihr Einmalpasswort ist 552190. Teilen Sie es nicht." to "552190",
            "PayPal: Ihr Sicherheitscode lautet 349 102. Der Code ist 10 Minuten gültig." to "349102",
            "Your PIN for the parking garage is 0420" to "0420",
            "Use code 7781 2290 to sign in." to "77812290",
            "Your verification code is 48 15 16" to "481516",
            "Telegram code 74821\n\nYou can also tap on this link to log in: t.me/login/74821" to "74821",
            "Code: 2024" to "2024",
            "<#> 662913 ist Ihr Instagram-Code. Teilen Sie ihn nicht. Cf8Hg3sKjtc" to "662913",
            "Ihre mTAN für die Überweisung von 1.250,00 EUR an AT61 1904 3002 3457 3201 lautet 58371294." to "58371294",
            "Ihre pushTAN: 731 994. Auftrag vom 21.12.2026 über 49,90 EUR." to "731994",
            "Verifizierungscode: 902114 (gültig bis 14:35 Uhr)" to "902114",
            "Your Uber code: 5821. Never share this code. Reply STOP ACC to 81010 to unsubscribe." to "5821",
            "Apple ID-Bestätigungscode: 340 872 Teile diesen Code mit niemandem." to "340872",
            "N26: Dein Code zum Koppeln ist 88231904" to "88231904",
            "Your one-time password (OTP) is 731552 and is valid for 5 minutes." to "731552",
            "Ihr Zugangscode für Ihren Termin am 3. Jänner lautet 4471." to "4471",
            "Your Steam login code: 12-34-56" to "123456",
        )
        for ((text, code) in codes) assertEquals(code, oneTimeCode(text), text)
    }

    @Test
    fun numbersThatOnlyLookLikeCodesAreLeftAlone() {
        val none = listOf(
            // No word that names a code.
            "Your parcel 00340434 arrives today between 10:00 and 13:00.",
            "Meeting moved to room 4512, see you there",
            "Ruf mich an: 0664 73572175",
            // A phone number, a date, a time, an amount, a year, a number in a word.
            "Call +43 664 1234567 if you did not ask for this code.",
            "Your code will arrive on 21.12.2026",
            "Der Code für die Party: wir treffen uns 2026-12-31 um 20:00",
            "Your order total is €1234, your discount code follows tomorrow",
            "Ihre Rechnung über 1234 EUR. Den Code schicken wir separat.",
            "Your code expires in 2026",
            "The new PIN letter was sent on 12/03",
            "Rabattcode SUMMER2025 gilt bis Sonntag",
            "Use code 1234567890123 at checkout",
            "Use code 123 to get in",
            "Sie haben 3 neue Codes",
            "Ihre Kundennummer 12345678. Ihren Code erhalten Sie per Post.",
            "Tel. 0800 1234 – fragen Sie nach Ihrem Code",
            "Code: 15% off with 5000 points",
            "Dein Datenvolumen von 5000 MB ist verbraucht. Code für mehr: siehe App",
            "",
        )
        for (text in none) assertNull(oneTimeCode(text), text)
    }

    private fun open(store: SampleMessages): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, SampleDates())
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    @Test
    fun aTapCopiesTheCodeAndSaysSoForAMoment() {
        val (window, model) = open(SampleMessages())
        // The made-up stranger's message: "Your verification code is 481 516."
        model.openConversation(model.conversationOf(5)!!)
        // Past the screen's slide in.
        window.advance(1000)
        window.renderFrame()
        assertTrue(window.window.shows("Copy code"))
        window.window.click("copy-code-s13")
        window.renderFrame()
        assertEquals("481516", window.clipboardText, "the digits, without the space that groups them")
        assertTrue(window.window.shows("Copied"), "the chip says that it worked")
        window.advance(2000)
        window.renderFrame()
        assertFalse(window.window.shows("Copied"))
        assertTrue(window.window.shows("Copy code"))
    }

    @Test
    fun onlyReceivedCodesGetTheChip() {
        val store = SampleMessages()
        // A code the user sent, and the parcel service's number, which is no code.
        store.receive(4, Message("mine", listOf(MessagePart.Text("My code is 551 202")), SampleDates.DEC_6_2026_NOON - 1000, outgoing = true))
        val (window, model) = open(store)
        model.openConversation(model.conversationOf(4)!!)
        // Past the screen's slide in.
        window.advance(1000)
        window.renderFrame()
        assertTrue(window.window.shows("My code is 551 202"))
        assertFalse(window.window.shows("Copy code"))
    }
}
