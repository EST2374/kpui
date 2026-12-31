package dev.kpui.examples.platform

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.cinterop.toKString
import platform.posix.getenv
import platform.posix.setenv
import platform.posix.unsetenv

class PosixFolderTest : FolderTest(PosixFolder("/tmp/kpui-folder-${Random.nextLong().toULong()}/files"))

class LinuxClockTest {
    private fun inZone(zone: String, block: () -> Unit) {
        val before = getenv("TZ")?.toKString()
        setenv("TZ", zone, 1)
        try {
            block()
        } finally {
            if (before == null) unsetenv("TZ") else setenv("TZ", before, 1)
        }
    }

    @Test
    fun theOffsetFollowsTheZoneAndItsSummerTime() {
        val winter = 1_796_558_400_000 // 6 December 2026, 12:00 UTC
        val summer = 1_783_339_200_000 // 6 July 2026, 12:00 UTC
        // Written out, so that the test needs no list of zones: Vienna's rules, and Kathmandu's quarter hours.
        inZone("CET-1CEST,M3.5.0,M10.5.0/3") {
            assertEquals(3_600_000, systemClock.offset(winter))
            assertEquals(7_200_000, systemClock.offset(summer))
        }
        inZone("XXX-5:45") { assertEquals(20_700_000, systemClock.offset(winter)) }
        inZone("EST5") { assertEquals(-18_000_000, systemClock.offset(-1)) }
    }
}
