package dev.kpui.native

import dev.kpui.TextKind
import dev.kpui.native.sdl.*
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi

/**
 * What SDL's text input is started with for a kind of text: on Wayland SDL turns these into
 * text-input-v3's content purpose and hints, which on-screen keyboards (squeekboard, Maliit)
 * read as Android's keyboards read an `EditorInfo`.
 */
@OptIn(ExperimentalForeignApi::class)
internal data class TextInputKind(
    val type: SDL_TextInputType,
    val capitalization: SDL_Capitalization,
    val autocorrect: Boolean,
    val multiline: Boolean,
)

/** The same choices as `KpuiInputConnection` makes on Android, so that a field asks the same of every keyboard. */
@OptIn(ExperimentalForeignApi::class)
internal fun textInputKind(kind: TextKind): TextInputKind = when (kind) {
    // SDL capitalises sentences unless told otherwise; Android's keyboards leave a single line
    // alone, as they do for a field that does not ask.
    TextKind.Line -> TextInputKind(SDL_TextInputType.SDL_TEXTINPUT_TYPE_TEXT, SDL_Capitalization.SDL_CAPITALIZE_NONE, autocorrect = true, multiline = false)
    TextKind.Literal -> TextInputKind(SDL_TextInputType.SDL_TEXTINPUT_TYPE_TEXT, SDL_Capitalization.SDL_CAPITALIZE_NONE, autocorrect = false, multiline = false)
    TextKind.Prose -> TextInputKind(SDL_TextInputType.SDL_TEXTINPUT_TYPE_TEXT, SDL_Capitalization.SDL_CAPITALIZE_SENTENCES, autocorrect = true, multiline = true)
    TextKind.Code -> TextInputKind(SDL_TextInputType.SDL_TEXTINPUT_TYPE_TEXT, SDL_Capitalization.SDL_CAPITALIZE_NONE, autocorrect = false, multiline = true)
    // Hidden and sensitive: keyboards neither show suggestions nor learn the words.
    TextKind.Password -> TextInputKind(SDL_TextInputType.SDL_TEXTINPUT_TYPE_TEXT_PASSWORD_HIDDEN, SDL_Capitalization.SDL_CAPITALIZE_NONE, autocorrect = false, multiline = false)
}

/** Starts SDL's text input on [window] for [kind]. */
@OptIn(ExperimentalForeignApi::class)
internal fun startTextInput(window: CPointer<cnames.structs.SDL_Window>, kind: TextKind) {
    val chosen = textInputKind(kind)
    val properties = SDL_CreateProperties()
    SDL_SetNumberProperty(properties, SDL_PROP_TEXTINPUT_TYPE_NUMBER, chosen.type.value.toLong())
    SDL_SetNumberProperty(properties, SDL_PROP_TEXTINPUT_CAPITALIZATION_NUMBER, chosen.capitalization.value.toLong())
    SDL_SetBooleanProperty(properties, SDL_PROP_TEXTINPUT_AUTOCORRECT_BOOLEAN, chosen.autocorrect)
    SDL_SetBooleanProperty(properties, SDL_PROP_TEXTINPUT_MULTILINE_BOOLEAN, chosen.multiline)
    SDL_StartTextInputWithProperties(window, properties)
    SDL_DestroyProperties(properties)
}
