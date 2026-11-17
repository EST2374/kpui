package dev.kpui.wgpu

import kotlin.test.Test
import kotlin.test.assertNotNull

class ContextTest {
    @Test
    fun aDeviceOpens() {
        val context = WgpuContext.open()
        assertNotNull(context, "no WebGPU adapter")
        println("WGPU adapter ${context.adapterName} on ${context.backend}")
        context.checkErrors()
        context.close()
    }
}
