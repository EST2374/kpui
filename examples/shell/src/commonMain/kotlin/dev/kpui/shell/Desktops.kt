package dev.kpui.shell

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What a compositor says about its workspaces: those that exist, what each monitor shows, the
 * monitor in use and the title of the window in use. The compositors answer in JSON of their own
 * shape; the functions below read Hyprland's, Sway's and niri's into it, so that the tests can
 * check them without a desktop.
 */
data class Desk(val workspaces: List<Workspace>, val screens: List<ScreenState>, val focused: String, val title: String)

private fun whole(value: Any?): Int = (value as? Double)?.toInt() ?: 0

private fun real(value: Any?, otherwise: Double = 0.0): Double = value as? Double ?: otherwise

private fun text(value: Any?): String = value as? String ?: ""

private fun list(value: Any?): List<*> = value as? List<*> ?: emptyList<Any?>()

/** The rotations as `wl_output.transform` counts them, which Hyprland writes as numbers and the others as these words. */
val TRANSFORMS = listOf("normal", "90", "180", "270", "flipped", "flipped-90", "flipped-180", "flipped-270")

/** "WxH@60.00Hz", as Hyprland lists the modes a monitor can show. */
private fun modeName(width: Int, height: Int, hertz: Double) = "${width}x$height@${fixed(hertz.toFloat())}Hz"

/** "WxH@59.951Hz", as exactly as the others tell and take them. */
private fun exactName(width: Int, height: Int, hertz: Double) = "${width}x$height@${three(hertz)}Hz"

/** The modes in [list] as [Monitor.modes] and [Monitor.exactModes] want them, [hertz] telling a mode's rate. */
private fun modesOf(list: List<*>, hertz: (Any?) -> Double): Pair<List<String>, List<String>> {
    val exact = list.map { exactName(whole(it.at("width")), whole(it.at("height")), hertz(it)) }.distinct()
    return list.map { modeName(whole(it.at("width")), whole(it.at("height")), hertz(it)) }.distinct() to exact
}

// ---------------------------------------------------------------------------------------------
// Hyprland: hyprctl's j/ requests
// ---------------------------------------------------------------------------------------------

/**
 * What the shell tells Hyprland's [workspace] apart by: its number. One with a name only
 * ("gaming") has none since 0.57, nor has a scratchpad; before, Hyprland gave them numbers below
 * zero. Without one it gets such a number here, always the same for the same name.
 */
fun hyprlandId(workspace: Any?): Int {
    (workspace.at("id") as? Double)?.let { return it.toInt() }
    val name = text(workspace.at("name"))
    return name.toIntOrNull() ?: if (name.isEmpty()) 0 else -1 - (name.hashCode() and 0x3fffffff)
}

/** Whether a workspace called [name] is a scratchpad, which lies over the others. */
private fun isSpecial(name: String) = name == "special" || name.startsWith("special:")

/** `j/workspaces`, `j/monitors` and `j/activewindow`. */
fun hyprlandDesk(workspaces: Any?, monitors: Any?, active: Any?): Desk? {
    val all = workspaces as? List<*> ?: return null
    val screens = (monitors as? List<*> ?: return null).map { monitor ->
        val shown = hyprlandId(monitor.at("activeWorkspace"))
        ScreenState(text(monitor.at("name")), shown, text(all.find { hyprlandId(it) == shown }.at("lastwindowtitle")).shortened())
    }
    val focused = monitors.find { it.at("focused") == true }.at("name") as? String ?: screens.firstOrNull()?.name ?: return null
    // One with a name only ("gaming") gets the next free number in the bar, behind those that can be gone to by theirs.
    val last = maxOf(ShellModel.SHOWN, all.maxOfOrNull(::hyprlandId) ?: 0)
    val names = all.filter { hyprlandId(it) < 0 }.map { text(it.at("name")) }.filterNot(::isSpecial).sorted()
    return Desk(
        all.map {
            val id = hyprlandId(it)
            val place = if (id < 0) names.indexOf(text(it.at("name"))) else -1
            Workspace(id, whole(it.at("windows")), screen = text(it.at("monitor")), shown = if (place >= 0) last + 1 + place else id, named = place >= 0)
        },
        screens, focused, text(active.at("title")).shortened(),
    )
}

