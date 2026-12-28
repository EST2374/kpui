package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

class PicturePartsTest {
    private fun parts(takesTaps: (Any) -> Boolean, view: View): PictureParts {
        val window = Window(FakeHost(), view)
        window.draw(200f, 100f)
        return window.pictureParts(takesTaps).also { window.dispose() }
    }

    private val agenda = object : View() {
        override fun render(): Element = div().sizeFull().col()
            .child(text("Friday"))
            .child(div().id("event 7").h(40.px).flexNone().onClick { }.child(text("Lunch")).child(text("12:00")))
            .child(div().id("event 8").h(40.px).flexNone().onClick { }.label("Tennis, at six").child(text("Tennis")))
            .child(div().h(20.px).flexNone().onClick { }.child(text("2 more")))
            .child(div().id("event 9").h(40.px).flexNone().onClick { }.child(text("Below the edge")))
    }

    @Test
    fun whatTakesTapsIsAPartAndTheRestIsRead() {
        val found = parts({ it is String }, agenda)
        assertEquals("Friday, 2 more", found.says)
        assertEquals(listOf<Any>("event 7", "event 8"), found.parts.map { it.key }, "what is outside the picture is none")
        assertEquals(listOf("Lunch 12:00", "Tennis, at six"), found.parts.map { it.says })
        assertEquals(40f, found.parts[0].bounds.height)
        assertEquals(200f, found.parts[0].bounds.width)
        assertEquals(found.parts[0].bounds.bottom, found.parts[1].bounds.y)
    }

    @Test
    fun anElementTheHostHasNoTapForIsRead() {
        val found = parts({ it == "event 8" }, agenda)
        assertEquals("Friday, Lunch 12:00, 2 more", found.says)
        assertEquals(listOf<Any>("event 8"), found.parts.map { it.key })
    }

    @Test
    fun aPictureWithWordsOfItsOwnIsReadByThem() {
        val found = parts({ true }, object : View() {
            override fun render(): Element = div().sizeFull().role(Role.Image).label("5,012 steps today").child(text("5,012"))
        })
        assertEquals("5,012 steps today", found.says)
        assertEquals(0, found.parts.size)
    }
}
