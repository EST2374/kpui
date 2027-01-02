package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorContract
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calculator.calculatorSkins
import dev.kpui.examples.apps.calculator.calculatorThemes
import dev.kpui.examples.apps.launcher.launcherSkins
import dev.kpui.examples.apps.notes.notesSkins
import dev.kpui.examples.apps.phone.phoneSkins
import dev.kpui.examples.apps.skins.DesignedSkin
import dev.kpui.examples.apps.skins.SkinFolder
import dev.kpui.examples.platform.JavaFolder
import dev.kpui.skin.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Skins with pictures (docs/SKINS.md) in the apps: the sample of the document, from its file to the disk and back. */
class PictureSkinTest {
    private val sample = File("../../docs/skins/workbench")
    private val place = File.createTempFile("kpui-skins", "").also { it.delete() }
    private val hosts = ArrayList<HeadlessWindow>()

    @AfterTest
    fun tidy() {
        hosts.forEach { it.dispose() }
        place.deleteRecursively()
    }

    private fun zipped(folder: File): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for (file in folder.walkTopDown().filter { it.isFile }) {
                zip.putNextEntry(ZipEntry(file.relativeTo(folder).invariantSeparatorsPath))
                zip.write(file.readBytes())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun open(skins: SkinHost): HeadlessWindow =
        HeadlessWindow(390, 800, scale = 1f, clock = VirtualClock.current ?: VirtualClock()) { CalculatorView(CalculatorModel(), calculatorThemes(ThemeMode.Light), NumberSymbols.English, skins) }
            .also { hosts += it; it.settle() }

    /** How many colours there are in the middle of the "5" key's left edge down: one, unless there is a picture. */
    private fun HeadlessWindow.coloursOfAKey(): Int {
        val key = boundsOf("keypad.digit.5")
        val picture = ImageIO.read(renderPng().inputStream())
        return (key.y.toInt() + 10 until key.bottom.toInt() - 10).map { picture.getRGB(key.x.toInt() + 12, it) }.distinct().size
    }

    @Test
    fun theSampleIsCleanAsAFolderAndAsAFile() = runBlocking {
        val folder = DesignedSkin(JavaFolder(sample), "manifest.json").read()!!
        assertEquals(6, folder.files.size)
        val check = SkinValidator(CalculatorContract).check(folder)
        assertEquals(emptyList(), check.issues)
        assertTrue(folder.isSame(SkinPackage.read(zipped(sample))))
    }

    @Test
    fun itIsSharedWithTheCalculatorAndThereAfterTheNextStart() = kpuiTest {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings, SkinFolder(JavaFolder(place)))
        val window = open(skins)
        assertEquals(1, window.coloursOfAKey())
        val bytes = zipped(sample)
        window.dropFiles("display.primary", files = listOf(PickedFile("workbench.zip", bytes.size.toLong()) { bytes }))
        window.settle()
        assertNull(skins.problem)
        assertEquals(emptyList(), skins.offer?.check?.issues)
        assertFalse(place.exists(), "only looked at")
        window.click("skin-add")
        window.settle()
        assertEquals("Workbench", skins.current.name)
        assertEquals(listOf("dev.kpui.workbench.zip"), place.list()!!.toList())
        assertTrue(window.coloursOfAKey() > 5)

        val next = calculatorSkins(settings, SkinFolder(JavaFolder(place)))
        val again = open(next)
        assertEquals("Workbench", next.current.name)
        assertTrue(again.coloursOfAKey() > 5)

        // Without its file the skin is there in its colours.
        File(place, "dev.kpui.workbench.zip").writeBytes(byteArrayOf(1, 2, 3))
        val damaged = calculatorSkins(settings, SkinFolder(JavaFolder(place)))
        assertEquals(1, open(damaged).coloursOfAKey())
        assertEquals("Workbench", damaged.current.name)

        next.open()
        next.remove(next.own.single())
        next.close()
        again.settle()
        assertEquals(emptyList(), place.list()!!.toList(), "its file goes with it")
    }

    @Test
    fun everyAppKeepsThem() = kpuiTest {
        for ((app, skins) in mapOf("calculator" to ::calculatorSkins, "phone" to ::phoneSkins, "notes" to ::notesSkins, "launcher" to ::launcherSkins)) {
            val folder = File(place, app)
            val host = skins(SettingsStore.inMemory(), SkinFolder(JavaFolder(folder)))
            val manifest = """{ "format": 1, "app": "$app", "contract": 1, "id": "test", "name": "Test", "tokens": { "colors": { "dark": { "window": "#3a2619", "surface": "#2b1c12", "text": "#ffffff" } } },
                "styles": { "${if (app == "phone") "toggle" else if (app == "notes") "card" else if (app == "launcher") "panel" else "digit"}": { "fill": "#2b1c12", "text": "#ffffff", "image": "walnut.jpg" } } }"""
            val skin = File(place, "skin").also { it.deleteRecursively(); File(it, "assets").mkdirs() }
            File(skin, "manifest.json").writeText(manifest)
            File(sample, "assets/walnut.jpg").copyTo(File(skin, "assets/walnut.jpg"))
            val bytes = zipped(skin)
            val window = open(calculatorSkins())
            host.offer(PickedFile("test.zip", null) { bytes })
            window.settle()
            assertEquals(emptyList(), host.offer?.check?.issues, app)
            host.add()
            window.settle()
            assertEquals("Test", host.current.name, app)
            assertEquals(listOf("test.zip"), folder.list()?.toList(), app)
            host.release()
        }
    }

    @Test
    fun aDesignersFilesAreReadAgainWhenOneHasChanged() = runBlocking {
        sample.copyRecursively(place)
        val skin = DesignedSkin(JavaFolder(place), "manifest.json")
        val first = skin.read()
        assertNotNull(first)
        assertSame(first, skin.read())
        File(place, "assets/glass.png").let { it.writeBytes(it.readBytes() + 0) }
        val second = skin.read()!!
        assertFalse(second.isSame(first))
        File(place, "assets/glass.png").delete()
        assertEquals(5, skin.read()!!.files.size)

        val zip = File(place, "all.ZIP").apply { writeBytes(zipped(sample)) }
        val packed = DesignedSkin(JavaFolder(place), zip.name)
        assertTrue(first.isSame(packed.read()))
        zip.writeBytes(zip.readBytes().copyOf(4000))
        assertFailsWith<SkinFileException> { packed.read() }
        zip.delete()
        assertNull(packed.read())
    }
}
