package dev.kpui.editor.model

/**
 * Whether the system is saving power, on a Linux desktop: the profile its power daemon is in.
 * power-profiles-daemon has it on D-Bus, and TLP and tuned answer to the same names there; the
 * older daemons know only the second of [NAMES].
 *
 * The editor speaks no D-Bus of its own. A program that can start others runs [SCRIPT] in the
 * shell, which asks with `gdbus` (it comes with GLib) and then follows the changes, and hands
 * each line it prints to [saving]. Where there is no such daemon or no `gdbus` the script says
 * nothing and ends: the system is taken as not saving then.
 */
object PowerProfile {
    /** The profile in which a system saves power; the others are `balanced` and `performance`. */
    const val POWER_SAVER = "power-saver"

    /** The names the daemons answer to on the system's bus, the current one first. */
    val NAMES = listOf("org.freedesktop.UPower.PowerProfiles", "net.hadess.PowerProfiles")

    /**
     * Prints the profile once and then every change of it, until its input ends: whoever runs
     * it keeps the input open and closes it to end it. So nothing of it stays behind when the
     * editor ends, however that happens.
     */
    val SCRIPT = """
        for name in ${NAMES.joinToString(" ")}; do
          path=/${'$'}(printf %s "${'$'}name" | tr . /)
          gdbus call --system --dest "${'$'}name" --object-path "${'$'}path" --method org.freedesktop.DBus.Properties.Get "${'$'}name" ActiveProfile 2>/dev/null || continue
          gdbus monitor --system --dest "${'$'}name" --object-path "${'$'}path" 2>/dev/null &
          read -r _
          kill ${'$'}!
          wait
          exit
        done
    """.trimIndent()

    /**
     * What a [line] of the script says: whether the system saves power now, or `null` for a
     * line that is about something else (what `gdbus monitor` says first, other properties).
     */
    fun saving(line: String): Boolean? = profile(line)?.let { it == POWER_SAVER }

    /** The profile a [line] of the script names, or `null`. */
    fun profile(line: String): String? {
        // The answer to the question is `(<'balanced'>,)`, a change
        // `…PropertiesChanged ('…', {'ActiveProfile': <'power-saver'>}, @as [])`.
        val named = line.indexOf(PROPERTY)
        val from = when {
            named >= 0 -> named + PROPERTY.length
            line.startsWith("(<'") -> 0
            else -> return null
        }
        val start = line.indexOf("<'", from)
        if (start < 0) return null
        val end = line.indexOf("'>", start + 2)
        return if (end < 0) null else line.substring(start + 2, end)
    }

    private const val PROPERTY = "'ActiveProfile':"
}
