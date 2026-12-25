package dev.kpui.examples.android

import android.annotation.TargetApi
import android.app.AlarmManager
import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.service.notification.Condition
import dev.kpui.examples.apps.settings.Quiet
import dev.kpui.examples.apps.settings.QuietSchedule
import java.util.Calendar

/**
 * kpui's Do not disturb schedules on Android: automatic rules of kpui's own that kpui switches
 * itself. Android keeps the rules and lists them among its modes, but an app's rule cannot ride
 * on the system's schedule provider (Android drops it as the owner), so nothing would turn it
 * on at the times. [sync] sets each rule to what its schedule says now and wakes kpui at the
 * next start or end, through [QuietScheduleReceiver], which also runs after a restart and a
 * change of the clock.
 */
internal object QuietSchedules {
    // A rule's condition: the days as Calendar's numbers (Sunday 1 to Saturday 7), the times as
    // hour.minute, as AOSP writes its own schedules. Rules made by the first version of this
    // still name Android's scheme, and are read the same.
    private const val SCHEME = "condition://dev.kpui.examples.gallery/schedule"
    private const val ANDROIDS_SCHEME = "condition://android/schedule"

    /** kpui's schedules as Android keeps them, `null` without Do not disturb access. */
    fun read(context: Context): List<QuietSchedule>? {
        if (Build.VERSION.SDK_INT < 29) return null
        val manager = context.getSystemService(NotificationManager::class.java) ?: return null
        if (!manager.isNotificationPolicyAccessGranted) return null
        val rules = try {
            manager.automaticZenRules
        } catch (e: SecurityException) {
            return null
        }
        return rules.mapNotNull { (id, rule) -> scheduleOf(id, rule) }.sortedBy { it.start }
    }

    /** The rule that keeps [schedule]; from Android 15 marked as a schedule by time. */
    @TargetApi(29)
    fun ruleOf(context: Context, schedule: QuietSchedule): AutomaticZenRule {
        val filter = when (schedule.quiet) {
            Quiet.Alarms -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            Quiet.Nothing -> NotificationManager.INTERRUPTION_FILTER_NONE
            else -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
        }
        val condition = conditionOf(schedule)
        val settings = ComponentName(context, SettingsActivity::class.java)
        if (Build.VERSION.SDK_INT >= 35) {
            return AutomaticZenRule.Builder(schedule.name, condition)
                .setConfigurationActivity(settings)
                .setType(AutomaticZenRule.TYPE_SCHEDULE_TIME)
                .setTriggerDescription(schedule.summary)
                .setInterruptionFilter(filter)
                .setEnabled(schedule.enabled)
                .build()
        }
        return AutomaticZenRule(schedule.name, null, settings, condition, null, filter, schedule.enabled)
    }

    /**
     * Sets every rule of kpui's to what its schedule says now, and wakes kpui at the next start
     * or end of any of them; with none left, cancels the wake.
     */
    fun sync(context: Context) {
        if (Build.VERSION.SDK_INT < 29) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val schedules = read(context) ?: return cancel(context)
        val now = Calendar.getInstance()
        // Monday 0 to Sunday 6, as QuietSchedule counts.
        val day = (now.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        var soonest: Int? = null
        for (schedule in schedules) {
            if (schedule.enabled) {
                val state = if (schedule.activeAt(day, minute)) Condition.STATE_TRUE else Condition.STATE_FALSE
                val condition = if (Build.VERSION.SDK_INT >= 35) {
                    Condition(conditionOf(schedule), schedule.name, state, Condition.SOURCE_SCHEDULE)
                } else {
                    Condition(conditionOf(schedule), schedule.name, state)
                }
                try {
                    manager.setAutomaticZenRuleState(schedule.id, condition)
                } catch (e: RuntimeException) {
                    // Access taken back meanwhile, or the rule removed in Android's page.
                }
            }
            val change = schedule.minutesToChange(day, minute) ?: continue
            if (soonest == null || change < soonest) soonest = change
        }
        if (soonest == null) return cancel(context)
        val at = now.clone() as Calendar
        at.set(Calendar.SECOND, 0)
        at.set(Calendar.MILLISECOND, 0)
        at.add(Calendar.MINUTE, soonest)
        wake(context, at.timeInMillis)
    }

    // The clock's own permission (USE_EXACT_ALARM) lets this wake on the minute, in Doze too;
    // without it the change comes a few minutes late at worst.
    private fun wake(context: Context, at: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val wake = wakeIntent(context)
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        } catch (e: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        }
    }

    private fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(wakeIntent(context))
    }

    private fun wakeIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, QuietScheduleReceiver.SWITCH.hashCode(),
        Intent(context, QuietScheduleReceiver::class.java).setAction(QuietScheduleReceiver.SWITCH),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun conditionOf(schedule: QuietSchedule): Uri {
        val days = (0..6).filter(schedule::on).joinToString(".") { ((it + 1) % 7 + 1).toString() }
        fun time(minutes: Int) = "${minutes / 60}.${minutes % 60}"
        return Uri.parse("$SCHEME?days=$days&start=${time(schedule.start)}&end=${time(schedule.end)}")
    }

    // The schedule [rule] keeps, `null` for a rule of kpui's that is not a schedule by time.
    @TargetApi(29)
    private fun scheduleOf(id: String, rule: AutomaticZenRule): QuietSchedule? {
        val condition = rule.conditionId ?: return null
        val text = condition.toString()
        if (!text.startsWith(SCHEME) && !text.startsWith(ANDROIDS_SCHEME)) return null
        fun time(name: String): Int? {
            val parts = condition.getQueryParameter(name)?.split('.') ?: return null
            val hour = parts.getOrNull(0)?.toIntOrNull() ?: return null
            val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
            return (hour * 60 + minute).takeIf { hour in 0..23 && minute in 0..59 }
        }
        val days = condition.getQueryParameter("days").orEmpty().split('.').mapNotNull { it.toIntOrNull() }
            .filter { it in 1..7 }.fold(0) { bits, day -> bits or (1 shl ((day + 5) % 7)) }
        val quiet = when (rule.interruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> Quiet.Alarms
            NotificationManager.INTERRUPTION_FILTER_NONE -> Quiet.Nothing
            else -> Quiet.Priority
        }
        val start = time("start") ?: return null
        val end = time("end") ?: return null
        return QuietSchedule(id, rule.name ?: "", days, start, end, quiet, rule.isEnabled)
    }
}

/**
 * Switches kpui's Do not disturb schedules: at a start or an end ([QuietSchedules] sets the
 * wake), after the phone started, after kpui was updated and when the clock or its zone
 * changed.
 */
class QuietScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        QuietSchedules.sync(context)
    }

    companion object {
        /** The wake at a start or an end. */
        const val SWITCH = "dev.kpui.examples.settings.QUIET_SWITCH"
    }
}
