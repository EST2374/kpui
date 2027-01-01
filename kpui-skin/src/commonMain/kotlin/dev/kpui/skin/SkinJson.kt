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

    private val pretty = Json {
        prettyPrint = true
        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        prettyPrintIndent = "  "
    }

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

    /** Writes [value] so that a person can go on with it. */
    fun write(value: Any?): String = pretty.encodeToString(JsonElement.serializer(), element(value)) + "\n"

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

    private val OFFSET = Regex("at offset (\\d+)")
    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
}
