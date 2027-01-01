package dev.kpui.examples.apps

/**
 * Somewhere else an app can show its files or photos from, as a menu or a list offers it: a
 * browser's page has the folders the user lets it use. [open] may ask the user, and says what went
 * wrong with a [SaidException].
 */
class OpenPlace(val name: String, val about: String, val open: suspend () -> Unit)
