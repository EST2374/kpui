package dev.kpui.editor.model.debug

/**
 * A file of the project as a debugger knows it: a JVM by its [name] and the package it is in,
 * `a.b` or empty, everything else by its [path].
 */
data class DebugFile(val name: String, val inPackage: String, val path: String? = null)

/** What a program that is debugged does now. */
enum class DebugState { Connecting, Running, Paused, Ended }

/** How far a step goes: over the calls in the line, into them, or out of the function. */
enum class DebugStep { Over, Into, Out }

/** A thread of the program that is held. */
data class DebugThread(val id: Long, val name: String)

/**
 * A call that has not returned: of [function] in the class or file called [inClass], at [line] (from 0,
 * or -1) of [file]. The program's own code [isOwn]; the rest belongs to libraries.
 * Two stops at the same line are two calls, however alike: their variables are others.
 */
class DebugFrame(
    val index: Int,
    val function: String,
    val inClass: String,
    val file: DebugFile?,
    val line: Int,
    val isOwn: Boolean,
    /** The first line, from 0, that the function has code on, or -1. */
    val firstLine: Int = -1,
)

/** A variable, a field or an element: its [name], its value as [text], and what kind of thing it is ([type]). */
class DebugValue internal constructor(
    val name: String,
    val text: String,
    val type: String,
    /** Whether there is something in it to look at, by [Debugger.inside]. */
    val hasInside: Boolean,
    // How its debugger finds it again.
    internal val value: Any,
    // Of what is not in the program: the rest of a long list.
    internal val from: Int = 0,
) {
    override fun toString(): String = "$name = $text"
}
