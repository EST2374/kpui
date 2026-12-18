package dev.kpui.examples.native

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen

/** VmRSS and VmHWM from the kernel's account of the process. */
internal actual fun residentMemory(): String {
    val file = fopen("/proc/self/status", "r") ?: return ""
    val memory = ArrayList<String>()
    memScoped {
        val line = allocArray<ByteVar>(256)
        while (fgets(line, 256, file) != null) {
            val text = line.toKString().trim()
            if (text.startsWith("VmRSS") || text.startsWith("VmHWM")) memory.add(text.replace(Regex("\\s+"), " "))
        }
    }
    fclose(file)
    return memory.joinToString(", ")
}
