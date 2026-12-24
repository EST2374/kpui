package dev.kpui.shell

/** What `pactl` is asked about the sound, each by a program of its own; [question] is what it is asked. */
internal enum class SoundPart(val question: String) {
    /** Which speaker and microphone are the chosen ones. */
    Server("info"), Speakers("list sinks"), Microphones("list sources"),
    /** What the applications play, which only a page of the control center shows. */
    Streams("list sink-inputs"),
}

/**
 * The part of the sound a line of `pactl subscribe` ("Event 'change' on sink #54") says is
 * different now; null where that is nothing the shell shows. [monitors] are the numbers of the
 * sources that only record what a speaker plays: they change whenever it does.
 */
internal fun soundPart(event: String, monitors: Set<Int>): SoundPart? {
    val subject = event.substringAfter("' on ", "")
    return when (subject.substringBefore(" #")) {
        "server" -> SoundPart.Server
        "sink" -> SoundPart.Speakers
        "source" -> SoundPart.Microphones.takeIf { subject.substringAfter('#').toIntOrNull() !in monitors }
        "sink-input" -> SoundPart.Streams
        else -> null
    }
}

/** What `pactl` last answered about each [SoundPart], in its JSON; what is not asked anew stays as it was. */
internal class Sound {
    private val answers = HashMap<SoundPart, Any?>()

    /** The sources that are no microphones, see [soundPart]. */
    val monitors: Set<Int> get() = list(SoundPart.Microphones).filter(::isMonitor).mapNotNull { (it.at("index") as? Double)?.toInt() }.toSet()

    fun take(part: SoundPart, answer: String) { answers[part] = parseJson(answer) }

    private fun list(part: SoundPart) = (answers[part] as? List<*>).orEmpty()

    private fun isMonitor(source: Any?) = (source.at("name") as? String).orEmpty().endsWith(".monitor")

    fun show(model: ShellModel) {
        val speakers = list(SoundPart.Speakers)
        val microphones = list(SoundPart.Microphones).filterNot(::isMonitor)
        val output = answers[SoundPart.Server].at("default_sink_name") as? String ?: ""
        val input = answers[SoundPart.Server].at("default_source_name") as? String ?: ""
        val speaker = speakers.find { it.at("name") == output }
        val microphone = microphones.find { it.at("name") == input }
        val streams = list(SoundPart.Streams).mapNotNull {
            val name = it.at("properties", "application.name") ?: it.at("properties", "media.name")
            AudioStream((it.at("index") as? Double)?.toInt() ?: return@mapNotNull null, name as? String ?: "Application", volume(it) ?: 0f, it.at("mute") == true)
        }
        model.volume = volume(speaker)?.coerceIn(0f, 1f)
        model.muted = speaker.at("mute") == true
        model.microphone = volume(microphone)?.coerceIn(0f, 1f)
        model.microphoneMuted = microphone.at("mute") == true
        model.audio = Audio(devices(speakers), devices(microphones), output, input, streams)
    }

    private fun volume(of: Any?) = ((of.at("volume") as? Map<*, *>)?.values?.firstOrNull().at("value_percent") as? String)?.trim()?.removeSuffix("%")?.toFloatOrNull()?.div(100f)

    // "Meteor Lake-P HD Audio Controller Speaker": what all of a card's names begin with says nothing.
    private fun devices(all: List<*>): List<AudioDevice> {
        val names = all.map { it.at("description") as? String ?: "" }
        val shared = if (names.size < 2) "" else names.reduce { a, b -> a.commonPrefixWith(b) }.substringBeforeLast(' ', "")
        return all.mapIndexed { i, it -> AudioDevice(it.at("name") as? String ?: "", names[i].removePrefix(shared).trim().ifEmpty { names[i] }) }
    }
}
