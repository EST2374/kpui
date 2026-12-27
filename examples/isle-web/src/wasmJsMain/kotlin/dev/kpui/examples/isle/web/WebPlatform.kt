// What a phone or a computer does for the example apps, done by the browser.
package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.calendar.CalendarPlatform
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockPlatform
import dev.kpui.examples.apps.clock.ClockTime
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.apps.launcher.LauncherStore
import kotlinx.coroutines.await
import java.util.TimeZone
import kotlin.js.Promise

internal fun now(): Long = dateNow().toLong()

/** The browser's time and zone. */
internal object BrowserTime : ClockTime {
    override fun now(): Long = dev.kpui.examples.isle.web.now()
    override val zone: TimeZone get() = TimeZone.getDefault()
    override val is24Hour: Boolean = !hourCycle().startsWith("h1")
}

/** Days and times where the browser is; their names are in English, as every text of the apps is. */
internal object BrowserDates : Dates {
    // [SampleDates] counts in UTC, so it is given the wall clock's time as if that were UTC.
    private fun wall(millis: Long) = millis + TimeZone.getDefault().getOffset(millis)
    private val names get() = SampleDates(wall(now()))

    override fun now(): Long = dev.kpui.examples.isle.web.now()
    override fun day(millis: Long): Long = names.day(wall(millis))
    override fun dayName(day: Long): String = names.dayName(day)
    override fun weekday(day: Long): String = names.weekday(day)
    override fun shortDate(day: Long): String = names.shortDate(day)
    override fun month(day: Long): String = names.month(day)
    override fun time(millis: Long): String {
        val time = names.time(wall(millis))
        if (BrowserTime.is24Hour) return time
        val hour = time.substringBefore(':').toInt()
        return "${(hour + 11) % 12 + 1}:${time.substringAfter(':')} ${if (hour < 12) "AM" else "PM"}"
    }
}

/** Wakes [model] while the page is open, and rings with short beeps, whatever sound an alarm names. */
internal class BrowserClock : ClockPlatform {
    /** The clock to wake; set once it is made, which needs this platform first. */
    var model: ClockModel? = null

    private var alarm: Int? = null
    private var timer: Int? = null
    private var beeps: Int? = null

    override fun wakeForAlarm(at: Long?) {
        alarm?.let(::clearTimer)
        alarm = at?.let(::wake)
    }

    override fun wakeForTimer(at: Long?) {
        timer?.let(::clearTimer)
        timer = at?.let(::wake)
    }

    override fun ring(sound: String?, vibrate: Boolean) {
        silence()
        beep()
        beeps = every(1000) { beep() }
    }

    override fun silence() {
        beeps?.let(::clearTimer)
        beeps = null
    }

    // The browser counts in an Int of milliseconds; a wake further off is set again when that is over.
    private fun wake(at: Long): Int = after((at - now()).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()) { model?.fire() }
}

/** What the calendar asks the clock to ring for, when both run in the page. */
internal object CalendarLink : CalendarPlatform {
    private var alarms = emptyList<LinkedAlarm>()
    private var listener: ((List<LinkedAlarm>) -> Unit)? = null

    override val canRing: Boolean get() = true

    override fun ring(alarms: List<LinkedAlarm>) {
        this.alarms = alarms
        listener?.invoke(alarms)
    }

    /** Hands [listener], the page's one clock, the alarms now and whenever they change. */
    fun observe(listener: (List<LinkedAlarm>) -> Unit) {
        this.listener = listener
        listener(alarms)
    }
}

/** The launcher's layout among the page's settings. */
internal class SettingsLauncherStore(private val settings: SettingsStore) : LauncherStore {
    override fun load(): String? = settings["layout"]
    override fun save(text: String) { settings["layout"] = text }
    override fun keep(name: String, text: String) { if ("layout.$name" !in settings) settings["layout.$name"] = text }
}

/** The body of [url] as text; the apps' services take whatever goes wrong as "no answer". */
internal suspend fun fetchText(url: String): String = jsFetchText(url).await<JsString>().toString()

/** The bytes of [url]: a file beside the page, or what a service answers that sends no text. */
internal suspend fun fetchBytes(url: String): ByteArray {
    // A string holds a byte a character, which crosses into WebAssembly in one step.
    val text = jsFetchLatin(url).await<JsString>().toString()
    return ByteArray(text.length) { text[it].code.toByte() }
}

/** Opens a web page or writes a mail; nothing else a document or a note may name. */
internal fun openAddress(address: String) {
    if (address.startsWith("https://") || address.startsWith("http://") || address.startsWith("mailto:")) openTab(address)
}

/** Calls [hidden] when the page is covered by another one or left, and [shown] when it is looked at again. */
internal fun onPage(shown: () -> Unit, hidden: () -> Unit) {
    js(
        """{
            document.addEventListener('visibilitychange', () => document.hidden ? hidden() : shown());
            addEventListener('pagehide', () => hidden());
        }""",
    )
}

private fun dateNow(): Double = js("Date.now()")

private fun hourCycle(): String = js("new Intl.DateTimeFormat(undefined, { hour: 'numeric' }).resolvedOptions().hourCycle || 'h23'")

private fun after(millis: Int, action: () -> Unit): Int = js("setTimeout(() => action(), millis)")

private fun every(millis: Int, action: () -> Unit): Int = js("setInterval(() => action(), millis)")

private fun clearTimer(id: Int) { js("clearTimeout(id)") }

private fun beep() {
    js(
        """{
            const audio = globalThis.kpuiAudio || (globalThis.kpuiAudio = new AudioContext());
            const tone = audio.createOscillator();
            const volume = audio.createGain();
            volume.gain.value = 0.1;
            tone.frequency.value = 880;
            tone.connect(volume).connect(audio.destination);
            tone.start();
            tone.stop(audio.currentTime + 0.2);
        }""",
    )
}

private fun openTab(address: String) { js("window.open(address, '_blank', 'noopener')") }

private fun jsFetchText(url: String): Promise<JsString> =
    js("fetch(url).then(r => r.ok ? r.text() : Promise.reject(new Error('HTTP ' + r.status)))")

private fun jsFetchLatin(url: String): Promise<JsString> = js(
    """fetch(url).then(r => r.ok ? r.arrayBuffer() : Promise.reject(new Error('HTTP ' + r.status))).then(buffer => {
        const bytes = new Uint8Array(buffer);
        const parts = [];
        for (let i = 0; i < bytes.length; i += 32768) parts.push(String.fromCharCode.apply(null, bytes.subarray(i, i + 32768)));
        return parts.join('');
    })""",
)
