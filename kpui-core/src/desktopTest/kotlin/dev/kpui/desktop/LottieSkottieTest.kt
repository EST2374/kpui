package dev.kpui.desktop

import dev.kpui.*
import org.jetbrains.skia.Surface
import org.jetbrains.skia.skottie.AnimationBuilder
import org.jetbrains.skia.skottie.AnimationBuilderFlag
import java.io.ByteArrayInputStream
import java.io.File
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Lottie as kpui draws it, frame by frame against Skia's own Lottie player (Skottie): the
 * files in `resources/lottie` (`kpui-core/scripts/lottie_samples.py`) each show a part of the
 * format. Edges are smoothed a little differently, so a frame passes when hardly any pixel is
 * far off; the pictures of both and where they differ are in `build/lottie/`.
 */
class LottieSkottieTest {
    private class Stage(val animation: Lottie, val frame: Float) : View() {
        override fun render(): Element = div {
            size(animation.width.px, animation.height.px)
            canvas { lottie(animation, frame) }.size(animation.width.px, animation.height.px)
        }
    }

    private fun json(name: String): String =
        LottieSkottieTest::class.java.getResource("/lottie/$name.json")!!.readText()

    private fun kpui(animation: Lottie, frame: Float): BufferedImage {
        val window = HeadlessWindow(animation.width, animation.height) { Stage(animation, frame) }
        try {
            return ImageIO.read(ByteArrayInputStream(window.renderPng()))
        } finally {
            window.dispose()
        }
    }

    private fun skottie(json: String, frame: Float, width: Int, height: Int): BufferedImage {
        // The letters' shapes from the file, as kpui draws them, and not a font of this machine.
        val animation = AnimationBuilder(AnimationBuilderFlag.PREFER_EMBEDDED_FONTS).buildFromString(json)
        val surface = Surface.makeRasterN32Premul(width, height)
        surface.canvas.clear(0xFFFFFFFF.toInt())
        animation.seekFrame(frame)
        animation.render(surface.canvas, org.jetbrains.skia.Rect.makeWH(width.toFloat(), height.toFloat()))
        val png = surface.makeImageSnapshot().encodeToData()!!.bytes
        surface.close()
        animation.close()
        return ImageIO.read(ByteArrayInputStream(png))
    }

