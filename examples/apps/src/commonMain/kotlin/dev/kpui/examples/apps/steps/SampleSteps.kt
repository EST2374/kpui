package dev.kpui.examples.apps.steps

import dev.kpui.SettingsStore
import dev.kpui.examples.apps.clock.ClockTime
import kotlin.random.Random

/** A made-up phone's steps, for the desktop, the tests and the pictures. */
object SampleSteps {
    // How much of a day's steps falls into each hour: to school, home again, out in the evening.
    private val weights = intArrayOf(0, 0, 0, 0, 0, 0, 4, 14, 6, 3, 5, 4, 9, 11, 7, 5, 8, 10, 9, 6, 3, 2, 1, 0)

    /** A model that has counted for [days] days up to now, each different and always the same. */
    fun model(time: ClockTime, days: Int = 80): StepsModel {
        val settings = SettingsStore.inMemory()
        val log = StepLog(settings)
        val now = time.now()
        val zone = time.zone
        var count = 0L
        // From the first hour of the first day, a reading at the end of each hour.
        val midnight = StepLog.dayOf(now, zone) * 86_400_000L - zone.getOffset(now)
        var at = midnight - days * 86_400_000L
        log.add(StepReading(0L, at), zone)
        while (at < now) {
            val next = minOf(at + 3_600_000L, now)
            val local = at + zone.getOffset(at)
            val day = Random(local.floorDiv(86_400_000L) * 7919L)
            val whole = 5200 + day.nextInt(5600)
            val hour = (local.mod(86_400_000L) / 3_600_000L).toInt()
            val share = weights[hour] * (0.4f + Random(local.floorDiv(3_600_000L)).nextFloat() * 1.2f) / weights.sum()
            count += (whole * share * (next - at) / 3_600_000L).toLong()
            log.add(StepReading(count, next), zone)
            at = next
        }
        log.save()
        settings["counting"] = true
        return StepsModel(settings, time)
    }
}
