package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.TAB_BAR
import dev.kpui.examples.apps.reasonOf
import dev.kpui.skin.*

/** The decline and hang-up red and the answer green: every call says by them what a button does, in every skin. */
private val RedKey = FixedColors(rgb(0xE5383B), Color.White)
private val GreenKey = FixedColors(rgb(0x1E9E50), Color.White)

/** A phone standing: the call at the ear. */
private const val ICON_EARPIECE = "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM10.5 6h3"

/** Headphones on a cable. */
private const val ICON_HEADPHONES = "M4 14v-2a8 8 0 0 1 16 0v2M4 14h3v6H5.5A1.5 1.5 0 0 1 4 18.5zM20 14h-3v6h1.5a1.5 1.5 0 0 0 1.5-1.5z"

/** The Bluetooth rune. */
private const val ICON_BLUETOOTH = "M7 7.5l10 9-5 4.5V3l5 4.5-10 9"

/** Two lines that become one: two calls joined. */
private const val ICON_MERGE = "M6 4v3a6 6 0 0 0 6 6v7M18 4v3a6 6 0 0 1-6 6M8.5 16.5 12 20l3.5-3.5"

/** The icon of a place where a call is heard. */
internal fun iconOf(kind: AudioRouteKind): String = when (kind) {
    AudioRouteKind.Earpiece -> ICON_EARPIECE
    AudioRouteKind.Wired -> ICON_HEADPHONES
    AudioRouteKind.Bluetooth -> ICON_BLUETOOTH
    AudioRouteKind.Speaker, AudioRouteKind.Other -> AppIcons.Volume
}

/** A key of the dial pad or of the tones during a call: its place in a skin, and what it types. */
class PhoneKey(val slot: ActionSlot, val key: Char)

/**
 * What the phone promises its skins: the dial pad and the three faces of a call, by names that
 * stay. The tabs, the recent calls and the contacts are the app's own, in the skin's colours.
 * `docs/SKINS.md` has it for designers.
 */
object PhoneContract : SkinContract("phone", version = 1, OWN_LOOK) {
    // With the drop that the apps are designed with (AppLook without a choice).
    override val light: Theme = phoneThemes().light.withCorners(CornerStyle.Drop, 10.px)
    override val dark: Theme = phoneThemes().dark.withCorners(CornerStyle.Drop, 10.px)

    // ---- the dial pad -----------------------------------------------------------------------

    /** The contacts that go with the digits so far. */
    val suggestions = area("dial.suggestions", role = "suggestion", label = "Suggestions", room = Size(200f, 56f))
    val number = value("dial.number", role = "number", label = "Number", sample = "0650 123456")
    val keys: List<PhoneKey> = "123456789*0#".map { key ->
        PhoneKey(
            action(
                "dial.key.${nameOf(key)}", role = if (key.isDigit()) "key" else "sign", sign = "$key",
                label = when (key) { '0' -> "0, hold for plus"; '1' -> "1, hold for your mailbox"; else -> spoken(key) },
                // Under the 1 the sign of the mailbox, which holding the key calls.
                word = SlotWord(T9.letters(key), "letters", icon = if (key == '1') AppIcons.Voicemail else null),
            ),
            key,
        )
    }

    /** With two SIMs, the one this call goes with. The app writes its name into it. */
    val sim = area("dial.sim", role = "sim", label = "SIM", room = Size(60f, 44f), sample = "SIM 1", collapses = true)
    val call = action("dial.call", role = "callKey", label = "Call", icon = AppIcons.Call, filled = true, word = SlotWord("Call", "callWord"))
    val backspace = action("dial.backspace", role = "tool", label = "Delete the last digit", icon = AppIcons.Backspace)

    val pad = screen("pad", slots, kept = TAB_BAR)

    // ---- a call -----------------------------------------------------------------------------

    /** The picture of who it is. Its light goes beyond its box. */
    val portrait = area("call.portrait", role = "portrait", label = "Picture", room = Size(48f, 48f), required = false, clipped = false)
    val name = value("call.name", role = "name", label = "Name", sample = "Anna Berg")

    /** Not there while the number is all that is known, since it is the name then. */
    val callNumber = value("call.number", role = "about", label = "Number", sample = "0650 1234567", collapses = true)
    val status = value("call.status", role = "about", label = "Call", sample = "0:42", counting = true)
    val hint = value("call.hint", role = "hint", label = "Note", sample = "Answering puts Ben on hold", collapses = true)

    /** The other call the phone has, or the people of a conference: seldom there. */
    val parties = area("call.parties", role = "party", label = "Other calls", room = Size(200f, 56f), collapses = true)

