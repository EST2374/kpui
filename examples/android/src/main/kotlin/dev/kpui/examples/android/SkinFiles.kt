package dev.kpui.examples.android

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import dev.kpui.examples.apps.skins.SkinFolder
import dev.kpui.examples.platform.JavaFolder
import dev.kpui.skin.SkinHost
import java.io.File

/** What a skin is when another app shares it: a manifest, or a ZIP file, which goes by two names, of a manifest and pictures. */
internal val SKIN_TYPES = setOf("application/json", "application/zip", "application/x-zip-compressed")

/** Where the skins of [app] that have pictures are kept. */
internal fun skinFolder(context: Context, app: String) = SkinFolder(JavaFolder(File(context.filesDir, "skins/$app")))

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
