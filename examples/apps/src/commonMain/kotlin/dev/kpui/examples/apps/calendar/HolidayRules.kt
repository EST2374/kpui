package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate

/** A public holiday on [day]. [rule] tells it from the others of its place, every year. [instead] is a day off for one that falls on a weekend. */
internal class Holiday(val rule: String, val name: String, val day: Long, val instead: Boolean = false)

/**
 * Where one set of public holidays holds: a country, or a part of one ([country] is the whole).
 * [name] is what stands in a sentence: "Austria", "the Netherlands".
 */
class HolidayPlace internal constructor(val id: String, val name: String, val country: HolidayPlace?, private val rules: List<HolidayRule>) {
    /** The parts that have holidays of their own, by name; the country itself has those that all of them share. */
    var parts: List<HolidayPlace> = emptyList()
        internal set

    /** The name where it stands alone. */
    val title: String get() = name.removePrefix("the ")

    private val years = HashMap<Int, List<Holiday>>()

    /** The holidays of [year] by day. There are none before [FIRST_YEAR], when the laws were others, and none after [LAST_YEAR]. */
    internal fun holidays(year: Int): List<Holiday> = years.getOrPut(year) {
        if (year !in FIRST_YEAR..LAST_YEAR) return@getOrPut emptyList()
        // The day off for a first of January can be the last day of the year before.
        (of(year) + of(year + 1)).filter { CalendarText.year(it.day) == year }.sortedBy { it.day }
    }

    private fun of(year: Int): List<Holiday> {
        val found = rules.mapNotNull { rule -> rule.day(year)?.let { rule to it } }.sortedBy { it.second }
        val taken = found.mapTo(HashSet()) { it.second }
        return found.map { (rule, day) -> Holiday(rule.id, rule.name, day) } + found.mapNotNull { (rule, day) ->
            val weekday = weekday(day)
            if (weekday < 6) return@mapNotNull null
            val off = when (rule.off) {
                DayOff.None -> return@mapNotNull null
                DayOff.Nearest -> if (weekday == 6) day - 1 else day + 1
                DayOff.Next -> generateSequence(day + 1) { it + 1 }.first { weekday(it) < 6 && it !in taken }
            }
            taken += off
            Holiday(rule.id + "+", rule.name, off, instead = true)
        }
    }

    companion object {
        /** The years [HolidayPlaces] were checked for start here. */
        const val FIRST_YEAR = 2024

        /** The Julian calendar, which the Orthodox Easter goes by, is a day further behind afterwards. */
        const val LAST_YEAR = 2099
    }
}

/** Monday is 1. */
private fun weekday(day: Long): Int = (day + 3).mod(7L).toInt() + 1

internal enum class DayOff { None, Next, Nearest }

/**
 * One holiday and the days it is on, as [HolidayPlaces] writes them. Several forms with a comma
 * between them share a name, for a day whose law was changed; the first that gives a day counts:
 *
 * - `12/25`, the 25th of December
 * - `e-2`, two days before Easter Sunday; `o+1`, the day after the Orthodox one
 * - `9/1#1`, the first Monday of September; `5/-1#1`, the last one of May
 * - `11/16>3`, the first Wednesday from the 16th of November on
 * - `naefels`, see [naefels]
 *
 * Behind it can stand `?135`, only when that is a Monday, Wednesday or Friday; `@2026`,
 * `@2026-` and `@-2024`, in which years; and at the very end what happens when it falls on a
 * weekend: `+`, the next day off that is none yet, or `~`, the Friday before or the Monday after.
 */
internal class HolidayRule(val id: String, val name: String) {
    val off = when (id.last()) {
        '+' -> DayOff.Next
        '~' -> DayOff.Nearest
        else -> DayOff.None
    }

    private val forms = id.trimEnd('+', '~').split(',').map(::Form)

    fun day(year: Int): Long? = forms.firstNotNullOfOrNull { it.day(year) }

    private class Form(text: String) {
        private val years: IntRange = text.substringAfter('@', "").let { range ->
            val first = range.substringBefore('-').toIntOrNull()
            val last = range.substringAfter('-').toIntOrNull()
            if (range.isEmpty()) 0..9999 else (first ?: 0)..(last ?: 9999)
        }
        private val weekdays = text.substringBefore('@').substringAfter('?', "").map { it - '0' }
        private val day = text.substringBefore('@').substringBefore('?')

        fun day(year: Int): Long? {
            if (year !in years) return null
            val found = when (day[0]) {
                'e' -> easter(year) + day.drop(1).toInt()
                'o' -> orthodoxEaster(year) + day.drop(1).toInt()
                'n' -> naefels(year)
                else -> inMonth(year)
            }
            return found.takeIf { weekdays.isEmpty() || weekday(it) in weekdays }
        }

