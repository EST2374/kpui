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
 * A line of a [Keymap]: [keys] send [action] while [context] holds on the focus path (a key
 * context, or a condition on several, see [Keymap]), or anywhere when [context] is `null`. An
 * [action] of `null` is an unbinding ([Keymap.unbind]): it takes [keys] away from the bindings
 * that came before it.
 */
class KeyBinding internal constructor(val keys: KeySequence, val action: Action?, val context: String?) {
    /** [context], read once when the binding is made. */
    internal val condition: KeyContextCondition? = context?.let { KeyContextCondition.parse(it) }

    override fun toString(): String =
        "\"$keys\" -> ${action?.name ?: "nothing"}" + (if (context != null) " in $context" else "")
}

/** Whether [name] can be a key context, or the value of one: a word without the signs conditions are written with. */
internal fun isKeyContextWord(name: String): Boolean =
    name.isNotEmpty() && name.none { it.isWhitespace() || it in KEY_CONTEXT_SIGNS }

private const val KEY_CONTEXT_SIGNS = "!&|()>="

/**
 * When a binding applies: a condition on the key contexts of the elements of the focus path,
 * as a [Keymap] writes it (`Editor && !ReadOnly`, `Workspace > Editor`, `mode == insert`).
 *
 * It is asked of one element at a time, a level of the key chain, whose key contexts are in
 * `contexts[level]` (innermost element first, `null` for one without any).
 */
internal sealed class KeyContextCondition {
    /** Whether the condition holds at [level]. */
    abstract fun holds(contexts: List<List<String>?>, level: Int): Boolean

    /**
     * The innermost level below [reach] at which the condition holds, or -1. Only elements
     * with a key context are asked, and the outermost one in any case, where a condition that
     * only says what must not be there ("!Terminal") holds like a binding without a context.
     */
    fun level(contexts: List<List<String>?>, reach: Int): Int {
        for (level in 0 until reach) {
            if ((contexts[level] != null || level == contexts.size - 1) && holds(contexts, level)) return level
        }
        return -1
    }

    /** The element has the key context, with or without a value. */
    class Has(private val name: String) : KeyContextCondition() {
        override fun holds(contexts: List<List<String>?>, level: Int) = contexts[level]?.contains(name) == true
    }

    /** The element has the key context with this value; [entry] is "name=value", as elements keep it. */
    class Equal(private val entry: String) : KeyContextCondition() {
        override fun holds(contexts: List<List<String>?>, level: Int) = contexts[level]?.contains(entry) == true
    }

    /**
     * [inner] holds nowhere on the focus path. Not just "not at this element": "!Terminal"
     * would otherwise hold at the window around a focused terminal, and its binding apply.
     */
    class Not(private val inner: KeyContextCondition) : KeyContextCondition() {
        override fun holds(contexts: List<List<String>?>, level: Int): Boolean {
            for (i in contexts.indices) if (inner.holds(contexts, i)) return false
            return true
        }
    }

    class And(private val left: KeyContextCondition, private val right: KeyContextCondition) : KeyContextCondition() {
        override fun holds(contexts: List<List<String>?>, level: Int) = left.holds(contexts, level) && right.holds(contexts, level)
    }

    class Or(private val left: KeyContextCondition, private val right: KeyContextCondition) : KeyContextCondition() {
        override fun holds(contexts: List<List<String>?>, level: Int) = left.holds(contexts, level) || right.holds(contexts, level)
    }

    /** [inner] holds at the element and [outer] at one around it, however far out. */
    class Inside(private val outer: KeyContextCondition, private val inner: KeyContextCondition) : KeyContextCondition() {
        override fun holds(contexts: List<List<String>?>, level: Int): Boolean {
            if (!inner.holds(contexts, level)) return false
            for (i in level + 1 until contexts.size) if (outer.holds(contexts, i)) return true
            return false
        }
    }

    companion object {
        /**
         * Reads a condition. From loosest to tightest: `a > b` (b inside a), `a || b`,
         * `a && b`, `name == value` and `name != value`, `!a`; parentheses group.
         */
        fun parse(source: String): KeyContextCondition {
            // One word, as nearly every context is.
            if (isKeyContextWord(source)) return Has(source)
            val parser = Parser(source)
            val condition = parser.expression(0)
            if (parser.peek() != null) parser.fail("'${parser.peek()}' is one word too many")
            return condition
        }
    }

    private class Parser(private val source: String) {
        private val tokens = ArrayList<String>()
        private var next = 0

