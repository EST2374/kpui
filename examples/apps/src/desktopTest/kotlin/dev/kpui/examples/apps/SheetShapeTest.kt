package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.AppJob
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.SampleWidgets
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.MapPlace
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.maps.SampleMapServer
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sheet is cut like a button, in the shape the user picked (docs/DESIGN-STANDARDS.md, section 1), whoever draws it. */
class SheetShapeTest {
    private val windows = ArrayList<HeadlessWindow>()

    @AfterTest
    fun reset() {
        windows.forEach { it.dispose() }
        AppLook.keepIn(SettingsStore.inMemory())
    }

    private fun open(view: View): HeadlessWindow =
        HeadlessWindow(390, 800, clock = VirtualClock()) { view }.also { windows += it; it.arrive() }

    private fun HeadlessWindow.arrive() {
        repeat(3) { advance(600); renderPng() }
    }

    /** How far the sheet [key]'s first rows stay back from its left and its right edge: the more, the rounder the corner. */
    private fun HeadlessWindow.corners(key: String): Pair<Int, Int> {
        val image = ImageIO.read(ByteArrayInputStream(renderPng()))
        val sheet = boundsOf(key)
        assertEquals(800f, sheet.bottom, 0.5f, "$key lies at the foot")
        val y = sheet.top.toInt() + 3
        val fill = image.getRGB(sheet.left.toInt() + 60, y)
        // The pixels along the curve are mixed from both: how near to the sheet counts as the sheet goes by how far
        // the page beside it is from it, which is little in the dark.
        val page = image.getRGB(sheet.left.toInt() + 1, y)
        val near = listOf(0, 8, 16).maxOf { abs((page shr it and 0xFF) - (fill shr it and 0xFF)) } * 0.1f
        fun isFill(x: Int): Boolean = image.getRGB(x, y).let { c -> listOf(0, 8, 16).all { abs((c shr it and 0xFF) - (fill shr it and 0xFF)) <= near } }
        // The edge itself may be a hairline.
        val left = (1 until 60).first { isFill(sheet.left.toInt() + it) }
        val right = (1 until 60).first { isFill(sheet.right.toInt() - 1 - it) }
        return left to right
    }

    private class Plain : View() {
        private val themes = kpuiThemes(ThemeMode.Light)

        override fun render(): Element = surface(themes) { sheet(true, onClose = {}, style = { id("sheet") }) { div { h(200.px) } } }
    }

    private fun launcher() = LauncherModel(SampleCatalog(suite = true), LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(), widgetHost = SampleWidgets())

    private fun map() = MapsModel(SampleMapServer(), null, SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0")), null, null, clock = { 1_000_000L }, language = "en")

    @Test
    fun everySheetIsCutInThePickedShape() {
        for (shape in AppShape.entries) {
            AppLook.choose(shape)
            val (left, right) = open(Plain()).corners("sheet")
            fun isRound(inset: Int) = inset in 14..20
            assertEquals(shape != AppShape.Square, isRound(left), "$shape, the component's left corner: $left")
            assertEquals(shape in setOf(AppShape.Round, AppShape.Pill, AppShape.Material), isRound(right), "$shape, its right corner: $right")

            val widgets = launcher()
            val home = open(LauncherView(widgets))
            widgets.openWidgetPicker()
            home.arrive()
            val chooser = launcher()
            val settings = open(LauncherView(chooser))
            chooser.openSettings()
            chooser.showChoices()
            chooser.choices.pick(AppJob.entries.first { chooser.choices.apps(it).isNotEmpty() })
            settings.arrive()
            val map = map()
            val maps = open(MapsView(map))
            map.show(MapPlace("Museum", "Graz", GeoPoint(47.07, 15.44)))
            maps.arrive()
            for ((window, key) in listOf(home to "widget-picker", settings to "app-list", maps to "place-card")) {
                val (l, r) = window.corners(key)
                // Material's own rule has 28 where the apps have 30: a pixel at this height.
                assertEquals(left.toFloat(), l.toFloat(), 2f, "$shape, $key, left")
                assertEquals(right.toFloat(), r.toFloat(), 2f, "$shape, $key, right")
            }
        }
    }
}
