package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.settings.card

/** The width of one of a row's two places for an app, under its heading. */
private const val PLACE = 52f

/**
 * The page where the user says which app does what ([AppChoices]), under its bar in the
 * launcher's settings: a row per job with the user's own app and kpui's side by side, the one in
 * use lit. A tap on the other one switches; a tap on the row lists every app that can do it and
 * says what comes along and what does not.
 *
 * [glyph] draws an app's icon; the rows get [width] wide at most.
 */
internal fun ParentElement.appChoicesPage(choices: AppChoices, width: Float, top: Px, glyph: ParentElement.(LauncherApp, Px) -> Unit) {
    div {
        id("choices-list"); col(); flex1(); minH(0.px); overflowYScroll(); pt(top); scrollPadding(top = top)
        div {
            col(); flexNone(); w(100.percent); maxW(width.px); selfCenter(); pb(24.px)
            text("Keep the app you have or let kpui do it, one by one. Nothing is uninstalled, so you can always switch back.") {
                px(24.px); pt(4.px); size(14.px); lineHeight(1.4f); color(theme.palette.textMuted)
            }
            everythingAtOnce(choices)
            for (decider in JobDecider.entries) {
                val jobs = choices.jobs.filter { it.decider == decider }
                if (jobs.isEmpty()) continue
                columns(if (decider == JobDecider.System) "Android asks you first" else "Changes right away")
                card { for (job in jobs) jobRow(choices, job, glyph) }
            }
        }
    }
    appList(choices, glyph)
}

/** How many jobs kpui has, and the buttons that switch all of them. */
private fun ParentElement.everythingAtOnce(choices: AppChoices) = div {
    col(); gap(10.px); mt(14.px); px(24.px); flexNone()
    val jobs = choices.jobs
    text("kpui does ${choices.byKpuiCount} of ${jobs.size}") { size(14.px); weight(FontWeight.Medium) }
    div {
        row(); gap(8.px); wrap()
        if (jobs.any { !choices.byKpui(it) && choices.kpui(it) != null && it != AppJob.Keyboard }) {
            pill("choices-kpui", if (choices.asking) "Asking…" else "Use kpui for all", filled = true) { choices.chooseKpui() }
        }
        if (jobs.any { it.decider == JobDecider.Launcher && choices.byKpui(it) && choices.own(it) != null }) {
            pill("choices-own", "Back to mine", filled = false) { choices.chooseOwn() }
        }
    }
}

/** A group's title, with the names of the rows' two columns over them. */
private fun ParentElement.columns(title: String) = div {
    row(); itemsEnd(); pt(20.px); pb(8.px); pl(24.px); pr(26.px); flexNone()
    val quiet = theme.palette.textMuted
    text(title) { size(13.px); weight(FontWeight.Medium); flex1(); minW(0.px); color(quiet); role(Role.Heading) }
    for (name in listOf("Yours", "kpui")) text(name) { w(PLACE.px); textCenter(); size(12.px); color(quiet) }
}

private fun ParentElement.jobRow(choices: AppChoices, job: AppJob, glyph: ParentElement.(LauncherApp, Px) -> Unit) = div {
    val palette = theme.palette
    id("job-${job.name}")
    val current = choices.current(job)
    row(); itemsCenter(); pl(16.px); pr(10.px); py(6.px); minH(64.px); flexNone(); cursorPointer()
    bg(palette.surface); active { bg(palette.surfacePressed) }
    role(Role.Button)
    label("${job.title}: ${current?.label ?: "not chosen"}")
    onClick { choices.pick(job) }
    div {
        flex1(); minW(0.px); col(); gap(1.px); pr(8.px)
        text(job.title) { size(16.px); ellipsis() }
        text(current?.label ?: "Not chosen yet") { size(13.px); color(palette.textMuted); ellipsis() }
    }
    val own = choices.own(job)
    val ours = choices.kpui(job)
    place(choices, job, own, lit = own != null && own.id == current?.id, key = "own", glyph)
    if (ours == null && choices.canGet(job)) {
        div {
            id("get-${job.name}"); w(PLACE.px); h(PLACE.px); flexNone(); row(); center(); cursorPointer()
            role(Role.Button); label("Get kpui's app for ${job.title}")
            onClick { choices.get(job) }
            text("Get") { size(13.px); weight(FontWeight.Medium); color(palette.accent) }
        }
    } else {
        place(choices, job, ours, lit = ours != null && ours.id == current?.id, key = "kpui", glyph)
    }
}

