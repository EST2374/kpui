package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import dev.kpui.skin.CurrentSkin

private const val ROW = 48f
private const val StarIcon = "M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9-4.3-4.1 5.9-.8z"
private const val StopIcon = "M7 7h10v10H7z"

/**
 * In place of the apps while a command is typed: the command itself, those the user kept that
 * have [typed] in them, and what the last one wrote. [pick] writes a kept one into the search.
 */
internal fun ParentElement.commandPanel(commands: LauncherCommands, typed: String, pick: (String) -> Unit) = div {
    id("commands")
    col(); flex1(); minH(0.px); px(12.px); pb(8.px)
    val current = commands.current
    if (typed.isNotEmpty()) {
        val running = current?.running == true && current.command == typed
        commandRow("command", typed, "Run", typed in commands.saved, commands, if (running) null else ({ commands.start(typed) }))
    }
    val kept = commands.saved.filter { it != typed && it.contains(typed, ignoreCase = true) }
    if (current == null || typed.isEmpty()) {
        div {
            id("commands-kept"); col(); if (current == null) flex1() else maxH((ROW * 3.5f).px); minH(0.px); overflowYScroll()
            for ((i, command) in kept.withIndex()) commandRow("command-kept-$i", command, "Run", true, commands) {
                pick(command)
                commands.start(command)
            }
        }
    }
    if (current != null) output(commands, current)
}

/** A command that a tap runs, or a stop button while it does ([run] is `null`), and a star that keeps it. */
private fun ParentElement.commandRow(
    key: String,
    command: String,
    what: String,
    kept: Boolean,
    commands: LauncherCommands,
    run: (() -> Unit)?,
) = div {
    row(); itemsCenter(); minH(ROW.px); flexNone()
    div {
        id(key); role(Role.Button); label(if (run != null) "$what $command" else "Stop $command")
        row(); itemsCenter(); gap(12.px); flex1(); minW(0.px); minH(ROW.px); px(10.px); drop(LauncherShape.Card); cursorPointer()
        active { bg(ink().withAlpha(0.12f)) }
        onClick { if (run != null) run() else commands.stop() }
        icon(if (run != null) AppIcons.Play else StopIcon) { size(18.px); color(ink().withAlpha(0.8f)); flexNone() }
        text(command) { flex1(); minW(0.px); color(ink()); size(15.px); fontFamily("monospace") }.ellipsis()
    }
    div {
        id("$key-keep"); role(Role.Button); label(if (kept) "Forget $command" else "Keep $command")
        row(); center(); size(44.px); roundedFull(); flexNone(); cursorPointer()
        active { bg(ink().withAlpha(0.12f)) }
        onClick { commands.toggleSaved(command) }
        icon(StarIcon) {
            size(20.px)
            if (kept) color(ink()) else { stroke(1.8f); color(ink().withAlpha(0.6f)) }
        }
    }
}

/** The colour of what stands on the drawer's ground. */
private fun ink(): Color = lookOf("drawerApps").text

private fun ParentElement.output(commands: LauncherCommands, run: CommandRun) = div {
    id("command-output")
    col(); flex1(); minH(0.px); mt(4.px); drop(LauncherShape.Card); overflowHidden()
    // Darker than what is around it, or, where that is light, a little less light.
    bg(if (ink().tone > 50f) Color.Black.withAlpha(0.4f) else ink().withAlpha(0.08f))
    list(run.lines.size, key = { run.first + it }, estimatedHeight = 18.px, block = { id("command-lines"); flex1(); minH(0.px); p(14.px, 12.px); stickToBottom() }) { index ->
        // A space keeps an empty line's height.
        text(run.lines[index].ifEmpty { " " }) { fontFamily("monospace"); size(12.5.px); color(ink().withAlpha(0.92f)) }
    }
    div {
        row(); itemsCenter(); flexNone(); h(44.px); pl(14.px)
        val code = run.code
        val state = when {
            run.running -> "Running"
            run.failed -> "The shell did not start"
            code == null -> "Stopped"
            code == 0 -> if (run.lines.isEmpty()) "Done, it wrote nothing" else "Done"
            else -> "Ended with code $code"
        }
        text(state) {
            flex1(); minW(0.px); size(13.px)
            color(if (run.failed || code != null && code != 0) (CurrentSkin.current?.takeUnless { it.skin.isDefault }?.theme?.palette?.danger ?: LauncherColors.Danger) else ink().withAlpha(0.7f))
        }
        if (run.lines.isNotEmpty()) div {
            id("command-copy"); role(Role.Button); label("Copy the output")
            row(); center(); size(44.px); roundedFull(); cursorPointer(); active { opacity(0.6f) }
            onClick { it.window.clipboardText = run.lines.joinToString("\n") }
            icon(AppIcons.Copy) { size(18.px); stroke(1.8f); color(ink().withAlpha(0.8f)) }
        }
    }
}
