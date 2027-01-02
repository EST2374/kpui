package dev.kpui.examples.android

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import dev.kpui.skin.SkinHost

/**
 * Shows the user the skin (docs/SKINS.md) that another app opens with this one or shares with it:
 * they add it or not. [again] says that the intent came to `onNewIntent`.
 */
internal fun Activity.offerSkin(intent: Intent, skins: SkinHost, again: Boolean = false) {
    val shared = when (intent.action) {
        Intent.ACTION_VIEW -> listOfNotNull(intent.data?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT })
        Intent.ACTION_SEND -> sharedFiles(intent).ifEmpty { clippedFiles(intent) }
        else -> return
    }
    givenFiles(intent, again, shared).firstOrNull()?.let { skins.offer(picked(it)) }
}
