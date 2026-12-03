package dev.kpui

import kotlin.reflect.KClass

/**
 * A command as a value, which a key, a menu entry, a command palette or a test can send:
 *
 * ```
 * object Save : Action
 * data class GoToLine(val line: Int) : Action
 * ```
 *
 * Elements handle actions with [Div.onAction]; a [Keymap] binds keys to them, and
 * [Window.dispatch] sends one without a key. Actions are compared with `equals`, so a data
 * class or an object is the natural shape.
 */
interface Action {
    /** What keymaps and a command palette call the action; the class's simple name by default. */
    val name: String get() = this::class.simpleName ?: "Action"

    /**
     * What menus and a command palette show: by default the [name] in words, `GoToLine` as
     * "Go to line". Override it for a better one or another language.
     */
    val label: String get() = labelOf(name)
}

/** "GoToLine" → "Go to line", "OpenURL" → "Open URL": words at capitals, kept for acronyms. */
internal fun labelOf(name: String): String {
    val words = ArrayList<String>()
    var start = 0
    for (i in 1 until name.length) {
        val c = name[i]
        val previous = name[i - 1]
        val next = name.getOrNull(i + 1)
        // A capital starts a word after a small letter or a digit, or ends an acronym ("URLs").
        val boundary = c.isUpperCase() && (!previous.isUpperCase() || (next != null && next.isLowerCase()))
        if (boundary) {
            words.add(name.substring(start, i))
            start = i
        }
    }
    words.add(name.substring(start))
    return words.mapIndexed { i, word ->
        val acronym = word.length > 1 && word.all { it.isUpperCase() || it.isDigit() }
        if (i == 0 || acronym) word else word.lowercase()
    }.joinToString(" ")
}

/**
 * What a [Div.onAction] handler runs in. Like an input event, the action is consumed by the
 * first handler that gets it unless that handler calls [propagate]; then the handlers of the
 * elements around it get it too. [bounds] are those of the element whose handler runs.
 */
class ActionEvent internal constructor(val action: Action) : InputEvent()

/** A handler of [Div.onAction], with the type of action it takes. */
internal class ActionHandler(val type: KClass<out Action>, val handler: ActionEvent.(Action) -> Unit)

/**
 * One keystroke or several typed one after another, written with spaces between them:
 * `"ctrl-s"`, `"ctrl-k ctrl-s"`. Each part is a [Keystroke].
 */
class KeySequence private constructor(val keystrokes: List<Keystroke>) {
    /** Whether the first `typed.size` keystrokes are those of [typed], and so the sequence starts with them. */
    internal fun startsWith(typed: List<KeyEvent>): Boolean {
        if (typed.size > keystrokes.size) return false
        for (i in typed.indices) if (!keystrokes[i].matches(typed[i])) return false
        return true
    }

    /** The sequence as a menu shows it, `"Ctrl+K Ctrl+S"`; see [Keystroke.label]. */
    fun label(mac: Boolean = false): String = keystrokes.joinToString(" ") { it.label(mac) }

    /** The sequence as it would be written in a keymap, e.g. `"ctrl-k ctrl-s"`. */
    override fun toString(): String = keystrokes.joinToString(" ")

    companion object {
        /** Reads keystrokes separated by spaces; throws [IllegalArgumentException] on an unknown modifier. */
        fun parse(source: String): KeySequence {
            val parts = source.trim().split(' ', '\t').filter { it.isNotEmpty() }
            require(parts.isNotEmpty()) { "Empty key sequence" }
            return KeySequence(parts.map(Keystroke::parse))
        }
    }
}

/**
 * A line of a [Keymap]: [keys] send [action] while an element with key context [context] is on
 * the focus path, or anywhere when [context] is `null`. An [action] of `null` is an unbinding
 * ([Keymap.unbind]): it takes [keys] away from the bindings that came before it.
 */
class KeyBinding internal constructor(val keys: KeySequence, val action: Action?, val context: String?) {
    override fun toString(): String =
        "\"$keys\" -> ${action?.name ?: "nothing"}" + (if (context != null) " in $context" else "")
}

