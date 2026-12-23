package dev.kpui.native

import dev.kpui.ExperimentalKpuiApi

/** Where in the desktop's stack a layer lies, from the wallpaper up to what covers full-screen windows. */
@ExperimentalKpuiApi
enum class LayerLevel { Background, Bottom, Top, Overlay }

/** An edge of the screen a layer is anchored to. */
@ExperimentalKpuiApi
enum class LayerEdge { Top, Bottom, Left, Right }

/** When a layer gets the keyboard: never, always while it shows, or when it is clicked, as a window. */
@ExperimentalKpuiApi
enum class LayerKeyboard { None, Exclusive, OnDemand }

/**
 * A window that belongs to the desktop itself, as bars, docks, wallpapers and notifications do
 * (Wayland's wlr-layer-shell). Open one with [ApplicationScope.layer]:
 *
 * ```
 * layer(LayerOptions("bar", height = 40, reserve = 40, edges = setOf(LayerEdge.Top, LayerEdge.Left, LayerEdge.Right))) { BarView() }
 * ```
 */
@ExperimentalKpuiApi
class LayerOptions(
    /** What the compositor's rules know the layer by (its namespace). */
    val name: String,
    val level: LayerLevel = LayerLevel.Top,
    /** The edges it holds on to; two opposite ones stretch a size of 0 between them. */
    val edges: Set<LayerEdge> = emptySet(),
    /** The size in logical pixels; 0 is as wide or high as [edges] make it. */
    val width: Int = 0,
    val height: Int = 0,
    /**
     * How much room along its edge windows leave free for it; 0 moves it out of the way of other
     * layers' room, -1 ignores that room, as a wallpaper does.
     */
    val reserve: Int = 0,
    val keyboard: LayerKeyboard = LayerKeyboard.None,
)
