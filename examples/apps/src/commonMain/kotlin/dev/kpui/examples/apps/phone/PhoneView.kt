package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.accessGate

/** The accent of the phone app: a clear blue. */
private val phoneAccent = rgb(0x2F6FEB)

/** The phone app's light and dark theme, starting in [mode]. */
fun phoneThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(phoneAccent),
    dark = Theme.dark().withAccent(phoneAccent, onAccent = Color.White),
    mode = mode,
)

/**
 * The phone app's screen. Until it may read contacts and calls it explains why it needs them;
 * what it shows then grows with the roadmap's items.
 */
class PhoneView(val model: PhoneModel, val themes: Themes = phoneThemes()) : View() {
    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        div {
            row(); itemsCenter(); h(56.px); px(20.px)
            text("Phone") { size(22.px); weight(FontWeight.SemiBold) }
        }
        accessGate(
            model.access,
            title = "Your contacts and calls",
            why = "The phone app shows who called and suggests contacts while you dial. " +
                "Nothing leaves the phone.",
            icon = AppIcons.Contacts,
        ) {
            center(); gap(8.px)
            text("Contacts and calls are allowed.") { color(theme.palette.textMuted) }
        }
    }
}