    val decline = action("call.decline", role = "answer", label = "Decline", icon = AppIcons.HangUp, filled = true, fixed = RedKey, word = SlotWord("Decline", "caption"))
    val accept = action("call.accept", role = "answer", label = "Answer", icon = AppIcons.Call, filled = true, fixed = GreenKey, apartFrom = "call.decline", word = SlotWord("Answer", "caption"))

    val mute = toggle("call.mute", role = "toggle", label = "Mute", icon = AppIcons.Mic, icons = mapOf("on" to AppIcons.MicOff), word = SlotWord("Mute", "caption"))
    val keypad = action("call.keypad", role = "toggle", label = "Keypad", icon = AppIcons.Keypad, filled = true, word = SlotWord("Keypad", "caption"))

    /** The loudspeaker, or with more to choose from, where the call is heard. */
    val audio = toggle(
        "call.audio", role = "toggle", label = "Speaker", icon = AppIcons.Volume, word = SlotWord("Speaker", "caption"),
        icons = mapOf("ear" to ICON_EARPIECE, "headphones" to ICON_HEADPHONES, "bluetooth" to ICON_BLUETOOTH),
    )
    val add = action("call.add", role = "toggle", label = "Add call", icon = AppIcons.Plus, word = SlotWord("Add call", "caption"))
    val merge = action("call.merge", role = "toggle", label = "Merge", icon = ICON_MERGE, word = SlotWord("Merge", "caption"), insteadOf = "call.add")
    val hold = toggle("call.hold", role = "toggle", label = "Hold", icon = AppIcons.Pause, filled = true, word = SlotWord("Hold", "caption"))
    val swap = action("call.swap", role = "toggle", label = "Swap", icon = AppIcons.Convert, word = SlotWord("Swap", "caption"), insteadOf = "call.hold")
    val end = action("call.end", role = "end", label = "End the call", icon = AppIcons.HangUp, filled = true, fixed = RedKey, word = SlotWord("End", "caption"))

    /** The tones sent during this call. */
    val typed = value("call.typed", role = "typed", label = "Typed", sample = "1234")
    val tones: List<PhoneKey> = "123456789*0#".map { PhoneKey(action("call.tone.${nameOf(it)}", role = "tone", label = spoken(it), sign = "$it"), it) }
    val closeKeypad = action("call.keypad-close", role = "quiet", label = "Hide the keypad", sign = "Hide")

    /** A call that rings. */
    val incoming = screen("incoming", listOf(portrait, name, callNumber, status, hint, parties, decline, accept))

    /** One that goes on, is being placed, or has just ended. */
    val ongoing = screen("ongoing", listOf(portrait, name, callNumber, status, parties, mute, keypad, audio, add, merge, hold, swap, end))

    /** One that goes on, with the keys for tones open. */
    val toneKeys = screen("tones", listOf(portrait, name, callNumber, status, typed) + tones.map { it.slot } + listOf(closeKeypad, end))

    private fun nameOf(key: Char): String = when (key) { '*' -> "star"; '#' -> "hash"; else -> "$key" }

    private fun spoken(key: Char): String = when (key) { '*' -> "Star"; '#' -> "Hash"; else -> "$key" }
}

