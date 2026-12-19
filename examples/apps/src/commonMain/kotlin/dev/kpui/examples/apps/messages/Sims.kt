package dev.kpui.examples.apps.messages

/**
 * A SIM of the phone that can send messages (S6): on Android an active subscription, which
 * may be a card or an eSIM.
 */
data class Sim(
    /** The platform's id of the subscription (`SubscriptionInfo.getSubscriptionId`). */
    val id: Int,
    /** The slot it sits in, from 0; an eSIM has one too. */
    val slot: Int,
    /** What the user named it, or its carrier's name. */
    val name: String,
    /** Whether the phone's settings make it the one that sends SMS when nobody chose. */
    val default: Boolean = false,
) {
    /** "SIM 1", "SIM 2": the slot as people count. */
    val label: String get() = "SIM ${slot + 1}"
}

/**
 * The SIM that sends in conversation [thread], as a store decides it: the one the user chose
 * for it in [chosen], else the one its latest received message came in on ([receivedOn]),
 * else the phone's default, else the first. `null` where [sims] offers no choice.
 */
fun simFor(thread: Long, sims: List<Sim>, chosen: Map<Long, Int>, receivedOn: Int?): Int? {
    if (sims.size < 2) return null
    chosen[thread]?.takeIf { id -> sims.any { it.id == id } }?.let { return it }
    receivedOn?.takeIf { id -> sims.any { it.id == id } }?.let { return it }
    return (sims.firstOrNull { it.default } ?: sims.first()).id
}
