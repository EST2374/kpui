package dev.kpui.examples.apps.toolbox

import dev.kpui.*

/**
 * One layer of an [AppIcon]: SVG path data on the 108×108 grid of Android's adaptive icons,
 * filled with [color], or drawn as a line [stroke] units wide.
 */
class AppIconLayer(val path: String, val stroke: Float? = null, val color: Color = Color.White)

/**
 * An app's icon as the phone shows it: a background that blends from [from] at the top left to
 * [to] at the bottom right, and the drawing on it in [layers].
 */
class AppIcon(val from: Color, val to: Color, vararg val layers: AppIconLayer)

/**
 * The icons of the example apps, the drawings of `examples/android/src/main/res/drawable`
 * (`ic_*_background.xml` and `ic_*_foreground.xml`) once more: the desktop cannot read Android's
 * resources. An icon that changes there changes here.
 */
object ToolboxIcons {
    /** `ic_chat`. */
    val Chat = AppIcon(
        rgb(0x2DD4BF), rgb(0x0B8F8C),
        AppIconLayer("M50,28 h24 a6,6 0 0 1 6,6 v16 a6,6 0 0 1 -6,6 v8 l-9,-8 h-15 a6,6 0 0 1 -6,-6 v-16 a6,6 0 0 1 6,-6 z", color = Color.White.withAlpha(0.55f)),
        AppIconLayer("M32,42 h26 a6,6 0 0 1 6,6 v16 a6,6 0 0 1 -6,6 h-15 l-9,8 v-8 h-2 a6,6 0 0 1 -6,-6 v-16 a6,6 0 0 1 6,-6 z"),
    )

    /** `ic_messages`. */
    val Messages = AppIcon(
        rgb(0x5B9DFF), rgb(0x1F5FE0),
        AppIconLayer("M34,32 h40 a8,8 0 0 1 8,8 v22 a8,8 0 0 1 -8,8 h-22 l-12,10 v-10 h-6 a8,8 0 0 1 -8,-8 v-22 a8,8 0 0 1 8,-8 z M38,51 a4,4 0 1 0 8,0 a4,4 0 1 0 -8,0 z M50,51 a4,4 0 1 0 8,0 a4,4 0 1 0 -8,0 z M62,51 a4,4 0 1 0 8,0 a4,4 0 1 0 -8,0 z"),
    )

    /** `ic_phone`. */
    val Phone = AppIcon(
        rgb(0x4ADE80), rgb(0x15994B),
        AppIconLayer("M42.7 51.46c3.02 5.94 7.9 10.79 13.84 13.84l4.62 -4.62c0.57 -0.57 1.41 -0.76 2.14 -0.5 2.35 0.78 4.89 1.2 7.5 1.2 1.16 0 2.1 0.95 2.1 2.1V70.8c0 1.16 -0.95 2.1 -2.1 2.1 -19.72 0 -35.7 -15.98 -35.7 -35.7 0 -1.16 0.95 -2.1 2.1 -2.1h7.35c1.16 0 2.1 0.95 2.1 2.1 0 2.62 0.42 5.15 1.2 7.5 0.23 0.73 0.06 1.55 -0.53 2.14l-4.62 4.62z"),
    )

    /** `ic_music`. */
    val Music = AppIcon(
        rgb(0xFF6B9A), rgb(0xD6295F),
        AppIconLayer("M32,70 a8,8 0 1 0 16,0 a8,8 0 1 0 -16,0 z"),
        AppIconLayer("M60,64 a8,8 0 1 0 16,0 a8,8 0 1 0 -16,0 z"),
        AppIconLayer("M44,36 h4 v34 h-4 z M72,28 h4 v36 h-4 z M44,36 L76,28 V36 L44,44 z"),
    )

