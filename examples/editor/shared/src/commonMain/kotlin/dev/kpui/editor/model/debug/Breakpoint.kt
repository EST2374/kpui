package dev.kpui.editor.model.debug

import dev.kpui.editor.model.Bookmark

/**
 * A line at which a program that is debugged stops, marked as a [Bookmark] is, so that it is found
 * again in a text that changed meanwhile. With a [condition], an expression, it stops only where
 * that is true.
 */
data class Breakpoint(val mark: Bookmark, val condition: String = "")