        init {
            var i = 0
            while (i < source.length) {
                val char = source[i]
                when {
                    char.isWhitespace() -> i++
                    source.startsWith("&&", i) || source.startsWith("||", i) || source.startsWith("==", i) ||
                        source.startsWith("!=", i) -> {
                        tokens.add(source.substring(i, i + 2))
                        i += 2
                    }
                    char == '!' || char == '(' || char == ')' || char == '>' -> {
                        tokens.add(char.toString())
                        i++
                    }
                    char in KEY_CONTEXT_SIGNS -> fail("'$char' alone means nothing; write &&, || or ==")
                    else -> {
                        val start = i
                        while (i < source.length && !source[i].isWhitespace() && source[i] !in KEY_CONTEXT_SIGNS) i++
                        tokens.add(source.substring(start, i))
                    }
                }
            }
        }

        fun peek(): String? = tokens.getOrNull(next)

        fun fail(why: String): Nothing = throw IllegalArgumentException(
            "A key context is one word, or a condition such as \"Editor && !ReadOnly\"; in \"$source\" $why",
        )

        private fun word(what: String): String {
            val token = peek()
            if (token == null || !isKeyContextWord(token)) fail("$what is missing" + (if (token != null) " before '$token'" else ""))
            next++
            return token
        }

        fun expression(loosest: Int): KeyContextCondition {
            var left = operand()
            while (true) {
                val binding = when (peek()) {
                    ">" -> 1
                    "||" -> 2
                    "&&" -> 3
                    else -> return left
                }
                if (binding < loosest) return left
                val sign = tokens[next++]
                // What binds as tightly goes to the left: "a > b > c" is c inside (b inside a).
                val right = expression(binding + 1)
                left = when (sign) {
                    ">" -> Inside(left, right)
                    "||" -> Or(left, right)
                    else -> And(left, right)
                }
            }
        }

        private fun operand(): KeyContextCondition {
            when (peek()) {
                "!" -> {
                    next++
                    return Not(operand())
                }
                "(" -> {
                    next++
                    val inner = expression(0)
                    if (peek() != ")") fail("a ')' is missing")
                    next++
                    return inner
                }
            }
            val name = word("a key context")
            return when (peek()) {
                "==" -> {
                    next++
                    Equal(name + "=" + word("a value"))
                }
                // Like every "not", about the whole focus path: asked of one element, it would
                // hold at the window around an editor whose mode is the one excluded.
                "!=" -> {
                    next++
                    Not(Equal(name + "=" + word("a value")))
                }
                else -> Has(name)
            }
        }
    }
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
 *     context("Editor && !ReadOnly") {
 *         bind("ctrl-d", DeleteLine)
 *     }
 * })
 * ```
 *
 * A context is the word an element gave itself, or a condition on such words:
 *
 * - `Editor && !ReadOnly`, `Editor || Terminal`, `(Editor || Terminal) && !Busy`: and, or, not
 *   and parentheses. `!Terminal` says that no element on the focus path is a terminal, not
 *   just the one asked.
 * - `mode == insert`, `mode != insert`: a context with a value, `keyContext("mode", "insert")`.
 *   The second is `!(mode == insert)`, so it also holds where there is no `mode` at all.
 * - `Workspace > Editor`: an editor with a workspace somewhere around it.
 *
 * A condition is asked of one element at a time, so `Editor && !ReadOnly` wants one element
 * with both said about it; what two elements say is joined with `>`.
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
     * around the focused one, or while the condition it spells holds for one of them.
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

    /**
     * Binds and unbinds inside [name], a key context or a condition on several, in [block], as
     * if each call passed it as its context.
     */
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

    /** Fails here, where the keymap is written, on a context that cannot be read. */
    private fun checkContext(name: String?): String? {
        if (name != null) KeyContextCondition.parse(name)
        return name
    }
}

/** The receiver of [Keymap.context]: binds inside [name], a key context or a condition on several. */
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
 * [contextLevel] says where a binding's context holds on the key chain, -1 when nowhere or out
 * of reach; [rootLevel] is the level of bindings without a context, -1 when out of reach.
 */
internal fun matchBindings(
    keymaps: Array<Keymap>,
    typed: List<KeyEvent>,
    longer: Boolean,
    rootLevel: Int,
    contextLevel: (KeyContextCondition) -> Int,
): List<KeyMatch> {
    val matches = ArrayList<KeyMatch>()
    for (k in keymaps.indices.reversed()) {
        val bindings = keymaps[k].bindings
        for (i in bindings.indices.reversed()) {
            val binding = bindings[i]
            val size = binding.keys.keystrokes.size
            if (size < typed.size || (!longer && size != typed.size)) continue
            if (!binding.keys.startsWith(typed)) continue
            val condition = binding.condition
            val level = if (condition == null) rootLevel else contextLevel(condition)
            if (level < 0) continue
            matches.add(KeyMatch(binding, level, size == typed.size))
        }
    }
    // Stable, so the later binding stays first at each level.
    matches.sortBy { it.level }
    return matches
}
