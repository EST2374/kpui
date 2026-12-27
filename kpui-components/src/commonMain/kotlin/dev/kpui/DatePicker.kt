package dev.kpui

/**
 * A day of the calendar, without a time or a time zone: what a [datePicker] chooses, a
 * birthday, the day an alarm rings. [month] counts from 1 (January) to 12, [day] from 1.
 * The calendar is the Gregorian one, also before it was introduced, as ISO 8601 has it.
 *
 * Days compare in the order of the calendar and count as numbers too ([epochDay], days since
 * 1 January 1970), which is what a host's clock gives: `CalendarDate.ofEpochDay(millis / 86_400_000)`
 * is the day in UTC; the local day needs the phone's time zone.
 */
class CalendarDate(val year: Int, val month: Int, val day: Int) : Comparable<CalendarDate> {
    init {
        require(month in 1..12) { "No month $month: months count from 1 to 12" }
        require(day in 1..lengthOfMonth(year, month)) { "No day $day in $year-$month" }
    }

    /** Days since 1 January 1970, negative before it. */
    val epochDay: Long
        get() {
            // Howard Hinnant's days_from_civil: years that start in March put the leap day last.
            val y = if (month <= 2) year - 1L else year.toLong()
            val era = y.floorDiv(400L)
            val yoe = y - era * 400
            val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
            val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
            return era * 146_097 + doe - 719_468
        }

    /** The day of the week, from 1 (Monday) to 7 (Sunday), as ISO 8601 counts. */
    val dayOfWeek: Int
        // 1 January 1970 was a Thursday.
        get() = ((epochDay + 3).mod(7L) + 1).toInt()

    /** How many days this date's month has. */
    val lengthOfMonth: Int get() = lengthOfMonth(year, month)

    /** The first day of this date's month. */
    val firstOfMonth: CalendarDate get() = if (day == 1) this else CalendarDate(year, month, 1)

    /** The date [days] days later, or earlier for a negative number. */
    fun plusDays(days: Long): CalendarDate = if (days == 0L) this else ofEpochDay(epochDay + days)

    /** [plusDays] with an [Int]. */
    fun plusDays(days: Int): CalendarDate = plusDays(days.toLong())

    /**
     * The same day [months] months later, or earlier for a negative number; a day the month
     * does not have becomes its last one (31 January and a month is 28 or 29 February).
     */
    fun plusMonths(months: Int): CalendarDate {
        if (months == 0) return this
        val index = year * 12L + (month - 1) + months
        val y = index.floorDiv(12L).toInt()
        val m = index.mod(12L).toInt() + 1
        return CalendarDate(y, m, minOf(day, lengthOfMonth(y, m)))
    }

    /** Whether this date is in the same month of the same year as [other]. */
    fun sameMonth(other: CalendarDate): Boolean = year == other.year && month == other.month

    override fun compareTo(other: CalendarDate): Int = when {
        year != other.year -> year.compareTo(other.year)
        month != other.month -> month.compareTo(other.month)
        else -> day.compareTo(other.day)
    }

    override fun equals(other: Any?): Boolean =
        other is CalendarDate && other.year == year && other.month == month && other.day == day

    override fun hashCode(): Int = (year * 12 + month) * 31 + day