/** `j/clients`, with the address of the active window. */
fun hyprlandWindows(clients: Any?, active: String?): List<OpenWindow>? = (clients as? List<*>)?.mapNotNull {
    val id = it.at("address") as? String ?: return@mapNotNull null
    val app = text(it.at("class"))
    if (it.at("mapped") != true || app.isEmpty()) return@mapNotNull null
    OpenWindow(id, app, text(it.at("title")).shortened(), hyprlandId(it.at("workspace")), whole(it.at("focusHistoryID")), id == active)
}

/** `j/devices`: the short name of the main keyboard's layout, empty while it has only one. */
fun hyprlandLayout(devices: Any?): String? {
    val keyboards = devices.at("keyboards") as? List<*> ?: return null
    val main = keyboards.find { it.at("main") == true } ?: keyboards.firstOrNull() ?: return null
    val layouts = text(main.at("layout")).split(',').map { it.trim() }
    return if (layouts.size < 2) "" else layouts.getOrNull(whole(main.at("active_layout_index"))).orEmpty().uppercase()
}

/** `j/monitors all`. */
fun hyprlandMonitors(monitors: Any?): List<Monitor>? = (monitors as? List<*>)?.map {
    Monitor(
        text(it.at("name")), text(it.at("description")), whole(it.at("width")), whole(it.at("height")),
        real(it.at("refreshRate")).toFloat(), whole(it.at("x")), whole(it.at("y")), real(it.at("scale"), 1.0).toFloat(),
        whole(it.at("transform")), it.at("disabled") == true, list(it.at("availableModes")).filterIsInstance<String>(),
    )
}

// ---------------------------------------------------------------------------------------------
// Sway: its IPC (GET_WORKSPACES, GET_TREE, GET_INPUTS, GET_OUTPUTS)
// ---------------------------------------------------------------------------------------------

/** A node of Sway's tree that is a window: one without nodes inside, which a program drew. */
private fun isWindow(node: Any?): Boolean =
    (node.at("type") == "con" || node.at("type") == "floating_con") && list(node.at("nodes")).isEmpty() && node.at("pid") != null

private fun children(node: Any?): List<*> = list(node.at("nodes")) + list(node.at("floating_nodes"))

/** The children of [node], the one used last first, as its `focus` list orders them. */
private fun byFocus(node: Any?): List<*> {
    val order = list(node.at("focus")).map { whole(it) }
    return children(node).sortedBy { child -> order.indexOf(whole(child.at("id"))).let { if (it < 0) Int.MAX_VALUE else it } }
}

/** The windows below [node], the one used last first. */
private fun windowsIn(node: Any?): List<Any?> = if (isWindow(node)) listOf(node) else byFocus(node).flatMap(::windowsIn)

/** The workspaces of Sway's tree, each with the windows on it, the one used last first, under the name of the output it is on. */
private fun swayWorkspaces(tree: Any?): List<Pair<Any?, List<Any?>>> = byFocus(tree).flatMap { output ->
    byFocus(output).filter { it.at("type") == "workspace" }.map { it to windowsIn(it) }
}

