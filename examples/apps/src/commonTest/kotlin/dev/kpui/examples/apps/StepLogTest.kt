package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.steps.StepLog
import dev.kpui.examples.apps.steps.StepReading
import dev.kpui.examples.platform.zoneNamed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W13 of APPS-ROADMAP.md: days and hours made from what the phone's step sensor says. */
class StepLogTest {
    private val vienna = zoneNamed("Europe/Vienna")
    private val settings = SettingsStore.inMemory()
    private val log = StepLog(settings)

    private fun day(year: Int, month: Int, day: Int) = CalendarDate(year, month, day).epochDay

    /** The moment the clock in Vienna shows [hour]:[minute] on [day], away from a change of the time. */
    private fun at(day: Long, hour: Int, minute: Int = 0): Long {
        val local = (day * 1440L + hour * 60 + minute) * 60_000L
        return local - vienna.getOffset(local)
    }

    private fun read(count: Long, at: Long, boot: Int = 1, bootedAt: Long = 0L) = log.add(StepReading(count, at, boot, bootedAt), vienna)

    private val wednesday = day(2026, 12, 23)

    @Test
    fun theFirstReadingIsWhereCountingBegins() {
        read(48_211, at(wednesday, 14, 32))
        assertEquals(0, log.total(wednesday), "the phone counted those before the app was there")
        read(48_311, at(wednesday, 14, 40))
        read(48_350, at(wednesday, 15, 5))
        assertEquals(139, log.total(wednesday))
        assertEquals(at(wednesday, 14, 32), log.since)
        assertEquals(wednesday, log.firstDay)
    }

    @Test
    fun stepsGoToTheHourTheyWereTakenIn() {
        read(0, at(wednesday, 7, 0))
        read(300, at(wednesday, 7, 10))
        read(1300, at(wednesday, 9, 30))
        val hours = assertNotNull(log[wednesday]?.hours)
        // 1000 steps from 7:10 to 9:30: 50 minutes, an hour and half an hour of 140.
        assertEquals(300 + 357, hours[7])
        assertEquals(428, hours[8])
        assertEquals(215, hours[9])
        assertEquals(1300, log.total(wednesday), "none is lost in rounding")
    }

    @Test
    fun aGapOverMidnightIsSharedByBothDays() {
        read(1000, at(wednesday, 22, 0))
        read(1400, at(wednesday + 1, 2, 0))
        assertEquals(200, log.total(wednesday))
        assertEquals(200, log.total(wednesday + 1))
    }

    @Test
    fun aRestartOfThePhoneBeginsAtZeroAndLosesNothing() {
        read(9000, at(wednesday, 8, 0))
        read(9500, at(wednesday, 9, 0))
        // Off from 9:00, on again at 11:00; the counter is at 250 since then.
        read(250, at(wednesday, 12, 0), boot = 2, bootedAt = at(wednesday, 11, 0))
        assertEquals(750, log.total(wednesday))
        val hours = log[wednesday]!!.hours!!
        assertEquals(0, hours[9] + hours[10], "the phone was off")
        assertEquals(250, hours[11])
    }

    @Test
    fun aRestartedCounterThatIsAlreadyHigherIsStillANewOne() {
        read(100, at(wednesday, 8, 0))
        read(3000, at(wednesday, 12, 0), boot = 2, bootedAt = at(wednesday, 8, 30))
        assertEquals(3000, log.total(wednesday), "not 2900")
    }

    @Test
    fun anOldReadingIsNotCountedAgain() {
        read(500, at(wednesday, 8, 0))
        read(700, at(wednesday, 9, 0))
        // The sensor's first answer to a new listener is its last step, which was counted.
        assertFalse(read(700, at(wednesday, 9, 0)))
        assertFalse(read(650, at(wednesday, 8, 50)))
        read(710, at(wednesday, 9, 1))
        assertEquals(210, log.total(wednesday))
    }

    @Test
    fun aCounterThatBeganAnewByItselfIsBelievedOnlyAsFarAsAnyoneWalks() {
        read(20_000, at(wednesday, 8, 0))
        read(120, at(wednesday, 8, 5))
        assertEquals(120, log.total(wednesday))
        read(100, at(wednesday, 8, 5, ) + 1000)
        assertEquals(120, log.total(wednesday), "not a hundred steps in a second")
        read(130, at(wednesday, 8, 6))
        assertEquals(150, log.total(wednesday), "and goes on from there")
    }

    @Test
    fun aClockThatIsPutBackKeepsTheSteps() {
        read(100, at(wednesday, 12, 0))
        read(400, at(wednesday, 11, 0))
        assertEquals(300, log.total(wednesday))
        assertEquals(300, log[wednesday]!!.hours!![11])
    }

    @Test
    fun theDayOfTheChangeToWinterTimeHasTwentyFiveHours() {
        val sunday = day(2026, 10, 25)
        val start = at(sunday, 0)
        read(0, start)
        // 100 steps in each of its 25 hours.
        for (hour in 1..25) read(100L * hour, start + hour * 3_600_000L)
        assertEquals(2500, log.total(sunday))
        assertEquals(200, log[sunday]!!.hours!![2], "the hour from two to three comes twice")
        assertEquals(0, log.total(sunday + 1))
    }

