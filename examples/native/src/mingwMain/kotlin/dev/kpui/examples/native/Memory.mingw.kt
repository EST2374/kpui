package dev.kpui.examples.native

import dev.kpui.examples.native.memory.kpui_working_set
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value

/** The working set now and at its peak, Windows' counterparts of VmRSS and VmHWM. */
internal actual fun residentMemory(): String = memScoped {
    val now = alloc<ULongVar>()
    val peak = alloc<ULongVar>()
    if (kpui_working_set(now.ptr, peak.ptr) == 0) return@memScoped ""
    "WorkingSet: ${now.value / 1024u} kB, PeakWorkingSet: ${peak.value / 1024u} kB"
}
