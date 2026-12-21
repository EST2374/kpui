package dev.kpui.examples.desktop

import dev.kpui.Image
import dev.kpui.examples.apps.maps.DarkMap
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface

private val darkFilter: ColorFilter = DarkMap.matrix.let { m ->
    ColorFilter.makeMatrix(
        ColorMatrix(
            m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8], m[9],
            m[10], m[11], m[12], m[13], m[14], m[15], m[16], m[17], m[18], m[19],
        ),
    )
}

/**
 * A map tile's bytes as the dark map shows them (the maps app's `MapsPlatform.darkTiles` on the
 * desktop): decoded and drawn once through [DarkMap.matrix], so that a frame draws it as any
 * other picture.
 */
internal fun darkTile(bytes: ByteArray): Image? {
    val light = org.jetbrains.skia.Image.makeFromEncoded(bytes)
    val surface = Surface.makeRasterN32Premul(light.width, light.height)
    Paint().use { paint ->
        paint.colorFilter = darkFilter
        surface.canvas.drawImage(light, 0f, 0f, paint)
    }
    val dark = surface.makeImageSnapshot()
    surface.close()
    light.close()
    return Image(dark.width, dark.height, dark)
}
