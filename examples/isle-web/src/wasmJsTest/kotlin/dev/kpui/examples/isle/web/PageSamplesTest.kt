package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.phone.SampleCalls
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The page's made-up messages and calls are of today, whenever it is opened. */
class PageSamplesTest {
    private val hour = 3_600_000L

    @Test
    fun theLatestAreOfTheLastHour() = runTest {
        assertTrue(now() - pageMessages().conversations().first().at in 0..hour)
        assertTrue(now() - SampleCalls(now()).calls().first().at in 0..hour)
    }

    @Test
    fun everyPictureOfAMessageIsThere() = runTest {
        val messages = pageMessages()
        val pictures = messages.conversations().flatMap { messages.messages(it.id) }.flatMap { it.parts }.filterIsInstance<MessagePart.Picture>()
        assertTrue(pictures.isNotEmpty())
        for (picture in pictures) assertNotNull(messages.picture(picture.key, 640), picture.key)
    }

    @Test
    fun aMessageThatIsWrittenArrives() = runTest {
        val messages = DeliveredMessages(pageMessages(), this)
        val thread = messages.conversations().first()
        messages.send(thread.id, thread.people.first().number, "Hello")
        val sent = messages.messages(thread.id).last()
        assertEquals("Hello" to Delivery.Sending, sent.text to sent.delivery)
        assertTrue(abs(now() - sent.at) < 60_000, "it has the time it was written at")
        testScheduler.advanceUntilIdle()
        assertEquals(Delivery.Delivered, messages.messages(thread.id).last().delivery)
    }
}
