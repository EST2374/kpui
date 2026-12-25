package dev.kpui.examples.apps.launcher

import dev.kpui.*

/**
 * [time] as the large clock of a page, [size] pixels tall and light. What a phone set to twelve
 * hours writes beside the numbers (`9:41 PM`, `오후 9:41`) is small, as on any home screen: as
 * large as the numbers it takes the clock over the edge of the page and onto a second line.
 * [look] says the rest for each part.
 */
internal fun ParentElement.clockText(time: String, size: Float, look: Text.() -> Unit = {}) {
    val first = time.indexOfFirst { it.isDigit() }
    val last = time.indexOfLast { it.isDigit() }
    val before = time.take(maxOf(first, 0)).trim()
    val after = time.drop(last + 1).trim()
    fun ParentElement.numbers(numbers: String) = text(numbers) { size(size.px); weight(FontWeight.Light); look() }
    if (first < 0 || (before.isEmpty() && after.isEmpty())) {
        numbers(time)
        return
    }
    fun ParentElement.beside(letters: String) {
        if (letters.isNotEmpty()) text(letters) { size((size * BESIDE).px); look() }
    }
    div {
        row(); itemsBaseline(); gap((size * 0.08f).px)
        beside(before)
        numbers(time.substring(first, last + 1))
        beside(after)
    }
}

// How large the letters beside the numbers are, against the numbers.
private const val BESIDE = 0.3f
