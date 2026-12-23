package dev.kpui.examples.apps.chat

import dev.kpui.*

/** The pictures people send each other here, drawn, as the apps ship no images. [label] is for who can't see them. */
enum class SamplePicture(val label: String, internal val sky: Color, internal val light: Color, internal val far: Color, internal val near: Color) {
    Lake("A lake between mountains", rgb(0xCFE4EA), rgb(0xFFF0C9), rgb(0x90AEB4), rgb(0x4D7A57)),
    Dunes("Dunes in the evening", rgb(0xDBA45A), rgb(0xF2D19B), rgb(0xB9813E), rgb(0x8E6A37)),
    Sea("The sea at noon", rgb(0x5E9DB1), rgb(0xA8D2DC), rgb(0x3F7387), rgb(0x44697A)),
    Dusk("Hills at dusk", rgb(0x80679C), rgb(0xB7A3CB), rgb(0x5F4B78), rgb(0x54466B)),
    Forest("A forest in the morning", rgb(0x5C8D63), rgb(0xA6CBA2), rgb(0x44704B), rgb(0x3C5F42)),
}

/** Draws [picture] over the whole canvas, whatever its size. */
internal fun PaintScope.paint(picture: SamplePicture) {
    quad(Rect(0f, 0f, width, height), picture.sky)
    if (picture == SamplePicture.Lake) paintLake(picture) else paintHills(picture)
}

private fun PaintScope.shape(color: Color, vararg points: Float) {
    val path = Path().moveTo(points[0] * width, points[1] * height)
    for (i in 2 until points.size step 2) path.lineTo(points[i] * width, points[i + 1] * height)
    path(path.close(), fill = color)
}

private fun PaintScope.paintLake(picture: SamplePicture) {
    val w = width
    val h = height
    circle(w * 0.755f, h * 0.175f, h * 0.085f, picture.light)
    shape(picture.far, 0f, 0.46f, 0.145f, 0.24f, 0.255f, 0.38f, 0.40f, 0.125f, 0.575f, 0.42f, 0.715f, 0.265f, 1f, 0.52f, 1f, 0.62f, 0f, 0.62f)
    // The mountain's side in the shade.
    shape(rgb(0x749599), 0.40f, 0.125f, 0.575f, 0.42f, 0.47f, 0.35f, 0.43f, 0.42f, 0.385f, 0.32f)
    path(
        Path().moveTo(0f, h * 0.55f).cubicTo(w * 0.25f, h * 0.42f, w * 0.45f, h * 0.50f, w * 0.60f, h * 0.57f)
            .cubicTo(w * 0.75f, h * 0.62f, w * 0.88f, h * 0.56f, w, h * 0.51f).lineTo(w, h * 0.66f).lineTo(0f, h * 0.66f).close(),
        fill = picture.near,
    )
    quad(Rect(0f, h * 0.63f, w, h * 0.37f), rgb(0x5E9DB1))
    val glint = Color.White.withAlpha(0.45f)
    val thick = h * 0.014f
    line(w * 0.12f, h * 0.705f, w * 0.36f, h * 0.705f, glint, thick)
    line(w * 0.46f, h * 0.77f, w * 0.79f, h * 0.77f, glint, thick)
    line(w * 0.23f, h * 0.82f, w * 0.42f, h * 0.82f, glint, thick)
    val shore = rgb(0x40694A)
    path(Path().moveTo(w * 0.57f, h).cubicTo(w * 0.70f, h * 0.80f, w * 0.85f, h * 0.73f, w, h * 0.72f).lineTo(w, h).close(), fill = shore)
    path(Path().moveTo(w * 0.72f, h).cubicTo(w * 0.80f, h * 0.88f, w * 0.90f, h * 0.84f, w, h * 0.82f).lineTo(w, h * 0.90f).cubicTo(w * 0.92f, h * 0.91f, w * 0.88f, h * 0.95f, w * 0.85f, h).close(), fill = rgb(0xE5D3A7))
    val tree = rgb(0x2C503A)
    shape(tree, 0.86f, 0.77f, 0.885f, 0.61f, 0.915f, 0.76f)
    shape(tree, 0.915f, 0.75f, 0.945f, 0.52f, 0.98f, 0.73f)
}

private fun PaintScope.paintHills(picture: SamplePicture) {
    circle(width * 0.72f, height * 0.26f, minOf(width, height) * 0.30f, picture.light)
    shape(picture.far, 0.30f, 1f, 0.78f, 0.60f, 1f, 0.78f, 1f, 1f)
    shape(picture.near, 0f, 0.82f, 0.36f, 0.50f, 0.72f, 0.88f, 0.80f, 1f, 0f, 1f)
}