/** One of a row's two apps: lit when it does the job, else a tap lets it. */
private fun ParentElement.place(
    choices: AppChoices,
    job: AppJob,
    app: LauncherApp?,
    lit: Boolean,
    key: String,
    glyph: ParentElement.(LauncherApp, Px) -> Unit,
) = div {
    id("$key-${job.name}")
    w(PLACE.px); h(PLACE.px); flexNone(); row(); center()
    if (app == null) return@div
    cursorPointer()
    role(Role.RadioButton); checked(lit); label("${app.label} for ${job.title}")
    onClick { choices.choose(job, app) }
    div {
        id("ring"); size(46.px); row(); center(); rounded(15.px)
        val accent = theme.palette.accent
        animate(if (lit) 1f else 0f, 160, Easing.EaseOut) { t ->
            border(2.px, accent.withAlpha(t))
            opacity(0.4f + 0.6f * t)
        }
        glyph(app, 34.px)
    }
}

/** Every app that can do the job the user tapped, with what is good to know before kpui does it. */
private fun ParentElement.appList(choices: AppChoices, glyph: ParentElement.(LauncherApp, Px) -> Unit) = sheet(
    choices.picking != null,
    onClose = { choices.stopPicking() },
    style = {
        id("app-list")
        gap(12.px); px(20.px); roundedT(LauncherShape.Panel.px)
    },
) {
    val job = choices.listed ?: return@sheet
    val palette = theme.palette
    val current = choices.current(job)
    div {
        col(); gap(2.px); flexNone()
        text(job.title) { size(20.px); weight(FontWeight.Medium); role(Role.Heading) }
        text(job.about) { size(14.px); color(palette.textMuted) }
    }
    div {
        id("app-list-rows"); col(); gap(4.px); minH(0.px); shrink(1f); overflowYScroll()
        for (app in choices.apps(job)) {
            val lit = app.id == current?.id
            div {
                id("pick-${app.id}")
                row(); itemsCenter(); gap(14.px); px(10.px); minH(60.px); drop(LauncherShape.Card); cursorPointer(); flexNone()
                if (lit) bg(palette.surface.mix(palette.accent, 0.16f)) else active { bg(palette.surfacePressed) }
                role(Role.RadioButton); checked(lit)
                onClick { if (lit) choices.stopPicking() else choices.choose(job, app) }
                glyph(app, 40.px)
                text(app.label) { size(16.px); flex1(); minW(0.px); ellipsis() }
                if (lit) icon("M5 12.5 10 17.5 19 7") { size(20.px); stroke(2.4f); color(palette.accent); flexNone() }
            }
        }
        if (choices.canGet(job)) {
            div {
                id("list-get")
                row(); itemsCenter(); gap(14.px); px(10.px); minH(60.px); drop(LauncherShape.Card); cursorPointer(); flexNone()
                active { bg(palette.surfacePressed) }
                role(Role.Button)
                onClick { choices.get(job) }
                text("kpui's app is not on this phone yet") { size(15.px); flex1(); minW(0.px) }
                text("Get") { size(15.px); weight(FontWeight.Medium); color(palette.accent) }
            }
        }
    }
    div {
        col(); gap(6.px); p(14.px, 16.px); drop(LauncherShape.Card); bg(palette.surfacePressed); flexNone()
        text("Good to know") { size(13.px); weight(FontWeight.Medium) }
        text(job.note) { size(14.px); lineHeight(1.4f); color(palette.textMuted) }
        if (job.decider == JobDecider.System) {
            text(if (job == AppJob.Keyboard) "You choose it in Android's own list." else "Android asks you before anything changes.") {
                size(14.px); lineHeight(1.4f); color(palette.textMuted)
            }
        }
    }
}

private fun ParentElement.pill(key: String, label: String, filled: Boolean, act: () -> Unit) = div {
    val palette = theme.palette
    id(key)
    row(); center(); h(44.px); px(18.px); roundedFull(); cursorPointer(); flexNone()
    bg(if (filled) palette.accent else palette.track)
    active { opacity(0.6f) }
    role(Role.Button)
    onClick { act() }
    text(label) { size(14.px); weight(FontWeight.Medium); color(if (filled) palette.onAccent else palette.text) }
}
