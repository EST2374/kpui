package dev.kpui.editor.model.debug

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceMapTest {
    // As kotlinc writes it for a file of 40 lines that calls a function of Util.kt and one of its own.
    private val text = """
        SMAP
        App.kt
        Kotlin
        *S Kotlin
        *F
        + 1 App.kt
        shop/AppKt
        + 2 Util.kt
        shop/tools/UtilKt
        *L
        1#1,40:1
        12#1:45
        7#2,4:41
        *S KotlinDebug
        *F
        + 1 App.kt
        shop/AppKt
        *L
        20#1:41,4
        *E
    """.trimIndent()

    @Test
    fun aCopiedLineIsTheInlineFunctions() {
        val map = assertNotNull(SourceMap.parse(text))
        assertEquals(SourceMap.Place("App.kt", "shop", 20), map.of(20))
        assertFalse(map.isCopied(20))
        assertEquals(SourceMap.Place("Util.kt", "shop/tools", 9), map.of(43))
        assertTrue(map.isCopied(43))
        assertEquals(SourceMap.Place("App.kt", "shop", 12), map.of(45))
        assertTrue(map.isCopied(45))
        assertNull(map.of(99))
    }

    @Test
    fun whatIsNoMapSaysNothing() {
        assertNull(SourceMap.parse(""))
        assertNull(SourceMap.parse("SMAP\nx.jsp\nJSP\n*S JSP\n*F\n1 x.jsp\n*L\n1:1\n*E"))
        assertNull(SourceMap.parse("*S Kotlin\n*F\n+ 1\n*L\n99999999999#1:1\nnonsense"))
    }
}
