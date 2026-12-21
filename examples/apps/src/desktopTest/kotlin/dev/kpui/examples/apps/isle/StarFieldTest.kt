package dev.kpui.examples.apps.isle

import dev.kpui.examples.apps.launcher.LauncherApp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The sky's groups and springs, without anything that draws them. */
class StarFieldTest {
    private fun app(label: String) = LauncherApp("id.$label", label, 0f)

    private fun many(count: Int) = List(count) { app("${'A' + it * 26 / count}pp $it") }

    private fun field(count: Int = 127) = StarField().apply { arrange(groupsOf(many(count)) { null }, tall = true) }

    @Test
    fun appsAreGroupedByKindAndTheRestByLetter() {
        val apps = many(60)
        val groups = groupsOf(apps) { app ->
            val n = app.label.substringAfter(' ').toInt()
            when { n % 3 == 0 -> "Games"; n == 1 || n == 2 -> "News"; else -> null }
        }
        // Each app once, in no group too large, and a kind of two has no constellation of its own.
        assertEquals(apps.map { it.id }.sorted(), groups.flatMap { g -> g.apps.map { it.id } }.sorted())
        assertTrue(groups.all { it.apps.size <= StarField.MOST })
        assertEquals(2, groups.count { it.name.startsWith("Games ") })
        assertFalse(groups.any { it.name.startsWith("News") })
        assertEquals(emptyList(), groupsOf(emptyList()) { null })
    }

    @Test
    fun starsAtHomeHaveRoomForTheirNames() {
        for (count in listOf(1, 2, 5, 24, 127, 300)) {
            val field = field(count)
            for (c in field.constellations) for (i in c.first until c.end) for (j in i + 1 until c.end) {
                val a = field.stars[i]
                val b = field.stars[j]
                val dx = abs(a.homeX - b.homeX)
                val dy = abs(a.homeY - b.homeY)
                assertTrue(dx >= StarField.BOX_W - 0.1f || dy >= StarField.BOX_H - 0.1f, "$count apps: ${a.app.label} and ${b.app.label} are only $dx, $dy apart")
                assertTrue(hypot(dx, dy) > StarField.NEAR)
            }
            // And none reaches into the next constellation, or past a phone's edge.
            for (star in field.stars) {
                val c = field.constellations[star.group]
                assertTrue(abs(star.homeX - c.x) <= 150f && abs(star.homeY - c.y) <= 235f, "$count apps: ${star.app.label} is far out")
            }
            // Every star hangs on a line: a tree has one line less than stars.
            for (c in field.constellations) assertEquals(2 * (c.end - c.first - 1), c.links.size)
        }
    }

    @Test
    fun thrownStarsComeHomeAndThenRest() {
        val field = field()
        field.jumpTo(0, null)
        assertFalse(field.advance(1f / 60f, 0, null))
        field.scatterAll()
        var frames = 0
        while (field.advance(1f / 60f, 0, null)) check(++frames < 240) { "still moving after four seconds" }
        assertTrue(frames > 20)
        assertTrue(field.stars.all { it.sx == it.homeX && it.sy == it.homeY })
    }

    @Test
    fun theMotionIsTheSameAtEveryFrameRate() {
        fun after(rate: Int): List<Float> {
            val field = field(24)
            field.jumpTo(0, null)
            field.scatterAll()
            repeat(rate / 4) { field.advance(1f / rate, 0, null) }
            return field.stars.flatMap { listOf(it.sx, it.sy) }
        }
        val slow = after(60)
        val fast = after(120)
        for (i in slow.indices) assertTrue(abs(slow[i] - fast[i]) < 1.5f, "${slow[i]} at 60, ${fast[i]} at 120")
    }

    @Test
    fun aFlickLeadsToTheNextConstellation() {
        val field = field()
        field.jumpTo(0, null)
        field.hold()
        field.drag(-120f, 0f)
        assertEquals(1, field.release(-900f, 0f))
        repeat(300) { field.advance(1f / 60f, 1, null) }
        assertFalse(field.advance(1f / 60f, 1, null))
        assertEquals(field.constellations[1].x, field.x)
        // Without speed, and not far, it goes back.
        field.hold()
        field.drag(-60f, 0f)
        assertEquals(1, field.release(0f, 0f))
    }
}
