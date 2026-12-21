package dev.kpui.backend

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MergeTest {
    @Test
    fun jsonGoesBothWaysAndKeepsRevisionsExact() {
        val text = """{"a":1,"b":[true,null,"x\ny é"],"c":{"d":2.5},"rev":9007199254740993}"""
        val value = Json.parseObject(text)
        assertEquals(9007199254740993L, value["rev"])
        assertEquals(2.5, value.obj("c")?.get("d"))
        assertEquals(value, Json.parseObject(Json.write(value)))
        assertEquals("\"a\\\"b\\\\\"", Json.write("a\"b\\"))
    }

    @Test
    fun timesAreRfc3339InUtc() {
        val millis = 1_766_102_400_123L
        assertEquals("2025-12-19T00:00:00.123Z", Iso.format(millis))
        assertEquals(millis, Iso.parse(Iso.format(millis)))
        assertEquals(millis - 123, Iso.parse("2025-12-19T01:00:00+01:00"))
        assertNull(Iso.parse("yesterday"))
    }

    @Test
    fun linesChangedOnDifferentSidesMerge() {
        val base = "# List\n\n- milk\n- bread\n- eggs"
        val local = "# List\n\n- oat milk\n- bread\n- eggs"
        val remote = "# List\n\n- milk\n- bread\n- eggs\n- coffee"
        assertEquals("# List\n\n- oat milk\n- bread\n- eggs\n- coffee", LineMerge.merge(base, local, remote))
        // The same change on both sides is one change.
        assertEquals(local, LineMerge.merge(base, local, local))
    }

    @Test
    fun theSameLineChangedTwoWaysDoesNotMerge() {
        assertNull(LineMerge.merge("a\nb\nc", "a\nB1\nc", "a\nB2\nc"))
        // Two insertions at the same place: which comes first is not for the merge to decide.
        assertNull(LineMerge.merge("a\nc", "a\nx\nc", "a\ny\nc"))
    }

    @Test
    fun fieldsTakeTheSideWithTheLargerClock() {
        val local = mapOf("title" to "Mine", "pinned" to true, "field_clock" to mapOf("title" to "0000000000002-0000-a", "pinned" to "0000000000001-0000-a"))
        val remote = mapOf("title" to "Theirs", "pinned" to false, "tags" to listOf("x"), "field_clock" to mapOf("title" to "0000000000001-0000-b", "pinned" to "0000000000003-0000-b"))
        val merged = FieldClocks.merge(local, remote)
        assertEquals("Mine", merged["title"])
        assertEquals(false, merged["pinned"])
        assertEquals(listOf("x"), merged["tags"])
        assertEquals(mapOf("title" to "0000000000002-0000-a", "pinned" to "0000000000003-0000-b"), merged["field_clock"])
    }

    @Test
    fun theClockRunsAheadOfWhatItSaw() {
        var wall = 1000L
        val clocks = FieldClocks({ "dev" }, { wall })
        val first = clocks.tick()
        clocks.observe("0000000005000-0003-other")
        val second = clocks.tick()
        assertTrue(second > "0000000005000-0003-other", second)
        wall = 6000L
        assertTrue(clocks.tick() > second)
        assertTrue(first < second)
    }

    @Test
    fun uuid7SortsByTime() {
        val a = Sync.uuid7(1_000)
        val b = Sync.uuid7(2_000)
        assertTrue(a < b)
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(a), a)
    }
}
