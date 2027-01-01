package dev.kpui.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What any program on the session bus may send as a notification, a tray icon or its menu, also where it is not what the specifications say. */
class NotifierTest {
    private fun notify(
        app: Any? = "Chat", icon: Any? = "", title: Any? = "Anna", body: Any? = "Hello", actions: Any? = emptyList<String>(),
        hints: Any? = emptyMap<String, Any?>(), timeout: Any? = -1,
    ): List<Any?> = listOf(app, 0L, icon, title, body, actions, hints, timeout)

    private fun notice(args: List<Any?>): Notice = noticeOf(7, args, emptyList()) { "kept ${it.width}x${it.height}" }

    @Test
    fun aNotificationIsRead() {
        val pixels = listOf(2, 1, 8, true, 8, 4, byteArrayOf(255.toByte(), 0, 0, 255.toByte(), 0, 0, 0, 0))
        val args = notify(body = "<b>Hello</b> &amp; welcome", actions = listOf("default", "", "reply", "Reply", "odd"), hints = mapOf("urgency" to 2, "image-data" to pixels), timeout = 500)
        assertTrue(isNotify(args))
        assertEquals(Notice(7, "Chat", "Anna", "Hello & welcome", "kept 2x1", urgent = true, actions = listOf("default" to "", "reply" to "Reply"), millis = 1_500), notice(args))
        assertEquals("folder", notice(notify(icon = "folder")).icon)
    }

    @Test
    fun argumentsOfOtherTypesAreNoNotification() {
        assertFalse(isNotify(emptyList()))
        assertFalse(isNotify(notify().dropLast(1)))
        assertFalse(isNotify(notify(actions = "none")))
        assertFalse(isNotify(notify(hints = listOf("urgency"))))
        assertFalse(isNotify(notify(timeout = 5L)))
        assertFalse(isNotify(notify(title = null)))
    }

    @Test
    fun theShellsOwnNotificationsHaveNoIdForOthers() {
        assertEquals(7, noticeId(7))
        assertEquals(Int.MAX_VALUE, noticeId(Int.MAX_VALUE.toLong()))
        // As 32 bits these are 0, -1, the question about a Bluetooth device, and the lowest number.
        for (none in listOf(0L, 4_294_967_295L, 2_147_483_648L)) assertNull(noticeId(none), "$none")
    }

    @Test
    fun hintsOfOtherTypesAreLeftOut() {
        // Each of these was a cast that failed on the UI thread, which ended the shell.
        val hints = mapOf<Any?, Any?>("urgency" to "high", "desktop-entry" to 4, "image-path" to listOf("a"), "image-data" to listOf(1L, 1L, 4L, true, 8L, 4L, ByteArray(4)), 3 to 4)
        assertEquals(Notice(7, "Chat", "Anna", "Hello"), notice(notify(hints = hints)))
        assertEquals("", notice(notify(hints = mapOf("image-data" to listOf(1, 1, 4, true, 8, "four", ByteArray(4))))).icon)
        assertEquals("", notice(notify(hints = mapOf("image-data" to listOf(1, 1, 4, true, 8, 4, "bytes")))).icon)
        assertEquals("", notice(notify(hints = mapOf("icon_data" to "picture"))).icon)
        assertEquals(emptyList(), notice(notify(actions = listOf(1, 2, listOf("a", "b")))).actions)
    }

    @Test
    fun anAddressInTheWebIsNoPicture() {
        val hints = mapOf("image-path" to "https://example.org/a.png", "desktop-entry" to "chat")
        assertEquals("chat", notice(notify(icon = "http://example.org/b.png", hints = hints)).icon, "the application's own icon instead")
        assertEquals("", notice(notify(icon = "https://example.org/b.png")).icon)
        assertEquals("/tmp/a.png", notice(notify(hints = mapOf("image-path" to "/tmp/a.png"))).icon)
    }

    @Test
    fun aPictureWhoseRowsReachPastItsBytesIsNone() {
        val order = intArrayOf(0, 1, 2, 3)
        assertNotNull(Pictures.fromPixels(4, 4, 16, 4, ByteArray(64), order))
        assertNull(Pictures.fromPixels(4, 4, 16, 4, ByteArray(63), order))
        // Five rows of 2^30 bytes each: as an Int that came to nothing, and the second row was read a thousand million bytes on.
        assertNull(Pictures.fromPixels(1, 5, 0x40000000, 4, ByteArray(8), order))
        assertNull(Pictures.fromPixels(2, 3, Int.MAX_VALUE, 4, ByteArray(64), order))
        assertNull(pictureOf(listOf(1, 5, 0x40000000, true, 8, 4, ByteArray(8))))
        assertNull(pictureOf(listOf(1, 1, 4, true, 16, 4, ByteArray(8))))
        assertNull(pictureOf(listOf(1, 1, 4, true, 8, 4)))
    }

    @Test
    fun aLongNotificationIsCut() {
        val read = notice(notify(app = "a".repeat(5_000), title = "t".repeat(100_000), body = "word ".repeat(1_000_000), actions = List(4_000) { "$it" }))
        assertEquals(81, read.app.length)
        assertEquals(301, read.title.length)
        assertEquals(2_001, read.body.length)
        assertEquals(8, read.actions.size)
    }

    @Test
    fun ofATraysPicturesTheLargestThatIsOneIsTaken() {
        fun size(width: Any?, height: Any?, bytes: Any?) = listOf(width, height, bytes)
        val picture = pixmapOf(listOf(size(1, 1, ByteArray(4)), size(2, 2, ByteArray(16)), size(64, 64, ByteArray(16)), size(4L, 4L, ByteArray(64)), "none", listOf(1, 1), size(3, 3, "bytes")))!!
        assertEquals(2 to 2, picture.width to picture.height)
        assertNull(pixmapOf("icon"))
        assertNull(pixmapOf(listOf(size(0, 0, ByteArray(0)), size(-4, 4, ByteArray(64)), size(40_000, 40_000, ByteArray(64)))))
    }

    @Test
    fun aMenusEntriesThatAreNoneAreLeftOut() {
        val entry = listOf(4, mapOf("label" to "_Open __file", "toggle-state" to 1), listOf(listOf(5, mapOf("type" to "separator"), emptyList<Any?>()), "none", listOf(6), listOf("7", emptyMap<String, Any?>(), emptyList<Any?>())))
        assertEquals(TrayEntry(4, "Open _file", enabled = true, checked = true, separator = false, children = listOf(TrayEntry(5, "", true, false, true))), trayEntry(entry))
        for (none in listOf(null, "entry", emptyList<Any?>(), listOf(1, 2, 3), listOf(1, "properties", emptyList<Any?>()), listOf(1L, emptyMap<String, Any?>(), emptyList<Any?>()))) assertNull(trayEntry(none))
        assertEquals(emptyList(), trayEntry(listOf(1, emptyMap<String, Any?>(), "children"))!!.children)
        assertNull(trayEntry(listOf(1, mapOf("visible" to false), emptyList<Any?>())))
    }

    @Test
    fun aCoversAddressIsTakenAsItIs() {
        // curl reads brackets as a row of addresses: this one would be 900,000 questions to somebody's server.
        val command = downloadCommand("https://example.org/cover[1-900000].png?it's", "/tmp/cover")
        assertTrue(" --globoff " in command, command)
        assertTrue(command.endsWith("--url 'https://example.org/cover[1-900000].png?it'\\''s'"), command)
    }
}