/** GET_WORKSPACES and GET_TREE. Workspaces with a name but no number are left out: Sway numbers them all -1. */
fun swayDesk(workspaces: Any?, tree: Any?): Desk? {
    val all = workspaces as? List<*> ?: return null
    val windows = swayWorkspaces(tree).associate { (workspace, inside) -> text(workspace.at("name")) to inside }
    val known = all.filter { whole(it.at("num")) > 0 }.map {
        Workspace(whole(it.at("num")), windows[text(it.at("name"))]?.size ?: 0, it.at("urgent") == true, text(it.at("output")))
    }
    val screens = all.filter { it.at("visible") == true }.map {
        ScreenState(text(it.at("output")), whole(it.at("num")), text(windows[text(it.at("name"))]?.firstOrNull().at("name")).shortened())
    }
    val focusedSpace = all.find { it.at("focused") == true }
    val focused = focusedSpace.at("output") as? String ?: screens.firstOrNull()?.name ?: return null
    // The workspace has the focus itself where it is empty: then no window has it.
    val active = windows[text(focusedSpace.at("name"))]?.find { it.at("focused") == true }
    return Desk(known, screens, focused, text(active.at("name")).shortened())
}

/** GET_TREE: every window, the one used last first, as far as Sway tells (it orders each container's children, not all windows). */
fun swayWindows(tree: Any?): List<OpenWindow>? {
    if (tree == null) return null
    val workspaces = swayWorkspaces(tree)
    // The focused workspace's first: its first window is the one in use.
    val ordered = workspaces.sortedByDescending { (_, inside) -> inside.any { it.at("focused") == true } }
    return ordered.flatMap { (workspace, inside) -> inside.map { workspace to it } }.mapIndexedNotNull { index, (workspace, window) ->
        val app = window.at("app_id") as? String ?: window.at("window_properties", "class") as? String ?: return@mapIndexedNotNull null
        OpenWindow("${whole(window.at("id"))}", app, text(window.at("name")).shortened(), whole(workspace.at("num")), index, window.at("focused") == true)
    }
}

/** GET_INPUTS: the layout of the first keyboard that has several, by [codes] from a layout's description to its short name. */
fun swayLayout(inputs: Any?, codes: Map<String, String>): String? {
    val keyboards = (inputs as? List<*> ?: return null).filter { it.at("type") == "keyboard" }
    val main = keyboards.firstOrNull { list(it.at("xkb_layout_names")).size > 1 } ?: return ""
    return layoutShort(list(main.at("xkb_layout_names")).getOrNull(whole(main.at("xkb_active_layout_index"))) as? String, codes)
}

/** GET_OUTPUTS. Sway counts rates in thousandths of a hertz. */
fun swayMonitors(outputs: Any?): List<Monitor>? = (outputs as? List<*>)?.map {
    val current = it.at("current_mode")
    val (modes, exact) = modesOf(list(it.at("modes"))) { mode -> real(mode.at("refresh")) / 1000.0 }
    Monitor(
        text(it.at("name")), listOf(text(it.at("make")), text(it.at("model"))).filter { part -> part.isNotBlank() && part != "Unknown" }.joinToString(" "),
        whole(current.at("width")), whole(current.at("height")), (real(current.at("refresh")) / 1000.0).toFloat(),
        whole(it.at("rect", "x")), whole(it.at("rect", "y")), real(it.at("scale"), 1.0).toFloat().takeIf { scale -> scale > 0f } ?: 1f,
        TRANSFORMS.indexOf(text(it.at("transform"))).coerceAtLeast(0), it.at("active") != true, modes, exact,
    )
}

/** Sway's `output` command that makes the monitor [rule] describes so, until Sway starts again. What it cannot say, such as a mirror, is left out. */
fun swayOutputCommand(rule: MonitorRule, monitor: Monitor?): String {
    val name = "\"${rule.output.replace("\"", "")}\""
    if (rule.fields["disabled"] == "true") return "output $name disable"
    val parts = mutableListOf("output", name, "enable")
    rule.fields["mode"]?.let { mode -> nearestMode(mode, monitor)?.let { (w, h, hz) -> parts += "mode ${w}x$h@${three(hz)}Hz" } }
    rule.fields["position"]?.let(::place)?.let { (x, y) -> parts += "position $x $y" }
    rule.fields["scale"]?.toFloatOrNull()?.let { parts += "scale ${it.toString().removeSuffix(".0")}" }
    parts += "transform ${TRANSFORMS.getOrElse(rule.fields["transform"]?.toIntOrNull() ?: 0) { "normal" }}"
    parts += "adaptive_sync ${if (rule.fields["vrr"] == "1") "on" else "off"}"
    return parts.joinToString(" ")
}

