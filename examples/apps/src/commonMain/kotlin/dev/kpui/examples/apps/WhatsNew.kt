package dev.kpui.examples.apps

import dev.kpui.*

/**
 * "What's new" after an update (UPDATES-ROADMAP.md, R5): the changelog of the version that is
 * running, until the user closes it. The host calls [start] once; the released apps do, the
 * development APK and the desktop do not and never show anything.
 *
 * An app shows it with [whatsNew] at the top of its first screen, the launcher in its settings:
 * nothing may come between the user and their home screen.
 */
object WhatsNew : Entity() {
    /** What to show, or `null` when there is nothing to say (any more). */
    var news: String? by state(null)
        private set

    private var store: SettingsStore? = null
    private var version = 0

    private const val SEEN = "version-seen"

    /**
     * Looks whether the app was updated since the user last closed the line. [versionCode] is
     * the one that runs, [changelog] what is new in it, and [store] keeps which one was seen.
     *
     * The first start after an install says nothing: everything is new then. A version that has
     * nothing to say ([changelog] is `null` or blank) counts as seen.
     */
    fun start(versionCode: Int, changelog: String?, store: SettingsStore) {
        this.store = store
        version = versionCode
        val seen = store.int(SEEN)
        val text = changelog?.trim().orEmpty()
        if (seen == null || text.isEmpty()) {
            store[SEEN] = versionCode
            news = null
        } else {
            // Not the same rather than higher: a store restored from a newer phone's backup
            // starts afresh with the version it finds.
            news = text.takeIf { versionCode != seen }
        }
    }

    /** Closes the line for good, for this version. */
    fun close() {
        store?.set(SEEN, version)
        news = null
    }
}

/**
 * The line with [WhatsNew.news] and a button to close it, or nothing. [look] changes the box on
 * a background that is not the theme's.
 */
fun ParentElement.whatsNew(look: Div.() -> Unit = {}) {
    val news = WhatsNew.news ?: return
    notice("whats-new", "What's new", news, look, onClose = { WhatsNew.close() })
}

/**
 * A box at the top of an app's first screen that says something once: a [title], a [body],
 * [more] under it, and a button that closes it, `<key>-close`.
 */
internal fun ParentElement.notice(
    key: String,
    title: String,
    body: String,
    look: Div.() -> Unit,
    onClose: () -> Unit,
    more: Div.() -> Unit = {},
) {
    val box = Div()
    box.apply {
        id(key); row(); itemsStart(); gap(8.px); pl(16.px); pr(4.px); py(4.px); flexNone()
        rounded(16.px); bg(theme.palette.surface); textColor(theme.palette.text)
        look()
        div {
            col(); gap(2.px); flex1(); minW(0.px); py(10.px)
            text(title) { size(14.px); weight(FontWeight.Medium) }
            text(body) { size(14.px); opacity(0.8f) }
            more()
        }
        div {
            id("$key-close"); size(44.px); center(); flexNone(); roundedFull(); cursorPointer()
            role(Role.Button); label("Close ${title.trimEnd('?').replaceFirstChar { it.lowercase() }}")
            active { opacity(0.6f) }
            onClick { onClose() }
            icon("M6 6l12 12M18 6 6 18") { size(18.px); stroke(1.8f) }
        }
    }
    add(box)
}
