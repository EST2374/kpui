package dev.kpui.desktop

import java.awt.Font
import javax.swing.JFileChooser
import javax.swing.UIManager
import javax.swing.plaf.FontUIResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Swing's dialogs made as large as the kpui windows beside them ([sizedForScreen]). */
class SwingDialogsTest {
    @Test
    fun swingsFontsIconsAndBarsGrowWhileTheDialogIsMadeAndAreBackAfter() {
        val font = UIManager.getFont("Label.font")
        val icon = UIManager.getIcon("FileView.directoryIcon")
        val bar = UIManager.getInt("ScrollBar.width")
        val plain = JFileChooser().preferredSize

        val seen = sizedBy(2f) { units ->
            assertEquals(2f, units)
            assertEquals(font.size2D * 2f, UIManager.getFont("Label.font").size2D)
            assertEquals(icon.iconWidth * 2, UIManager.getIcon("FileView.directoryIcon").iconWidth)
            assertEquals(icon.iconHeight * 2, UIManager.getIcon("FileView.directoryIcon").iconHeight)
            if (bar > 0) assertEquals(bar * 2, UIManager.getInt("ScrollBar.width"))
            val chooser = JFileChooser()
            chooser.fitScreen(units)
            chooser.preferredSize
        }
        assertTrue(seen.width >= plain.width * 1.6f && seen.height >= plain.height * 1.6f, "$seen against $plain")

        assertEquals(font, UIManager.getFont("Label.font"))
        assertSame(icon, UIManager.getIcon("FileView.directoryIcon"))
        assertEquals(bar, UIManager.getInt("ScrollBar.width"))
        assertEquals(plain, JFileChooser().preferredSize)
    }

    @Test
    fun aScreenThatNeedsNothingChangesNothing() {
        val font = UIManager.getFont("Label.font")
        val units = sizedBy(1f) { units ->
            assertSame(font, UIManager.getFont("Label.font"))
            units
        }
        assertEquals(1f, units)
    }

    @Test
    fun aDialogOverADialogIsNotMadeLargerAgain() {
        val font = UIManager.getFont("Label.font")
        sizedBy(2f) {
            sizedBy(2f) { units ->
                assertEquals(2f, units, "the factor the outer dialog has")
                assertEquals(font.size2D * 2f, UIManager.getFont("Label.font").size2D)
            }
            assertEquals(font.size2D * 2f, UIManager.getFont("Label.font").size2D, "still large for the outer one")
        }
        assertEquals(font, UIManager.getFont("Label.font"))
    }

    @Test
    fun aValueOfTheProgramsOwnComesBack() {
        val own = FontUIResource(Font(Font.DIALOG, Font.PLAIN, 31))
        UIManager.put("Button.font", own)
        try {
            sizedBy(1.5f) { assertEquals(46.5f, UIManager.getFont("Button.font").size2D) }
            assertSame(own, UIManager.getFont("Button.font"))
        } finally {
            UIManager.put("Button.font", null)
        }
    }
}
