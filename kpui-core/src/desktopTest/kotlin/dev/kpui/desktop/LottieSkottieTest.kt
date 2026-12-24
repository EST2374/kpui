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

    private fun compare(name: String, frames: FloatArray) {
        val text = json(name)
        val animation = Lottie.parse(text)
        val out = File("build/lottie").apply { mkdirs() }
        // All frames are drawn before one fails, so that there are pictures of all of them.
        val wrong = ArrayList<String>()
        for (frame in frames) {
            val ours = kpui(animation, frame)
            val theirs = skottie(text, frame, animation.width, animation.height)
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

    private companion object {
        // How far a channel may be off, of 255, before a pixel counts as wrong.
        const val FAR = 48
    }
}
