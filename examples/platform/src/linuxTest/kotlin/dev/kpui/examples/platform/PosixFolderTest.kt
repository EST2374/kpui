package dev.kpui.examples.platform

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.cinterop.toKString
import platform.posix.getenv
import platform.posix.setenv
import platform.posix.symlink
import platform.posix.unsetenv

class PosixFolderTest private constructor(place: String) :
    FolderTest(PosixFolder(place), { to, at -> assertEquals(0, symlink("$place/$to", "$place/$at"), at) }) {
    constructor() : this("/tmp/kpui-folder-${Random.nextLong().toULong()}/files")
}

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

class LinuxZoneTest {
    private val winter = 1_796_558_400_000 // 6 December 2026, 12:00 UTC
    private val summer = 1_783_339_200_000 // 6 July 2026, 12:00 UTC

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
    fun theSystemsZoneIsTheOneTheEnvironmentNames() {
        // Written out, so that the test needs no list of zones.
        inZone("CET-1CEST,M3.5.0,M10.5.0/3") {
            assertEquals(3_600_000, systemZone.getOffset(winter))
            assertEquals(7_200_000, systemZone.getOffset(summer))
            // The C library's own reading of it, which the system's clock goes by.
            assertEquals(systemClock.offset(summer), systemZone.getOffset(summer).toLong())
        }
        inZone("<+0545>-5:45") { assertEquals(20_700_000, systemZone.getOffset(winter)) }
        // A name that is none is UTC to the C library.
        inZone("No/Such_Place") { assertEquals(0, systemZone.getOffset(summer)) }
        if ("Asia/Tokyo" !in zoneNames) return
        inZone("Asia/Tokyo") {
            assertEquals("Asia/Tokyo", systemZone.name)
            assertEquals(32_400_000, systemZone.getOffset(winter))
        }
        inZone(":America/New_York") {
            assertEquals("America/New_York", systemZone.name)
            assertEquals(-14_400_000, systemZone.getOffset(summer))
        }
    }

    @Test
    fun everyZoneOfTheSystemIsReadAsTheSystemReadsIt() {
        // Each zone's offsets through a year, against the C library's for the same name.
        var checked = 0
        for (name in zoneNames) {
            val zone = zoneNamed(name)
            inZone(name) {
                var at = winter - 200L * 86_400_000
                while (at < winter + 200L * 86_400_000) {
                    assertEquals(systemClock.offset(at), zone.getOffset(at).toLong(), "$name at $at")
                    at += 21_600_000 + 60_000
                    checked++
                }
            }
        }
        assertEquals(true, checked == 0 || checked > 50_000, "only $checked")
    }
}