    /** `ic_photos`; the hills run the other way round than there, where the fill rule is even-odd, to stay a hole here. */
    val Photos = AppIcon(
        rgb(0xFFC24B), rgb(0xF07D0C),
        AppIconLayer("M37,32 h34 a9,9 0 0 1 9,9 v26 a9,9 0 0 1 -9,9 h-34 a9,9 0 0 1 -9,-9 v-26 a9,9 0 0 1 9,-9 z M33,71 L75,71 L64,56 L57,63 L48,52 z M61,44 a5,5 0 1 0 10,0 a5,5 0 1 0 -10,0 z"),
    )

    /** `ic_camera`. */
    val Camera = AppIcon(
        rgb(0x4A5560), rgb(0x1E2429),
        AppIconLayer("M32,43 h9 l4,-6 h18 l4,6 h9 v28 h-44 z", stroke = 4f),
        AppIconLayer("M54,47 a9,9 0 1,1 0,18 a9,9 0 1,1 0,-18 z", stroke = 4f),
    )

    /** `ic_notes`. */
    val Notes = AppIcon(
        rgb(0x4FB283), rgb(0x1F6E47),
        AppIconLayer("M44,32 h30 v36 a8,8 0 0 1 -8,8 h-30 a8,8 0 0 1 -8,-8 v-28 a8,8 0 0 1 8,-8 z", stroke = 4f),
        AppIconLayer("M37,46 l4,4 7,-7 M54,47 h12 M37,62 h29", stroke = 4f),
    )

    /** `ic_files`. */
    val Files = AppIcon(
        rgb(0xE9B44C), rgb(0xB9792A),
        AppIconLayer("M30,40 a6,6 0 0 1 6,-6 h12 l5,6 h25 v28 a6,6 0 0 1 -6,6 h-36 a6,6 0 0 1 -6,-6 z", stroke = 4f),
        AppIconLayer("M30,47 h48", stroke = 4f),
    )

    /** `ic_calculator`. */
    val Calculator = AppIcon(
        rgb(0x4FB283), rgb(0x1F6E47),
        AppIconLayer("M42,34 v16 M34,42 h16 M58,42 h16 M36,60 l12,12 M48,60 l-12,12 M58,62 h16 M58,70 h16", stroke = 4.5f),
    )

    /** `ic_clock`. */
    val Clock = AppIcon(
        rgb(0x3A3F47), rgb(0x16181C),
        AppIconLayer("M54,32 a22,22 0 1,1 0,44 a22,22 0 1,1 0,-44 z", stroke = 4f),
        AppIconLayer("M54,54 L45,47", stroke = 4.5f),
        AppIconLayer("M54,54 L66,44", stroke = 4f, color = rgb(0x4FB283)),
    )

    /** `ic_health`. */
    val Health = AppIcon(
        rgb(0xEE8078), rgb(0xB4384F),
        AppIconLayer("M54,76 L35.4,57.4 a11.8,11.8 0 0 1 16.7,-16.7 l1.9,1.9 1.9,-1.9 a11.8,11.8 0 0 1 16.7,16.7 z", stroke = 4f),
        AppIconLayer("M41,55 h6 l4,-6 5,11 3.5,-5 H67", stroke = 4f),
    )

    /** `ic_calendar`. */
    val Calendar = AppIcon(
        rgb(0x4FB283), rgb(0x1F6E47),
        AppIconLayer("M40,36 h28 a8,8 0 0 1 8,8 v22 a8,8 0 0 1 -8,8 h-28 a8,8 0 0 1 -8,-8 v-22 a8,8 0 0 1 8,-8 z M32,48 h44 M43,31 v9 M65,31 v9", stroke = 4f),
        AppIconLayer("M59,56 h8 v8 h-8 z"),
    )

    /** `ic_weather`. */
    val Weather = AppIcon(
        rgb(0x6FB3E0), rgb(0x2E6FA8),
        AppIconLayer("M44,34 a10,10 0 1 1 -10,10 M44,24 v-3 M24,44 h-3 M29.9,29.9 l-2.1,-2.1 M58.1,29.9 l2.1,-2.1 M29.9,58.1 l-2.1,2.1", stroke = 4f),
        AppIconLayer("M42,78 h33 a11,11 0 0 0 1.2,-21.9 A16,16 0 0 0 46,57.6 A10.5,10.5 0 0 0 42,78 z", stroke = 4f),
    )