        private fun inMonth(year: Int): Long {
            val month = day.substringBefore('/').toInt()
            val rest = day.substringAfter('/')
            val number = rest.substringBefore('#').substringBefore('>').toInt()
            if ('#' !in rest) {
                val first = CalendarDate(year, month, number).epochDay
                return if ('>' in rest) first + ahead(first, rest) else first
            }
            // The last one is the first in the month's last seven days.
            val from = if (number < 0) CalendarDate.lengthOfMonth(year, month) - 6 else 1 + 7 * (number - 1)
            val first = CalendarDate(year, month, from).epochDay
            return first + ahead(first, rest)
        }

        // The days from [first] to the weekday that [rest] ends with.
        private fun ahead(first: Long, rest: String): Int = (rest.last() - '0' - weekday(first)).mod(7)
    }

    companion object {
        /** Easter Sunday in the Gregorian calendar (Butcher's method). */
        fun easter(year: Int): Long {
            val a = year % 19
            val b = year / 100
            val c = year % 100
            val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
            val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
            val m = (a + 11 * h + 22 * l) / 451
            val n = h + l - 7 * m + 114
            return CalendarDate(year, n / 31, n % 31 + 1).epochDay
        }

        /** Easter Sunday in the Orthodox churches (Meeus' method), 13 days on from its Julian date in this century. */
        fun orthodoxEaster(year: Int): Long {
            val d = (19 * (year % 19) + 15) % 30
            val e = (2 * (year % 4) + 4 * (year % 7) - d + 34) % 7
            val n = d + e + 114
            return CalendarDate(year, n / 31, n % 31 + 1).epochDay + 13
        }

        /** The day of the battle of Näfels in Glarus: April's first Thursday, a week later when that is in Holy Week. */
        private fun naefels(year: Int): Long {
            val first = CalendarDate(year, 4, 1).epochDay
            val thursday = first + (4 - weekday(first)).mod(7)
            return if (thursday == easter(year) - 3) thursday + 7 else thursday
        }
    }
}

/**
 * The public holidays by law in Europe and the United States, as of December 2026, without those
 * that only a town has. They were compared with the Python package `holidays` 0.111 (MIT) for
 * 2024 to 2040; what differs on purpose is said beside it. Left out are countries whose holidays
 * follow the moon, which are announced and not computed, and days that a government moves by a
 * decree each year.
 */
internal object HolidayPlaces {
    /** Every country, by name. */
    val countries: List<HolidayPlace> by lazy { TABLE.trimIndent().split("\n\n").map(::country).sortedBy { it.title } }

    /** The country or the part of one with the [id]: `AT`, `DE-BY`. */
    fun find(id: String): HolidayPlace? {
        val country = countries.firstOrNull { it.id == id.substringBefore('-') } ?: return null
        return if (country.id == id) country else country.parts.firstOrNull { it.id == id }
    }

    // The first line names the country, `=` lines its parts, the rest are holidays: a rule, the parts
    // that have it when it is not all, and a name where the rule alone does not say it (COMMON).
    private fun country(text: String): HolidayPlace {
        val lines = text.lines()
        val (id, name) = lines[0].split(' ', limit = 2)
        val parts = lines.filter { it.startsWith("=") }.flatMap { it.drop(1).split(';') }.map { it.trim().split(' ', limit = 2) }
        val rules = lines.drop(1).filter { !it.startsWith("=") }.flatMap { it.split(';') }.map { item ->
            val words = item.trim().split(' ', limit = 2)
            val rest = words.getOrElse(1) { "" }
            val where = if (rest.startsWith("[")) rest.substring(1, rest.indexOf(']')).split(' ').toSet() else null
            val own = rest.substringAfter(']').trim()
            HolidayRule(words[0], own.ifEmpty { COMMON.getValue(words[0].trimEnd('+', '~').substringBefore('@').substringBefore('?')) }) to where
        }
        val whole = HolidayPlace(id, name, null, rules.filter { it.second == null }.map { it.first })
        whole.parts = parts.map { (part, called) ->
            HolidayPlace("$id-$part", called, whole, rules.filter { it.second == null || part in it.second!! }.map { it.first })
        }.sortedBy { it.title }
        return whole
    }

