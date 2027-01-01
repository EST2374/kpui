package dev.kpui.editor.model.debug

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How a script's path and what Node calls it find each other, on Windows too. */
class NodePathsTest {
    private fun names(path: String, url: String): Boolean = Regex(NodeDebugger.urlsOf(path)).containsMatchIn(url)

    @Test
    fun anAddressIsAPath() {
        assertEquals("/home/me/my shop/é.js", NodeDebugger.pathOf("file:///home/me/my%20shop/%C3%A9.js"))
        assertEquals("/home/me/a.ts", NodeDebugger.pathOf("/home/me/a.ts"))
        assertEquals("C:/my shop/é.js", NodeDebugger.pathOf("file:///C:/my%20shop/%C3%A9.js"))
        assertEquals("C:/my shop/a.ts", NodeDebugger.pathOf("C:\\my shop\\a.ts"))
        assertNull(NodeDebugger.pathOf("node:internal/main"))
    }

    @Test
    fun aBreakpointFindsItsScript() {
        assertTrue(names("/home/me/my shop/é.js", "file:///home/me/my%20shop/%C3%A9.js"))
        assertTrue(names("/home/me/my shop/é.js", "/home/me/my shop/é.js"))
        assertFalse(names("/home/me/a.js", "/work/home/me/a.js"))
        for (path in listOf("C:/my shop/é.js", "C:\\my shop\\é.js")) {
            assertTrue(names(path, "file:///C:/my%20shop/%C3%A9.js"), path)
            assertTrue(names(path, "C:\\my shop\\é.js"), path)
            assertFalse(names(path, "file:///D:/my%20shop/%C3%A9.js"), path)
        }
    }
}