/** The app's own look, as a manifest like any other. */
private const val OWN_LOOK = """{
  "format": 1, "app": "phone", "contract": 1, "id": "default", "name": "kpui",
  "tokens": { "colors": { "light": { "green": "#246f45", "onGreen": "#ffffff" }, "dark": { "green": "#4cb87a", "onGreen": "#0a1f14" } } },
  "styles": {
    "suggestion": { "text": "text", "size": 15, "align": "start" },
    "number":     { "text": "text", "size": 30 },
    "key":        { "fill": "surface", "text": "text", "size": 24, "radius": 16 },
    "sign":       { "fill": "surface", "text": "text", "size": 22, "radius": 16 },
    "letters":    { "text": "textMuted", "size": 10, "weight": "medium" },
    "sim":        { "fill": "surface", "text": "text", "size": 14, "weight": "medium", "radius": 16 },
    "callKey":    { "fill": "green", "text": "onGreen", "size": 20, "radius": 20, "word": "beside" },
    "callWord":   { "size": 14, "weight": "medium" },
    "tool":       { "text": "textMuted", "size": 26 },
    "portrait":   { "text": "text", "size": 34 },
    "name":       { "text": "text", "size": 30 },
    "about":      { "text": "textMuted", "size": 16 },
    "hint":       { "text": "textMuted", "size": 13 },
    "party":      { "text": "text", "size": 16, "align": "start" },
    "toggle":     { "fill": "surface", "text": "text", "fillOn": "text", "textOn": "window", "size": 26, "stroke": 2, "face": 64, "radius": 32, "corners": "round" },
    "caption":    { "text": "textMuted", "size": 13 },
    "answer":     { "size": 34, "face": 76, "radius": 38, "corners": "round" },
    "end":        { "size": 34, "face": 76, "radius": 38, "corners": "round", "word": "none" },
    "typed":      { "text": "text", "size": 28 },
    "tone":       { "text": "text", "size": 28, "radius": 30, "corners": "round" },
    "quiet":      { "text": "text", "size": 15, "radius": 22, "corners": "round" }
  },
  "screens": {
    "pad": [
      { "root": { "column": [
        { "slot": "dial.suggestions", "weight": 1 },
        { "column": [{ "slot": "dial.number" }], "pad": [0, 20], "height": 64 },
        { "column": [
          { "row": [{ "slot": "dial.key.1", "weight": 1 }, { "slot": "dial.key.2", "weight": 1 }, { "slot": "dial.key.3", "weight": 1 }], "gap": 14, "height": 56 },
          { "row": [{ "slot": "dial.key.4", "weight": 1 }, { "slot": "dial.key.5", "weight": 1 }, { "slot": "dial.key.6", "weight": 1 }], "gap": 14, "height": 56 },
          { "row": [{ "slot": "dial.key.7", "weight": 1 }, { "slot": "dial.key.8", "weight": 1 }, { "slot": "dial.key.9", "weight": 1 }], "gap": 14, "height": 56 },
          { "row": [{ "slot": "dial.key.star", "weight": 1 }, { "slot": "dial.key.0", "weight": 1 }, { "slot": "dial.key.hash", "weight": 1 }], "gap": 14, "height": 56 }
        ], "gap": 10, "pad": [0, 48] },
        { "row": [
          { "row": [{ "space": 1 }, { "slot": "dial.sim", "height": 56 }, { "space": 1 }], "weight": 1 },
          { "slot": "dial.call", "width": 128, "height": 56 },
          { "row": [{ "space": 1 }, { "slot": "dial.backspace", "width": 56, "height": 56 }, { "space": 1 }], "weight": 1 }
        ], "pad": [12, 20, 16, 20] }
      ] } },
      { "when": "wide", "root": { "row": [
        { "column": [
          { "slot": "dial.suggestions", "weight": 1 },
          { "column": [{ "slot": "dial.number" }], "pad": [0, 20], "height": 64 },
          { "row": [
            { "row": [{ "space": 1 }, { "slot": "dial.sim", "height": 56 }, { "space": 1 }], "weight": 1 },
            { "slot": "dial.call", "width": 128, "height": 56 },
            { "row": [{ "space": 1 }, { "slot": "dial.backspace", "width": 56, "height": 56 }, { "space": 1 }], "weight": 1 }
          ], "pad": [12, 20, 16, 20] }
        ], "weight": 1 },
        { "column": [
          { "space": 1 },
          { "row": [{ "slot": "dial.key.1", "weight": 1 }, { "slot": "dial.key.2", "weight": 1 }, { "slot": "dial.key.3", "weight": 1 }], "gap": 14, "height": 56 },
          { "row": [{ "slot": "dial.key.4", "weight": 1 }, { "slot": "dial.key.5", "weight": 1 }, { "slot": "dial.key.6", "weight": 1 }], "gap": 14, "height": 56 },
          { "row": [{ "slot": "dial.key.7", "weight": 1 }, { "slot": "dial.key.8", "weight": 1 }, { "slot": "dial.key.9", "weight": 1 }], "gap": 14, "height": 56 },
          { "row": [{ "slot": "dial.key.star", "weight": 1 }, { "slot": "dial.key.0", "weight": 1 }, { "slot": "dial.key.hash", "weight": 1 }], "gap": 14, "height": 56 },
          { "space": 1 }
        ], "gap": 8, "pad": [0, 20, 8, 8], "weight": 1 }
      ] } }
    ],
    "incoming": [
      { "root": { "column": [
        { "column": [
          { "column": [
            { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 96, "height": 96 }, { "space": 1 }] },
            { "column": [
              { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 },
              { "slot": "call.hint" }
            ], "gap": 6 }
          ], "gap": 24 },
          { "slot": "call.parties" }
        ], "gap": 20, "weight": 1 },
        { "row": [{ "slot": "call.decline", "width": 76 }, { "space": 1 }, { "slot": "call.accept", "width": 76 }], "pad": [0, 24] }
      ], "gap": 16, "pad": [72, 24, 112, 24] } },
      { "when": "short", "root": { "column": [
        { "space": 0.4 },
        { "column": [
          { "column": [
            { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 72, "height": 72 }, { "space": 1 }] },
            { "column": [
              { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 },
              { "slot": "call.hint" }
            ], "gap": 6 }
          ], "gap": 18 },
          { "slot": "call.parties" }
        ], "gap": 20, "pad": [0, 0, 16, 0] },
        { "space": 1 },
        { "row": [{ "slot": "call.decline", "width": 76 }, { "space": 1 }, { "slot": "call.accept", "width": 76 }], "pad": [0, 24] },
        { "space": 0.6 }
      ], "pad": [8, 24, 12, 24] } },
      { "when": "wide", "root": { "row": [
        { "column": [
          { "space": 1 },
          { "column": [
            { "column": [
              { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 72, "height": 72 }, { "space": 1 }] },
              { "column": [
                { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 },
                { "slot": "call.hint" }
              ], "gap": 6 }
            ], "gap": 18 },
            { "slot": "call.parties" }
          ], "gap": 20 },
          { "space": 1 }
        ], "weight": 1 },
        { "column": [
          { "space": 1 },
          { "row": [{ "slot": "call.decline", "width": 76 }, { "space": 1 }, { "slot": "call.accept", "width": 76 }], "pad": [0, 24] },
          { "space": 1 }
        ], "weight": 1 }
      ], "gap": 24, "pad": [12, 24] } }
    ],
    "ongoing": [
      { "root": { "column": [
        { "column": [
          { "column": [
            { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 96, "height": 96 }, { "space": 1 }] },
            { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 }
          ], "gap": 24 },
          { "slot": "call.parties" }
        ], "gap": 20, "weight": 1 },
        { "column": [
          { "row": [
            { "slot": "call.mute", "width": 96 },
            { "space": 1 },
            { "slot": "call.keypad", "width": 96 },
            { "space": 1 },
            { "slot": "call.audio", "width": 96 }
          ] },
          { "row": [{ "space": 1 }, { "slot": "call.add", "width": 96 }, { "space": 2 }, { "slot": "call.hold", "width": 96 }, { "space": 1 }], "pad": [0, 48] },
          { "row": [{ "space": 1 }, { "slot": "call.end", "width": 76 }, { "space": 1 }] }
        ], "gap": 24 }
      ], "gap": 16, "pad": [72, 24, 112, 24] } },
      { "when": "short", "root": { "column": [
        { "space": 0.4 },
        { "column": [
          { "column": [
            { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 72, "height": 72 }, { "space": 1 }] },
            { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 }
          ], "gap": 18 },
          { "slot": "call.parties" }
        ], "gap": 20, "pad": [0, 0, 16, 0] },
        { "space": 1 },
        { "column": [
          { "row": [
            { "slot": "call.mute", "width": 96 },
            { "space": 1 },
            { "slot": "call.keypad", "width": 96 },
            { "space": 1 },
            { "slot": "call.audio", "width": 96 }
          ] },
          { "row": [{ "space": 1 }, { "slot": "call.add", "width": 96 }, { "space": 2 }, { "slot": "call.hold", "width": 96 }, { "space": 1 }], "pad": [0, 48] },
          { "row": [{ "space": 1 }, { "slot": "call.end", "width": 76 }, { "space": 1 }] }
        ], "gap": 10 },
        { "space": 0.6 }
      ], "pad": [8, 24, 12, 24] } },
      { "when": "wide", "root": { "row": [
        { "column": [
          { "space": 1 },
          { "column": [
            { "column": [
              { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 72, "height": 72 }, { "space": 1 }] },
              { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 }
            ], "gap": 18 },
            { "slot": "call.parties" }
          ], "gap": 20 },
          { "space": 1 }
        ], "weight": 1 },
        { "column": [
          { "space": 1 },
          { "column": [
            { "row": [
              { "slot": "call.mute", "width": 84 },
              { "space": 1 },
              { "slot": "call.keypad", "width": 84 },
              { "space": 1 },
              { "slot": "call.audio", "width": 84 }
            ] },
            { "row": [{ "space": 1 }, { "slot": "call.add", "width": 84 }, { "space": 2 }, { "slot": "call.hold", "width": 84 }, { "space": 1 }], "pad": [0, 42] },
            { "row": [{ "space": 1 }, { "slot": "call.end", "width": 76 }, { "space": 1 }] }
          ], "gap": 10 },
          { "space": 1 }
        ], "weight": 1 }
      ], "gap": 24, "pad": [12, 24] } }
    ],
    "tones": [
      { "root": { "column": [
        { "column": [
          { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 72, "height": 72 }, { "space": 1 }] },
          { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 }
        ], "gap": 18, "weight": 1 },
        { "column": [
          { "column": [{ "slot": "call.typed" }], "pad": [0, 0, 8, 0] },
          { "row": [{ "slot": "call.tone.1", "weight": 1 }, { "slot": "call.tone.2", "weight": 1 }, { "slot": "call.tone.3", "weight": 1 }], "gap": 10, "height": 60 },
          { "row": [{ "slot": "call.tone.4", "weight": 1 }, { "slot": "call.tone.5", "weight": 1 }, { "slot": "call.tone.6", "weight": 1 }], "gap": 10, "height": 60 },
          { "row": [{ "slot": "call.tone.7", "weight": 1 }, { "slot": "call.tone.8", "weight": 1 }, { "slot": "call.tone.9", "weight": 1 }], "gap": 10, "height": 60 },
          { "row": [{ "slot": "call.tone.star", "weight": 1 }, { "slot": "call.tone.0", "weight": 1 }, { "slot": "call.tone.hash", "weight": 1 }], "gap": 10, "height": 60 },
          { "row": [
            { "column": [{ "space": 1 }, { "row": [{ "space": 1 }, { "slot": "call.keypad-close", "width": 64, "height": 44 }, { "space": 1 }] }, { "space": 1 }], "weight": 1 },
            { "slot": "call.end", "width": 76 },
            { "space": 1 }
          ], "pad": [8, 0, 0, 0] }
        ], "gap": 8 }
      ], "gap": 16, "pad": [48, 24, 24, 24] } },
      { "when": "short", "root": { "column": [
        { "space": 0.4 },
        { "column": [
          { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 48, "height": 48 }, { "space": 1 }] },
          { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 }
        ], "gap": 12, "pad": [0, 0, 16, 0] },
        { "space": 1 },
        { "column": [
          { "column": [{ "slot": "call.typed" }], "pad": [0, 0, 8, 0] },
          { "row": [{ "slot": "call.tone.1", "weight": 1 }, { "slot": "call.tone.2", "weight": 1 }, { "slot": "call.tone.3", "weight": 1 }], "gap": 10, "height": 50 },
          { "row": [{ "slot": "call.tone.4", "weight": 1 }, { "slot": "call.tone.5", "weight": 1 }, { "slot": "call.tone.6", "weight": 1 }], "gap": 10, "height": 50 },
          { "row": [{ "slot": "call.tone.7", "weight": 1 }, { "slot": "call.tone.8", "weight": 1 }, { "slot": "call.tone.9", "weight": 1 }], "gap": 10, "height": 50 },
          { "row": [{ "slot": "call.tone.star", "weight": 1 }, { "slot": "call.tone.0", "weight": 1 }, { "slot": "call.tone.hash", "weight": 1 }], "gap": 10, "height": 50 },
          { "row": [
            { "column": [{ "space": 1 }, { "row": [{ "space": 1 }, { "slot": "call.keypad-close", "width": 64, "height": 44 }, { "space": 1 }] }, { "space": 1 }], "weight": 1 },
            { "slot": "call.end", "width": 76 },
            { "space": 1 }
          ], "pad": [8, 0, 0, 0] }
        ], "gap": 8 },
        { "space": 0.6 }
      ], "pad": [8, 24, 12, 24] } },
      { "when": "wide", "root": { "row": [
        { "column": [
          { "space": 1 },
          { "column": [
            { "row": [{ "space": 1 }, { "slot": "call.portrait", "width": 72, "height": 72 }, { "space": 1 }] },
            { "column": [{ "column": [{ "slot": "call.name" }, { "slot": "call.number" }], "gap": 6 }, { "slot": "call.status" }], "gap": 10 }
          ], "gap": 18 },
          { "row": [
            { "column": [{ "space": 1 }, { "row": [{ "space": 1 }, { "slot": "call.keypad-close", "width": 64, "height": 44 }, { "space": 1 }] }, { "space": 1 }], "weight": 1 },
            { "slot": "call.end", "width": 76 },
            { "space": 1 }
          ], "pad": [8, 0, 0, 0] },
          { "space": 1 }
        ], "weight": 1 },
        { "column": [
          { "column": [{ "slot": "call.typed" }], "pad": [0, 0, 8, 0] },
          { "row": [{ "slot": "call.tone.1", "weight": 1 }, { "slot": "call.tone.2", "weight": 1 }, { "slot": "call.tone.3", "weight": 1 }], "gap": 10, "weight": 1 },
          { "row": [{ "slot": "call.tone.4", "weight": 1 }, { "slot": "call.tone.5", "weight": 1 }, { "slot": "call.tone.6", "weight": 1 }], "gap": 10, "weight": 1 },
          { "row": [{ "slot": "call.tone.7", "weight": 1 }, { "slot": "call.tone.8", "weight": 1 }, { "slot": "call.tone.9", "weight": 1 }], "gap": 10, "weight": 1 },
          { "row": [{ "slot": "call.tone.star", "weight": 1 }, { "slot": "call.tone.0", "weight": 1 }, { "slot": "call.tone.hash", "weight": 1 }], "gap": 10, "weight": 1 }
        ], "gap": 8, "weight": 1 }
      ], "gap": 24, "pad": [12, 24] } }
    ]
  }
}"""

