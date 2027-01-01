package dev.kpui

/**
 * A short vibration that confirms what a finger did, for [Window.performHaptic]. Each kind is
 * one the platform knows, so that it feels like the rest of the phone; Android maps them to
 * `HapticFeedbackConstants` (falling back to an older constant where a newer one is missing)
 * and leaves them out when the user turned touch feedback off. A native program on a Linux phone
 * asks feedbackd for the nearest of its events, which follows the user's setting there. The
 * desktop, the browser and the tests feel nothing.
 */
enum class Haptic {
    /** A key of a keyboard or a dial pad went down. */
    KeyPress,

    /** A long press was taken: a menu opens, a word is selected, an item lifts to be moved. */
    LongPress,

    /** One step of something that moves in steps: a page snapped into place, a slider's step, a dial's hour. */
    Tick,

    /** Something held is let go where it is taken: an app dropped on the home screen. */
    Drop,

    /** An action was done for good: sent, saved, deleted. */
    Confirm,

    /** An action was refused: a drop where nothing can go, a wrong PIN. */
    Reject,

    /** A selection handle moved on to another character. */
    TextHandleMove,
}
