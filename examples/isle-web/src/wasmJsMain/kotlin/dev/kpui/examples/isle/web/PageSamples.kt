// What the page adds to the made-up messages and the made-up camera, so that they answer as a phone does.
package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.camera.CameraHardware
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.CameraView
import dev.kpui.examples.apps.camera.SampleCamera
import dev.kpui.examples.apps.camera.Shot
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.SampleMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The made-up messages of the last days, with their picture. */
internal fun pageMessages(): SampleMessages = SampleMessages(now(), clock = ::now).also {
    it.pictures["lake"] = landscape(MediaItem(4, 0), 640, 480)
}

/** The messages of [store], of which one that is written arrives a moment later, as over a network, in [scope]. */
internal class DeliveredMessages(
    private val store: SampleMessages,
    private val scope: CoroutineScope = CoroutineScope(Kpui.uiDispatcher),
) : MessageStore by store {
    override suspend fun send(thread: Long, to: String, text: String) {
        store.send(thread, to, text)
        deliver(store.sent.last())
    }

    override suspend fun sendMms(thread: Long, to: List<String>, text: String, attachments: List<Attachment>): List<Attachment> {
        val tooLarge = store.sendMms(thread, to, text, attachments)
        if (tooLarge.isEmpty()) deliver(store.sent.last())
        return tooLarge
    }

    override suspend fun retry(id: String) {
        store.retry(id)
        deliver(id)
    }

    private fun deliver(id: String) {
        scope.launch {
            delay(SENT_AFTER)
            store.report(id, Delivery.Sent)
            delay(DELIVERED_AFTER)
            store.report(id, Delivery.Delivered)
        }
    }

    private companion object {
        const val SENT_AFTER = 700L
        const val DELIVERED_AFTER = 900L
    }
}

/**
 * The camera, whose photos are those of [picture], one of them taken already: the one beside the
 * shutter opens over it, as the gallery does on a phone.
 */
internal class CameraPage(picture: (Int) -> ImageRequest) : View() {
    private val sample = SampleCamera(pictures = picture)
    private var shown by state<Shot?>(null)

    val model = CameraModel(
        object : CameraHardware by sample {
            override fun review(shot: Shot) {
                shown = shot
            }
        },
        Kpui.settings("camera"),
    )
    private val camera = CameraView(model)

    init {
        sample.galleryNewest = Shot("sample:photo/0", picture(0))
    }

    override fun render(): Element = div {
        relative(); col(); sizeFull()
        child(camera)
        shown?.let { photo(it) }
    }

    private fun Div.photo(shot: Shot) = div {
        id("shot"); absolute(); inset(0.px); bg(Color.Black); modal()
        onBack { shown = null }
        // A tap beside the picture is not one on the camera behind it.
        onClick { }
        animate(1f, 180, from = 0f) { t -> opacity(t) }
        shot.picture?.let { img(it) { absolute(); inset(0.px); fit(ObjectFit.Contain) } }
        div {
            id("close-shot"); absolute(); left(8.px); top(8.px); size(48.px); row(); center(); roundedFull(); bg(Color.Black.withAlpha(0.4f)); cursorPointer()
            role(Role.Button); label("Back to the camera")
            onClick { shown = null }
            icon(AppIcons.Back) { size(24.px); color(Color.White) }
        }
    }
}