    /** `ic_maps`. */
    val Maps = AppIcon(
        rgb(0x3FA873), rgb(0x15573A),
        AppIconLayer("M34,66 l12,-5 l16,5 l12,-5 v14 l-12,5 l-16,-5 l-12,5 z M46,61 v14 M62,66 v14", stroke = 4f),
        AppIconLayer("M54,60 c0,0 -11,-10 -11,-19 a11,11 0 0 1 22,0 c0,9 -11,19 -11,19 z", stroke = 4f),
        AppIconLayer("M54,41 m-3.5,0 a3.5,3.5 0 1 0 7,0 a3.5,3.5 0 1 0 -7,0"),
    )

    /** `ic_pdf`. */
    val Pdf = AppIcon(
        rgb(0xDD6B60), rgb(0x93302A),
        AppIconLayer("M38,30 h22 l12,12 v36 h-34 z M60,30 v12 h12", stroke = 4f),
        AppIconLayer("M45,52 h20 M45,60 h20 M45,68 h12", stroke = 4f),
    )

    /** `ic_settings`. */
    val Settings = AppIcon(
        rgb(0x6F93C9), rgb(0x34527F),
        AppIconLayer("M34,40 h22 M70,40 h4 M34,54 h4 M52,54 h22 M34,68 h16 M64,68 h10", stroke = 4.5f),
        AppIconLayer("M63,35 a5,5 0 1,0 0.01,0 z M45,49 a5,5 0 1,0 0.01,0 z M57,63 a5,5 0 1,0 0.01,0 z", stroke = 4.5f),
    )

