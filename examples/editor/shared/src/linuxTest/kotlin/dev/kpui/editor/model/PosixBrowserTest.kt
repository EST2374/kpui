package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.posix.mkdtemp
import platform.posix.system

@OptIn(ExperimentalForeignApi::class)
class PosixBrowserTest {
    @Test
    fun anAddressReachesTheBrowserAsItIs() {
        val root = memScoped { mkdtemp("/tmp/kpui-browser-XXXXXX".cstr.getPointer(this))!!.toKString() }
        val opener = PosixBrowser.opener
        try {
            // Stands in for xdg-open: writes down what it was asked.
            system("printf '#!/bin/sh\\nprintf \"%%s|\" \"$@\" > \"$root/new\"; mv \"$root/new\" \"$root/asked\"\\n' > '$root/open'; chmod +x '$root/open'")
            PosixBrowser.opener = "$root/open"
            // Nothing of it is for a shell.
            val url = "http://localhost:5173/?a=1&b='\$(id)';x"
            PosixBrowser.open(url)
            runBlocking {
                withTimeout(10_000) { while (PosixProjectFs.isFolder("$root/asked") == null) delay(20) }
                assertEquals("$url|", PosixProjectFs.read("$root/asked"))
            }
            // Where there is none, nothing happens.
            PosixBrowser.opener = null
            PosixBrowser.open(url)
        } finally {
            PosixBrowser.opener = opener
            system("rm -rf '$root'")
        }
    }
}
