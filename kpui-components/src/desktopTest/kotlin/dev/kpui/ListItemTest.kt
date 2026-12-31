package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rows of a list and of a settings page, and those a finger pushes aside. */
class ListItemTest {
    private class Settings(val themes: Themes = Themes(), val rtl: Boolean = false) : View() {
        var opened by state("")
        var vibrates by state(false)
        var called by state(0)

        override fun render(): Element = surface(themes) {
            if (rtl) textDirection(TextDirection.Rtl)
            col(); p(16.px); gap(20.px)
            listGroup("Sound") {
                listItem("Ringtone", detail = "Rain on the window", icon = BELL, style = { id("ringtone") }, onClick = { opened = "Ringtone" }) {
                    text("Loud") { color(theme.palette.textMuted) }
                }
                switchItem("Vibrate", vibrates, detail = "Also while it rings", icon = BELL, style = { id("vibrate") }) { vibrates = it }
                switchItem("Read aloud", false, enabled = false, style = { id("aloud") }) { opened = "aloud" }
            }
            listGroup {
                listItem("Anna", selected = true, style = { id("anna") }, onClick = { opened = "Anna" }) {
                    button("Call") { id("call"); onClick { called++ } }
                }
                listItem("A name that is much too long for the width that this row of the list has", style = { id("long") }, onClick = {})
            }
        }
    }

    private class Mails(val themes: Themes = Themes()) : View() {
        var mails by state(listOf("Anna", "Ben", "Clara", "David"))
        val done = ArrayList<String>()

        override fun render(): Element = surface(themes) {
            col()
            for (mail in mails) swipeActions(
                start = SwipeAction("Read", CHECK, leaves = false) { done += "read $mail" },
                end = SwipeAction("Delete", TRASH, danger = true) { done += "deleted $mail"; mails = mails - mail },
            ) { listItem(mail, detail = "See you tomorrow", style = { id(mail) }, onClick = { done += "opened $mail" }) }
                .id("row-$mail")
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
        SystemAppearance.fontScale = FontScale.Unscaled
        SystemAppearance.isDark = false
    }

    private fun open(view: View, width: Int = 390, height: Int = 420): HeadlessWindow =
        HeadlessWindow(width, height, scale = 2f, clock = VirtualClock()) { view }.also { host = it; it.renderFrame() }

    private fun HeadlessWindow.picture(name: String) = screenshot(File("build/list/$name.png").also { it.parentFile.mkdirs() })

    @Test
    fun theWholeRowTakesTheClickAndEnter() {
        val view = Settings()
        val window = open(view)
        window.window.keyDown(Keys.Tab)
        window.renderFrame()
        window.window.keyDown(Keys.Enter)
        assertEquals("Ringtone", view.opened)
        view.opened = ""
        window.renderFrame()
        window.picture("focus")
        val row = window.boundsOf("ringtone")
        window.window.mouseDown(row.x + 3f, row.y + 3f)
        window.window.mouseUp(row.x + 3f, row.y + 3f)
        assertEquals("Ringtone", view.opened)
    }

    @Test
    fun aSwitchIsTurnedOnceWhereverItIsClicked() {
        val view = Settings()
        val window = open(view)
        window.clickText("Vibrate")
        assertTrue(view.vibrates)
        window.settle()
        window.click(window.find { it.key == "switch" }.first())
        assertFalse(view.vibrates, "by the switch itself, and not back again by the row")
        window.settle()
        window.click("aloud")
        assertEquals("", view.opened, "one that is off takes nothing")
    }

    @Test
    fun whatIsAtTheEndKeepsItsClick() {
        val view = Settings()
        val window = open(view)
        window.click("call")
        assertEquals(1 to "", view.called to view.opened)
        window.clickText("Anna")
        assertEquals("Anna", view.opened)
    }

    @Test
    fun aLongTitleIsCutAndLargeTextMakesTheRowTaller() {
        val window = open(Settings(), height = 640)
        val one = window.boundsOf("anna").height
        assertEquals(one, window.boundsOf("long").height, "one line")
        assertEquals(window.boundsOf("anna").width, window.boundsOf("long").width)
        val two = window.boundsOf("ringtone").height
        assertTrue(two >= one && two < 64f, "$one $two")
        SystemAppearance.fontScale = FontScale { it * 2f }
        window.renderFrame()
        assertTrue(window.boundsOf("ringtone").height > two + 20f)
        window.picture("large")
    }

    @Test
    fun itLooksRightInEveryDirectionAndLight() {
        open(Settings()).picture("light")
        dispose()
        SystemAppearance.isDark = true
        open(Settings()).picture("dark")
        dispose()
        val window = open(Settings(rtl = true))
        assertTrue(window.find { it.text == "Loud" }.single().bounds.x < 60f, "what is at the end is at the left")
        window.picture("rtl")
    }

    @Test
    fun aRowIsPushedAsideAndLeaves() {
        val view = Mails()
        val window = open(view)
        val row = window.boundsOf("row-Ben")
        val y = row.y + row.height / 2f
        fun push(by: Float) {
            window.window.mouseDown(200f, y)
            for (i in 1..10) { window.window.mouseMove(200f + by * i / 10f, y); window.renderFrame() }
            window.settle()
        }
        push(-80f)
        window.picture("swipe-hint")
        window.window.mouseUp(120f, y)
        window.settle()
        assertEquals(emptyList(), view.done)
        push(-180f)
        window.picture("swipe-delete")
        window.window.mouseUp(20f, y)
        window.settle()
        assertEquals(listOf("deleted Ben"), view.done)
        assertEquals(row, window.boundsOf("row-Clara"), "the next one has moved up")
        push(170f)
        window.picture("swipe-read")
        window.window.mouseUp(370f, y)
        window.settle()
        assertEquals(listOf("deleted Ben", "read Clara"), view.done)
        assertEquals(row, window.boundsOf("row-Clara"))
    }

    private companion object {
        const val BELL = "M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15zM10 21h4"
        const val CHECK = "M5 12.5l4.5 4.5L19 7.5"
        const val TRASH = "M5 7h14M10 7V4.5h4V7M7 7l1 13h8l1-13"
    }
}
