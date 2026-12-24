package dev.kpui

/**
 * How a group of drawings mixes with what is under it ([Scene.pushLayer]): the ways that
 * Photoshop, After Effects, SVG and CSS (`mix-blend-mode`) share, by their names there.
 *
 * Where only one of the two has a colour, that colour shows; where both do, the mode makes one
 * of them, per channel for all but [Hue], [Saturation], [Color] and [Luminosity]. [Mask] is
 * different: it cuts.
 */
@ExperimentalKpuiApi
enum class BlendMode {
    /** Laid over what is there. */
    Normal,

    /** The two multiplied: darker, white changes nothing. */
    Multiply,

    /** Their opposites multiplied: brighter, black changes nothing. */
    Screen,

    /** [Multiply] where what is under it is dark, [Screen] where it is bright. */
    Overlay,

    /** The darker of the two. */
    Darken,

    /** The brighter of the two. */
    Lighten,

    /** What is under it made brighter, the more so the brighter the group is. */
    ColorDodge,

    /** What is under it made darker, the more so the darker the group is. */
    ColorBurn,

    /** [Multiply] where the group is dark, [Screen] where it is bright. */
    HardLight,

    /** A gentle [HardLight]. */
    SoftLight,

    /** How far the two are apart. */
    Difference,

    /** [Difference] with less contrast. */
    Exclusion,

    /** The group's hue with the saturation and the brightness of what is under it. */
    Hue,

    /** The group's saturation with the hue and the brightness of what is under it. */
    Saturation,

    /** The group's hue and saturation with the brightness of what is under it. */
    Color,

    /** The group's brightness with the hue and the saturation of what is under it. */
    Luminosity,

    /** The two added up: light on light. */
    Add,

    /**
     * Not a mixture: of what is in the layer around the group so far only that stays which the
     * group covers, as much of it as the group is opaque there. The group itself is not seen.
     * A soft mask is a layer with what is to be cut and in it, last, a layer with the mask.
     */
    Mask,
}
