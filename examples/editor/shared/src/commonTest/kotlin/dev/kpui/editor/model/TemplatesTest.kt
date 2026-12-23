package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Live templates: their stops, indentation and line breaks. */
class TemplatesTest {
    @Test
    fun stopsComeInOrderAndTheEndIsMarked() {
        val prop = Templates.find(CSharpTokenizer, "prop")!!
        val e = Templates.expand(prop, "    ", "    ")
        assertEquals("public string Name { get; set; }", e.text)
        assertEquals(listOf(7..12, 14..17), e.stops)
        assertEquals(e.text.length, e.end)
    }

    @Test
    fun linesTakeTheIndentationAndTheFilesLineBreaks() {
        val fact = Templates.find(CSharpTokenizer, "fact")!!
        val e = Templates.expand(fact, "    ", "    ", "\r\n")
        assertEquals("[Fact]\r\n    public void Test()\r\n    {\r\n        \r\n    }", e.text)
        assertEquals(listOf(24..27), e.stops)
        assertEquals(e.text.indexOf("{\r\n") + 3 + 8, e.end, "the caret ends in the body")
        val ctor = Templates.expand(Templates.find(CSharpTokenizer, "ctor")!!, "", "\t", className = "Patient")
        assertEquals("public Patient()\n{\n\t\n}", ctor.text)
        assertEquals(listOf(15 until 15), ctor.stops, "an empty stop between the parentheses")
    }

    @Test
    fun eachLanguageHasItsOwn() {
        assertEquals("println()", Templates.expand(Templates.find(KotlinTokenizer, "sout")!!, "", "    ").text)
        assertNull(Templates.find(KotlinTokenizer, "prop"))
        assertEquals(emptyList(), Templates.of(PlainTokenizer))
    }
}
