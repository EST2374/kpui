package dev.kpui.examples.apps.gallery

import dev.kpui.Entity
import dev.kpui.Subscription
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SampleDates

/** A row of the photo grid: a day's header, or up to a row's worth of that day's media. */
sealed class GridRow {
    /** A key for the list that stays the same while the media do. */
    abstract val key: Any

    data class Header(val day: Long, val label: String) : GridRow() {
        override val key: Any get() = "day$day"
    }

    /** [items] of one day, at most as many as the grid has columns; [first] is the first one's index. */
    data class Cells(val day: Long, val first: Int, val items: List<MediaItem>) : GridRow() {
        override val key: Any get() = "cells$day-$first"
    }
}

/**
 * The gallery of APPS-ROADMAP.md (track G). G1 shows the phone's photos and videos as a grid,
 * newest first, by day, and keeps up with new ones.
 */
class GalleryModel(
    asker: PlatformAsker,
    val source: MediaSource = SampleMedia(),
    val dates: Dates = SampleDates(),
) : Entity() {
    /** The photos and videos, all of them or those the user picked. */
    val access = AccessModel(source.need, asker)

    /** The media, newest first. */
    var media: List<MediaItem> by state(emptyList())
        private set

    /** Whether the first read has come back, to tell "none" from "not yet". */
    var loaded: Boolean by state(false)
        private set

    private var snapshot: MediaSnapshot? = null
    private var watching: Subscription? = null
    private var reading = false
    private var readAgain = false

    // The rows for the last column count asked for: building them walks every item, and the
    // view asks on every render.
    private var rowsFor: List<MediaItem>? = null
    private var rowsColumns = 0
    private var rowsToday = 0L
    private var rows: List<GridRow> = emptyList()

    init {
        observe(access) { if (it.allowed) start() }
    }

    /**
     * Looks at what is allowed: when the app starts and each time it comes to the front. The
     * media are read again then (only what changed): the user may have picked more photos.
     */
    fun resume() {
        access.check()
        if (access.allowed) read()
    }

    /** The grid's rows for [columns] columns: each day's header, then its media in rows. */
    fun rows(columns: Int): List<GridRow> {
        val today = dates.day(dates.now())
        if (rowsFor === media && rowsColumns == columns && rowsToday == today) return rows
        val built = ArrayList<GridRow>()
        var i = 0
        val all = media
        while (i < all.size) {
            val day = dates.day(all[i].taken)
            var end = i
            while (end < all.size && dates.day(all[end].taken) == day) end++
            built += GridRow.Header(day, dayLabel(day, today))
            var start = i
            while (start < end) {
                val stop = minOf(start + columns, end)
                built += GridRow.Cells(day, start, all.subList(start, stop))
                start = stop
            }
            i = end
        }
        rowsFor = all
        rowsColumns = columns
        rowsToday = today
        rows = built
        return built
    }

    /**
     * What a day's header says: "Today", "Yesterday", else the day, short as the phone's
     * gallery has it ("4 Dec", "1 Nov 2025").
     */
    fun dayLabel(day: Long, today: Long = dates.day(dates.now())): String = when (today - day) {
        0L -> "Today"
        1L -> "Yesterday"
        else -> dates.shortDate(day)
    }

    /** A video's length as its cell shows it: "0:07", "12:40", "1:02:03". */
    fun durationOf(millis: Long): String {
        val seconds = (millis + 500) / 1000
        val h = seconds / 3600
        val m = seconds / 60 % 60
        val s = seconds % 60
        val ss = if (s < 10) "0$s" else "$s"
        return if (h > 0) "$h:${if (m < 10) "0$m" else "$m"}:$ss" else "$m:$ss"
    }

    private fun start() {
        if (watching == null) watching = own(source.observe { read() })
        read()
    }

    // One read at a time; a change that comes during one reads again after it, from its result.
    private fun read() {
        if (reading) {
            readAgain = true
            return
        }
        reading = true
        launch {
            try {
                val found = source.media(snapshot)
                snapshot = found
                if (found.items != media) media = found.items
                loaded = true
            } finally {
                reading = false
            }
            if (readAgain) {
                readAgain = false
                read()
            }
        }
    }
}
