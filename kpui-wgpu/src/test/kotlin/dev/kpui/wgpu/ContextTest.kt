package dev.kpui.wgpu

import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test
    fun theBackendIsChosenByName() {
        // The environment variable wins over the property; a run that sets it checks nothing here.
        if (System.getenv("KPUI_WGPU_BACKEND") != null) return
        val before = System.getProperty("kpui.wgpu.backend")
        try {
            System.setProperty("kpui.wgpu.backend", "DX12")
            assertEquals(Enums.InstanceBackend_DX12, WgpuContext.requestedBackends())
            System.setProperty("kpui.wgpu.backend", "vulkan")
            assertEquals(Enums.InstanceBackend_Vulkan, WgpuContext.requestedBackends())
            System.setProperty("kpui.wgpu.backend", "teletext")
            assertEquals(0L, WgpuContext.requestedBackends(), "an unknown name lets wgpu choose")
            System.clearProperty("kpui.wgpu.backend")
            assertEquals(0L, WgpuContext.requestedBackends())
        } finally {
            if (before == null) System.clearProperty("kpui.wgpu.backend") else System.setProperty("kpui.wgpu.backend", before)
        }
    }
}
