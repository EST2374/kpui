package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.DrawOp
import dev.kpui.Scene
import dev.kpui.isTerminalBox
import dev.kpui.terminalBox
import dev.kpui.terminalBoxArms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The table of the box-drawing characters' lines against their names in Unicode, which say
 * them in words ("BOX DRAWINGS DOWN LIGHT AND RIGHT HEAVY"). The JVM knows the names.
 */
class TerminalBoxNamesTest {
    private val weights = mapOf("LIGHT" to 1, "SINGLE" to 1, "HEAVY" to 2, "DOUBLE" to 3)

    // Bits to shift by for left, up, right and down, as the table has them.
    private val arms = mapOf(
        "LEFT" to listOf(0), "UP" to listOf(2), "RIGHT" to listOf(4), "DOWN" to listOf(6),
        "HORIZONTAL" to listOf(0, 4), "VERTICAL" to listOf(2, 6),
    )

    // The arms a name says, or null for a name that is not a list of arms.
    private fun armsOf(name: String): Int? {
        var result = 0
        val parts = name.removePrefix("BOX DRAWINGS ").split(" AND ").map { it.split(' ') }
        // A part without a weight has the weight of the other one: "LIGHT DOWN AND RIGHT".
        val shared = parts.flatten().filter { it in weights }.singleOrNull()
        for (part in parts) {
            val weight = part.firstOrNull { it in weights } ?: shared ?: return null
            for (word in part) {
                if (word in weights) continue
                for (shift in arms[word] ?: return null) result = result or (weights.getValue(weight) shl shift)
            }
        }
        return result
    }

    @Test
    fun theTableSaysWhatTheNamesSay() {
        var checked = 0
        for (code in 0x2500..0x257F) {
            val name = Character.getName(code)
            assertTrue(name.startsWith("BOX DRAWINGS "), name)
            val expected = armsOf(name)
            if (expected == null) {
                assertEquals(0, terminalBoxArms(code), name)
                assertTrue("DASH" in name || "ARC" in name || "DIAGONAL" in name, name)
            } else {
                assertEquals(expected, terminalBoxArms(code), "U+${code.toString(16)} $name")
                checked++
            }
            assertEquals("DIAGONAL" !in name, isTerminalBox(code), name)
        }
        assertEquals(128 - 12 - 4 - 3, checked, "all but the dashes, the arcs and the diagonals")
    }

    @Test
    fun theBlockElementsAreWhereTheirNamesSay() {
        assertEquals("UPPER HALF BLOCK", Character.getName(0x2580))
        assertEquals("LOWER ONE EIGHTH BLOCK", Character.getName(0x2581))
        assertEquals("FULL BLOCK", Character.getName(0x2588))
        assertEquals("LEFT SEVEN EIGHTHS BLOCK", Character.getName(0x2589))
        assertEquals("LEFT ONE EIGHTH BLOCK", Character.getName(0x258F))
        assertEquals("RIGHT HALF BLOCK", Character.getName(0x2590))
        assertEquals("LIGHT SHADE", Character.getName(0x2591))
        assertEquals("DARK SHADE", Character.getName(0x2593))
        assertEquals("UPPER ONE EIGHTH BLOCK", Character.getName(0x2594))
        assertEquals("RIGHT ONE EIGHTH BLOCK", Character.getName(0x2595))
        assertEquals("QUADRANT LOWER LEFT", Character.getName(0x2596))
        assertEquals("QUADRANT UPPER RIGHT AND LOWER LEFT AND LOWER RIGHT", Character.getName(0x259F))
    }

    @Test
    fun theQuadrantsAreTheOnesTheirNamesSay() {
        val ink = Color(0xFF000000.toInt())
        for (code in 0x2596..0x259F) {
            val name = Character.getName(code)
            val scene = Scene()
            scene.terminalBox(code, 0f, 0f, 4f, 4f, 1f, 1f, ink, ink)
            val boxes = scene.ops.map { (it as DrawOp.Quad).bounds }
            fun filled(x: Float, y: Float) = boxes.any { x >= it.x && x < it.right && y >= it.y && y < it.bottom }
            assertEquals("UPPER LEFT" in name, filled(1f, 1f), name)
            assertEquals("UPPER RIGHT" in name, filled(3f, 1f), name)
            assertEquals("LOWER LEFT" in name, filled(1f, 3f), name)
            assertEquals("LOWER RIGHT" in name, filled(3f, 3f), name)
        }
    }
}
