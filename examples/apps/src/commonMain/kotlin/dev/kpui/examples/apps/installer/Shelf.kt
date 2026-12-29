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
 * Where the installer takes the apps from: the project's F-Droid repository ([FdroidShelf]) or,
 * while developing, the APKs of this checkout's last build ([BuildShelf]). Both calls block and
 * run on the model's worker thread; a failure throws, with words for the page where it can.
 */
interface AppShelf {
    /** How the page names where the apps come from. */
    val title: String

    /** The apps on offer, in the order they are shown. */
    fun apps(): List<OfferedApp>

    /**
     * The APK of [app] as a file on this computer, downloaded and checked where it comes from
     * elsewhere; [progress] hears the share of it that is there, from 0 to 1.
     */
    fun apk(app: OfferedApp, progress: (Float) -> Unit = {}): File
}

/** The project's own F-Droid repository (R3), where the released apps are offered. */
const val PROJECT_REPOSITORY = "https://est2374.github.io/kpui/fdroid/repo"

/**
 * The SHA-256 of the certificate that signs [PROJECT_REPOSITORY]'s index, as F-Droid shows it and
 * the page `/apps/` names it. Built in, so that a program that was only installed (the toolbox
 * from the application menu) trusts that repository and no other; a new repository key needs a
 * new release of this program (docs/RELEASING.md, "the F-Droid repository's key").
 */
const val PROJECT_REPOSITORY_FINGERPRINT = "7bfcc70119b30291ca9d588cec2efffc91e0b9c65de10fdc97e0b1a56de6190d"
