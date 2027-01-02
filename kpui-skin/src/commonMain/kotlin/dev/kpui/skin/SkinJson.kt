package dev.kpui.skin

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

/**
 * JSON as plain Kotlin values, read and written by kotlinx.serialization: an object is a
 * `Map<String, Any?>` in the order it was written, an array a `List<Any?>`, a number a `Double`.
 */
internal object SkinJson {
    /** As many brackets as may be open at once. The library reads an array in an array by calling itself, so a file could use up the stack. */
    const val MAX_DEPTH = 32

    /** Reads one value from [text]; throws [IllegalArgumentException] for anything else. */
    fun parse(text: String): Any? {
        require(depth(text) <= MAX_DEPTH) { "no more than $MAX_DEPTH levels are allowed" }
        val element = try {
            Json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw IllegalArgumentException(told(e.message.orEmpty(), text))
        }
        return plain(element)
    }

    /** Writes [value] so that a person can go on with it: what fits into one line is one, as a row of keys does. */
    fun write(value: Any?): String = buildString { line(element(value), 0); append('\n') }

    private fun StringBuilder.line(element: JsonElement, indent: Int, before: Int = 0) {
        val short = flat(element)
        if (indent + before + short.length <= MAX_LINE) {
            append(short)
            return
        }
        fun <T> all(parts: Collection<T>, write: (T) -> Unit) = parts.forEachIndexed { i, part ->
            append(if (i == 0) "\n" else ",\n"); repeat(indent + 2) { append(' ') }
            write(part)
        }
        when (element) {
            is JsonObject -> { append('{'); all(element.entries) { (key, value) -> val name = "${JsonPrimitive(key)}: "; append(name); line(value, indent + 2, name.length) } }
            is JsonArray -> { append('['); all(element) { line(it, indent + 2) } }
            is JsonPrimitive -> { append(short); return }
        }
        append('\n'); repeat(indent) { append(' ') }
        append(if (element is JsonObject) '}' else ']')
    }

    private fun flat(element: JsonElement): String = when (element) {
        is JsonObject -> if (element.isEmpty()) "{}" else element.entries.joinToString(", ", "{ ", " }") { (key, value) -> "${JsonPrimitive(key)}: ${flat(value)}" }
        is JsonArray -> element.joinToString(", ", "[", "]", transform = ::flat)
        is JsonPrimitive -> element.toString()
    }

    /** Several [manifests] as one list, without the spaces and line ends that they were written with. */
    fun pack(manifests: List<String>): String = JsonArray(manifests.map(Json::parseToJsonElement)).toString()

    /** What [pack] made of some manifests, each on its own again; `null` for a text that is none. */
    fun unpack(text: String): List<String>? = try {
        if (depth(text) > MAX_DEPTH + 1) null else (Json.parseToJsonElement(text) as? JsonArray)?.map { it.toString() }
    } catch (e: SerializationException) {
        null
    }

    private fun depth(text: String): Int {
        var open = 0
        var most = 0
        var inString = false
        var at = 0
        while (at < text.length) {
            when (text[at]) {
                '"' -> inString = !inString
                '\\' -> if (inString) at++
                '{', '[' -> if (!inString) most = maxOf(most, ++open)
                '}', ']' -> if (!inString) open--
            }
            at++
        }
        return most
    }

    private fun plain(element: JsonElement): Any? = when (element) {
        is JsonObject -> element.mapValues { plain(it.value) }
        is JsonArray -> element.map(::plain)
        is JsonNull -> null
        is JsonPrimitive -> when {
            element.isString -> element.content
            element.content == "true" -> true
            element.content == "false" -> false
            // The library leaves a word without quotes to whoever asks for its value.
            else -> requireNotNull(element.content.takeIf(NUMBER::matches)?.toDoubleOrNull()) { "\"${element.content.take(40)}\" is no value" }
        }
    }

    private fun element(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Map<*, *> -> JsonObject(value.entries.associate { (key, entry) -> key.toString() to element(entry) })
        is List<*> -> JsonArray(value.map(::element))
        is Boolean -> JsonPrimitive(value)
        // 10 and not 10.0, as a person writes it.
        is Float -> if (value == value.toInt().toFloat()) JsonPrimitive(value.toInt()) else JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        else -> JsonPrimitive(value.toString())
    }

    // The library counts characters from the start and repeats the whole text; an editor counts
    // lines, and that is where a designer has to go.
    private fun told(message: String, text: String): String {
        val what = message.lineSequence().first()
        val offset = OFFSET.find(what) ?: return what
        val before = text.take(offset.groupValues[1].toInt())
        return "in line ${before.count { it == '\n' } + 1} at character ${before.length - before.lastIndexOf('\n')}: ${what.substring(offset.range.last + 1).trimStart(':', ' ')}"
    }

    private const val MAX_LINE = 110
    private val OFFSET = Regex("at offset (\\d+)")
    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
}