/** Colours, corners and a font, on the app's own arrangement: stage 1. */
private const val PAPER = """{
  "format": 1, "app": "phone", "contract": 1,
  "id": "dev.kpui.paper", "name": "Paper", "author": "kpui",
  "tokens": {
    "colors": {
      "light": { "window": "#fbf7ee", "surface": "#f1eadb", "text": "#2a2420", "textMuted": "#6b6054", "accent": "#9a3b26", "onAccent": "#fff8ec", "danger": "#a3222b" },
      "dark": { "window": "#1b1815", "surface": "#2a2521", "text": "#efe6d8", "textMuted": "#b3a797", "accent": "#e79a7e", "onAccent": "#2a120a", "danger": "#ff8f85" }
    },
    "sizes": { "keyCorners": 12 },
    "corners": "square", "font": "serif"
  },
  "styles": {
    "key":     { "size": 28, "radius": "keyCorners" },
    "sign":    { "size": 26, "radius": "keyCorners" },
    "sim":     { "radius": "keyCorners" },
    "callKey": { "fill": "accent", "text": "onAccent", "radius": "keyCorners" },
    "toggle":  { "radius": "keyCorners", "corners": "square" },
    "answer":  { "radius": 16, "corners": "square" },
    "end":     { "radius": 16, "corners": "square" }
  }
}"""

