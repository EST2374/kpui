package dev.kpui.examples.apps.calendar

import dev.kpui.*
import dev.kpui.examples.apps.CARD_GAP
import dev.kpui.examples.apps.groupTitle
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.AppIcons

/** The countries, and the parts of those whose parts differ, to switch the public holidays of on. */
internal fun Div.holidaysPage(view: CalendarView) =
    underTop(height = HEADER.px, bar = { titledBar(view, "Public holidays") }) { room -> holidaysBody(view, room) }

private fun Div.holidaysBody(view: CalendarView, room: Px) {
    val model = view.model
    val palette = theme.palette
    val (home, others) = model.holidayCountries.partition(model::isHome)
    div {
        id("holiday-places"); col(); flex1(); minH(0.px); overflowYScroll(); px(sides()); pt((room.value + 4f).px); pb(32.px); gap(CARD_GAP.px); scrollPadding(top = room)
        for (countries in listOf(home, others)) {
            if (countries.isEmpty()) continue
            if (home.isNotEmpty()) groupTitle(if (countries === home) "Your country" else "Other countries").px(12.px)
            group { for (country in countries) country(view, country) }
        }
        text(
            "They are computed on this device from what the law in each country says, so nothing is fetched. They start in ${HolidayPlace.FIRST_YEAR}. " +
                "What a government announces for one year only is missing. For any other country a calendar from the web shows them.",
        ) { px(12.px); size(13.px); color(palette.textMuted) }
    }
}

private fun ParentElement.country(view: CalendarView, country: HolidayPlace) {
    if (country.parts.isEmpty()) {
        place(view.model, country, country.title)
        return
    }
    val palette = theme.palette
    val open = view.openCountry == country.id
    val chosen = country.parts.filter { it.id in view.model.holidayPlaces }.map { it.title } + listOfNotNull("everywhere".takeIf { country.id in view.model.holidayPlaces })
    div {
        id("country-${country.id}"); row(); itemsCenter(); minH(52.px); gap(12.px); cursorPointer()
        role(Role.Button); expanded(open); label(country.title)
        onClick { view.openCountry = if (open) null else country.id }
        div {
            col(); flex1(); minW(0.px)
            text(country.title) { size(16.px); ellipsis() }
            if (chosen.isNotEmpty() && !open) text(chosen.joinToString(", ").replaceFirstChar(Char::uppercase)) { size(13.px); color(palette.textMuted); ellipsis() }
        }
        icon(if (open) AppIcons.ChevronUp else CalendarIcons.Open) { size(20.px); stroke(1.8f); color(palette.textMuted); flexNone() }
    }
    if (open) div {
        col(); pl(16.px)
        place(view.model, country, "Everywhere in ${country.name}", "Only the days that all of it has")
        for (part in country.parts) place(view.model, part, part.title)
    }
}

private fun ParentElement.place(model: CalendarModel, place: HolidayPlace, title: String, more: String? = null) = div {
    // The whole row takes the tap; the switch keeps its own for the keyboard.
    id("holidays-${place.id}-row"); row(); itemsCenter(); minH(52.px); gap(12.px); cursorPointer()
    onClick { model.showHolidays(place, place.id !in model.holidayPlaces) }
    div {
        col(); flex1(); minW(0.px)
        text(title) { size(16.px); ellipsis() }
        if (more != null) text(more) { size(13.px); color(theme.palette.textMuted); ellipsis() }
    }
    switch(place.id in model.holidayPlaces, style = { id("holidays-${place.id}"); label(title) }) { model.showHolidays(place, it) }
}
