package dev.kpui.examples.platform

import java.io.File

// What JavaFolder asks for a file that is to be held open. A page's own files are in memory, so
// there is nothing to hold: the folder reads it whole.
@Suppress("UNUSED_PARAMETER")
internal fun opened(file: File): OpenFile? = null
