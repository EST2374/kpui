package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.gallery.VideoListener
import dev.kpui.examples.apps.gallery.VideoPlayer
import dev.kpui.web.BrowserWindow
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * A video of the photos app: a `<video>` of the browser's behind the canvas of [host], where the
 * viewer's platform view [key] leaves a hole for it ([BrowserWindow.addPlatformView]). It goes
 * there once its first picture is, so that the thumbnail shows until then.
 *
 * A browser that lets no page play sounds that its user has not touched yet, or one that is told
 * to play none, leaves the video paused, and the play button starts it.
 */
internal class WebVideo(
    private val host: BrowserWindow,
    override val key: Any,
    private val listener: VideoListener,
    file: suspend () -> JsAny,
) : VideoPlayer {
    private val scope = MainScope()
    private val video = newVideo(::on)
    private var ready = false
    private var released = false

    // What was asked for while the file was still being opened.
    private var wanted = false
    private var start = 0L

    init {
        scope.launch {
            val opened = try {
                file()
            } catch (_: Exception) {
                // Gone or no longer allowed since the folder was read.
                on("error", 0.0)
                return@launch
            }
            openVideo(video, opened)
        }
    }

    // [millis] is how long the video runs.
    private fun on(event: String, millis: Double) {
        if (released) return
        when (event) {
            "ready" -> {
                if (ready) return
                ready = true
                host.addPlatformView(key, video)
                listener.sized(pictureWidth(video), pictureHeight(video))
                listener.prepared(millis.toLong())
                if (start > 0) seekVideo(video, start.toDouble(), exact = true)
                if (wanted) playVideo(video, ::on)
            }
            "playing" -> if (!wanted) {
                // The keyboard's play key, or the browser's own controls for what makes a sound.
                wanted = true
                listener.played()
            }
            "pause" -> if (wanted) {
                wanted = false
                listener.paused()
            }
            "ended" -> {
                wanted = false
                listener.ended()
            }
            "error" -> {
                wanted = false
                listener.failed()
            }
        }
    }

    override val position: Long get() = if (ready) positionOf(video).toLong() else start

    override fun play() {
        wanted = true
        if (ready) playVideo(video, ::on)
    }

    override fun pause() {
        wanted = false
        if (ready) pauseVideo(video)
    }

    override fun seekTo(millis: Long, exact: Boolean) {
        if (ready) seekVideo(video, millis.toDouble(), exact) else start = millis
    }

    override fun mute(on: Boolean) = muteVideo(video, on)

    override fun release() {
        if (released) return
        released = true
        scope.cancel()
        host.removePlatformView(key)
        closeVideo(video)
    }
}

/**
 * A `<video>` that says what happens to it: `ready` with its length once its first picture is
 * there, then `playing`, `pause`, `ended` and `error`.
 */
private fun newVideo(on: (String, Double) -> Unit): JsAny = js(
    """(() => {
        const video = document.createElement('video');
        video.playsInline = true;
        video.preload = 'auto';
        video.disablePictureInPicture = true;
        Object.assign(video.style, { objectFit: 'contain', background: '#000' });
        const say = event => on(event, Number.isFinite(video.duration) ? video.duration * 1000 : 0);
        // What a browser recorded itself does not say how long it is, but its end does.
        let measuring = false;
        video.onloadedmetadata = () => {
            // Only its sound can be played, as with a picture in a format the browser does not know.
            if (!video.videoWidth) return say('error');
            if (video.duration === Infinity) { measuring = true; video.currentTime = 1e9; }
        };
        const look = () => {
            if (video.readyState < 2 || video.seeking) return;
            if (measuring) { measuring = false; video.currentTime = 0; } else say('ready');
        };
        video.onloadeddata = look;
        video.onseeked = look;
        video.onplaying = () => { if (!measuring && !video.paused) say('playing'); };
        // An event comes later than what it is about: it may play again already. It pauses at its end too, and says that next.
        video.onpause = () => { if (video.paused && !video.ended) say('pause'); };
        video.onended = () => { if (!measuring) say('ended'); };
        video.onerror = () => { if (video.src) say('error'); };
        return video;
    })()""",
)

private fun openVideo(video: JsAny, file: JsAny) { js("video.src = URL.createObjectURL(file)") }

private fun closeVideo(video: JsAny) {
    js("{ const address = video.src; video.pause(); video.removeAttribute('src'); video.load(); if (address) URL.revokeObjectURL(address); }")
}

private fun playVideo(video: JsAny, on: (String, Double) -> Unit) {
    // Refused, it never began: no event says so. Paused again at once, it is refused too.
    js("video.play().catch(e => { if (e.name === 'NotAllowedError') on('pause', 0); })")
}

private fun pauseVideo(video: JsAny) { js("video.pause()") }

private fun muteVideo(video: JsAny, on: Boolean) { js("video.muted = on") }

private fun pictureWidth(video: JsAny): Int = js("video.videoWidth")

private fun pictureHeight(video: JsAny): Int = js("video.videoHeight")

private fun positionOf(video: JsAny): Double = js("video.currentTime * 1000")

private fun seekVideo(video: JsAny, millis: Double, exact: Boolean) {
    js("{ if (!exact && video.fastSeek) video.fastSeek(millis / 1000); else video.currentTime = millis / 1000; }")
}
