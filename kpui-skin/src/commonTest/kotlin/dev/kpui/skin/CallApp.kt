package dev.kpui.skin

import dev.kpui.*

/** A made-up app with every kind of slot, for the tests: the page of a phone call. */
object CallContract : SkinContract("call", version = 2, OWN_LOOK) {
    val caller = value("call.name", role = "name", label = "Caller", sample = "Ada Lovelace")
    val status = value("call.status", role = "status", label = "Status", sample = "Incoming")
    val notes = area("call.notes", role = "notes", label = "Notes", room = Size(80f, 60f), required = false)
    val mute = toggle("call.mute", role = "tool", label = "Mute", icon = "M4 4h16v16H4z")
    val accept = action("call.accept", role = "answer", label = "Answer", sign = "Answer", fixed = FixedColors(rgb(0x1B7A43), Color.White), apartFrom = "call.decline")
    val decline = action("call.decline", role = "answer", label = "Decline", sign = "Decline", fixed = FixedColors(rgb(0xB3261E), Color.White))

    val incoming = screen("incoming", slots)
}

private const val OWN_LOOK = """{
  "format": 1, "app": "call", "contract": 2, "id": "default", "name": "kpui",
  "styles": {
    "name": { "size": 34 }, "status": { "text": "textMuted", "size": 18 }, "notes": { "size": 16 },
    "tool": { "text": "textMuted", "size": 24, "radius": 24 }, "answer": { "size": 18, "radius": 20 }
  },
  "screens": { "incoming": [
    { "root": { "column": [
      { "space": 1 }, { "slot": "call.name" }, { "slot": "call.status" }, { "space": 2 },
      { "row": [{ "space": 1 }, { "slot": "call.mute" }, { "space": 1 }] },
      { "row": [{ "slot": "call.decline", "weight": 1 }, { "slot": "call.accept", "weight": 1 }], "gap": 24 }
    ], "gap": 8, "pad": 24 } },
    { "when": "wide", "root": { "row": [
      { "column": [{ "slot": "call.name" }, { "slot": "call.status" }, { "slot": "call.mute" }], "weight": 1 },
      { "column": [{ "slot": "call.accept" }, { "slot": "call.decline" }], "gap": 24, "weight": 1 }
    ], "pad": 24 } }
  ] }
}"""

/** What the app knows; no skin is in here. */
class CallModel : Entity() {
    var name by state("Ada Lovelace")
    var status by state("Incoming")
    var failed by state(false)
    var muted by state(false)
    val did = ArrayList<String>()
}

/** The app's screen: nothing in it is about colours or places. */
class CallView(private val model: CallModel, themes: SkinThemes) : SkinnedScreen(
    CallContract.incoming.bind {
        with(CallContract) {
            caller shows { model.name }
            status shows { model.status }
            status isWrongWhen { model.failed }
            notes draws { look ->
                div {
                    id("lines"); flex1(); minH(0.px); overflowYScroll()
                    for (i in 0 until 30) div { h(20.px); flexNone(); text("line $i") { color(look.text); size(look.size.px) } }
                }
            }
            mute does { model.muted = !model.muted }
            mute isOnWhen { model.muted }
            accept does { model.did.add("accept") }
            decline does { model.did.add("decline") }
        }
    },
    themes,
) {
    var renders = 0

    override fun render(): Element {
        renders++
        return super.render()
    }
}

/** A manifest for this app; [rest] comes after the head. */
fun manifest(rest: String = "", head: String = """"format": 1, "app": "call", "contract": 2, "id": "test", "name": "Test"""") =
    "{ $head${if (rest.isEmpty()) "" else ", $rest"} }"

/** An arrangement for the upright screen. */
fun arranged(root: String): String = """"screens": { "incoming": [{ "root": $root }] }"""

/** Turned upside down, with notes, in colours and boxes of its own. */
val PAPER: String = manifest(
    """"tokens": { "colors": { "light": { "window": "#e88a5c", "paper": "#fffaf0", "text": "#241a12", "accent": "#241a12" } }, "sizes": { "edge": 24, "round": 4 } },
       "styles": { "sheet": { "fill": "paper", "radius": "round" }, "name": { "size": 40, "font": "mono", "align": "start" }, "status": { "text": "#6b5d50" } },
       ${arranged("""{ "column": [
           { "slot": "call.accept", "weight": 1 },
           { "column": [{ "slot": "call.notes", "weight": 1 }, { "slot": "call.name" }, { "row": [{ "slot": "call.status", "weight": 1 }, { "slot": "call.mute" }] }], "style": "sheet", "pad": [8, 16], "weight": 4 },
           { "slot": "call.decline", "weight": 1 } ], "gap": 24, "pad": "edge" }""")}""",
)
