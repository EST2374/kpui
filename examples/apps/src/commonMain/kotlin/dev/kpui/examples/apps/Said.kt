package dev.kpui.examples.apps

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * What an app says about something it has just done, for a few seconds: "Vienna removed", with an
 * [undo] where it can be put back. That is how the apps take something off a list: at once and
 * with a way back, not after a question (AGENTS.md, "Nothing is lost by a stray tap"). A model has
 * one, and its view shows it with [saidBar].
 */
class Said : Entity() {
    /** The words on the screen now, or `null`. */
    var text: String? by state(null)
        private set

    /** Whether [undo] takes back what [text] tells of. */
    var undoable: Boolean by state(false)
        private set

    private var way: (() -> Unit)? = null
    private var going: Job? = null

    /** Says [text] in place of what was said before, whose way back is gone with it; [undo] puts back what it tells of. */
    fun tell(text: String, undo: (() -> Unit)? = null) {
        going?.cancel()
        this.text = text
        way = undo
        undoable = undo != null
        going = launch {
            delay(readingMillis(text, STAYS_MILLIS))
            dismiss()
        }
    }

    /** Puts back what [text] tells of. */
    fun undo() {
        val back = way
        dismiss()
        back?.invoke()
    }

    /** Says nothing any more: the time is over, or there is nothing left that could be put back. */
    fun dismiss() {
        going?.cancel()
        going = null
        text = null
        way = null
        undoable = false
    }

    companion object {
        /** How long, at least, the words stay, with their undo. */
        const val STAYS_MILLIS = 5_000L
    }
}

/** Shows what [said] says at the foot of the window, while it says something; [style] moves it. */
internal fun ParentElement.saidBar(said: Said, style: Div.() -> Unit = {}) {
    val words = said.text ?: return
    snackbar(words, action = if (said.undoable) "Undo" else null, onAction = said::undo, style = { id("said"); style() })
}
