package dev.kpui.examples.apps

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Notification
import dev.kpui.NotificationAction
import dev.kpui.NotificationChannel
import dev.kpui.NotificationMessage
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import java.io.File
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

/** The notifications of a Linux desktop, with a small script in the place of `notify-send`. */
@OptIn(ExperimentalKpuiApi::class)
class DesktopNotificationHostTest {
    private val folder = Files.createTempDirectory("kpui-notify").toFile()

    // Counts its starts, which stand for the numbers of a desktop, keeps what it was told, and
    // prints what the file `click-<number>` says once there is one.
    private val tool = File(folder, "notify").apply {
        writeText(
            """
            #!/bin/sh
            cd "${folder.path}"
            number=1; while ! mkdir "shown-${'$'}number" 2>/dev/null; do number=${'$'}((number + 1)); done
            printf '%s\n' "${'$'}@" > "told-${'$'}number.new"; mv "told-${'$'}number.new" "told-${'$'}number"
            echo "${'$'}number"
            trap 'touch "ended-${'$'}number"; exit' TERM
            while [ ! -e "click-${'$'}number" ]; do sleep 0.05; done
            cat "click-${'$'}number"
            """.trimIndent() + "\n",
        )
        setExecutable(true)
    }
    private val closed = LinkedBlockingQueue<Long>()
    private val responses = LinkedBlockingQueue<NotificationResponse>()
    private val host = DesktopNotificationHost("Chat", listOf(tool.path), { closed += it }) { responses += it }
    private val channel = NotificationChannel("chats", "Chats")

    @AfterTest
    fun end() {
        host.close()
        folder.deleteRecursively()
    }

    private fun waitFor(name: String): File {
        val file = File(folder, name)
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!file.exists()) {
            assertTrue(System.nanoTime() < deadline, "no $name")
            Thread.sleep(10)
        }
        return file
    }

    private fun told(number: Int) = waitFor("told-$number").readLines()

    private fun click(number: Int, action: String) {
        val file = File(folder, "click-$number.new").apply { writeText("$action\n") }
        assertTrue(file.renameTo(File(folder, "click-$number")))
    }

    private fun conversation(vararg lines: Pair<String?, String>, group: String? = null, quiet: Boolean = false) = Notification(
        "chat-1", channel, group ?: "Maya", "the newest", target = "chat/1",
        actions = listOf(NotificationAction("reply", "Reply", reply = "Message"), NotificationAction("read", "Mark as read")),
        style = NotificationStyle.Conversation(lines.map { (who, text) -> NotificationMessage(text, 0L, who) }, conversationTitle = group),
        alertOnce = quiet,
    )

    private fun linux() = assumeTrue(System.getProperty("os.name").startsWith("Linux"))

    @Test
    fun aClickLeadsToTheChatAndAButtonSaysWhichItWas() {
        linux()
        host.post(conversation("Maya" to "-n <b>5 & 6</b>"))
        val told = told(1)
        assertEquals(listOf("--", "Maya", "-n &lt;b&gt;5 &amp; 6&lt;/b&gt;"), told.takeLast(3))
        assertTrue("--action=read=Mark as read" in told)
        assertTrue(told.none { "reply" in it }, "a desktop has no field for it")
        click(1, "default")
        assertEquals(NotificationResponse("chat-1", "chats", target = "chat/1"), responses.poll(10, TimeUnit.SECONDS))
        // That one is gone, so the next does not take its place.
        host.post(conversation("Maya" to "Hello?"))
        assertTrue(told(2).none { it.startsWith("--replace-id") })
        click(2, "read")
        assertEquals("read", responses.poll(10, TimeUnit.SECONDS)?.action)
    }

    @Test
    fun theNextOneTakesThePlaceOfTheOneBefore() {
        linux()
        host.post(conversation("Tom" to "Who comes?", group = "Crew"))
        assertFalse("--hint=boolean:suppress-sound:true" in told(1))
        host.post(conversation("Tom" to "Who comes?", null to "Me", group = "Crew", quiet = true))
        val told = told(2)
        assertTrue("--replace-id=1" in told)
        assertTrue("--hint=boolean:suppress-sound:true" in told)
        assertEquals(listOf("Crew", "Tom: Who comes?", "You: Me"), told.takeLast(3))
        waitFor("ended-1")
        host.cancel("chat-1")
        assertEquals(2L, closed.poll(10, TimeUnit.SECONDS))
        waitFor("ended-2")
        assertNull(responses.poll(200, TimeUnit.MILLISECONDS), "nobody clicked")
    }

    @Test
    fun theProgramTakesItsNotificationsAlongWhenItEnds() {
        linux()
        host.post(conversation("Maya" to "Hi"))
        told(1)
        host.close()
        assertEquals(listOf(1L), closed.toList())
        host.post(conversation("Maya" to "Still there?"))
        host.cancel("chat-1")
        assertFalse(File(folder, "shown-2").exists())
    }

    @Test
    fun aDesktopThatShowsNoneIsNoTrouble() {
        val none = DesktopNotificationHost("Chat", listOf(File(folder, "nothing").path), { closed += it }) { responses += it }
        none.post(conversation("Maya" to "Hi"))
        none.cancel("chat-1")
        none.close()
        assertTrue(closed.isEmpty())
    }
}