// ---------------------------------------------------------------------------------------------
// niri: its IPC socket, a JSON request and a JSON answer per line
// ---------------------------------------------------------------------------------------------

/** The value of niri's answer `{"Ok":{"<kind>":value}}`; null for `{"Err":...}`. */
fun niriAnswer(answer: Any?, kind: String): Any? = answer.at("Ok", kind)

/**
 * `Workspaces` and `Windows`. niri numbers its workspaces anew on each monitor ([Workspace.shown])
 * and tells them apart by an id of their own ([Workspace.id]), which is what focusing one takes.
 */
fun niriDesk(workspaces: Any?, windows: Any?): Desk? {
    val all = workspaces as? List<*> ?: return null
    val wins = list(windows)
    fun title(id: Any?) = text(wins.find { id != null && whole(it.at("id")) == whole(id) }.at("title")).shortened()
    val known = all.map {
        Workspace(whole(it.at("id")), wins.count { window -> whole(window.at("workspace_id")) == whole(it.at("id")) }, it.at("is_urgent") == true, text(it.at("output")), whole(it.at("idx")))
    }.sortedWith(compareBy({ it.screen }, { it.shown }))
    val screens = all.filter { it.at("is_active") == true }.map { ScreenState(text(it.at("output")), whole(it.at("id")), title(it.at("active_window_id"))) }
    val focused = all.find { it.at("is_focused") == true }.at("output") as? String ?: screens.firstOrNull()?.name ?: return null
    return Desk(known, screens, focused, text(wins.find { it.at("is_focused") == true }.at("title")).shortened())
}

/** `Windows`. The last focused first where niri tells when that was (since 25.05), else the focused one first. */
fun niriWindows(windows: Any?): List<OpenWindow>? {
    val all = windows as? List<*> ?: return null
    fun stamp(window: Any?) = real(window.at("focus_timestamp", "secs")) * 1e9 + real(window.at("focus_timestamp", "nanos"))
    return all.sortedWith(compareByDescending<Any?> { it.at("is_focused") == true }.thenByDescending(::stamp)).mapIndexedNotNull { index, it ->
        val app = it.at("app_id") as? String ?: return@mapIndexedNotNull null
        OpenWindow("${whole(it.at("id"))}", app, text(it.at("title")).shortened(), whole(it.at("workspace_id")), index, it.at("is_focused") == true)
    }
}

/** `KeyboardLayouts`. */
fun niriLayout(layouts: Any?, codes: Map<String, String>): String? {
    val names = layouts.at("names") as? List<*> ?: return null
    return if (names.size < 2) "" else layoutShort(names.getOrNull(whole(layouts.at("current_idx"))) as? String, codes)
}

private val NIRI_TRANSFORMS = listOf("Normal", "_90", "_180", "_270", "Flipped", "Flipped90", "Flipped180", "Flipped270")

/** `Outputs`, a map from each name to what niri knows of it. Rates are in thousandths of a hertz. */
fun niriMonitors(outputs: Any?): List<Monitor>? = (outputs as? Map<*, *>)?.values?.map {
    val modes = list(it.at("modes"))
    val current = (it.at("current_mode") as? Double)?.let { index -> modes.getOrNull(index.toInt()) }
    val logical = it.at("logical")
    val (names, exact) = modesOf(modes) { mode -> real(mode.at("refresh_rate")) / 1000.0 }
    Monitor(
        text(it.at("name")), listOf(text(it.at("make")), text(it.at("model"))).filter { part -> part.isNotBlank() }.joinToString(" "),
        whole(current.at("width")), whole(current.at("height")), (real(current.at("refresh_rate")) / 1000.0).toFloat(),
        whole(logical.at("x")), whole(logical.at("y")), real(logical.at("scale"), 1.0).toFloat(),
        NIRI_TRANSFORMS.indexOf(text(logical.at("transform"))).coerceAtLeast(0), current == null, names, exact,
    )
}?.sortedBy { it.name }

