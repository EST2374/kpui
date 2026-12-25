package dev.kpui.examples.apps.camera

/** Whose place an address names that another app gives the camera for its photo or video. */
enum class OutputPlace {
    /** The asking app's own: the file it made for the photo, as most apps do. */
    Asker,

    /** One of this app's own: no other app has a reason to name it. */
    ThisApp,

    /** A picture or video of the phone's library. */
    Library,

    /** Anything else: another app's files, a folder the user picked. */
    Other,
}

/**
 * The place another app names for the photo or video it asks the camera for (Android's
 * `EXTRA_OUTPUT`), by what the platform found out about it.
 *
 * The camera writes there with its own rights, and those are more than the asking app's: this
 * app reads and writes its notes and messages, the whole library and every folder the user
 * picked for it. Written wherever an app says, a photo would land on top of any of those. So
 * the camera writes only where the asking app could have written itself ([allowed]), or where
 * there is nothing to lose.
 */
data class CaptureOutput(
    /** The address's scheme, as written. */
    val scheme: String?,
    /** Whose the place is. */
    val place: OutputPlace,
    /** The app that asks is this one. */
    val fromThisApp: Boolean = false,
    /** The system says the asking app itself may write there (for [OutputPlace.Library] and [OutputPlace.Other]). */
    val askerMayWrite: Boolean = false,
    /** The library's item was made by the asking app (for [OutputPlace.Library]). */
    val madeByAsker: Boolean = false,
    /** The library's item holds nothing yet: the app made it just now, for this photo (for [OutputPlace.Library]). */
    val empty: Boolean = false,
) {
    /** Whether the camera writes there. */
    val allowed: Boolean
        get() = when {
            // A path of the file system is read with this app's eyes alone: nothing says whose it is.
            scheme != "content" -> false
            fromThisApp -> true
            else -> when (place) {
                OutputPlace.Asker -> true
                OutputPlace.ThisApp -> false
                OutputPlace.Library -> askerMayWrite || madeByAsker || empty
                OutputPlace.Other -> askerMayWrite
            }
        }
}
