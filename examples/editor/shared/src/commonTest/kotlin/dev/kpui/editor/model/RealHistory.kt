package dev.kpui.editor.model

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Checks a [HistoryStore] on a real disk, whose folder is not there yet; [mode] is what its owner and others may do with it, `null` where the system does not say so. */
internal suspend fun checkHistoryStore(store: HistoryStore, mode: () -> String?) {
    assertNull(store.read("0a"))
    assertEquals(emptyList(), store.entries())
    store.delete("0a")
    // Lines as they are, and letters of more than one byte.
    val text = "a\r\nü 世\n\n"
    store.write("0a", "before it")
    store.write("0a", text)
    store.write("deleted", "x")
    assertEquals(text, store.read("0a"))
    mode()?.let { assertEquals("700", it) }
    val entries = store.entries().associateBy { it.name }
    assertEquals(setOf("0a", "deleted"), entries.keys)
    assertEquals(text.encodeToByteArray().size.toLong(), entries.getValue("0a").bytes)
    val now = LocalHistory(store).time()
    assertTrue(now - entries.getValue("0a").modified in -5_000..60_000, "written ${entries.getValue("0a").modified}, now $now")
    store.delete("0a")
    assertEquals(listOf("deleted"), store.entries().map { it.name })
}
