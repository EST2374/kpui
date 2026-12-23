package dev.kpui.shell

import dev.kpui.*

const val OSD_WIDTH = 280
const val OSD_HEIGHT = 60

private const val TRACK = 144f

/** What a key just changed, shown for a moment. */
enum class Osd { Volume, Microphone, Brightness }

/** The level a key changed, in the middle of the screen's top; there only while [ShellModel.osd] is. */
class OsdView(private val model: ShellModel, private val look: Themes) : View() {
    override fun render(): Element = themed(look) {
        val palette = theme.palette
        w(OSD_WIDTH.px); h(OSD_HEIGHT.px); p(8.px); textColor(palette.text); textSize(13.px)
        val which = model.osd ?: return@themed
        val off = which == Osd.Volume && model.muted || which == Osd.Microphone && model.microphoneMuted
        val share = when (which) {
            Osd.Volume -> model.volume
            Osd.Microphone -> model.microphone
            Osd.Brightness -> model.brightness
        } ?: 0f
        div {
            row(); itemsCenter(); gap(12.px); px(16.px); flex1(); h((OSD_HEIGHT - 16).px); drop(18f); bg(palette.window); border(1.px, palette.border); shadowLg()
            icon(
                when (which) {
                    Osd.Volume -> if (off) ShellIcons.Muted else ShellIcons.Volume
                    Osd.Microphone -> if (off) ShellIcons.MicrophoneOff else ShellIcons.Microphone
                    Osd.Brightness -> ShellIcons.Sun
                },
            ) { size(20.px); stroke(1.8f); color(if (off) palette.danger else palette.text) }
            div {
                w(TRACK.px); flexNone(); h(5.px); rounded(3.px); bg(palette.surfacePressed); overflowHidden()
                div {
                    h(5.px); rounded(3.px); bg(if (off) palette.textMuted else palette.accent)
                    animate(share.coerceIn(0f, 1f), 90) { w((it * TRACK).px) }
                }
            }
            muted(if (off) "Off" else percent(share)) { flex1(); textEnd() }
        }
    }
}
