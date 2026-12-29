package dev.kpui.examples.apps.installer

import java.io.File

/** One app the installer offers, in its newest version. */
class OfferedApp(
    /** The Android package, `dev.kpui.clock`. */
    val id: String,
    val name: String,
    val summary: String,
    val versionName: String,
    val versionCode: Long,
    /** The icon's PNG, or `null` where the shelf has none. */
    val icon: ByteArray?,
    /** The APK's size in bytes, where the shelf knows it before the download. */
    val size: Long?,
)

/**
 * Where the installer takes the apps from: the project's F-Droid repository (`FdroidShelf`, in
 * the browser `WebShelf`) or, while developing, the APKs of this checkout's last build (`BuildShelf`). Both calls may block and
 * run on the model's worker thread; a failure throws, with words for the page where it can.
 */
interface AppShelf {
    /** How the page names where the apps come from. */
    val title: String

    /** The apps on offer, in the order they are shown. */
    suspend fun apps(): List<OfferedApp>

    /**
     * The APK of [app] as a file on this computer, downloaded and checked where it comes from
     * elsewhere; [progress] hears the share of it that is there, from 0 to 1.
     */
    suspend fun apk(app: OfferedApp, progress: (Float) -> Unit = {}): File
}

/** The project's own F-Droid repository (R3), where the released apps are offered. */
const val PROJECT_REPOSITORY = "https://est2374.github.io/kpui/fdroid/repo"

/**
 * The SHA-256 of the certificate that signs [PROJECT_REPOSITORY], in hex, as its page `/apps/` shows
 * it. Made for the first release (calculator 0.1.0, 2026-12-29); a new key needs a new value here
 * (docs/RELEASING.md).
 */
const val PROJECT_REPOSITORY_KEY = "7bfcc70119b30291ca9d588cec2efffc91e0b9c65de10fdc97e0b1a56de6190d"