/** The arguments of `niri msg output <name> ...`, one call each, that make the monitor [rule] describes so until niri starts again. */
fun niriOutputCommands(rule: MonitorRule, monitor: Monitor?): List<List<String>> {
    val output = listOf("output", rule.output)
    if (rule.fields["disabled"] == "true") return listOf(output + "off")
    val calls = mutableListOf(output + "on")
    rule.fields["mode"]?.let { mode ->
        if (mode.startsWith("preferred")) calls += output + listOf("mode", "auto")
        else nearestMode(mode, monitor)?.let { (w, h, hz) -> calls += output + listOf("mode", "${w}x$h@${three(hz)}") }
    }
    rule.fields["position"]?.let { position ->
        val at = place(position)
        calls += output + (if (at == null) listOf("position", "auto") else listOf("position", "set", "${at.first}", "${at.second}"))
    }
    rule.fields["scale"]?.let { calls += output + listOf("scale", if (it.toFloatOrNull() == null) "auto" else it) }
    calls += output + listOf("transform", TRANSFORMS.getOrElse(rule.fields["transform"]?.toIntOrNull() ?: 0) { "normal" })
    calls += output + listOf("vrr", if (rule.fields["vrr"] == "1") "on" else "off")
    return calls
}

// ---------------------------------------------------------------------------------------------
// Any compositor with wlr-output-management, through wlr-randr
// ---------------------------------------------------------------------------------------------

/** `wlr-randr --json` (0.4 and later). */
fun wlrRandrMonitors(outputs: Any?): List<Monitor>? = (outputs as? List<*>)?.map {
    val modes = list(it.at("modes"))
    val current = modes.find { mode -> mode.at("current") == true }
    val (names, exact) = modesOf(modes) { mode -> real(mode.at("refresh")) }
    Monitor(
        text(it.at("name")), text(it.at("description")).substringBefore("  (").trim(),
        whole(current.at("width")), whole(current.at("height")), real(current.at("refresh")).toFloat(),
        whole(it.at("position", "x")), whole(it.at("position", "y")), real(it.at("scale"), 1.0).toFloat(),
        TRANSFORMS.indexOf(text(it.at("transform"))).coerceAtLeast(0), it.at("enabled") != true, names, exact,
    )
}

/** The arguments of one `wlr-randr` call for the monitor [rule] describes. */
fun wlrRandrArguments(rule: MonitorRule, monitor: Monitor?): List<String> {
    val output = listOf("--output", rule.output)
    if (rule.fields["disabled"] == "true") return output + "--off"
    val words = (output + "--on").toMutableList()
    rule.fields["mode"]?.let { mode ->
        if (mode.startsWith("preferred")) words += "--preferred"
        else nearestMode(mode, monitor)?.let { (w, h, hz) -> words += listOf("--mode", "${w}x$h@${three(hz)}Hz") }
    }
    rule.fields["position"]?.let(::place)?.let { (x, y) -> words += listOf("--pos", "$x,$y") }
    rule.fields["scale"]?.toFloatOrNull()?.let { words += listOf("--scale", "$it") }
    words += listOf("--transform", TRANSFORMS.getOrElse(rule.fields["transform"]?.toIntOrNull() ?: 0) { "normal" })
    words += listOf("--adaptive-sync", if (rule.fields["vrr"] == "1") "enabled" else "disabled")
    return words
}

// ---------------------------------------------------------------------------------------------
// What the three have in common
// ---------------------------------------------------------------------------------------------

