package dev.kpui.shell

import dev.kpui.*

/** The Lottie somebody chose for the desktop. It moves as the weather's scene does, only while [ShellModel.sceneMoves]. */
internal class AnimationView(private val model: ShellModel, private val screen: String) : View() {
    /** Milliseconds of it that were played so far, and when the last picture of it was drawn; -1 while it stands still. */
    private var played = 0L
    private var drawnNanos = -1L
    private var shown: Lottie? = null

    override fun render(): Element = div {
        val animation = model.animated
        val moves = model.sceneMoves(screen)
        if (animation !== shown) { shown = animation; played = 0L; drawnNanos = -1L }
        absolute(); inset(0.px); row(); center()
        // As large as there is room for with its own proportions.
        val ratio = animation.width.toFloat() / animation.height
        canvas({ if (ratio >= 1f) wFull() else hFull(); aspectRatio(ratio); drop(20f); overflowHidden() }) {
            if (moves) {
                if (drawnNanos >= 0L) played += (frameTimeNanos - drawnNanos) / 1_000_000L
                drawnNanos = frameTimeNanos
                nextFrame(1000L / FPS)
            } else drawnNanos = -1L
            lottie(animation, animation.frameAt(played))
        }
    }

    private companion object {
        /** Most files have 60 frames a second. Each costs a picture of the whole background, and half of them look the same. */
        const val FPS = 30
    }
}
