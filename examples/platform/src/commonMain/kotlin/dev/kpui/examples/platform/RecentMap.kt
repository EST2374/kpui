package dev.kpui.examples.platform

/**
 * What Java's `LinkedHashMap(size, load, true)` is, which Kotlin's own has no way to make: a map
 * in the order its entries were last used, the one longest unused first.
 */
class RecentMap<K, V> private constructor(private val entriesInOrder: MutableMap<K, V>) : MutableMap<K, V> by entriesInOrder {
    constructor() : this(LinkedHashMap())

    override fun get(key: K): V? {
        if (key !in entriesInOrder) return null
        val value = entriesInOrder.remove(key)
        @Suppress("UNCHECKED_CAST")
        entriesInOrder[key] = value as V
        return value
    }

    override fun put(key: K, value: V): V? {
        val before = entriesInOrder.remove(key)
        entriesInOrder[key] = value
        return before
    }

    override fun putAll(from: Map<out K, V>) = from.forEach { (key, value) -> put(key, value) }

    override fun toString(): String = entriesInOrder.toString()
}