/**
 * The monitor as it is now, as a rule for the monitor panel where the compositor's own
 * configuration is not written: changes are made while it runs, and going back is making the
 * rule of before so once more.
 */
fun liveRule(monitor: Monitor): MonitorRule {
    var rule = ruleOf(monitor)
    if (monitor.transform != 0) rule = rule.with("transform", "${monitor.transform}")
    if (monitor.disabled) rule = rule.with("disabled", "true")
    return rule
}

/** Of [rules], those that would change a monitor of [monitors]: setting a mode again makes a screen go dark for a moment. */
fun changedRules(rules: List<MonitorRule>, monitors: List<Monitor>): List<MonitorRule> =
    rules.filter { rule -> monitors.find { it.name == rule.output }?.let { liveRule(it) != rule } ?: true }

/** The mode of [monitor] nearest to [mode] ("WxH@Hz"), with the rate it really has, which the compositors want to the thousandth. */
fun nearestMode(mode: String, monitor: Monitor?): Triple<Int, Int, Double>? {
    val size = mode.substringBefore('@').split('x').mapNotNull { it.trim().toIntOrNull() }
    // A monitor that is off has no mode: switched on, it takes the one it likes best.
    if (size.size != 2 || size[0] <= 0 || size[1] <= 0) return null
    val wanted = mode.substringAfter('@', "").removeSuffix("Hz").toDoubleOrNull()
    val known = monitor?.exactModes.orEmpty().mapNotNull { name ->
        val (w, h) = name.substringBefore('@').split('x').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
        val hz = name.substringAfter('@', "").removeSuffix("Hz").toDoubleOrNull() ?: return@mapNotNull null
        Triple(w, h, hz)
    }.filter { it.first == size[0] && it.second == size[1] }
    val best = if (wanted == null) known.maxByOrNull { it.third } else known.minByOrNull { abs(it.third - wanted) }
    return best ?: Triple(size[0], size[1], wanted ?: return Triple(size[0], size[1], 60.0))
}

/** "1920x0" as a place; null for Hyprland's words such as "auto-right", which only it understands. */
private fun place(position: String): Pair<Int, Int>? {
    val (x, y) = position.split('x').mapNotNull { it.trim().toIntOrNull() }.takeIf { it.size == 2 } ?: return null
    return x to y
}

private fun three(hz: Double): String {
    val thousandths = (hz * 1000).roundToInt()
    return "${thousandths / 1000}.${(thousandths % 1000).toString().padStart(3, '0')}"
}

/**
 * Sway and niri name layouts by their description ("German (no dead keys)"); the bar shows the
 * short name ("DE") that xkeyboard-config gives it. [codes] maps the one to the other
 * ([layoutCodes]); without it the first two letters are shown.
 */
fun layoutShort(description: String?, codes: Map<String, String>): String {
    if (description.isNullOrEmpty()) return ""
    return (codes[description] ?: description.filter { it.isLetter() }.take(2)).uppercase()
}

/**
 * The description of every layout and variant in xkeyboard-config's `evdev.xml`, to the short
 * name of its layout: "German (no dead keys)" to "de".
 */
fun layoutCodes(evdevXml: String): Map<String, String> {
    val codes = HashMap<String, String>()
    for (layout in evdevXml.split("<layout>").drop(1)) {
        val body = layout.substringBefore("</layout>")
        val name = body.substringAfter("<name>", "").substringBefore("</name>").trim().takeIf { it.isNotEmpty() } ?: continue
        for (description in DESCRIPTION.findAll(body)) codes.getOrPut(unescape(description.groupValues[1].trim())) { name }
    }
    return codes
}

private val DESCRIPTION = Regex("<description>([^<]*)</description>")

private fun unescape(xml: String) = xml.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

/** The first name of [event] in niri's stream, `{"WindowFocusChanged":{...}}`, without reading all of it. */
fun niriEventName(event: String): String = event.substringAfter("{\"", "").substringBefore('"')
