package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.IconShape
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The shape of the app icons, which the platform cuts and the launcher's own tiles follow. */
class LauncherIconShapeTest {
    /** Counts how often the apps are read, and says in which shape. */
    private class CuttingCatalog(private val samples: SampleCatalog = SampleCatalog()) : AppCatalog by samples {
        var shape = IconShape.System
        val readIn = ArrayList<IconShape>()

        override fun shapeIcons(shape: IconShape) {
            this.shape = shape
        }

        override fun apps(): List<LauncherApp> {
            readIn += shape
            return samples.apps()
        }
    }

    private val catalog = CuttingCatalog()
    private val store = MemoryStore()
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun model() = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)

    @Test
    fun theAppsAreReadAgainOnlyWhenTheShapeChanges() {
        val model = model()
        assertEquals(listOf(IconShape.System), catalog.readIn)
        model.changeSettings { it.copy(homeLabels = false) }
        assertEquals(1, catalog.readIn.size, "another setting needs no icons")
        model.changeSettings { it.copy(iconShape = IconShape.Drop) }
        assertEquals(listOf(IconShape.System, IconShape.Drop), catalog.readIn)

        catalog.readIn.clear()
        catalog.shape = IconShape.System
        val again = model()
        assertEquals(IconShape.Drop, again.settings.iconShape, "kept")
        assertEquals(listOf(IconShape.Drop), catalog.readIn, "cut the first time they are read")
    }

    @Test
    fun theShapeIsPickedByWhatItLooksLike() {
        val model = model()
        val shown = HeadlessWindow(390, 1100, 2f, clock = VirtualClock()) { LauncherView(model) }
        host = shown
        val window = shown.window
        shown.renderPng()
        model.openSettings()
        shown.renderPng()
        // The name also stands beside the row; the choice is what can be selected.
        fun chosen(shape: IconShape) = window.semantics().nodes.single { it.label == shape.title && it.selected != null }.selected
        assertEquals(true, chosen(IconShape.System))
        window.click("icon-shape-round")
        File("build/launcher-icons").apply { mkdirs() }.resolve("settings.png").writeBytes(shown.renderPng())
        assertEquals(IconShape.Round, model.settings.iconShape)
        assertEquals(true, chosen(IconShape.Round))
        assertEquals(false, chosen(IconShape.System))
        assertTrue(window.shows("Round"), "the name of what is chosen")
    }

    @Test
    fun tilesAndFoldersFollowTheShape() {
        val text = "kpui-launcher 3\ndock sample.phone sample.messages\npage sample.maps folder:1 sample.notes\nwidgets\n" +
            "folder folder:1 n:Day sample.mail sample.music sample.clock\n"
        store.save(text)
        val model = model()
        val shown = HeadlessWindow(360, 640, 2f, clock = VirtualClock()) { LauncherView(model) }
        host = shown
        for (shape in IconShape.entries) {
            model.changeSettings { it.copy(iconShape = shape) }
            val picture = shown.renderPng()
            File("build/launcher-icons").apply { mkdirs() }.resolve("${shape.name}.png").writeBytes(picture)
            val pixels = org.jetbrains.skia.Bitmap.makeFromImage(org.jetbrains.skia.Image.makeFromEncoded(picture))
            // The icon is 56 wide, in the middle of its cell; its own corner, a little inside.
            val cell = shown.window.boundsOf("sample.maps")
            val left = cell.center.x - 28f
            fun differsFromMiddle(x: Float, y: Float): Boolean {
                val corner = pixels.getColor((x * 2).toInt(), (y * 2).toInt())
                val outside = pixels.getColor(((left - 4f) * 2).toInt(), (y * 2).toInt())
                return (0..16 step 8).sumOf { kotlin.math.abs((corner shr it and 0xFF) - (outside shr it and 0xFF)) } < 40
            }
            assertEquals(shape != IconShape.Square, differsFromMiddle(left + 4f, cell.y + 4f), "$shape: the wallpaper shows at the top left")
            // A made-up app's tile has a sign, and takes a little of the drop where the phone
            // would cut it: its top right corner is half as round there.
            val sharper = shape == IconShape.Square || shape == IconShape.Drop || shape == IconShape.System
            assertEquals(!sharper, differsFromMiddle(left + 52f, cell.y + 4f), "$shape: and at the top right")
        }
    }
}
