package dev.kpui.web

import dev.kpui.FontWeight
import kotlinx.coroutines.test.runTest
import kotlin.math.round
import kotlin.test.Test

class HintProbeTest {
    @Test
    fun probe() = runTest {
        val fonts = machineFonts()
        val face = fonts.face(fonts.font(null, FontWeight.Normal, false))
        println("PROBE family ${face.family} upem ${face.upem} widths ${face.hints.metrics(HintingStyle.Latin)!!.widths.toList()} max ${face.hints.metrics(HintingStyle.Latin)!!.maxHeight}")
        for (b in face.hints.metrics(HintingStyle.Latin)!!.blues) println("PROBE blue ref ${b.ref} shoot ${b.shoot} top ${b.top} adj ${b.adjustment}")
        val size = 28f
        for (c in "eHa") {
            val outline = face.outline(c.code)!!
            val hinted = hintVertically(outline, face.upem, size, face.hints.metrics(HintingStyle.Latin)!!)
            for (i in outline.ys.indices) {
                fun r(v: Float) = round(v * 1000) / 1000
                println("PROBE $c $i x ${r(outline.xs[i] * size / face.upem)} y ${r(outline.ys[i] * size / face.upem)} -> ${r(hinted[i])}")
            }
        }
    }
}
