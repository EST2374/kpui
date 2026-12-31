package dev.kpui.shell

import dev.kpui.Image
import dev.kpui.shell.toplevels.*
import kotlin.concurrent.AtomicReference
import kotlin.concurrent.Volatile
import kotlinx.cinterop.*

/**
 * A compositor that tells of its windows by wlr-foreign-toplevel-management, as phoc does and
 * most others built on wlroots. Phoc draws them small as well, by the protocol it has for Phosh.
 */
internal class Toplevels(name: String) : Desktop(name) {
    private val all = tops_open(staticCFunction { all -> toldWindows(all) }, staticCFunction { id, pixels, width, height, stride -> toldPicture(id, pixels, width, height, stride) })

    @Volatile private var open: List<OpenWindow>? = null

    override val follows get() = all != null

    /** Only once it did: a compositor without the protocol is told apart by its silence. */
    override val tellsWindows get() = open != null

    override fun follow(windows: () -> Unit, layout: () -> Unit) {
        toldWindows = { now -> open = now?.let(::listed); windows() }
        toldPicture = { id, pixels, width, height, stride -> if (pixels != null) pictured(id.toString(), pixels, width, height, stride) }
        // Again without pictures if it ended: phoc ends it for asking while another program has them.
        if (tops_run(all, 1) != 0) tops_run(all, 0)
    }

    /** The windows as they are now; one that belongs to another, a question over its app, is not one to go to. */
    private fun listed(all: CPointer<tops>): List<OpenWindow> {
        val found = generateSequence(all.pointed.windows) { it.pointed.next }.map { it.pointed }.filter { it.known != 0 && it.dialog == 0 }.sortedByDescending { it.used }
        return found.mapIndexed { at, it -> OpenWindow(it.id.toString(), it.app?.toKString().orEmpty(), it.title?.toKString().orEmpty(), 0, at, it.active != 0) }.toList()
    }

    override fun windows() = open

    override fun focusWindow(id: String) = ask(TOPS_ACTIVATE, id)

    override fun closeWindow(id: String) = ask(TOPS_CLOSE, id)

    private fun ask(what: UInt, id: String, width: Int = 0, height: Int = 0) { id.toUIntOrNull()?.let { tops_ask(all ?: return, what.toInt(), it, width, height) } }

    /** Who waits for a window's picture: asked for on one thread, answered on another. */
    private val waiting = AtomicReference<Map<String, (Image) -> Unit>>(emptyMap())

    override fun pictureWindow(id: String, width: Int, height: Int, then: (Image) -> Unit) {
        change { it + (id to then) }
        ask(TOPS_PICTURE, id, width, height)
    }

    private fun pictured(id: String, pixels: CPointer<UByteVar>, width: Int, height: Int, stride: Int) {
        val then = change { it - id }[id] ?: return
        val out = ByteArray(width * height * 4)
        out.usePinned { tops_turn(it.addressOf(0).reinterpret(), pixels, width, height, stride) }
        then(Image(width, height, out))
    }

    /** Changes who waits and gives those who did before. */
    private fun change(to: (Map<String, (Image) -> Unit>) -> Map<String, (Image) -> Unit>): Map<String, (Image) -> Unit> {
        while (true) {
            val before = waiting.value
            if (waiting.compareAndSet(before, to(before))) return before
        }
    }
}

/** What the running [Toplevels] does with what it hears: a function given to C can hold nothing itself. */
private var toldWindows: (CPointer<tops>?) -> Unit = {}
private var toldPicture: (UInt, CPointer<UByteVar>?, Int, Int, Int) -> Unit = { _, _, _, _, _ -> }