    private val COMMON = mapOf(
        "1/1" to "New Year's Day", "1/6" to "Epiphany", "3/19" to "Saint Joseph's Day", "5/1" to "Labour Day", "8/15" to "Assumption Day",
        "11/1" to "All Saints' Day", "12/8" to "Immaculate Conception", "12/24" to "Christmas Eve", "12/25" to "Christmas Day",
        "12/26" to "Second Day of Christmas",
        "e-3" to "Maundy Thursday", "e-2" to "Good Friday", "e+0" to "Easter Sunday", "e+1" to "Easter Monday", "e+39" to "Ascension Day",
        "e+49" to "Pentecost", "e+50" to "Pentecost Monday", "e+60" to "Corpus Christi",
        "o-48" to "Clean Monday", "o-2" to "Good Friday", "o-1" to "Holy Saturday", "o+0" to "Easter Sunday", "o+1" to "Easter Monday",
        "o+49" to "Pentecost", "o+50" to "Pentecost Monday",
    )

    // Spain and Switzerland: what all of the country has is little. Spain's regions choose theirs anew each year.
    // The Netherlands: Liberation Day is one every year, and for most a day off in every fifth.
    // Bavaria: Assumption Day holds in the towns with more Catholics than Protestants, four of five.
    // Italy: National Unity Day is always a Sunday and gives nobody a day off.
    // Greece, Hungary and Latvia: the days that the government moves each year are missing, see above.
    private const val TABLE = """
        AT Austria
        1/1; 1/6; e+1; 5/1; e+39; e+50; e+60; 8/15; 10/26 National Day; 11/1; 12/8; 12/25; 12/26 Saint Stephen's Day

        BE Belgium
        1/1; e+0; e+1; 5/1; e+39; e+49; e+50; 7/21 National Day; 8/15; 11/1; 11/11 Armistice Day; 12/25

        BG Bulgaria
        1/1+; 3/3+ Liberation Day; o-2; o-1; o+0; o+1; 5/1+; 5/6+ Saint George's Day; 5/24+ Day of Bulgarian Education and Culture
        9/6+ Unification Day; 9/22+ Independence Day; 12/24+; 12/25+; 12/26+

        CH Switzerland
        =AG Aargau; AI Appenzell Innerrhoden; AR Appenzell Ausserrhoden; BE Bern; BL Basel-Landschaft; BS Basel-Stadt; FR Fribourg
        =GE Geneva; GL Glarus; GR Graubünden; JU Jura; LU Lucerne; NE Neuchâtel; NW Nidwalden; OW Obwalden; SG St. Gallen
        =SH Schaffhausen; SO Solothurn; SZ Schwyz; TG Thurgau; TI Ticino; UR Uri; VD Vaud; VS Valais; ZG Zug; ZH Zurich
        1/1; e+39; 8/1 National Day; 12/25
        1/2 [AG BE JU LU TG VD] Saint Berchtold's Day; 1/2?1 [NE] Saint Berchtold's Day; 1/6 [SZ TI UR]; 3/1 [NE] Republic Day
        3/19 [NW SZ TI UR VS]; naefels [GL] Battle of Näfels
        e-2 [AG AI AR BE BL BS FR GE GL JU LU NE NW OW SG SH SO SZ TG UR VD ZG ZH]
        e+1 [AG AI AR BE BL BS GE GL GR JU LU SG SH SZ TG TI UR VD ZH]; e+50 [AG AI AR BE BL BS GE GL GR JU LU SG SH SZ TG TI UR VD ZH]
        5/1 [AG BL BS JU NE SH TG TI ZH]; e+60 [AG AI JU LU NE NW OW SZ TI UR VS ZG]; 6/23 [JU] Independence Day
        6/29 [TI] Saints Peter and Paul; 8/15 [AG AI JU LU NW OW SZ TI UR VS ZG]; 9/5>4 [GE] Genevan Fast
        9/16>1 [VD] Federal Fast Monday; 9/25 [OW] Saint Nicholas of Flüe; 11/1 [AG AI GL JU LU NW OW SG SZ TI UR VS ZG]
        12/8 [AG AI LU NW OW SZ TI UR VS ZG]; 12/26 [AG BE BL BS GL GR LU SG SH SZ TG TI ZH] Saint Stephen's Day
        12/26?1 [NE] Saint Stephen's Day; 12/26?13457 [AI AR UR] Saint Stephen's Day; 12/31 [GE] Restoration Day

        CY Cyprus
        1/1; 1/6; o-48; 3/25 Greek Independence Day; 4/1 National Day; o-2; o+0; o+1; 5/1; o+50; 8/15
        10/1 Independence Day; 10/28 Ohi Day; 12/25; 12/26

        CZ Czechia
        1/1; e-2; e+1; 5/1; 5/8 Victory Day; 7/5 Saints Cyril and Methodius; 7/6 Jan Hus Day; 9/28 Statehood Day
        10/28 Independent Czechoslovak State Day; 11/17 Day of Freedom and Democracy; 12/24; 12/25; 12/26

        DE Germany
        =BB Brandenburg; BE Berlin; BW Baden-Württemberg; BY Bavaria; HB Bremen; HE Hesse; HH Hamburg; MV Mecklenburg-Vorpommern
        =NI Lower Saxony; NW North Rhine-Westphalia; RP Rhineland-Palatinate; SH Schleswig-Holstein; SL Saarland; SN Saxony
        =ST Saxony-Anhalt; TH Thuringia
        1/1; e-2; e+1; 5/1; e+39; e+50; 10/3 German Unity Day; 12/25; 12/26
        1/6 [BW BY ST]; 3/8 [BE MV] Women's Day; e+0 [BB]; e+49 [BB]; e+60 [BW BY HE NW RP SL]
        5/8@2025 [BE] Liberation from Nazism, 80 years; 6/17@2028 [BE] Uprising of 17 June, 75 years
        8/15 [SL]; 8/15 [BY] Assumption Day (in most towns); 9/20 [TH] World Children's Day
        10/31 [BB HB HH MV NI SH SN ST TH] Reformation Day; 11/1 [BW BY NW RP SL]; 11/16>3 [SN] Repentance and Prayer Day

        DK Denmark
        1/1; e-3; e-2; e+0; e+1; e+39; e+49; e+50; 12/25; 12/26

        EE Estonia
        1/1; 2/24 Independence Day; e-2; e+0; 5/1 Spring Day; e+49; 6/23 Victory Day; 6/24 Midsummer Day
        8/20 Restoration of Independence; 12/24; 12/25; 12/26

        ES Spain
        1/1; 1/6; e-2; 5/1; 8/15; 10/12 National Day; 11/1; 12/6 Constitution Day; 12/8; 12/25

        FI Finland
        1/1; 1/6; e-2; e+0; e+1; 5/1 May Day; e+39; e+49; 6/19>5 Midsummer Eve; 6/20>6 Midsummer Day; 10/31>6 All Saints' Day
        12/6 Independence Day; 12/24; 12/25; 12/26

        FR France
        =A Alsace and Moselle
        1/1; e-2 [A]; e+1; 5/1; 5/8 Victory Day; e+39; e+50; 7/14 National Day; 8/15; 11/1; 11/11 Armistice Day; 12/25
        12/26 [A] Saint Stephen's Day

        GB the United Kingdom
        =ENG England; NIR Northern Ireland; SCT Scotland; WLS Wales
        1/1+; e-2; 5/1#1 Early May Bank Holiday; 5/-1#1 Spring Bank Holiday; 12/25+; 12/26+ Boxing Day
        1/2+ [SCT] 2nd January; 3/17+ [NIR] Saint Patrick's Day; e+1 [ENG NIR WLS]; 6/15@2026 [SCT] World Cup Bank Holiday
        7/12+ [NIR] Battle of the Boyne; 8/1#1 [SCT] Summer Bank Holiday; 8/-1#1 [ENG NIR WLS] Summer Bank Holiday
        11/30+ [SCT] Saint Andrew's Day

        GR Greece
        1/1; 1/6; o-48; 3/25 Independence Day; o-2; o+1; 5/7@2024,5/1 Labour Day; o+50; 8/15 Dormition of the Mother of God
        10/28 Ohi Day; 12/25; 12/26

        HR Croatia
        1/1; 1/6; e+0; e+1; 5/1; 5/30 Statehood Day; e+60; 6/22 Anti-Fascist Struggle Day; 8/5 Victory Day; 8/15; 11/1
        11/18 Remembrance Day; 12/25; 12/26 Saint Stephen's Day

        HU Hungary
        1/1; 3/15 National Day; e-2; e+0; e+1; 5/1; e+49; e+50; 8/20 State Foundation Day; 10/23 Day of the 1956 Revolution; 11/1
        12/24@2026-; 12/25; 12/26

        IE Ireland
        1/1; 2/1?5,2/1>1 Saint Brigid's Day; 3/17 Saint Patrick's Day; e+1; 5/1#1 May Bank Holiday; 6/1#1 June Bank Holiday
        8/1#1 August Bank Holiday; 10/-1#1 October Bank Holiday; 12/25; 12/26 Saint Stephen's Day

        IS Iceland
        1/1; e-3; e-2; e+0; e+1; 4/19>4 First Day of Summer; 5/1; e+39; e+49; e+50; 6/17 National Day; 8/1#1 Commerce Day; 12/25; 12/26

        IT Italy
        1/1; 1/6; e+0; e+1; 4/25 Liberation Day; 5/1; 6/2 Republic Day; 8/15; 10/4@2026- Saint Francis of Assisi; 11/1; 12/8; 12/25
        12/26 Saint Stephen's Day

        LI Liechtenstein
        1/1; 1/6; 2/2 Candlemas; 3/19; e+0; e+1; 5/1; e+39; e+49; e+50; e+60; 8/15 National Day; 9/8 Nativity of Mary; 11/1; 12/8; 12/25
        12/26 Saint Stephen's Day

        LT Lithuania
        1/1; 2/16 Restoration of the State Day; 3/11 Restoration of Independence Day; e+0; e+1; 5/1; 5/1#7 Mother's Day; 6/1#7 Father's Day
        6/24 Saint John's Day; 7/6 Statehood Day; 8/15; 11/1; 11/2 All Souls' Day; 12/24; 12/25; 12/26

        LU Luxembourg
        1/1; e+1; 5/1; 5/9 Europe Day; e+39; e+50; 6/23 National Day; 8/15; 11/1; 12/25; 12/26 Saint Stephen's Day

        LV Latvia
        1/1; e-2; e+0; e+1; 5/1; 5/4+ Restoration of Independence Day; 5/2#7 Mother's Day; e+49; 6/23 Midsummer Eve; 6/24 Midsummer Day
        11/18+ Proclamation of the Republic; 12/24; 12/25; 12/26; 12/31 New Year's Eve

        MT Malta
        1/1; 2/10 Saint Paul's Shipwreck; 3/19; 3/31 Freedom Day; e-2; 5/1; 6/7 Sette Giugno; 6/29 Saints Peter and Paul; 8/15
        9/8 Victory Day; 9/21 Independence Day; 12/8; 12/13 Republic Day; 12/25

        NL the Netherlands
        1/1; e-2; e+0; e+1; 4/27?123456,4/26?6 King's Day; 5/5 Liberation Day; e+39; e+49; e+50; 12/25; 12/26

        NO Norway
        1/1; e-3; e-2; e+0; e+1; 5/1; 5/17 Constitution Day; e+39; e+49; e+50; 12/25; 12/26

        PL Poland
        1/1; 1/6; e+0; e+1; 5/1; 5/3 Constitution Day; e+49; e+60; 8/15; 11/1; 11/11 Independence Day; 12/24@2025-; 12/25; 12/26

        PT Portugal
        1/1; e-2; e+0; 4/25 Freedom Day; 5/1; e+60; 6/10 Portugal Day; 8/15; 10/5 Republic Day; 11/1; 12/1 Restoration of Independence; 12/8; 12/25

        RO Romania
        1/1; 1/2 New Year; 1/6; 1/7 Saint John the Baptist; 1/24 Unification Day; o-2; o+0; o+1; 5/1; 6/1 Children's Day; o+49; o+50
        8/15 Dormition of the Mother of God; 11/30 Saint Andrew's Day; 12/1 National Day; 12/25; 12/26

        SE Sweden
        1/1; 1/6; e-2; e+0; e+1; 5/1; e+39; e+49; 6/6 National Day; 6/20>6 Midsummer Day; 10/31>6 All Saints' Day; 12/25; 12/26

        SI Slovenia
        1/1; 1/2 New Year; 2/8 Prešeren Day; e+0; e+1; 4/27 Day of Uprising Against Occupation; 5/1; 5/2 Labour Day; e+49
        6/25 Statehood Day; 8/15; 10/31 Reformation Day; 11/1 Day of Remembrance; 12/25; 12/26 Independence and Unity Day

        SK Slovakia
        1/1 Establishment of the Slovak Republic; 1/6; e-2; e+1; 5/1; 5/8@-2025,5/8@2027- Victory over Fascism Day
        7/5 Saints Cyril and Methodius; 8/29 National Uprising Day; 9/15@-2025,9/15@2027- Our Lady of Sorrows; 11/1
        11/17@-2024 Day of Freedom and Democracy; 12/24; 12/25; 12/26

        US the United States
        1/1~; 1/3#1 Martin Luther King Jr. Day; 2/3#1 Washington's Birthday; 5/-1#1 Memorial Day; 6/19~ Juneteenth; 7/4~ Independence Day
        9/1#1 Labor Day; 10/2#1 Columbus Day; 11/11~ Veterans Day; 11/4#4 Thanksgiving; 12/25~
    """
}
