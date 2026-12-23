package dev.kpui.desktop

import dev.kpui.ExperimentalKpuiApi
import java.awt.Component
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JFileChooser
import javax.swing.UIManager
import javax.swing.plaf.FontUIResource
import kotlin.math.roundToInt

/**
 * Runs [block], which shows a Swing dialog, with Swing's fonts, icons and scroll bars as large
 * as a kpui window draws them on [owner]'s screen (the default screen without one), and hands
 * it the factor they grew by; 1 where nothing had to change, which is nearly everywhere.
 *
 * Swing measures in AWT's units. Where the compositor leaves XWayland's windows unscaled
 * (Hyprland's `xwayland:force_zero_scaling`, see [desktopScale]) or `KPUI_SCALE` names a scale,
 * AWT's unit is not a logical pixel: a kpui window multiplies by the screen's scale itself, and
 * a Swing dialog beside it would be half as large on a screen scaled by 2. The look's values
 * are changed only while [block] runs, for what is made in that time, and put back after it.
 * Call it on AWT's event thread, where a dialog is shown anyway.
 *
 * The host's own file dialog ([dev.kpui.Window.pickFiles]) is sized this way; this is for a
 * program that shows a Swing dialog of its own, with [fitScreen] for a file chooser:
 *
 * ```
 * val folder = sizedForScreen(frame) { units ->
 *     val chooser = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
 *     chooser.fitScreen(units)
 *     if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
 * }
 * ```
 */
@ExperimentalKpuiApi
fun <T> sizedForScreen(owner: Component?, block: (units: Float) -> T): T = sizedBy(awtUnitsPerPixel(owner), block)

/**
 * Makes this chooser at least as large as its look wants it at [units], the factor
 * [sizedForScreen] hands its block: the look gives a chooser a least size in units of its own,
 * which does not grow with the fonts.
 */
@ExperimentalKpuiApi
fun JFileChooser.fitScreen(units: Float) {
    if (units <= 1f) return
    val size = preferredSize
    val least = minimumSize
    preferredSize = Dimension(
        maxOf(size.width, (least.width * units).roundToInt()),
        maxOf(size.height, (least.height * units).roundToInt()),
    )
}

// A dialog that opens another one (a warning over a chooser) is inside the first one's call.
private var sizing = false

/** [sizedForScreen] for a factor that is known. */
internal fun <T> sizedBy(units: Float, block: (units: Float) -> T): T {
    if (units <= 1f || sizing) return block(if (sizing) units else 1f)
    val look = UIManager.getLookAndFeelDefaults()
    // What each key had as the program's own value, `null` where the look's applied.
    val changed = ArrayList<Pair<String, Any?>>()
    for (key in look.keys.toList()) {
        val name = key as? String ?: continue
        val larger: Any = when {
            name.endsWith(".font") -> UIManager.getFont(name)?.let { FontUIResource(it.deriveFont(it.size2D * units)) }
            name.endsWith("Icon") -> UIManager.getIcon(name)?.let { ScaledIcon(it, units) }
            name == "ScrollBar.width" -> (UIManager.getInt(name) * units).roundToInt().takeIf { it > 0 }
            else -> null
        } ?: continue
        val own = UIManager.get(name).takeIf { it !== look[name] }
        UIManager.put(name, larger)
        changed += name to own
    }
    sizing = true
    try {
        return block(units)
    } finally {
        sizing = false
        // Without a value of the program's own, a key has the look's again.
        for ((name, own) in changed) UIManager.put(name, own)
    }
}

/** [icon] drawn [by] times as large. */
private class ScaledIcon(private val icon: Icon, private val by: Float) : Icon {
    override fun getIconWidth(): Int = (icon.iconWidth * by).roundToInt()
    override fun getIconHeight(): Int = (icon.iconHeight * by).roundToInt()

    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        val scaled = graphics.create() as Graphics2D
        try {
            scaled.translate(x, y)
            scaled.scale(by.toDouble(), by.toDouble())
            scaled.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            icon.paintIcon(component, scaled, 0, 0)
        } finally {
            scaled.dispose()
        }
    }
}