    /** The date as ISO 8601 writes it: `2026-12-20`. */
    override fun toString(): String {
        val y = if (year in 0..9999) year.toString().padStart(4, '0') else year.toString()
        return "$y-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    }

    companion object {
        /** The date [epochDay] days after 1 January 1970 (before it for a negative number). */
        fun ofEpochDay(epochDay: Long): CalendarDate {
            // Howard Hinnant's civil_from_days.
            val z = epochDay + 719_468
            val era = z.floorDiv(146_097L)
            val doe = z - era * 146_097
            val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
            val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
            val y = (yoe + era * 400 + if (m <= 2) 1 else 0).toInt()
            return CalendarDate(y, m, d)
        }

        /** Whether [year] has a 29 February. */
        fun isLeapYear(year: Int): Boolean = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

        /** How many days [month] (1 to 12) of [year] has. */
        fun lengthOfMonth(year: Int, month: Int): Int = when (month) {
            2 -> if (isLeapYear(year)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
    }
}

/**
 * The words a [datePicker] shows and a screen reader says: the names of the months (January
 * first) and of the days of the week (Monday first), in full and as the short heads of the
 * columns. kpui has no translations yet; an app in another language passes its own.
 */
class DateNames(
    /** The twelve months, January first. */
    val months: List<String>,
    /** The seven days of the week, Monday first. */
    val weekdays: List<String>,
    /** The heads of the columns, Monday first: "Mo", "Tu", ... */
    val shortWeekdays: List<String> = weekdays.map { it.take(2) },
    /** What a screen reader says for the button to the month before. */
    val previousMonth: String = "Previous month",
    /** What a screen reader says for the button to the month after. */
    val nextMonth: String = "Next month",
    /** The twelve months where a year of them stands together: "Jan", "Feb", ... */
    val shortMonths: List<String> = months.map { it.take(3) },
    /** What a screen reader says for the button to the year before. */
    val previousYear: String = "Previous year",
    /** What a screen reader says for the button to the year after. */
    val nextYear: String = "Next year",
    /** What a screen reader says for the button to the twelve years before. */
    val earlierYears: String = "Earlier years",
    /** What a screen reader says for the button to the twelve years after. */
    val laterYears: String = "Later years",
) {
    init {
        require(months.size == 12 && shortMonths.size == 12 && weekdays.size == 7 && shortWeekdays.size == 7) {
            "12 months and 7 days of the week"
        }
    }

    /** "Sunday, 20 December 2026": how a day is spoken. */
    fun spoken(date: CalendarDate): String =
        "${weekdays[date.dayOfWeek - 1]}, ${date.day} ${months[date.month - 1]} ${date.year}"

    /** "December 2026": the head of a month. */
    fun month(date: CalendarDate): String = "${months[date.month - 1]} ${date.year}"

    companion object {
        /** English names. */
        val English = DateNames(
            months = listOf(
                "January", "February", "March", "April", "May", "June",
                "July", "August", "September", "October", "November", "December",
            ),
            weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"),
        )
    }
}

/** What a [datePicker] shows to choose from. */
enum class DatePart {
    /** The days of a month. */
    Days,

    /** The months of a year. */
    Months,

    /** Twelve years. */
    Years,
}

/**
 * A day chosen on a month's calendar: the month and year over the days of the week and a grid
 * of the month's days, with buttons to the month before and after. A tap on a day chooses it;
 * the chosen one is filled with the accent colour, [today] has a ring.
 *
 * Controlled like every input, and twice as [timePicker] is: [value] is the chosen day and
 * [onChange] asks for another; [month] is the month shown (any day of it) and [onMonthChange]
 * asks to show another. Keep both in state, and set [month] to [value] when the picker opens:
 *
 * ```
 * var day by state(CalendarDate(2026, 12, 20))
 * var shown by state(day)
 * ...
 * datePicker(day, shown, onMonthChange = { shown = it }) { day = it; shown = it }
 * ```
 *
 * Days before [min] or after [max] cannot be chosen, and the buttons stop at their months.
 * [firstDayOfWeek] is the column the weeks start in, 1 (Monday) to 7 (Sunday): 7 where weeks
 * start on Sunday. [names] are the words it shows.
 *
 * A day far away is a few taps off with [part] and [onPartChange], which a caller keeps in state
 * too: the head over the days is then a button that asks for the year's months, and over those
 * for twelve years to choose from. A month chosen shows its days, a year its months; the buttons
 * beside the head go by years there. Set [part] to [DatePart.Days] when the picker opens, or to
 * [DatePart.Months] where a month is what is wanted:
 *
 * ```
 * var part by state(DatePart.Days)
 * ...
 * datePicker(day, shown, { shown = it }, part = part, onPartChange = { part = it }) { day = it }
 * ```
 *
 * [below] adds what an app knows of a day under its number, such as dots for its appointments:
 * it is called for each day of the month with the box under it, which is as wide as the
 * column. Give what it adds the same height on every day, empty ones too, or the weeks come
 * out of different heights. A tap there chooses the day as well. The picker is 280 wide;
 * `style = { wFull() }` makes it as wide as its box.
 *
 * ```
 * datePicker(day, shown, { shown = it }, below = { date ->
 *     h(8.px); center()
 *     if (date in busy) div { size(5.px); roundedFull(); bg(theme.palette.accent) }
 * }) { day = it }
 * ```
 *
 * With the keyboard, the grid of days takes the focus: the arrows move the chosen day by a day
 * or a week, Page Up and Page Down by a month, Home and End to the first and last day of the
 * month; the month shown follows. Among the months and the years the arrows move by one or a row,
 * and Enter chooses. A screen reader finds each day as a button named by its
 * date ("Sunday, 20 December 2026"), the chosen one selected.
 *
 * Style rules: `datepicker`, `datepicker.header`, `datepicker.weekday` on the heads of the
 * columns, `datepicker.day` on every day, then `datepicker.day.today` and
 * `datepicker.day.selected`; `datepicker.title` on the head when it is a button, and
 * `datepicker.month` and `datepicker.year` with the same `.today` and `.selected`.
 */
fun datePicker(
    value: CalendarDate,
    month: CalendarDate,
    onMonthChange: (CalendarDate) -> Unit,
    today: CalendarDate? = null,
    min: CalendarDate? = null,
    max: CalendarDate? = null,
    firstDayOfWeek: Int = 1,
    names: DateNames = DateNames.English,
    enabled: Boolean = true,
    below: (Div.(CalendarDate) -> Unit)? = null,
    part: DatePart = DatePart.Days,
    onPartChange: ((DatePart) -> Unit)? = null,
    style: Div.() -> Unit = {},
    onChange: (CalendarDate) -> Unit,
): Div = buildDatePicker(value, month, onMonthChange, today, min, max, firstDayOfWeek, names, enabled, below, part, onPartChange, style, onChange)

/** Adds a [datePicker] to this element. */
fun ParentElement.datePicker(
    value: CalendarDate,
    month: CalendarDate,
    onMonthChange: (CalendarDate) -> Unit,
    today: CalendarDate? = null,
    min: CalendarDate? = null,
    max: CalendarDate? = null,
    firstDayOfWeek: Int = 1,
    names: DateNames = DateNames.English,
    enabled: Boolean = true,
    below: (Div.(CalendarDate) -> Unit)? = null,
    part: DatePart = DatePart.Days,
    onPartChange: ((DatePart) -> Unit)? = null,
    style: Div.() -> Unit = {},
    onChange: (CalendarDate) -> Unit,
): Div = add(buildDatePicker(value, month, onMonthChange, today, min, max, firstDayOfWeek, names, enabled, below, part, onPartChange, style, onChange))

/** The side of a day's square in the grid. */
private const val DAY = 40f

/** The height of a month and a year among the others: four rows are as high as five weeks under their heads. */
private const val CELL = 58f

/** How many years stand together. */
private const val YEARS = 12

private fun buildDatePicker(
    value: CalendarDate,
    month: CalendarDate,
    onMonthChange: (CalendarDate) -> Unit,
    today: CalendarDate?,
    min: CalendarDate?,
    max: CalendarDate?,
    firstDayOfWeek: Int,
    names: DateNames,
    enabled: Boolean,
    below: (Div.(CalendarDate) -> Unit)?,
    part: DatePart,
    onPartChange: ((DatePart) -> Unit)?,
    style: Div.() -> Unit,
    onChange: (CalendarDate) -> Unit,
): Div {
    require(firstDayOfWeek in 1..7) { "The first day of the week is 1 (Monday) to 7 (Sunday), not $firstDayOfWeek" }
    val current = theme
    val palette = current.palette
    val first = month.firstOfMonth

    fun allowed(date: CalendarDate): Boolean = (min == null || date >= min) && (max == null || date <= max)

    // A day the keyboard moves to: within the limits, and the month shown follows it.
    fun moveTo(date: CalendarDate) {
        var target = date
        if (min != null && target < min) target = min
        if (max != null && target > max) target = max
        if (target == value) return
        if (!target.sameMonth(month)) onMonthChange(target)
        onChange(target)
    }

    fun arrow(key: String, icon: String, label: String, to: CalendarDate, can: Boolean): Div =
        iconButton(icon, label, enabled = enabled && can) {
            id(key)
            onClick { onMonthChange(to) }
        }

    // Whether one of the days from [from] up to the one before [until] can be chosen: such a month
    // or year can be shown.
    fun reaches(from: CalendarDate, until: CalendarDate): Boolean = (min == null || min < until) && (max == null || max >= from)

    val years = first.year - first.year.mod(YEARS)
    val header = Div()
    header.apply {
        row(); itemsCenter(); gap(4.px); pl(8.px)
        // As high over the years as where it is a button, so that nothing moves.
        if (onPartChange != null) h(DAY.px)
        val words = when (part) {
            DatePart.Days -> names.month(first)
            DatePart.Months -> first.year.toString()
            DatePart.Years -> "$years – ${years + YEARS - 1}"
        }
        // Over the years there is nothing wider to go to.
        if (onPartChange == null || part == DatePart.Years) text(words) {
            grow(); textSize(16.px); fontWeight(FontWeight.Medium)
        } else {
            div {
                id("title"); row(); itemsCenter(); gap(4.px); h(DAY.px); px(8.px); ml((-8).px)
                corners(current.metrics.radius); cursorPointer(); focusable(); enabled(enabled)
                role(Role.Button); label(words)
                hover { bg(palette.surfaceHover) }
                active { bg(palette.surfacePressed) }
                focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
                onClick { onPartChange(if (part == DatePart.Days) DatePart.Months else DatePart.Years) }
                text(words) { textSize(16.px); fontWeight(FontWeight.Medium) }
                icon(Icons.ChevronDown) { size(16.px); stroke(2f); color(palette.textMuted) }
                current.styles.apply(this, "datepicker.title")
            }
            div { grow() }
        }
        val month = first.month - 1
        when (part) {
            DatePart.Days -> {
                val after = first.plusMonths(1)
                add(arrow("previous-month", Icons.ChevronLeft, names.previousMonth, first.plusMonths(-1), min == null || min < first))
                add(arrow("next-month", Icons.ChevronRight, names.nextMonth, after, max == null || max >= after))
            }
            DatePart.Months -> {
                val january = first.plusMonths(-month)
                add(arrow("previous-year", Icons.ChevronLeft, names.previousYear, first.plusMonths(-12), min == null || min < january))
                add(arrow("next-year", Icons.ChevronRight, names.nextYear, first.plusMonths(12), max == null || max >= january.plusMonths(12)))
            }
            DatePart.Years -> {
                val start = first.plusMonths(-month - (first.year - years) * 12)
                add(arrow("earlier-years", Icons.ChevronLeft, names.earlierYears, first.plusMonths(-12 * YEARS), min == null || min < start))
                add(arrow("later-years", Icons.ChevronRight, names.laterYears, first.plusMonths(12 * YEARS), max == null || max >= start.plusMonths(12 * YEARS)))
            }
        }
        current.styles.apply(this, "datepicker.header")
    }

    // The months of a year, or twelve years. Each is a month to show: a year keeps the month shown.
    fun cells(kind: String, step: Int, next: DatePart, name: (CalendarDate) -> String, spoken: (CalendarDate) -> String, start: CalendarDate, same: (CalendarDate, CalendarDate) -> Boolean): Div {
        val grid = Div()
        fun choose(date: CalendarDate) {
            if (date != first) onMonthChange(date)
            onPartChange?.invoke(next)
        }
        // From a year's cell to the first of its January, where the reach of its days begins.
        fun can(date: CalendarDate): Boolean {
            val from = if (step == 1) date else date.plusMonths(1 - date.month)
            return enabled && reaches(from, from.plusMonths(step))
        }
        grid.apply {
            id("${kind}s"); gridCols(3)
            corners(current.metrics.radius)
            focusable(); enabled(enabled)
            fun move(by: Int) {
                val to = first.plusMonths(by * step)
                if (can(to)) onMonthChange(to)
            }
            onKeyDown { event ->
                when (event.key) {
                    Keys.Left -> move(-1)
                    Keys.Right -> move(1)
                    Keys.Up -> move(-3)
                    Keys.Down -> move(3)
                    Keys.Enter, Keys.Space -> if (can(first)) choose(first)
                    else -> event.propagate()
                }
            }
            focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
            for (i in 0 until 12) {
                val date = start.plusMonths(i * step)
                val chosen = same(date, value)
                val now = today != null && same(date, today)
                val can = can(date)
                div {
                    h(CELL.px); flex(); center()
                    div {
                        id(if (step == 1) "$kind-${date.month}" else "$kind-${date.year}")
                        w(72.px); h(DAY.px); flex(); center(); roundedFull(); textSize(14.px)
                        when {
                            chosen -> { bg(palette.accent); textColor(palette.onAccent); fontWeight(FontWeight.Medium) }
                            now -> { border(1.px, palette.accent); textColor(palette.accent) }
                            else -> textColor(palette.text)
                        }
                        // Where the arrow keys stand, when they left the chosen day's.
                        if (!chosen && same(date, first)) bg(palette.surfaceHover)
                        if (can) {
                            cursorPointer()
                            if (!chosen) {
                                hover { bg(palette.surfaceHover) }
                                active { bg(palette.surfacePressed) }
                            }
                            onClick { choose(date) }
                        } else opacity(0.35f)
                        role(Role.Button); label(spoken(date)); selected(chosen)
                        text(name(date))
                        current.styles.apply(this, "datepicker.$kind")
                        if (now) current.styles.apply(this, "datepicker.$kind.today")
                        if (chosen) current.styles.apply(this, "datepicker.$kind.selected")
                    }
                }
            }
        }
        return grid
    }

    val heads = Div()
    heads.apply {
        gridCols(7)
        for (column in 0 until 7) {
            val weekday = (firstDayOfWeek - 1 + column) % 7
            div {
                h(32.px); flex(); center()
                textSize(12.px); textColor(palette.textMuted)
                text(names.shortWeekdays[weekday])
                current.styles.apply(this, "datepicker.weekday")
            }
        }
    }

    // Where the first day of the month stands among the columns.
    val lead = (first.dayOfWeek - firstDayOfWeek).mod(7)
    val days = Div()
    days.apply {
        id("days")
        gridCols(7)
        corners(current.metrics.radius)
        focusable()
        enabled(enabled)
        onKeyDown { event ->
            when (event.key) {
                Keys.Left -> moveTo(value.plusDays(-1))
                Keys.Right -> moveTo(value.plusDays(1))
                Keys.Up -> moveTo(value.plusDays(-7))
                Keys.Down -> moveTo(value.plusDays(7))
                Keys.PageUp -> moveTo(value.plusMonths(-1))
                Keys.PageDown -> moveTo(value.plusMonths(1))
                Keys.Home -> moveTo(value.firstOfMonth)
                Keys.End -> moveTo(value.firstOfMonth.plusDays(value.lengthOfMonth - 1))
                else -> event.propagate()
            }
        }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        for (i in 0 until lead) div { h(DAY.px) }
        for (d in 1..first.lengthOfMonth) {
            val date = CalendarDate(first.year, first.month, d)
            val chosen = date == value
            val can = enabled && allowed(date)
            div {
                if (below == null) { h(DAY.px); flex(); center() } else { col(); itemsCenter(); minW(0.px) }
                div {
                    id("day-$d")
                    size(DAY.px); flex(); center(); roundedFull()
                    textSize(14.px)
                    when {
                        chosen -> { bg(palette.accent); textColor(palette.onAccent); fontWeight(FontWeight.Medium) }
                        date == today -> { border(1.px, palette.accent); textColor(palette.accent) }
                        else -> textColor(palette.text)
                    }
                    if (can) {
                        cursorPointer()
                        if (!chosen) {
                            hover { bg(palette.surfaceHover) }
                            active { bg(palette.surfacePressed) }
                        }
                        onClick { if (!chosen) onChange(date) }
                    } else {
                        opacity(0.35f)
                    }
                    role(Role.Button); label(names.spoken(date)); selected(chosen)
                    text(d.toString())
                    current.styles.apply(this, "datepicker.day")
                    if (date == today) current.styles.apply(this, "datepicker.day.today")
                    if (chosen) current.styles.apply(this, "datepicker.day.selected")
                }
                if (below != null) div {
                    wFull(); flex()
                    if (can) onClick { if (!chosen) onChange(date) } else opacity(0.35f)
                    below(date)
                }
            }
        }
    }

    val root = Div()
    root.apply {
        col(); gap(4.px); w((DAY * 7).px)
        whenDisabled { opacity(0.5f) }
        enabled(enabled)
        add(header)
        val shown = Div()
        shown.apply {
            col(); gap(4.px)
            when (part) {
                DatePart.Days -> { add(heads); add(days) }
                DatePart.Months -> add(cells("month", 1, DatePart.Days, { names.shortMonths[it.month - 1] }, names::month, first.plusMonths(1 - first.month)) { a, b -> a.sameMonth(b) })
                DatePart.Years -> add(cells("year", 12, DatePart.Months, { it.year.toString() }, { it.year.toString() }, first.plusMonths((years - first.year) * 12)) { a, b -> a.year == b.year })
            }
            // Each part is an element of its own, which fades in as it takes the other's place.
            if (onPartChange != null) {
                id("part-$part")
                animate(1f, current.motion.tooltip.inMillis, from = 0f) { t -> opacity(t) }
            }
        }
        add(shown)
        current.styles.apply(this, "datepicker")
        style()
    }
    return root
}
