package dev.kpui.backend

import kotlin.test.Test
import kotlin.test.assertEquals

/** The account's pages write days, sizes and ages as the apps around them do. */
class WordsTest {
    // 6 December 2026, noon.
    private val now = 1_796_558_400_000L

    @Test
    fun aDayIsWrittenAsTheAppsWriteDates() {
        assertEquals("30 Nov", dayWords("2026-11-30", now))
        assertEquals("4 Jan 2025", dayWords("2025-01-04", now), "another year is named")
        assertEquals("30 Nov", dayWords("2026-11-30T08:15:00Z", now), "a moment's day")
        assertEquals("soon", dayWords("soon", now), "what is no day stays as it came")
    }

    @Test
    fun sizesAreThoseOfTheApps() {
        assertEquals("999 B", sizeWords(999))
        assertEquals("1.5 KB", sizeWords(1_500))
        assertEquals("3 MB", sizeWords(3_000_000))
        assertEquals("154 MB", sizeWords(154_000_000))
        assertEquals("1.2 GB", sizeWords(1_250_000_000))
    }

    @Test
    fun whatIsLongAgoIsCountedInDays() {
        fun ago(minutes: Long) = agoWords(now - minutes * 60_000L, now)
        assertEquals("just now", ago(0))
        assertEquals("25 min ago", ago(25))
        assertEquals("47 h ago", ago(47 * 60))
        assertEquals("12 days ago", ago(300 * 60))
    }
}
