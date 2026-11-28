package dev.kpui.examples.apps.music

import dev.kpui.Action
import dev.kpui.Keymap
import dev.kpui.Kpui

/** Plays or pauses, from Space, a menu or a test. */
object TogglePlayback : Action

/** Skips to the next track. */
object NextTrack : Action

/** Back to the start of the track, or to the one before (see [MusicModel.previous]). */
object PreviousTrack : Action

/**
 * The player's keys, inside its key context, so that they do nothing in another app of the
 * same process. Space stays a space in the search field and a click on a focused button: keys
 * the focused element uses itself go to no binding.
 */
val musicKeymap = Keymap {
    context(MusicView.KEY_CONTEXT) {
        bind("space", TogglePlayback)
        bind("primary-right", NextTrack)
        bind("primary-left", PreviousTrack)
    }
}

/** Adds [musicKeymap] to the bindings of every window, once; a user's keymap added later overrides it. */
fun installMusicKeys() {
    if (musicKeymap.bindings.first() !in Kpui.keymap.bindings) Kpui.keymap.add(musicKeymap)
}
