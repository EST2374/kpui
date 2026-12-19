package dev.kpui.examples.apps.messages

import dev.kpui.examples.apps.contacts.PhoneNumbers

/**
 * The phone's list of blocked numbers (S6): on Android `BlockedNumberContract`, which the
 * system checks itself, so that SMS, MMS and calls from a number on it never reach any app.
 * Only the default SMS app and the default phone app may read or change it; anywhere else
 * [numbers] is empty and the changes answer `false`.
 */
interface BlockedNumbers {
    /** The blocked numbers, as they were entered. */
    suspend fun numbers(): List<String>

    /** Blocks [number]; `false` when the list refused it. */
    suspend fun block(number: String): Boolean

    /** Takes [number], in any of its forms, off the list; `false` when it was not on it. */
    suspend fun unblock(number: String): Boolean
}

/** A list of blocked numbers in memory: the desktop, the tests and the screenshots. */
class MemoryBlockedNumbers(initial: List<String> = emptyList()) : BlockedNumbers {
    /** The numbers on the list, in the order they were blocked. */
    val list = ArrayList(initial)

    override suspend fun numbers(): List<String> = list.toList()

    override suspend fun block(number: String): Boolean {
        if (list.none { sameSender(it, number) }) list += number
        return true
    }

    override suspend fun unblock(number: String): Boolean = list.removeAll { sameSender(it, number) }
}

/**
 * Whether [a] and [b] name the same sender: numbers in any of their forms, and names such as
 * "DHL" by their letters.
 */
fun sameSender(a: String, b: String): Boolean =
    if (a.any { it.isLetter() } || b.any { it.isLetter() }) a.trim().equals(b.trim(), ignoreCase = true) else PhoneNumbers.sameAnywhere(a, b)
