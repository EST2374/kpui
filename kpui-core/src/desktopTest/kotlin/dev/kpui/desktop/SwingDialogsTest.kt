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

        sizedBy(2f) { units ->
            assertEquals(2f, units)
            assertEquals(font.size2D * 2f, UIManager.getFont("Label.font").size2D)
            assertEquals(icon.iconWidth * 2, UIManager.getIcon("FileView.directoryIcon").iconWidth)
            assertEquals(icon.iconHeight * 2, UIManager.getIcon("FileView.directoryIcon").iconHeight)
            if (bar > 0) assertEquals(bar * 2, UIManager.getInt("ScrollBar.width"))
            val chooser = JFileChooser()
            val grown = chooser.preferredSize
            chooser.fitScreen(units)
            val least = chooser.minimumSize
            val size = chooser.preferredSize
            assertTrue(size.width >= least.width * 2 && size.height >= least.height * 2, "$size, at least $least by two")
            // The Mac's look gives a chooser one size, whatever its fonts are. A screen there never needs
            // this: AWT's unit is a logical pixel, unless KPUI_SCALE says otherwise.
            if (grown == plain) assertEquals("Aqua", UIManager.getLookAndFeel().id)
            else assertTrue(size.width >= plain.width * 1.6f && size.height >= plain.height * 1.6f, "$size against $plain")
        }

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
