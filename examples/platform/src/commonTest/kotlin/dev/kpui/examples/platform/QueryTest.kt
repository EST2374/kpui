package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertEquals

class QueryTest {
    @Test
    fun aQueryIsWrittenAsFormsWriteIt() {
        assertEquals("St.+P%C3%B6lten%26x%3D1", queryEncoded("St. Pölten&x=1"))
        assertEquals("%E6%9D%B1%E4%BA%AC+%F0%9F%98%80*-_~".replace("~", "%7E"), queryEncoded("東京 😀*-_~"))
    }
}
