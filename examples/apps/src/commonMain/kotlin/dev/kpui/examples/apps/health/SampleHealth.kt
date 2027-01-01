package dev.kpui.examples.apps.health

import dev.kpui.SettingsStore
import dev.kpui.examples.apps.clock.ClockTime
import dev.kpui.examples.apps.steps.SampleSteps
import dev.kpui.examples.apps.steps.StepLog
import dev.kpui.examples.apps.steps.StepsModel
import kotlin.random.Random

/** A made-up person's phone, for the desktop, the tests and the pictures. */
class SampleUse(private val time: ClockTime, var allowed: Boolean = true) : HealthPlatform {
    /** How often the way to the system's page was taken. */
    var asked = 0
        private set

    override val knowsUse: Boolean get() = true
    override fun useAllowed(): Boolean = allowed
    override fun askForUse() { asked++ }

    // The same day has the same uses whenever it is asked for.
    override suspend fun uses(from: Long, to: Long): List<UseEvent> {
        val zone = time.zone
        val found = ArrayList<UseEvent>()
        for (day in StepLog.dayOf(from, zone)..StepLog.dayOf(to, zone)) {
            val midnight = day * 86_400_000L
            val start = midnight - zone.getOffset(midnight)
            val random = Random(day * 104_729L)
            // From waking up to going to bed, in minutes of the day.
            var minute = 6 * 60 + 20 + random.nextInt(50)
            val bed = 22 * 60 + 30 + random.nextInt(75)
            while (minute < bed) {
                val length = 1 + random.nextInt(if (minute > 17 * 60) 24 else 9)
                val app = names.keys.elementAt(minOf(random.nextInt(names.size), random.nextInt(names.size)))
                val at = start + minute * 60_000L
                val end = at + length * 60_000L
                found += UseEvent(at, UseKind.Unlocked)
                found += UseEvent(at, UseKind.Front, app, "Main")
                found += UseEvent(end, UseKind.Left, app, "Main")
                found += UseEvent(end, UseKind.Dark)
                minute += length + 8 + random.nextInt(if (minute < 14 * 60) 75 else 40)
            }
        }
        return found.filter { it.at in from until to }
    }

    override suspend fun apps(ids: Set<String>): Map<String, UsedApp> = names.filterKeys { it in ids }.mapValues { UsedApp(it.value) }

    companion object {
        private val names = linkedMapOf(
            "org.mozilla.firefox" to "Firefox", "com.whatsapp" to "WhatsApp", "org.example.music" to "Music",
            "org.schabi.newpipe" to "NewPipe", "dev.kpui.notes" to "Notes", "dev.kpui.photos" to "Photos", "dev.kpui.maps" to "Maps",
        )

        /** A model with [SampleSteps], this phone's uses and half of today's water. */
        fun model(time: ClockTime, steps: StepsModel = SampleSteps.model(time), platform: HealthPlatform = SampleUse(time)): HealthModel =
            HealthModel(steps, SettingsStore.inMemory(), platform).apply { drink(5) }
    }
}
