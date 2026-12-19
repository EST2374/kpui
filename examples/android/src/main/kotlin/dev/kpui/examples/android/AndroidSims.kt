package dev.kpui.examples.android

import android.content.Context
import android.telephony.SubscriptionManager
import dev.kpui.examples.apps.messages.Sim

/**
 * The phone's SIMs (S6): its active subscriptions, cards and eSIMs alike. Reading them takes
 * `READ_PHONE_STATE`, which the default SMS app holds through its role; without it the list is
 * empty and every message goes with the phone's default SIM, as before.
 */
object AndroidSims {
    /** The active SIMs in the order of their slots. */
    fun list(context: Context): List<Sim> = try {
        val manager = context.getSystemService(SubscriptionManager::class.java)
        val default = SubscriptionManager.getDefaultSmsSubscriptionId()
        manager?.activeSubscriptionInfoList.orEmpty()
            .sortedBy { it.simSlotIndex }
            .map { info ->
                val name = info.displayName?.toString()?.takeIf { it.isNotBlank() }
                    ?: info.carrierName?.toString()?.takeIf { it.isNotBlank() }
                    ?: "SIM ${info.simSlotIndex + 1}"
                Sim(info.subscriptionId, info.simSlotIndex, name, default = info.subscriptionId == default)
            }
    } catch (e: SecurityException) {
        emptyList()
    }
}
