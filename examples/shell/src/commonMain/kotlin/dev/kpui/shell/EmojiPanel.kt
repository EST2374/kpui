package dev.kpui.shell

import dev.kpui.*

/** An emoji with its English name and what else it is looked for as. */
data class Emoji(val text: String, val name: String, val words: String)

/** Emoji from a list of `{"emoji", "name", "keywords"}` objects; empty for anything else. */
fun parseEmojis(json: String): List<Emoji> = (parseJson(json) as? List<*>).orEmpty().mapNotNull {
    val text = it.at("emoji") as? String ?: return@mapNotNull null
    Emoji(text, it.at("name") as? String ?: "", (it.at("keywords") as? List<*>).orEmpty().joinToString(" "))
}

/** Finds an emoji and copies it: Enter takes the chosen one, Up and Down go by rows, Tab by one. With nothing typed the ones used last come first. */
class EmojiPanel(private val model: ShellModel) : View() {
    private var query by state("")
    private var chosen by state(0)
    private val scroll = ScrollHandle()

    init {
        observe(model) { if (it.panel != Panel.Emoji && (query.isNotEmpty() || chosen != 0)) { query = ""; chosen = 0 } }
    }

    // Read by the handlers too, not captured: several keys can come between two frames.
    private val found: List<Emoji> get() = model.findEmoji(query)

    private fun choose(index: Int) {
        chosen = index.coerceIn(0, (found.size - 1).coerceAtLeast(0))
        val top = chosen / COLUMNS * SIDE
        if (top < scroll.scrollY) scroll.scrollToY(top)
        else if (top + SIDE > scroll.scrollY + ROWS * SIDE) scroll.scrollToY(top + SIDE - ROWS * SIDE)
    }

    override fun render(): Element {
        val palette = theme.palette
        val found = found
        return div {
            col(); gap(8.px); p(12.px); w((COLUMNS * SIDE + 24f).px)
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> choose(chosen + COLUMNS)
                    Keys.Up -> choose(chosen - COLUMNS)
                    Keys.Tab -> choose(chosen + if (event.modifiers.shift) -1 else 1)
                    else -> event.propagate()
                }
            }
            searchField(query, placeholder = "Search emoji", onSubmit = { this@EmojiPanel.found.getOrNull(chosen)?.let(model::take) }) { query = it; chosen = 0 }
            if (found.isEmpty()) nothing(ShellIcons.Search, if (model.emojis.isEmpty()) "No list of emoji on this machine" else "Nothing found")
            else {
                val rows = (found.size + COLUMNS - 1) / COLUMNS
                uniformList(rows, SIDE.px, { h((SIDE * minOf(rows, ROWS)).px); trackScroll(scroll) }) { row ->
                    div {
                        id("emoji-row-$row"); row(); h(SIDE.px)
                        for (index in row * COLUMNS until minOf(found.size, (row + 1) * COLUMNS)) {
                            val emoji = found[index]
                            div {
                                id("emoji-${emoji.text}"); size(SIDE.px); center(); row(); drop(10f); cursorPointer(); role(Role.Button); label(emoji.name)
                                if (index == chosen) bg(palette.surfacePressed) else hover { bg(palette.surface) }
                                // Emoji fonts sit higher on the line than letters.
                                pt(12.px)
                                text(emoji.text) { size(22.px) }
                                onClick { model.take(emoji) }
                            }
                        }
                    }
                }
                muted(found.getOrNull(chosen)?.name ?: "") { size(12.px); ellipsis() }
            }
        }
    }

    private companion object {
        const val COLUMNS = 10
        const val ROWS = 7
        const val SIDE = 40f
    }
}
