package dev.kpui.editor.svg

import dev.kpui.Color
import kotlin.math.abs
import kotlin.math.roundToInt

/** Reads the ways CSS writes a colour. */
internal object SvgColors {
    /** The colour [text] says, or `null` for one that is none (`none`, a mistake, a colour space of its own). */
    fun read(text: String): Color? {
        val value = text.trim().lowercase()
        if (value.startsWith("#")) return hex(value.substring(1))
        val open = value.indexOf('(')
        if (open < 0) return if (value == "transparent") Color.Transparent else names[value]?.let { Color(0xFF000000.toInt() or it) }
        if (!value.endsWith(")")) return null
        val parts = value.substring(open + 1, value.length - 1).split(' ', ',', '/', '\t', '\n').filter { it.isNotEmpty() }
        if (parts.size !in 3..4) return null
        val alpha = if (parts.size == 4) (share(parts[3], 1f) ?: return null) else 1f
        return when (value.substring(0, open).trimEnd()) {
            "rgb", "rgba" -> {
                val (r, g, b) = parts.take(3).map { share(it, 255f) ?: return null }
                of(r, g, b, alpha)
            }
            "hsl", "hsla" -> {
                val hue = parts[0].removeSuffix("deg").toFloatOrNull() ?: return null
                hsl(hue, share(parts[1], 100f) ?: return null, share(parts[2], 100f) ?: return null, alpha)
            }
            else -> null
        }
    }

    // From 0 to 1, written as a part of a hundred or of [whole].
    private fun share(text: String, whole: Float): Float? =
        (if (text.endsWith("%")) text.dropLast(1).toFloatOrNull()?.div(100f) else text.toFloatOrNull()?.div(whole))?.coerceIn(0f, 1f)

    private fun of(r: Float, g: Float, b: Float, alpha: Float): Color {
        fun byte(part: Float) = (part * 255f).roundToInt()
        return Color((byte(alpha) shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b))
    }

    private fun hsl(degrees: Float, saturation: Float, lightness: Float, alpha: Float): Color? {
        if (degrees.isNaN() || degrees.isInfinite()) return null
        val hue = degrees.mod(360f) / 60f
        val chroma = (1f - abs(2f * lightness - 1f)) * saturation
        val second = chroma * (1f - abs(hue % 2f - 1f))
        val least = lightness - chroma / 2f
        val (r, g, b) = when (hue.toInt()) {
            0 -> Triple(chroma, second, 0f)
            1 -> Triple(second, chroma, 0f)
            2 -> Triple(0f, chroma, second)
            3 -> Triple(0f, second, chroma)
            4 -> Triple(second, 0f, chroma)
            else -> Triple(chroma, 0f, second)
        }
        return of(r + least, g + least, b + least, alpha)
    }

    private fun hex(digits: String): Color? {
        if (digits.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        val full = when (digits.length) {
            3, 4 -> buildString { for (digit in digits) append(digit).append(digit) }
            6, 8 -> digits
            else -> return null
        }
        val rgb = full.substring(0, 6).toInt(16)
        val alpha = if (full.length == 8) full.substring(6).toInt(16) else 255
        return Color((alpha shl 24) or rgb)
    }

    private val names: Map<String, Int> by lazy {
        NAMED.split(' ', '\n').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=').toInt(16) }
    }

    private const val NAMED = """
aliceblue=f0f8ff antiquewhite=faebd7 aqua=00ffff aquamarine=7fffd4 azure=f0ffff beige=f5f5dc bisque=ffe4c4 black=000000
blanchedalmond=ffebcd blue=0000ff blueviolet=8a2be2 brown=a52a2a burlywood=deb887 cadetblue=5f9ea0 chartreuse=7fff00
chocolate=d2691e coral=ff7f50 cornflowerblue=6495ed cornsilk=fff8dc crimson=dc143c cyan=00ffff darkblue=00008b darkcyan=008b8b
darkgoldenrod=b8860b darkgray=a9a9a9 darkgreen=006400 darkgrey=a9a9a9 darkkhaki=bdb76b darkmagenta=8b008b darkolivegreen=556b2f
darkorange=ff8c00 darkorchid=9932cc darkred=8b0000 darksalmon=e9967a darkseagreen=8fbc8f darkslateblue=483d8b
darkslategray=2f4f4f darkslategrey=2f4f4f darkturquoise=00ced1 darkviolet=9400d3 deeppink=ff1493 deepskyblue=00bfff
dimgray=696969 dimgrey=696969 dodgerblue=1e90ff firebrick=b22222 floralwhite=fffaf0 forestgreen=228b22 fuchsia=ff00ff
gainsboro=dcdcdc ghostwhite=f8f8ff gold=ffd700 goldenrod=daa520 gray=808080 green=008000 greenyellow=adff2f grey=808080
honeydew=f0fff0 hotpink=ff69b4 indianred=cd5c5c indigo=4b0082 ivory=fffff0 khaki=f0e68c lavender=e6e6fa lavenderblush=fff0f5
lawngreen=7cfc00 lemonchiffon=fffacd lightblue=add8e6 lightcoral=f08080 lightcyan=e0ffff lightgoldenrodyellow=fafad2
lightgray=d3d3d3 lightgreen=90ee90 lightgrey=d3d3d3 lightpink=ffb6c1 lightsalmon=ffa07a lightseagreen=20b2aa lightskyblue=87cefa
lightslategray=778899 lightslategrey=778899 lightsteelblue=b0c4de lightyellow=ffffe0 lime=00ff00 limegreen=32cd32 linen=faf0e6
magenta=ff00ff maroon=800000 mediumaquamarine=66cdaa mediumblue=0000cd mediumorchid=ba55d3 mediumpurple=9370db
mediumseagreen=3cb371 mediumslateblue=7b68ee mediumspringgreen=00fa9a mediumturquoise=48d1cc mediumvioletred=c71585
midnightblue=191970 mintcream=f5fffa mistyrose=ffe4e1 moccasin=ffe4b5 navajowhite=ffdead navy=000080 oldlace=fdf5e6 olive=808000
olivedrab=6b8e23 orange=ffa500 orangered=ff4500 orchid=da70d6 palegoldenrod=eee8aa palegreen=98fb98 paleturquoise=afeeee
palevioletred=db7093 papayawhip=ffefd5 peachpuff=ffdab9 peru=cd853f pink=ffc0cb plum=dda0dd powderblue=b0e0e6 purple=800080
rebeccapurple=663399 red=ff0000 rosybrown=bc8f8f royalblue=4169e1 saddlebrown=8b4513 salmon=fa8072 sandybrown=f4a460
seagreen=2e8b57 seashell=fff5ee sienna=a0522d silver=c0c0c0 skyblue=87ceeb slateblue=6a5acd slategray=708090 slategrey=708090
snow=fffafa springgreen=00ff7f steelblue=4682b4 tan=d2b48c teal=008080 thistle=d8bfd8 tomato=ff6347 turquoise=40e0d0
violet=ee82ee wheat=f5deb3 white=ffffff whitesmoke=f5f5f5 yellow=ffff00 yellowgreen=9acd32
"""
}
