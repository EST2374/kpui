package dev.kpui.examples.apps

import dev.kpui.examples.apps.clock.ClockRequests
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Another app sets an alarm or a timer only with Android's permission for it: the rule the
 * clock's activity follows, and the two manifests that put the door in front of it.
 */
class ClockRequestsTest {
    private val android = "http://schemas.android.com/apk/res/android"
    private val manifests = listOf("../android/src/main/AndroidManifest.xml", "../released-apps/src/clock/AndroidManifest.xml")
    private val setting = setOf(ClockRequests.SET_ALARM, ClockRequests.SET_TIMER)
    private val all = setting + ClockRequests.SHOW_ALARMS + ClockRequests.SHOW_TIMERS

    @Test
    fun anAlarmOrATimerIsSetOnlyThroughTheDoor() {
        val clock = "dev.kpui.examples.android.ClockActivity"
        for (action in setting) {
            assertTrue(ClockRequests.taken(action, ClockRequests.DOOR), action)
            assertFalse(ClockRequests.taken(action, clock), "$action at the clock itself")
            assertFalse(ClockRequests.taken(action, null), "$action from nowhere")
            assertFalse(ClockRequests.taken(action, "dev.kpui.clock.ClockRequests"), "$action at another name")
        }
        // Showing a page, and a plain start, harm nobody.
        for (action in listOf(ClockRequests.SHOW_ALARMS, ClockRequests.SHOW_TIMERS, "android.intent.action.MAIN", null)) {
            assertTrue(ClockRequests.taken(action, clock), "$action")
            assertTrue(ClockRequests.taken(action, ClockRequests.DOOR), "$action")
        }
    }

    @Test
    fun theManifestsPutTheDoorInFrontOfTheClock() {
        for (path in manifests) {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val manifest = factory.newDocumentBuilder().parse(File(path)).documentElement
            val namespace = manifest.getAttribute("package").ifEmpty { "dev.kpui.examples.android" }
            fun Element.named(): String = getAttributeNS(android, "name").let { if (it.startsWith(".")) namespace + it else it }
            fun Element.children(tag: String): List<Element> {
                val found = getElementsByTagName(tag)
                return (0 until found.length).map { found.item(it) as Element }
            }
            fun Element.actions(): Set<String> = children("intent-filter").flatMap { it.children("action") }.map { it.getAttributeNS(android, "name") }.toSet()

            val application = manifest.children("application").single()
            val answering = (application.children("activity") + application.children("activity-alias") + application.children("receiver") + application.children("service"))
                .filter { component -> component.actions().any { it in all } }
            val door = answering.singleOrNull()
            assertTrue(door != null, "$path: one component answers the clock's requests, not ${answering.map { it.named() }}")
            assertEquals("activity-alias", door.tagName, path)
            assertEquals(ClockRequests.DOOR, door.named(), path)
            assertEquals(ClockRequests.PERMISSION, door.getAttributeNS(android, "permission"), "$path: the door asks for the permission")
            assertEquals(all, door.actions().intersect(all), "$path: every request comes through the door")
            val target = door.getAttributeNS(android, "targetActivity").let { if (it.startsWith(".")) namespace + it else it }
            assertEquals("dev.kpui.examples.android.ClockActivity", target, path)
            // The clock itself stays open to the launcher, so it must not ask for the permission.
            val clock = application.children("activity").single { it.named() == target }
            assertEquals("", clock.getAttributeNS(android, "permission"), path)
        }
    }
}
