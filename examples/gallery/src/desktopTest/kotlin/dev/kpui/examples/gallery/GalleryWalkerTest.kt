package dev.kpui.examples.gallery

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The figure of the 3D section: a file that Blender wrote (`models/walker.py`), read by
 * `Model3D.gltf`, and what its walk costs a frame.
 */
class GalleryWalkerTest {
    @Test
    fun theFileIsRead() {
        val model = WalkerModel.model
        assertTrue(model.triangleCount in 1000..2000, "${model.triangleCount} triangles")
        for (bone in listOf("Hips", "Head", "UpperArm.R", "LowerLeg.L", "Foot.R")) {
            assertTrue(bone in model.nodeNames, "$bone is among ${model.nodeNames}")
        }
        val walk = assertNotNull(model.animation("Walk"))
        val wave = assertNotNull(model.animation("Wave"))
        assertTrue(walk.duration > 0.9f && walk.duration < 1.1f, "a walk cycle of ${walk.duration} s")
        assertTrue(wave.duration > walk.duration)
        // It stands on the ground, 1.8 high, as it was modelled.
        assertTrue(model.min.y > -0.05f && model.max.y > 1.6f && model.max.y < 2f, "from ${model.min} to ${model.max}")
    }

    @Test
    fun walkingMovesItsFeetAndWavingItsHand() {
        val model = WalkerModel.model
        val pose = model.pose()
        val foot = Transform3D()
        val hand = Transform3D()
        assertTrue(pose.nodeTransform("Foot.L", foot) && pose.nodeTransform("LowerArm.R", hand))
        val footAtRest = foot.apply(Point3D.Origin)
        val handAtRest = hand.apply(Point3D.Origin)

        val walk = model.animation("Walk")!!
        pose.rest().animate(walk, walk.duration / 4)
        pose.nodeTransform("Foot.L", foot)
        val stepping = foot.apply(Point3D.Origin)
        assertTrue(distance(footAtRest, stepping) > 0.05f, "the foot went from $footAtRest to $stepping")

        // The wave leaves the legs to the walk and lifts the arm.
        val wave = model.animation("Wave")!!
        pose.animate(wave, wave.duration / 2)
        pose.nodeTransform("Foot.L", foot)
        pose.nodeTransform("LowerArm.R", hand)
        assertTrue(distance(stepping, foot.apply(Point3D.Origin)) < 0.001f, "the wave moved a foot")
        val waving = hand.apply(Point3D.Origin)
        assertTrue(waving.y > handAtRest.y + 0.1f, "the forearm went from $handAtRest to $waving")
    }

    private fun distance(a: Point3D, b: Point3D): Float {
        val x = a.x - b.x
        val y = a.y - b.y
        val z = a.z - b.z
        return kotlin.math.sqrt(x * x + y * y + z * z)
    }

    @Test
    fun theSliderWalksItAndTheSwitchLetsItWalkByItself() {
        val host = HeadlessWindow(390, 3600) { GalleryView() }
        try {
            val standing = host.renderPng()
            val slider = host.boundsOf("walk")
            host.click(slider.x + slider.width * 0.2f, slider.y + slider.height / 2)
            val further = host.renderPng()
            assertFalse(standing.contentEquals(further), "the figure is somewhere else")
            assertFalse(host.frameRequested, "and stands until it is moved again")

            host.click("walk-by-itself")
            host.renderFrame()
            assertTrue(host.frameRequested, "walking by itself, it asks for frame after frame")
            host.click("walk-by-itself")
            host.renderPng()
            assertFalse(host.frameRequested)
        } finally {
            host.dispose()
        }
    }

    /** Only the figure, in a new pose every frame. */
    private class Walk : View() {
        val pose = WalkerModel.model.pose()
        val walk = WalkerModel.model.animation("Walk")!!
        val place = Transform3D()
        var seconds by state(0f)
        var shown by state(true)

        override fun render() = div {
            sizeFull()
            val at = seconds
            val figure = shown
            canvas({ sizeFull() }) {
                val camera = Camera(Point3D(0f, 1.2f, 5f), target = Point3D(0f, 0.9f, 0f), fieldOfView = 34f)
                scene3d(camera, LIGHT) {
                    if (figure) {
                        pose.rest().animate(walk, at)
                        model(pose, place.reset().rotateY(40f), castsShadow = true)
                    }
                }
            }
        }

        companion object {
            val LIGHT = Lighting(direction = Point3D(-0.6f, 1f, 0.5f), shadows = CastShadows(softness = 0.3f))
        }
    }

    private fun allocatedBytes(): Long {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return bean.currentThreadAllocatedBytes
    }

    /** What a frame allocates and takes, the medians of [frames] frames. */
    private fun HeadlessWindow.measure(view: Walk, frames: Int = 41): Pair<Long, Long> {
        val bytes = LongArray(frames)
        val nanos = LongArray(frames)
        for (i in 0 until frames) {
            view.seconds += 1f / 60
            val before = allocatedBytes()
            val start = System.nanoTime()
            window.draw(width.toFloat(), height.toFloat(), scale, 0L)
            nanos[i] = System.nanoTime() - start
            bytes[i] = allocatedBytes() - before
        }
        bytes.sort()
        nanos.sort()
        return bytes[frames / 2] to nanos[frames / 2]
    }

    @Test
    fun aStepAllocatesNothing() {
        val view = Walk()
        val host = HeadlessWindow(300, 300) { view }
        try {
            repeat(30) { view.seconds += 1f / 60; host.renderFrame() }
            val (walking, time) = host.measure(view)
            // The same window with an empty scene: what a frame costs whatever it shows.
            view.shown = false
            repeat(5) { view.seconds += 1f / 60; host.renderFrame() }
            val (empty, _) = host.measure(view)
            println("a frame of the walking figure: $walking bytes (empty scene $empty), ${time / 1000} µs")
            assertTrue(walking - empty < 512, "a frame with the figure in a new pose allocated $walking bytes, an empty scene $empty")
        } finally {
            host.dispose()
        }
    }
}
