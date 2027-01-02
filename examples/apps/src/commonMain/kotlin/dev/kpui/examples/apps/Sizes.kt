package dev.kpui.examples.apps

/** A size in every app: `12 KB`, `3.4 MB`, `154 MB`; a kilobyte is 1000 bytes, as phones and disks count. */
fun formatSize(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes / 1000.0
    var unit = 0
    while (value >= 1000 && unit < units.lastIndex) {
        value /= 1000
        unit++
    }
    val text = if (value >= 100) value.toLong().toString() else ((value * 10).toLong() / 10.0).toString().removeSuffix(".0")
    return "$text ${units[unit]}"
}
