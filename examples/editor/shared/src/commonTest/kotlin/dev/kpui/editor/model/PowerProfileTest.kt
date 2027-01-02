package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PowerProfileTest {
    @Test
    fun theAnswerToTheQuestionNamesTheProfile() {
        assertEquals(true, PowerProfile.saving("(<'power-saver'>,)"))
        assertEquals(false, PowerProfile.saving("(<'balanced'>,)"))
        assertEquals(false, PowerProfile.saving("(<'performance'>,)"))
    }

    @Test
    fun aChangeNamesTheProfile() {
        val changed = "/org/freedesktop/UPower/PowerProfiles: org.freedesktop.DBus.Properties.PropertiesChanged " +
            "('org.freedesktop.UPower.PowerProfiles', {'ActiveProfile': <'power-saver'>}, @as [])"
        assertEquals(true, PowerProfile.saving(changed))
        assertEquals(false, PowerProfile.saving(changed.replace("power-saver", "balanced")))
        // Several properties in one change, in any order.
        val more = "/net/hadess/PowerProfiles: org.freedesktop.DBus.Properties.PropertiesChanged " +
            "('net.hadess.PowerProfiles', {'PerformanceDegraded': <''>, 'ActiveProfile': <'power-saver'>, 'ActiveProfileHolds': <@aa{sv} []>}, @as [])"
        assertEquals("power-saver", PowerProfile.profile(more))
    }

    @Test
    fun otherLinesSayNothing() {
        assertNull(PowerProfile.saving("Monitoring signals on object /org/freedesktop/UPower/PowerProfiles owned by org.freedesktop.UPower.PowerProfiles"))
        assertNull(PowerProfile.saving("The name org.freedesktop.UPower.PowerProfiles is owned by :1.42"))
        assertNull(PowerProfile.saving(""))
        // Another property changed, whose value looks like a profile's.
        val other = "/org/freedesktop/UPower/PowerProfiles: org.freedesktop.DBus.Properties.PropertiesChanged " +
            "('org.freedesktop.UPower.PowerProfiles', {'PerformanceDegraded': <'lap-detected'>}, @as [])"
        assertNull(PowerProfile.saving(other))
        assertNull(PowerProfile.saving("(<'power-saver"), "a line that was cut off")
    }

    @Test
    fun theScriptAsksBothNames() {
        for (name in PowerProfile.NAMES) assertTrue(name in PowerProfile.SCRIPT)
        assertTrue("tr . /" in PowerProfile.SCRIPT, "the object's path is the name with slashes")
    }

    @Test
    fun theSettingIsKept() {
        for (frames in SavingFrames.entries) {
            val settings = EditorSettings(savingFrames = frames)
            assertEquals(settings, EditorSettings.decode(settings.encode()))
        }
        assertEquals(SavingFrames.Thirty, EditorSettings.decode("savingFrames=Ninety").savingFrames, "unknown: as new")
        assertEquals(listOf(30, 60, 0), SavingFrames.entries.map { it.rate })
    }
}
