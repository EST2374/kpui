package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

class SceneTest {
    @Test
    fun aLayerKeepsItsOpacityWhenTheSceneGrowsForIt() {
        // The first operation of a scene, and later ones at every size the arrays grow to.
        val scene = Scene()
        val expected = ArrayList<Float>()
        for (i in 0 until 200) {
            val opacity = (i % 10 + 1) / 10f
            scene.pushLayer(opacity)
            expected.add(opacity)
            scene.popLayer()
        }
        assertEquals(expected, scene.ops.filterIsInstance<DrawOp.PushLayer>().map { it.opacity })
    }
}
