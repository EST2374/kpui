package dev.kpui.examples.apps.launcher

import dev.kpui.*

/**
 * The wallpaper behind the home screen, where the system draws it and the launcher is a window
 * over it (Android): what the launcher tells it, so that a wide picture moves with the pages, a
 * live one can answer a tap, and it goes out of focus behind the drawer. Every call comes on the
 * UI thread; [pagesAt] and [covered] come with every frame of a swipe, so they have to be cheap.
 */
interface WallpaperHost {
    /**
     * Where the home screen's pages stand: [position] counts them from the first, so 1.5 is
     * halfway from the second page to the third, and it is below 0 or above the last page while a
     * finger pulls past an end. [pages] is how many there are. [WallpaperShift] makes of the two
     * what Android's wallpapers expect.
     */
    fun pagesAt(position: Float, pages: Int) {}

    /** A free place of the home screen was tapped at [at], in the window's pixels as kpui counts them. */
    fun tapped(at: Point) {}

    /** An app or a widget was dropped onto the home screen at [at]. */
    fun dropped(at: Point) {}

    /**
     * How far the drawer has come over the wallpaper, from 0 (the home screen) to 1 (the drawer
     * is open). The launcher darkens the wallpaper itself; a host that can takes it out of focus too.
     * In a skin whose drawer hides the wallpaper it stays 0: there is nothing to see of it.
     */
    fun covered(amount: Float) {}
}

/**
 * Where a wallpaper wider than the screen stands for a place of the home screen's pages, as a
 * part of the way from its left edge (0) to its right one (1): what Android's
 * `WallpaperManager.setWallpaperOffsets` takes.
 */
object WallpaperShift {
    /**
     * The fewest pages the picture's width is spread over. With two pages one swipe would carry
     * the picture from one edge to the other; Android's own launcher counts the same way.
     */
    const val MIN_SPAN = 4

    /** How far the picture moves from one page to the next: what `setWallpaperOffsetSteps` takes. */
    fun step(pages: Int): Float = 1f / (maxOf(pages, MIN_SPAN) - 1)

    /**
     * Where the picture stands with the pages at [position] of [pages] ([WallpaperHost.pagesAt]).
     * Pulled past an end the pages give way, the picture stays at its edge.
     */
    fun at(position: Float, pages: Int): Float =
        position.coerceIn(0f, (pages - 1).coerceAtLeast(0).toFloat()) * step(pages)
}