    /** Holds [name] as kpui draws it against Skottie's frames of the same file, or of [twin], which has to look the same. */
    private fun compare(name: String, frames: FloatArray, twin: String = name) {
        val text = json(name)
        val other = json(twin)
        val animation = Lottie.parse(text)
        val out = File("build/lottie").apply { mkdirs() }
        // All frames are drawn before one fails, so that there are pictures of all of them.
        val wrong = ArrayList<String>()
        for (frame in frames) {
            val ours = kpui(animation, frame)
            val theirs = skottie(other, frame, animation.width, animation.height)
            val diff = BufferedImage(ours.width, ours.height, BufferedImage.TYPE_INT_RGB)
            var far = 0
            var total = 0L
            for (y in 0 until ours.height) for (x in 0 until ours.width) {
                val a = ours.getRGB(x, y)
                val b = theirs.getRGB(x, y)
                var worst = 0
                for (shift in intArrayOf(0, 8, 16)) worst = max(worst, abs(((a shr shift) and 0xFF) - ((b shr shift) and 0xFF)))
                total += worst
                if (worst > FAR) far++
                diff.setRGB(x, y, if (worst > FAR) 0xFF0000 else (255 - worst) * 0x010101)
            }
            val tag = "$name-${frame.toString().replace('.', '_')}"
            ImageIO.write(ours, "png", File(out, "$tag-kpui.png"))
            ImageIO.write(theirs, "png", File(out, "$tag-skottie.png"))
            ImageIO.write(diff, "png", File(out, "$tag-diff.png"))
            val pixels = ours.width * ours.height
            val farShare = far.toFloat() / pixels
            val mean = total.toFloat() / pixels
            println("$tag: ${"%.2f".format(farShare * 100)} % far off, mean ${"%.2f".format(mean)}")
            if (farShare >= 0.01f) wrong.add("$tag: ${"%.2f".format(farShare * 100)} % of the pixels are far from Skottie's (build/lottie/$tag-diff.png)")
            if (mean >= 2.5f) wrong.add("$tag: on average ${"%.2f".format(mean)} off Skottie's")
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun shapesWithEasedKeyframesAndAPathThatChangesItsShape() = compare("shapes", floatArrayOf(0f, 12.5f, 30f, 45f, 59f))

    @Test
    fun trimPathsTogetherAndOneAfterTheOther() = compare("trim", floatArrayOf(0f, 10f, 20.5f, 40f, 59f))

    @Test
    fun aRepeaterParentsACurveAndHeldKeyframes() = compare("repeat", floatArrayOf(0f, 10f, 25f, 37.5f, 55f))

    @Test
    fun precompositionsMovedStretchedAndRemappedInTime() = compare("precomp", floatArrayOf(0f, 10f, 22.5f, 40f, 59f))

    @Test
    fun gradientsAcrossFillsAndStrokesThatAreTurnedAndStretched() = compare("gradients", floatArrayOf(0f, 20f, 40.5f, 59f))

    @Test
    fun dashesAndTheEndsAndCornersOfStrokes() = compare("strokes", floatArrayOf(0f, 17f, 40.5f, 59f))

    @Test
    fun masksThatAddTakeAwayAndBound() = compare("masks", floatArrayOf(0f, 30f, 59f))

    @Test
    fun mattesByOpacityAndByBrightness() = compare("mattes", floatArrayOf(0f, 25f, 59f))

    @Test
    fun layersThatStartElsewhereThanAtFrameZero() = compare("starts", floatArrayOf(0f, 10f, 25.5f, 40f, 59f))

    @Test
    fun textInLinesInABoxAndStroked() = compare("text", floatArrayOf(0f, 25f, 45f, 59f))

    @Test
    fun textAlongAPath() = compare("textpath", floatArrayOf(0f, 13f, 30f, 45.5f, 59f))

    @Test
    fun animatorsThatMoveTheLettersOfAText() = compare("letters", floatArrayOf(0f, 13f, 30f, 45.5f, 59f))

    @Test
    fun fillsByTheEvenOddRule() = compare("evenodd", floatArrayOf(0f, 25f, 59f))

    @Test
    fun mergedPaths() = compare("merge", floatArrayOf(0f, 12.5f, 30f, 45f, 59f))

    @Test
    fun layersThatMixWithThoseBelow() = compare("blend", floatArrayOf(0f, 30f, 59f))

    @Test
    fun effectsThatChangeColours() = compare("effects", floatArrayOf(0f, 30f, 59f))

    @Test
    fun masksThatFadeOutAndAreWiderThanTheirPaths() = compare("softmasks", floatArrayOf(0f, 30f, 59f))

    @Test
    fun shadowsAndBlurs() = compare("shadows", floatArrayOf(0f, 30f, 59f))

    /** Skottie shows no images without a loader, which Skiko does not have: it draws the same pictures as shapes. */
    @Test
    fun imagesUnderEffects() = compare("pictures", floatArrayOf(0f, 13f, 30f, 59f), twin = "pictures-drawn")

    @Test
    fun mattesThatAreImagesOrGradients() = compare("shadedmattes", floatArrayOf(0f, 25f, 59f), twin = "shadedmattes-drawn")

    @Test
    fun blursInOneDirection() = compare("smears", floatArrayOf(0f, 25f, 59f), twin = "smears-drawn")

    @Test
    fun layerStyles() = compare("styles", floatArrayOf(0f, 25f, 59f), twin = "styles-drawn")

    /** Skottie draws no strokes around a layer: what is where on each of the sample's tiles, at a stroke of 5 or 12. */
    @Test
    fun outlinesGoAroundEverythingALayerHolds() {
        val picture = kpui(Lottie.parse(File("src/desktopTest/resources/lottie/outlines.json").readText()), 59f)
        val (page, white, red, blue, green) = listOf(0x8F9DB0, 0xFFFFFF, 0xE8574F, 0x407DD6, 0x4FA37A)
        val tiles = mapOf(
            // Two shapes have one outline, twelve wide, round at the corners.
            "shapes" to listOf(Triple(12, 42, white), Triple(8, 42, page), Triple(40, 42, red), Triple(70, 60, blue), Triple(91, 57, white), Triple(91, 30, page)),
            "hole" to listOf(Triple(117, 50, white), Triple(125, 50, red), Triple(135, 50, white), Triple(150, 50, page)),
            "mask" to listOf(Triple(320, 150, white), Triple(330, 150, blue), Triple(342, 150, white), Triple(350, 150, page), Triple(312, 112, page)),
            "image" to listOf(Triple(110, 120, blue), Triple(102, 150, page), Triple(106, 116, page)),
            "box of a composition" to listOf(Triple(19, 242, white), Triple(62, 262, white), Triple(68, 262, page), Triple(50, 278, white)),
        )
        for ((name, places) in tiles) for ((x, y, color) in places) {
            assertTrue(near(picture.getRGB(x, y), color), "$name: ${(picture.getRGB(x, y) and 0xFFFFFF).toString(16)} at $x, $y, not ${color.toString(16)}")
        }
    }

    private fun near(a: Int, b: Int) = listOf(0, 8, 16).all { abs(((a shr it) and 0xFF) - ((b shr it) and 0xFF)) <= 3 }

    /** A red image of 40 by 40 in the corner of a stage of 80 by 40, on a layer that has [more]. */
    private fun red(more: String): BufferedImage {
        val red = BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB).apply { for (i in 0 until 16) setRGB(i % 4, i / 4, 0xFF0000) }
        val png = java.io.ByteArrayOutputStream().also { ImageIO.write(red, "png", it) }.toByteArray()
        val data = java.util.Base64.getEncoder().encodeToString(png)
        return kpui(
            Lottie.parse(
                """{"fr":30,"ip":0,"op":30,"w":80,"h":40,"assets":[{"id":"i","w":40,"h":40,"u":"","p":"data:image/png;base64,$data","e":1}],
                "layers":[{"ty":2,"ind":1,"refId":"i","ip":0,"op":30,"st":0,"ks":{},$more}]}""",
            ),
            0f,
        )
    }

    private fun BufferedImage.at(vararg places: Pair<Int, Int>): List<Int> = places.map { (x, y) -> getRGB(x, y) and 0xFFFFFF }

    @Test
    fun anImageAndItsShadowAreCutAlongTheMask() {
        val values = listOf("[0,0,1,1]", "255", "90", "30", "0", "0").joinToString(",") { """{"v":{"a":0,"k":$it}}""" }
        val triangle = """{"v":[[0,0],[40,0],[0,40]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"c":true}"""
        val picture = red(
            """"ef":[{"ty":25,"en":1,"ef":[$values]}],"masksProperties":[{"mode":"a","inv":false,"o":{"a":0,"k":100},"pt":{"a":0,"k":$triangle}}]""",
        )
        assertEquals(listOf(0xFF0000, 0x0000FF, 0x0000FF, 0xFFFFFF), picture.at(8 to 8, 50 to 8, 45 to 6, 66 to 32))
    }

    private companion object {
        // How far a channel may be off, of 255, before a pixel counts as wrong.
        const val FAR = 48
    }
}