    @Test
    fun whatIsSavedComesBackAndTheNextReadingGoesOn() {
        read(100, at(wednesday, 8, 0))
        read(900, at(wednesday, 8, 30))
        log.save()
        // Walked and read, but the process ended before it was written.
        read(1000, at(wednesday, 8, 40))
        val again = StepLog(settings)
        assertEquals(800, again.total(wednesday))
        assertEquals(at(wednesday, 8, 0), again.since)
        again.add(StepReading(1100, at(wednesday, 9, 0), 1), vienna)
        assertEquals(1000, again.total(wednesday), "the lost hundred came with it, and once")
    }

    @Test
    fun oldDaysKeepTheirTotalAndLoseTheirHours() {
        val first = day(2026, 12, 1)
        var count = 0L
        for (i in 0 until 100) {
            read(count, at(first + i, 0))
            count += 1000 + i
            read(count, at(first + i, 12))
        }
        log.save()
        for (reopened in listOf(log, StepLog(settings))) {
            for (i in 0 until 100) assertEquals(1000 + i, reopened.total(first + i))
            assertNull(reopened[first]!!.hours)
            assertNotNull(reopened[first + 99]!!.hours)
            assertEquals(first, reopened.firstDay)
            assertEquals(count, reopened.days.sumOf { reopened.total(it).toLong() })
        }
        assertEquals(setOf("recent", "year.2026", "year.2027"), settings.keys)
    }

    @Test
    fun whatANewerVersionWroteIsKept() {
        val newer = "kpui-steps 9\nsomething else"
        settings["recent"] = newer
        val log = StepLog(settings)
        log.add(StepReading(5, at(wednesday, 8), 1), vienna)
        log.save()
        assertEquals(newer, settings["recent.unread"])
        assertTrue(settings["recent"]!!.startsWith("kpui-steps 1\n"))
    }

    private fun find(steps: Int, from: Long, to: Long) = log.find(steps, from, to, vienna)

    @Test
    fun theOneThatSawMoreOfAWalkCounts() {
        val nine = at(wednesday, 9)
        read(1000, at(wednesday, 8))
        log.watch()
        assertTrue(read(1010, nine))
        assertTrue(find(30, nine, nine + 20_000))
        assertEquals(30, log.total(wednesday))
        // The counter was silent and tells of the same steps later.
        assertFalse(read(1020, nine + 60_000))
        assertTrue(read(1040, nine + 80_000))
        assertEquals(40, log.total(wednesday), "the counter is ahead")
        assertTrue(find(5, nine + 80_000, nine + 85_000))
        assertEquals(40, log.total(wednesday))
        assertTrue(find(15, nine + 85_000, nine + 95_000))
        assertEquals(50, log.total(wednesday))
        assertEquals(40L to 50L, log.counted to log.found, "who saw how many")
        // The next walk begins with nothing.
        log.watch()
        assertEquals(0L to 0L, log.counted to log.found)
        assertTrue(read(1050, at(wednesday, 10)))
        assertEquals(60, log.total(wednesday))
    }

    @Test
    fun foundStepsWaitForThePhonesCounter() {
        val nine = at(wednesday, 9)
        read(1000, at(wednesday, 8))
        log.watch()
        assertFalse(find(20, nine, nine + 12_000))
        assertFalse(find(30, nine + 12_000, nine + 30_000))
        assertEquals(0, log.total(wednesday))
        assertTrue(read(1008, nine + 40_000))
        assertEquals(50, log.total(wednesday), "a walk from its beginning")
        // Its silence of a minute on a walk does no harm.
        assertTrue(find(100, nine + 40_000, nine + 100_000))
        assertEquals(150, log.total(wednesday))
    }

    @Test
    fun aCarBringsNoSteps() {
        val nine = at(wednesday, 9)
        read(1000, at(wednesday, 8))
        log.watch()
        read(1100, nine)
        // Four minutes after the walk to the car, and as long as the drive takes.
        for (minute in 4L..34L) assertFalse(find(12, nine + minute * 60_000, nine + minute * 60_000 + 7_000))
        assertEquals(100, log.total(wednesday))
        log.watch()
        assertTrue(read(1106, nine + 50 * 60_000L))
        assertEquals(106, log.total(wednesday), "the drive is not counted with the walk after it")
        assertFalse(find(12, nine + 60 * 60_000L, nine + 60 * 60_000L + 7_000))
        assertEquals(31 * 12, log.refused)
    }

    @Test
    fun aCounterThatKeepsItsStepsBackBearsThemOutLater() {
        val nine = at(wednesday, 9)
        read(1000, at(wednesday, 8))
        log.watch()
        for (ten in 0L..23L) assertFalse(find(18, nine + ten * 10_000, nine + ten * 10_000 + 10_000))
        // Five minutes later it hands over what it counted, with the times of the steps.
        for (ten in 1L..24L) read(1000 + ten * 10, nine + ten * 10_000)
        assertEquals(24 * 18, log.total(wednesday))
    }

    @Test
    fun deletingLeavesNothing() {
        read(0, at(wednesday - 70, 8))
        read(500, at(wednesday, 8))
        log.save()
        log.clear()
        assertEquals(emptySet(), settings.keys)
        assertEquals(emptySet(), log.days)
        assertNull(log.firstDay)
    }
}