    /** `ic_launcher`. */
    val Launcher = AppIcon(
        rgb(0x6E7491), rgb(0x2E3248),
        AppIconLayer("M30,36 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
        AppIconLayer("M48,36 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
        AppIconLayer("M66,36 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
        AppIconLayer("M30,54 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
        AppIconLayer("M48,54 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
        AppIconLayer("M66,54 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
        AppIconLayer("M30,72 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
        AppIconLayer("M48,72 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
        AppIconLayer("M66,72 a6,6 0 1 0 12,0 a6,6 0 1 0 -12,0 z"),
    )

    /** `ic_editor`. */
    val Editor = AppIcon(
        rgb(0x3F4A56), rgb(0x1E252D),
        AppIconLayer("M44,38 L47,41 L36,54 L47,67 L44,70 L30,54 z"),
        AppIconLayer("M64,38 L61,41 L72,54 L61,67 L64,70 L78,54 z"),
        AppIconLayer("M57,34 L61,35 L51,74 L47,73 z", color = rgb(0x6CC894)),
    )

    /** `ic_logs`. */
    val Logs = AppIcon(
        rgb(0x4A4A48), rgb(0x1F1F1F),
        AppIconLayer("M34,40 h6 M46,40 h28 M34,50 h6 M46,50 h20 M34,68 h6 M46,68 h24", stroke = 4f),
        AppIconLayer("M34,59 h6 M46,59 h30", stroke = 4f, color = rgb(0x5CC28A)),
    )

    /** `ic_viewer`. */
    val Viewer = AppIcon(
        rgb(0x7C6BF0), rgb(0x3E2FA8),
        AppIconLayer("M54,30 L76,42 L54,54 L32,42 z", color = Color.White),
        AppIconLayer("M32,46 L52,57 V80 L32,69 z", color = Color.White.withAlpha(0.7f)),
        AppIconLayer("M76,46 L56,57 V80 L76,69 z", color = Color.White.withAlpha(0.45f)),
    )

    /** The installer's, which has no Android icon: a phone and an arrow down into it. */
    val Installer = AppIcon(
        rgb(0x3FA56B), rgb(0x1F6B43),
        AppIconLayer("M40,28 h28 a5,5 0 0 1 5,5 v42 a5,5 0 0 1 -5,5 h-28 a5,5 0 0 1 -5,-5 v-42 a5,5 0 0 1 5,-5 z", stroke = 4f),
        AppIconLayer("M54,38 v22 M46,52 l8,8 l8,-8", stroke = 4f),
        AppIconLayer("M50,72 h8", stroke = 4f, color = Color.White.withAlpha(0.6f)),
    )

    /** `ic_database`. */
    val Database = AppIcon(
        rgb(0x2E8B57), rgb(0x1E5E3B),
        AppIconLayer("M34,38 a20,6 0 1 0 40,0 a20,6 0 1 0 -40,0 M34,38 v32 a20,6 0 0 0 40,0 v-32 M34,54 a20,6 0 0 0 40,0", stroke = 4f),
    )

    /** `ic_gallery`. */
    val Gallery = AppIcon(
        rgb(0x8B6CFF), rgb(0x5B34F0),
        AppIconLayer("M36,30 h10 a6,6 0 0 1 6,6 v10 a6,6 0 0 1 -6,6 h-10 a6,6 0 0 1 -6,-6 v-10 a6,6 0 0 1 6,-6 z"),
        AppIconLayer("M62,30 h10 a6,6 0 0 1 6,6 v10 a6,6 0 0 1 -6,6 h-10 a6,6 0 0 1 -6,-6 v-10 a6,6 0 0 1 6,-6 z", color = Color.White.withAlpha(0.6f)),
        AppIconLayer("M36,56 h10 a6,6 0 0 1 6,6 v10 a6,6 0 0 1 -6,6 h-10 a6,6 0 0 1 -6,-6 v-10 a6,6 0 0 1 6,-6 z", color = Color.White.withAlpha(0.6f)),
        AppIconLayer("M62,56 h10 a6,6 0 0 1 6,6 v10 a6,6 0 0 1 -6,6 h-10 a6,6 0 0 1 -6,-6 v-10 a6,6 0 0 1 6,-6 z"),
    )

    /** The toolbox itself, which the phone has no icon for: a box with a handle and a clasp. */
    val Toolbox = AppIcon(
        rgb(0x4FB283), rgb(0x1F6E47),
        AppIconLayer("M44,40 v-4 a4,4 0 0 1 4,-4 h12 a4,4 0 0 1 4,4 v4", stroke = 4f),
        AppIconLayer("M33,40 h42 a4,4 0 0 1 4,4 v26 a4,4 0 0 1 -4,4 h-42 a4,4 0 0 1 -4,-4 v-26 a4,4 0 0 1 4,-4 z", stroke = 4f),
        AppIconLayer("M29,54 h17 M62,54 h17 M46,50 h16 v8 h-16 z", stroke = 4f),
    )
}

/**
 * [icon] as a tile [side] wide. The phone shows the middle two thirds of an adaptive icon's
 * grid, the rest is room for its masks; so does this, under corners rounded by [radius].
 */
fun appIcon(icon: AppIcon, side: Px, radius: Px = Px(side.value * 0.28f)): Div = div {
    size(side); flexNone(); relative(); overflowHidden(); rounded(radius)
    bg(linearGradient(45f, icon.from, icon.to))
    val whole = Px(side.value * ADAPTIVE_GRID / ADAPTIVE_SHOWN)
    val outside = Px((side.value - whole.value) / 2f)
    for (layer in icon.layers) {
        icon(layer.path, viewBox = ADAPTIVE_GRID) {
            absolute(); left(outside); top(outside); size(whole); color(layer.color)
            layer.stroke?.let { stroke(it) }
        }
    }
}

/** Adds an [appIcon] to this element. */
fun ParentElement.appIcon(icon: AppIcon, side: Px, radius: Px = Px(side.value * 0.28f)): Div =
    add(dev.kpui.examples.apps.toolbox.appIcon(icon, side, radius))

/** The side of an adaptive icon's grid, and of the part of it a launcher shows. */
private const val ADAPTIVE_GRID = 108f
private const val ADAPTIVE_SHOWN = 72f
