package dev.kpui.examples.android

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.kpui.Image
import dev.kpui.examples.apps.statusbar.BarMedia
import dev.kpui.examples.apps.statusbar.Glyph
import dev.kpui.examples.apps.statusbar.MediaButton
import dev.kpui.examples.apps.statusbar.MediaKey
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * Follows what plays on the phone, for the status bar's pill and card: the media session that
 * plays, or else the one that did last. Android shows an app the sessions of others as long as
 * the user lets it read the notifications ([BadgeListener]).
 *
 * All on the main thread but the pictures, which [worker] draws small; [describe] tells what the
 * app's notification knows, and [changed] hears of every change.
 */
internal class PlayerWatcher(
    private val context: Context,
    private val worker: Executor,
    private val describe: (packageName: String) -> App,
    private val changed: (BarMedia?) -> Unit,
) {
    /** What is known of the player's app from its notification. */
    class App(val name: String, val note: String?, val picture: Image?, val info: ApplicationInfo?)

    private val main = Handler(Looper.getMainLooper())
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val density = context.resources.displayMetrics.density
    private var listening = false
    private var controller: MediaController? = null
    private var turn = 0

    // The last cover, as the player gave it and as it is shown: players tell the same one again
    // with every change of anything else.
    private var art: Bitmap? = null
    private var cover: Image? = null
    private val glyphs = HashMap<String, Glyph?>()

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }

    private val events = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = read()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            // Another player may be the one that plays now.
            if (state?.isPlaying != true) active()?.let(::follow)
            read()
        }
        override fun onSessionDestroyed() = follow(active().orEmpty())
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = read()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = read()
    }

    private val listener get() = ComponentName(context, BadgeListener::class.java)

    private fun active(): List<MediaController>? = quiet { sessions.getActiveSessions(listener) }

    fun start() {
        if (listening) return
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, listener, main)
        } catch (e: SecurityException) {
            // Not allowed yet, or no longer; the next read of the notifications tries again.
            return
        }
        listening = true
        audio.registerAudioDeviceCallback(devices, main)
        follow(active().orEmpty())
    }

    fun stop() {
        if (!listening) return
        listening = false
        quiet { sessions.removeOnActiveSessionsChangedListener(sessionsChanged) }
        audio.unregisterAudioDeviceCallback(devices)
        follow(emptyList())
    }

    /** Picks the one to show from [all], which Android puts in the order of who was last heard. */
    private fun follow(all: List<MediaController>) {
        val now = controller
        val next = all.firstOrNull { it.playbackState.isPlaying }
            ?: all.firstOrNull { it.sessionToken == now?.sessionToken }
            ?: all.firstOrNull { it.hasSong && it.playbackState?.state == PlaybackState.STATE_PAUSED }
        if (next?.sessionToken != now?.sessionToken) {
            now?.let { quiet { it.unregisterCallback(events) } }
            next?.registerCallback(events, main)
            controller = next
        }
        read()
    }

    /** Tells what the player shows now. */
    fun read() {
        val from = controller
        val mine = ++turn
        val metadata = from?.metadata
        val state = from?.playbackState
        val title = metadata?.title()
        if (from == null || title == null || state == null || state.state in OVER) return changed(null)
        val app = describe(from.packageName)
        val actions = state.actions
        val bitmap = COVERS.firstNotNullOfOrNull { metadata.getBitmap(it) }
        val custom = state.customActions.take(BUTTONS)
        fun media(cover: Image?, buttons: List<MediaButton>) = BarMedia(
            app = app.name,
            title = title,
            artist = ARTISTS.firstNotNullOfOrNull { metadata.getString(it)?.takeIf(String::isNotBlank) }.orEmpty(),
            playing = state.isPlaying,
            cover = cover,
            output = output(),
            duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
            canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
            canPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
            canNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
            buttons = buttons,
            note = app.note,
        )
        val known = custom.all { key(from, it) in glyphs }
        fun buttons() = custom.mapNotNull { action -> glyphs[key(from, action)]?.let { MediaButton(action.name.toString(), it) } }
        if ((bitmap == null || bitmap === art) && known) return changed(media(if (bitmap == null) app.picture else cover, buttons()))
        try {
            worker.execute {
                val image = bitmap?.let { quiet { it.toImage((COVER_SIDE * density).toInt()) } }
                val drawn = custom.filter { key(from, it) !in glyphs }.associate { key(from, it) to quiet { drawn(app, from.packageName, it.icon) } }
                main.post {
                    glyphs += drawn
                    if (bitmap != null) {
                        art = bitmap
                        cover = image
                    }
                    if (mine == turn) changed(media(if (bitmap == null) app.picture else image, buttons()))
                }
            }
        } catch (e: RejectedExecutionException) {
            // The bar was closed meanwhile.
        }
    }

    private fun key(from: MediaController, action: PlaybackState.CustomAction) = "${from.packageName}/${action.icon}"

    private fun drawn(app: App, packageName: String, icon: Int): Glyph? {
        val info = app.info ?: context.packageManager.getApplicationInfo(packageName, 0)
        val resources = context.packageManager.getResourcesForApplication(info)
        return resources.getDrawable(icon, null)?.toGlyph((GLYPH_SIDE * density).toInt())
    }

    /** What the music is heard on, by the name its maker or the user gave it; empty for the phone itself. */
    private fun output(): String {
        val device = quiet {
            if (Build.VERSION.SDK_INT >= 33) {
                audio.getAudioDevicesForAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).firstOrNull()
            } else {
                audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in ELSEWHERE }
            }
        }
        return when (device?.type) {
            null -> ""
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headphones"
            in ELSEWHERE -> device.productName?.toString().orEmpty()
            else -> ""
        }
    }

    /** Where the song is now: players tell it only when it jumps. */
    fun position(): Long {
        val state = controller?.playbackState ?: return 0
        val since = if (state.isPlaying) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0
        val end = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
        return (state.position + since).coerceIn(0, if (end > 0) end else Long.MAX_VALUE)
    }

    fun press(key: MediaKey) {
        val controls = controller?.transportControls ?: return
        when (key) {
            MediaKey.Previous -> controls.skipToPrevious()
            MediaKey.Next -> controls.skipToNext()
            MediaKey.PlayPause -> if (controller?.playbackState.isPlaying) controls.pause() else controls.play()
        }
    }

    /** Presses the button at [index] of the shown [BarMedia.buttons]: those without a picture are not among them. */
    fun pressButton(index: Int) {
        val from = controller ?: return
        val action = from.playbackState?.customActions.orEmpty().take(BUTTONS).filter { glyphs[key(from, it)] != null }.getOrNull(index) ?: return
        from.transportControls.sendCustomAction(action, action.extras)
    }

    fun seek(position: Long) {
        controller?.transportControls?.seekTo(position)
    }

    /** The player's own screen, where its session names one. */
    val screen: PendingIntent? get() = controller?.sessionActivity

    private val MediaController.hasSong: Boolean get() = metadata?.title() != null

    private fun MediaMetadata.title(): String? = TITLES.firstNotNullOfOrNull { getString(it)?.takeIf(String::isNotBlank) }

    // A short stop for the network is not a pause: the button would jump.
    private val PlaybackState?.isPlaying: Boolean
        get() = this?.state == PlaybackState.STATE_PLAYING || this?.state == PlaybackState.STATE_BUFFERING

    private fun Bitmap.toImage(side: Int): Image {
        // A copy in software: the player may recycle its own, and only that can be scaled anywhere.
        val scale = side / minOf(width, height).toFloat()
        val small = if (scale >= 1f) this else Bitmap.createScaledBitmap(this, (width * scale).toInt(), (height * scale).toInt(), true)
        val kept = small.copy(Bitmap.Config.ARGB_8888, false)
        return Image(kept.width, kept.height, kept)
    }

    private companion object {
        const val COVER_SIDE = 120
        const val GLYPH_SIDE = 22

        /** What the card has room for beside the usual three. */
        const val BUTTONS = 2

        val OVER = setOf(PlaybackState.STATE_NONE, PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR)
        val TITLES = listOf(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val ARTISTS = listOf(
            MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
        )
        val COVERS = listOf(
            MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON,
        )
        val ELSEWHERE = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_HEARING_AID,
            // TYPE_BLE_HEADSET and TYPE_BLE_SPEAKER, which have names only from Android 12 on.
            26, 27,
        )
    }
}
