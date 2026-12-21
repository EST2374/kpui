package dev.kpui.examples.apps

import dev.kpui.examples.apps.camera.CodeAction
import dev.kpui.examples.apps.camera.ScannedCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * The kinds of QR code the camera reads, one by one, in the variants that cameras and code
 * generators write. [CameraTest] has the chip around them; this checks [ScannedCode.read] alone,
 * since a phone's camera cannot be pointed at each kind in a test.
 */
class ScannedCodeTest {
    @Test
    fun linksWithAnyCaseAndAroundSpace() {
        val link = assertIs<ScannedCode.Link>(ScannedCode.read("  HTTPS://Example.org/Path  "))
        assertEquals("HTTPS://Example.org/Path", link.url)
        assertEquals("Example.org/Path", link.detail)
        assertEquals(CodeAction.Open, link.action)
        assertEquals("https://www.example.com", assertIs<ScannedCode.Link>(ScannedCode.read("www.example.com")).url)
        assertIs<ScannedCode.Text>(ScannedCode.read("www.example.com is our site"), "a sentence is no address")
        assertIs<ScannedCode.Text>(ScannedCode.read("ftp://example.org"), "only the web's schemes")
    }

    @Test
    fun phoneNumbers() {
        val phone = assertIs<ScannedCode.Phone>(ScannedCode.read("TEL:+43 1 234 56"))
        assertEquals("+43 1 234 56", phone.number)
        assertEquals("Phone number", phone.title)
        assertEquals(CodeAction.Open, phone.action)
    }

    @Test
    fun emailInBothForms() {
        val mailto = assertIs<ScannedCode.Email>(ScannedCode.read("MAILTO:anna@example.org?subject=Hi&body=There"))
        assertEquals("anna@example.org", mailto.address)
        val matmsg = assertIs<ScannedCode.Email>(ScannedCode.read("MATMSG:TO:anna@example.org;SUB:Hi;BODY:See you\\; soon;;"))
        assertEquals("anna@example.org", matmsg.address)
        assertEquals(CodeAction.Open, matmsg.action)
        assertEquals("", assertIs<ScannedCode.Email>(ScannedCode.read("MATMSG:SUB:No address;;")).address)
    }

    @Test
    fun placesWithZoomOrAltitude() {
        val place = assertIs<ScannedCode.Place>(ScannedCode.read("geo:48.2082,16.3738?z=15"))
        assertEquals(48.2082, place.latitude)
        assertEquals(16.3738, place.longitude)
        assertEquals("48.2082, 16.3738", place.detail)
        assertEquals(-33.86, assertIs<ScannedCode.Place>(ScannedCode.read("GEO:-33.86,151.21,58")).latitude)
        assertIs<ScannedCode.Text>(ScannedCode.read("geo:48.2"), "one number is no place")
    }

    @Test
    fun wifiNetworksOpenAndProtected() {
        val open = assertIs<ScannedCode.Wifi>(ScannedCode.read("WIFI:S:Café Central;T:nopass;;"))
        assertEquals("Café Central", open.network)
        assertNull(open.password)
        assertEquals(CodeAction.Open, open.action, "no password to copy")
        assertEquals(CodeAction.Open, assertIs<ScannedCode.Wifi>(ScannedCode.read("WIFI:S:Lobby;T:WPA;P:;;")).action)
        val hidden = assertIs<ScannedCode.Wifi>(ScannedCode.read("wifi:T:WPA;P:pa\\\\ss\\,word;S:Attic;H:true;;"))
        assertEquals("Attic", hidden.network, "the fields in any order")
        assertEquals("pa\\ss,word", hidden.password)
        assertEquals("WPA", hidden.security)
        assertEquals(CodeAction.CopyPassword, hidden.action)
        assertIs<ScannedCode.Text>(ScannedCode.read("WIFI:T:WPA;P:secret;;"), "no network name")
    }

    @Test
    fun textMessagesInEveryWriting() {
        val bare = assertIs<ScannedCode.Sms>(ScannedCode.read("SMSTO:+4312345"))
        assertEquals("+4312345", bare.number)
        assertEquals("", bare.message)
        assertEquals("+4312345", bare.detail)
        val plus = assertIs<ScannedCode.Sms>(ScannedCode.read("sms:+4312345?body=See+you+at+8"))
        assertEquals("See you at 8", plus.message)
        // iPhones write the body after "&" instead of "?".
        val apple = assertIs<ScannedCode.Sms>(ScannedCode.read("sms:+4312345&body=Hi%20there"))
        assertEquals("+4312345", apple.number)
        assertEquals("Hi there", apple.message)
        assertEquals("+4312345", assertIs<ScannedCode.Sms>(ScannedCode.read("sms:+4312345")).number)
    }

    @Test
    fun contactCardsOfBothFormats() {
        val v21 = assertIs<ScannedCode.Contact>(ScannedCode.read(
            "BEGIN:VCARD\nVERSION:2.1\nFN:Dr. Anna\n  Muster\nTEL;CELL:+43 660 1\nTEL;WORK:+43 1 2\nEND:VCARD",
        ))
        assertEquals("Dr. Anna Muster", v21.name, "a folded line joins its next one")
        assertEquals("+43 660 1", v21.phone, "the first number")
        assertNull(v21.email)
        assertEquals(CodeAction.Add, v21.action)
        val nameless = assertIs<ScannedCode.Contact>(ScannedCode.read("BEGIN:VCARD\nVERSION:3.0\nEMAIL:info@example.org\nEND:VCARD"))
        assertEquals("", nameless.name)
        assertEquals("info@example.org", nameless.detail, "without a name the chip shows what there is")
        val escaped = assertIs<ScannedCode.Contact>(ScannedCode.read("BEGIN:VCARD\nN:Muster\\, Jr.;Anna\nEND:VCARD"))
        assertEquals("Anna Muster, Jr.", escaped.name)
        val me = assertIs<ScannedCode.Contact>(ScannedCode.read("MECARD:N:Muster,Anna;EMAIL:anna@example.org;;"))
        assertEquals("anna@example.org", me.email)
        assertNull(me.phone)
    }

    @Test
    fun eventsAloneOrInACalendar() {
        val inCalendar = assertIs<ScannedCode.Event>(ScannedCode.read(
            "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nSUMMARY:Not the event\r\nBEGIN:VEVENT\r\nSUMMARY:New Year\r\n" +
                "DTSTART;VALUE=DATE:20270101\r\nDTEND;VALUE=DATE:20270102\r\nEND:VEVENT\r\nEND:VCALENDAR",
        ))
        assertEquals("New Year", inCalendar.summary, "the event's own lines, not the calendar's")
        assertEquals("20270101", inCalendar.start)
        assertEquals("New Year · 2027-01-01", inCalendar.detail, "a whole day has no time")
        assertNull(inCalendar.location)
        assertIs<ScannedCode.Text>(ScannedCode.read("BEGIN:VCALENDAR\nEND:VCALENDAR"), "a calendar without an event")
        assertEquals("Untitled", ScannedCode.readableTime("Untitled"), "an unreadable time stays as written")
    }

    @Test
    fun anythingElseIsTextToCopy() {
        val text = assertIs<ScannedCode.Text>(ScannedCode.read("Table 12\nAsk for the menu"))
        assertEquals("Table 12", text.detail, "the first line")
        assertEquals(CodeAction.Copy, text.action)
        assertEquals(80, assertIs<ScannedCode.Text>(ScannedCode.read("x".repeat(200))).detail.length)
        assertIs<ScannedCode.Text>(ScannedCode.read(""))
    }
}
