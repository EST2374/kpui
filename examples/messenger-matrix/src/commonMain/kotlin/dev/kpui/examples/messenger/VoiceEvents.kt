package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.CustomEventContentSerializerMappings
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent.FileBased.Audio
import de.connect2x.trixnity.core.serialization.events.messageOf
import dev.kpui.examples.apps.chat.Voice
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToInt

/**
 * A voice message is a sound with a sign that somebody spoke it, and with how loud it is over its
 * time (MSC3245 and MSC3246, as they were when Element and others took them up, and still send them).
 *
 * Trixnity knows neither and drops them, and its class for sounds can't be extended. So here they
 * travel in [Audio.formattedBody], which a sound has no use for: the server and other messengers
 * never see that, as [VoiceSerializer] puts everything where it belongs.
 */
internal fun Voice.packed(): String = wave.joinToString(",", prefix = PACKED) { (it.coerceIn(0f, 1f) * LOUDEST).roundToInt().toString() }

/** What of [content] is a voice message, or `null` where it is none. */
internal fun voiceOf(content: RoomMessageEventContent): Voice? {
    val wave = waveOf(content) ?: return null
    // The proposal went from 1024 to 256 later, and does not say how to tell.
    val most = if (wave.all { it <= LATER_LOUDEST }) LATER_LOUDEST else LOUDEST
    return Voice(((content as Audio).info?.duration ?: 0).coerceIn(0, MOST_MILLIS), wave.map { it / most.toFloat() })
}

private fun waveOf(content: RoomMessageEventContent): List<Int>? =
    (content as? Audio)?.formattedBody?.takeIf { it.startsWith(PACKED) }?.removePrefix(PACKED)?.split(',')?.mapNotNull { it.toIntOrNull() }

private const val PACKED = "voice:"
private const val LOUDEST = 1_024
private const val LATER_LOUDEST = 256
private const val MOST_MILLIS = 24 * 60 * 60_000L

/** Trixnity's own for all messages, but for the voice messages among them. */
internal object VoiceSerializer : KSerializer<RoomMessageEventContent> {
    private val all = RoomMessageEventContent.Serializer
    override val descriptor: SerialDescriptor get() = all.descriptor

    override fun serialize(encoder: Encoder, value: RoomMessageEventContent) {
        val wave = waveOf(value) ?: return all.serialize(encoder, value)
        val json = (encoder as JsonEncoder).json
        val sound = json.encodeToJsonElement(all, (value as Audio).copy(format = null, formattedBody = null)).jsonObject
        encoder.encodeJsonElement(
            buildJsonObject {
                for ((name, element) in sound) put(name, element)
                put("org.matrix.msc1767.text", "Voice message")
                putJsonObject(DETAILS) {
                    put("duration", value.info?.duration ?: 0)
                    putJsonArray(WAVE) { wave.forEach(::add) }
                }
                putJsonObject(VOICE) {}
            },
        )
    }

    override fun deserialize(decoder: Decoder): RoomMessageEventContent {
        val json = (decoder as JsonDecoder).json
        val content = decoder.decodeJsonElement()
        val message = json.decodeFromJsonElement(all, content)
        if (message !is Audio) return message
        val spoken = VOICE in content.jsonObject || OLD_VOICE in content.jsonObject
        // What we would take for a voice message must not come from outside.
        if (!spoken) return if (waveOf(message) == null) message else message.copy(formattedBody = null)
        val said = ((content.jsonObject[DETAILS] as? JsonObject)?.get(WAVE) as? JsonArray).orEmpty().take(MOST_PARTS)
            .map { ((it as? JsonPrimitive)?.longOrNull ?: 0).coerceIn(0, LOUDEST.toLong()) }
        return message.copy(format = null, formattedBody = PACKED + said.joinToString(","))
    }

    private const val VOICE = "org.matrix.msc3245.voice"
    private const val OLD_VOICE = "org.matrix.msc2516.voice"
    private const val DETAILS = "org.matrix.msc1767.audio"
    private const val WAVE = "waveform"
    private const val MOST_PARTS = 1_000
}

/** Takes the place of what Trixnity has for messages. */
internal val voiceEvents = CustomEventContentSerializerMappings { messageOf("m.room.message", VoiceSerializer) }