/** A telephone of the nineties: everything that is to be read on a green display, the key that calls on the left. */
private const val HANDSET = """{
  "format": 1, "app": "phone", "contract": 1,
  "id": "dev.kpui.handset", "name": "Handset", "author": "kpui",
  "tokens": {
    "colors": {
      "dark": {
        "window": "#23272b", "surface": "#3a4147", "text": "#f2f4f5", "textMuted": "#b9c1c7", "accent": "#9fd6ae", "onAccent": "#10201a", "danger": "#ff9a90",
        "glass": "#b4c29f", "ink": "#1b2117", "green": "#237a49", "onGreen": "#ffffff"
      }
    },
    "sizes": { "gap": 10, "edge": 16, "keyCorners": 28 },
    "corners": "round"
  },
  "styles": {
    "glass":      { "fill": "glass", "radius": 12 },
    "suggestion": { "text": "ink", "font": "mono" },
    "number":     { "text": "ink", "size": 28, "font": "mono", "align": "end" },
    "key":        { "radius": "keyCorners" },
    "sign":       { "radius": "keyCorners" },
    "sim":        { "radius": "keyCorners" },
    "callKey":    { "radius": "keyCorners" },
    "tool":       { "fill": "surface", "text": "text", "radius": "keyCorners" },
    "name":       { "text": "ink", "size": 28, "font": "mono", "align": "start" },
    "about":      { "text": "ink", "font": "mono", "align": "start" },
    "hint":       { "text": "ink", "font": "mono", "align": "start" },
    "party":      { "text": "ink", "font": "mono" },
    "typed":      { "text": "ink", "font": "mono", "align": "end" },
    "toggle":     { "face": "none", "radius": "keyCorners", "fillOn": "accent", "textOn": "onAccent" },
    "caption":    { "text": "text" },
    "answer":     { "face": "none", "word": "none", "radius": "keyCorners" },
    "end":        { "face": "none", "radius": "keyCorners" },
    "tone":       { "fill": "surface", "size": 24, "radius": "keyCorners" },
    "quiet":      { "fill": "surface", "radius": "keyCorners" }
  },
  "screens": {
    "pad": [{ "root": { "column": [
      { "column": [{ "slot": "dial.suggestions", "weight": 1 }, { "slot": "dial.number" }], "style": "glass", "pad": [8, 12], "weight": 1 },
      { "row": [{ "slot": "dial.call", "weight": 2 }, { "slot": "dial.sim" }, { "slot": "dial.backspace", "weight": 1 }], "gap": "gap", "height": 56 },
      { "column": [
        { "row": [{ "slot": "dial.key.1", "weight": 1 }, { "slot": "dial.key.2", "weight": 1 }, { "slot": "dial.key.3", "weight": 1 }], "gap": 10, "height": 56 },
        { "row": [{ "slot": "dial.key.4", "weight": 1 }, { "slot": "dial.key.5", "weight": 1 }, { "slot": "dial.key.6", "weight": 1 }], "gap": 10, "height": 56 },
        { "row": [{ "slot": "dial.key.7", "weight": 1 }, { "slot": "dial.key.8", "weight": 1 }, { "slot": "dial.key.9", "weight": 1 }], "gap": 10, "height": 56 },
        { "row": [{ "slot": "dial.key.star", "weight": 1 }, { "slot": "dial.key.0", "weight": 1 }, { "slot": "dial.key.hash", "weight": 1 }], "gap": 10, "height": 56 }
      ], "gap": "gap" }
    ], "gap": "gap", "pad": "edge" } }],
    "incoming": [{ "root": { "column": [
      { "column": [
        { "slot": "call.status" }, { "space": 1 }, { "slot": "call.name" }, { "slot": "call.number" }, { "slot": "call.hint" }, { "slot": "call.parties" }, { "space": 1 }
      ], "style": "glass", "gap": 6, "pad": 16, "weight": 1 },
      { "row": [{ "slot": "call.accept", "weight": 1 }, { "slot": "call.decline", "weight": 1 }], "gap": 32, "height": 88 }
    ], "gap": 24, "pad": [16, 16, 32, 16] } }],
    "ongoing": [{ "root": { "column": [
      { "column": [
        { "slot": "call.status" }, { "slot": "call.name" }, { "slot": "call.number" }, { "slot": "call.parties" }
      ], "style": "glass", "gap": 6, "pad": 16, "weight": 1 },
      { "grid": [
        ["call.mute", "call.keypad", "call.audio"],
        ["call.add",  "call.hold",   "call.end"]
      ], "gap": "gap", "height": 200 }
    ], "gap": "gap", "pad": [16, 16, 32, 16] } }],
    "tones": [{ "root": { "column": [
      { "column": [
        { "slot": "call.status" }, { "slot": "call.name" }, { "slot": "call.number" }, { "space": 1 }, { "slot": "call.typed" }
      ], "style": "glass", "gap": 6, "pad": 16, "weight": 1 },
      { "column": [
        { "row": [{ "slot": "call.tone.1", "weight": 1 }, { "slot": "call.tone.2", "weight": 1 }, { "slot": "call.tone.3", "weight": 1 }], "gap": 10, "height": 52 },
        { "row": [{ "slot": "call.tone.4", "weight": 1 }, { "slot": "call.tone.5", "weight": 1 }, { "slot": "call.tone.6", "weight": 1 }], "gap": 10, "height": 52 },
        { "row": [{ "slot": "call.tone.7", "weight": 1 }, { "slot": "call.tone.8", "weight": 1 }, { "slot": "call.tone.9", "weight": 1 }], "gap": 10, "height": 52 },
        { "row": [{ "slot": "call.tone.star", "weight": 1 }, { "slot": "call.tone.0", "weight": 1 }, { "slot": "call.tone.hash", "weight": 1 }], "gap": 10, "height": 52 },
        { "row": [{ "slot": "call.keypad-close", "weight": 1 }, { "slot": "call.end", "weight": 1 }], "gap": "gap", "height": 56 }
      ], "gap": "gap" }
    ], "gap": "gap", "pad": "edge" } }]
  }
}"""