/**
 * Key bindings: which keystrokes, or sequences of them, send which [Action], optionally only
 * inside a key context ([Div.keyContext]):
 *
 * ```
 * Kpui.keymap.add(Keymap {
 *     bind("primary-s", Save)
 *     bind("ctrl-k ctrl-s", SaveAll)
 *     context("Editor") {
 *         bind("ctrl-g", GoToLine(1))
 *     }
 * })
 * ```
 *
 * When a key arrives, the window walks the focus path from the focused element to the root,
 * and at each element tries its [Div.onKey] shortcuts, then the bindings whose context is the
 * innermost one there (at the outermost element also those without a context), then its
 * [Div.onKeyDown]. So the deepest binding whose context matches wins, and an element keeps
 * what it does with keys itself from the bindings around it: a text field inside an editor
 * keeps its own `ctrl-a`. At one element, later bindings come before earlier ones, so a user's
 * keymap added after an app's defaults overrides them. The action goes along the focus path
 * from the focused element; if nobody there handles it, the next binding for the key gets its
 * turn. A key that the focused element uses by itself goes to no binding: one that types into a
 * text field (a character or Space without Ctrl, Cmd or Alt), Enter or Space on something
 * clickable. So `bind("space", TogglePlayback)` plays and pauses everywhere but in a search
 * field and on a focused button.
 *
 * The window consults [Kpui.keymap], then its own [Window.keymap], whose bindings count as
 * later. Change keymaps on the UI thread.
 */
class Keymap(block: Keymap.() -> Unit = {}) {
    private val list = ArrayList<KeyBinding>()

    /** The bindings in the order they were added; later ones override earlier ones. */
    val bindings: List<KeyBinding> get() = list

    init {
        block()
    }

    /**
     * Binds [keys], one [Keystroke] or several separated by spaces (`"ctrl-k ctrl-s"`), to
     * [action]; with a [context], only while an element with that key context is focused or
     * around the focused one.
     */
    fun bind(keys: String, action: Action, context: String? = null): Keymap {
        list.add(KeyBinding(KeySequence.parse(keys), action, checkContext(context)))
        return this
    }

    /**
     * Takes [keys] away from the bindings added before, in [context] and in the contexts around
     * it (everywhere when [context] is `null`), so that the key goes on to elements around them
     * as if it had no binding. For a user's keymap that removes one of an app's defaults.
     */
    fun unbind(keys: String, context: String? = null): Keymap {
        list.add(KeyBinding(KeySequence.parse(keys), null, checkContext(context)))
        return this
    }

    /** Binds and unbinds inside [name] in [block], as if each call passed it as its context. */
    fun context(name: String, block: KeymapContext.() -> Unit): Keymap {
        KeymapContext(this, checkContext(name)!!).block()
        return this
    }

    /** Appends the bindings of [other], which then override those already here. */
    fun add(other: Keymap): Keymap {
        list.addAll(other.list)
        return this
    }

    /** Removes all bindings. */
    fun clear() = list.clear()

    /** The bindings for [action], the one that takes precedence first. */
    fun bindingsFor(action: Action): List<KeyBinding> = list.filter { it.action == action }.asReversed()

    private fun checkContext(name: String?): String? {
        if (name != null) {
            require(name.isNotEmpty() && name.none { it.isWhitespace() }) { "A key context is one word, not '$name'" }
        }
        return name
    }
}

/** The receiver of [Keymap.context]: binds inside [name]. */
class KeymapContext internal constructor(private val keymap: Keymap, val name: String) {
    /** [Keymap.bind] inside this context. */
    fun bind(keys: String, action: Action): KeymapContext = apply { keymap.bind(keys, action, name) }

    /** [Keymap.unbind] inside this context. */
    fun unbind(keys: String): KeymapContext = apply { keymap.unbind(keys, name) }
}

/**
 * A binding that applies to what was typed, found at [level] of the key chain: the index of the
 * innermost element with its context, or of the outermost element for a binding without one.
 * [complete] when the binding's keys are all typed, else they only start with what was typed.
 */
internal class KeyMatch(val binding: KeyBinding, val level: Int, val complete: Boolean)

/**
 * The bindings of [keymaps] that match [typed] (and with [longer] also those that start with
 * it), in the order they get their turn: by level, and at one level the later binding first.
 * [contextLevel] says where a context is on the key chain, -1 when it is not there or out of
 * reach; [rootLevel] is the level of bindings without a context, -1 when out of reach.
 */
internal fun matchBindings(
    keymaps: Array<Keymap>,
    typed: List<KeyEvent>,
    longer: Boolean,
    rootLevel: Int,
    contextLevel: (String) -> Int,
): List<KeyMatch> {
    val matches = ArrayList<KeyMatch>()
    for (k in keymaps.indices.reversed()) {
        val bindings = keymaps[k].bindings
        for (i in bindings.indices.reversed()) {
            val binding = bindings[i]
            val size = binding.keys.keystrokes.size
            if (size < typed.size || (!longer && size != typed.size)) continue
            if (!binding.keys.startsWith(typed)) continue
            val context = binding.context
            val level = if (context == null) rootLevel else contextLevel(context)
            if (level < 0) continue
            matches.add(KeyMatch(binding, level, size == typed.size))
        }
    }
    // Stable, so the later binding stays first at each level.
    matches.sortBy { it.level }
    return matches
}
