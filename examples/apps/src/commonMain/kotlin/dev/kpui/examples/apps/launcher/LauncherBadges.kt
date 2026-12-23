package dev.kpui.examples.apps.launcher

/**
 * One notification as the platform shows it, reduced to what decides a badge. The Android host
 * fills it from a `StatusBarNotification` and its ranking; [countBadges] turns a list of them into
 * the numbers on the icons, so that the rules can be tested without a phone.
 */
data class PostedNotification(
    /** The app that posted it. */
    val packageName: String,
    /** Music, a download, a call, a running service: shown while something goes on. */
    val ongoing: Boolean = false,
    /** The summary a chat app posts over its conversations, which repeats them. */
    val groupSummary: Boolean = false,
    /** Playback controls (a media session, or the transport category), playing or paused. */
    val media: Boolean = false,
    /** The notification's category, `Notification.CATEGORY_*`, if it has one. */
    val category: String? = null,
    /**
     * Posted without a sound or a banner (Android's importance "low" and below): "Checking for new
     * messages", a finished backup, a tip.
     */
    val silent: Boolean = false,
    /** Has neither a title nor a text, so that there is nothing in it to read. */
    val empty: Boolean = false,
    /** False when the app or the user turned badges off for its channel. */
    val canShowBadge: Boolean = true,
    /** The count the app set (`Notification.number`), 0 if it set none. */
    val number: Int = 0,
    /** For a conversation, the messages in it from others; null for any other notification. */
    val messages: Int? = null,
)

/** Categories of notifications that report a state, not something new to read. */
private val StatusCategories = setOf(
    "transport", "service", "progress", "navigation", "stopwatch", "location_sharing",
    "workout", "sys", "status", "call",
)

/**
 * What is still new to read where it came without a sound: many people mute a mailbox or a group
 * and want to see the number all the same. A conversation says so itself, by its messages.
 */
private val MessageCategories = setOf("msg", "email", "social", "missed_call", "voicemail")

/**
 * How many new things each app has, by package, from what it currently shows: one per
 * notification, or the messages of a conversation, or the count the app gives. Playback
 * controls, ongoing and status notifications, summaries, empty ones and channels without badges do
 * not count, and a silent one only if it is a message. Packages that end at 0 are left out.
 */
fun countBadges(posted: List<PostedNotification>): Map<String, Int> {
    val counts = HashMap<String, Int>()
    for (n in posted) {
        if (n.ongoing || n.groupSummary || n.media || !n.canShowBadge) continue
        if (n.empty && n.messages == null) continue
        if (n.category in StatusCategories) continue
        if (n.silent && n.messages == null && n.category !in MessageCategories) continue
        val count = when {
            // A conversation lists its unread messages; the user's own replies are not counted,
            // and one that holds only those has nothing new.
            n.messages != null -> n.messages
            n.number > 0 -> n.number
            else -> 1
        }
        if (count > 0) counts[n.packageName] = (counts[n.packageName] ?: 0) + count
    }
    return counts
}