/** A board of square fields up to the edges, in yellow and black, with large letters on the left. */
private const val BOARD = """{
  "format": 1, "app": "phone", "contract": 1,
  "id": "dev.kpui.board", "name": "Board", "author": "kpui",
  "tokens": {
    "colors": {
      "light": { "window": "#ffe14d", "surface": "#fff6c9", "text": "#141414", "textMuted": "#4a4200", "accent": "#141414", "onAccent": "#ffe14d", "danger": "#a3161a" },
      "dark": { "window": "#141414", "surface": "#2a2a26", "text": "#fff6c9", "textMuted": "#c9bf8c", "accent": "#ffe14d", "onAccent": "#141414", "danger": "#ff8a80" }
    },
    "sizes": { "gap": 4, "edge": 16 },
    "corners": "square"
  },
  "styles": {
    "number":   { "size": 40, "weight": "bold", "align": "start" },
    "key":      { "size": 30, "weight": "bold", "radius": 0 },
    "sign":     { "size": 30, "weight": "bold", "radius": 0 },
    "sim":      { "radius": 0 },
    "callKey":  { "fill": "accent", "text": "onAccent", "size": 26, "radius": 0 },
    "callWord": { "size": 20, "weight": "bold" },
    "tool":     { "fill": "surface", "text": "text", "radius": 0 },
    "name":     { "size": 44, "weight": "bold", "align": "start" },
    "about":    { "size": 18, "align": "start" },
    "hint":     { "align": "start" },
    "toggle":   { "face": "none", "word": "beside", "radius": 0, "fillOn": "accent", "textOn": "onAccent" },
    "caption":  { "size": 16, "weight": "medium" },
    "answer":   { "face": "none", "word": "none", "size": 40, "radius": 0 },
    "end":      { "face": "none", "radius": 0 },
    "typed":    { "weight": "bold", "align": "start" },
    "tone":     { "fill": "surface", "weight": "bold", "radius": 0 },
    "quiet":    { "fill": "surface", "size": 16, "radius": 0 }
  },
  "screens": {
    "pad": [{ "root": { "column": [
      { "row": [{ "slot": "dial.number", "weight": 1 }, { "slot": "dial.sim", "height": 48 }], "gap": 8, "pad": [12, "edge", 4, "edge"] },
      { "slot": "dial.suggestions", "weight": 1 },
      { "grid": [
        ["dial.key.1", "dial.key.2", "dial.key.3"],
        ["dial.key.4", "dial.key.5", "dial.key.6"],
        ["dial.key.7", "dial.key.8", "dial.key.9"],
        ["dial.key.star", "dial.key.0", "dial.key.hash"],
        ["dial.backspace", "dial.call", "dial.call"]
      ], "gap": "gap", "pad": [0, "gap", "gap", "gap"], "weight": 2.6 }
    ] } }],
    "incoming": [{ "root": { "column": [
      { "column": [
        { "row": [{ "slot": "call.portrait", "width": 64, "height": 64 }] },
        { "slot": "call.name" }, { "slot": "call.number" }, { "slot": "call.status" }, { "slot": "call.hint" }, { "slot": "call.parties" }
      ], "gap": 6, "pad": [24, "edge", 0, "edge"], "weight": 1 },
      { "slot": "call.accept", "height": 104 },
      { "slot": "call.decline", "height": 72 }
    ], "gap": 24, "pad": [0, 0, 24, 0] } }],
    "ongoing": [{ "root": { "column": [
      { "column": [
        { "slot": "call.name" }, { "slot": "call.number" }, { "slot": "call.status" }, { "slot": "call.parties" }
      ], "gap": 6, "pad": [24, "edge", 8, "edge"], "weight": 1 },
      { "grid": [
        ["call.mute",   "call.audio"],
        ["call.keypad", "call.add"],
        ["call.hold",   "call.hold"],
        ["call.end",    "call.end"]
      ], "gap": "gap", "pad": "gap", "height": 300 }
    ] } }],
    "tones": [{ "root": { "column": [
      { "column": [
        { "slot": "call.name" }, { "slot": "call.number" }, { "slot": "call.status" }, { "space": 1 }, { "slot": "call.typed" }
      ], "gap": 6, "pad": [24, "edge", 8, "edge"], "weight": 1 },
      { "grid": [
        ["call.tone.1", "call.tone.2", "call.tone.3"],
        ["call.tone.4", "call.tone.5", "call.tone.6"],
        ["call.tone.7", "call.tone.8", "call.tone.9"],
        ["call.tone.star", "call.tone.0", "call.tone.hash"],
        ["call.keypad-close", "call.end", "call.end"]
      ], "gap": "gap", "pad": "gap", "height": 320 }
    ] } }]
  }
}"""

/** The manifests that come with the phone; the tests check that each is clean. */
internal val phoneManifests: List<String> = listOf(PAPER, HANDSET, BOARD)

/** The phone's skins and the one chosen, kept in [settings]: the same one for the dial pad and the call page. Those of the user that have pictures are kept in [files]; without it they cannot be added. */
fun phoneSkins(settings: SettingsStore = SettingsStore.inMemory(), files: SkinFiles? = null): SkinHost =
    SkinHost(PhoneContract, phoneManifests, settings, files, ::reasonOf)
