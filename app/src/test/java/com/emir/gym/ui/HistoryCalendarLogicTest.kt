package com.emir.gym.ui

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import com.emir.gym.data.WorkoutEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class HistoryCalendarLogicTest {
    private fun ed(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun e(id: Long, day: Long, kg: Double = 50.0) = WorkoutEntry(id, day, "Bench press", 3, 10, kg)
    private fun a(id: Long, day: Long) = ActivityLog(id, day, ActivityType.YUZME, 30)
    private val today = LocalDate.of(2026, 12, 10)

    @Test fun weekStartsOnMondayWithBlankLeadCells() {
        // 1 Aralik 2026 Sali -> bir bos hucre.
        val weeks = HistoryCalendarLogic.buildMonth(YearMonth.of(2026, 12), today, emptyMap())
        assertTrue(weeks.all { it.size == 7 })
        assertNull(weeks[0][0])
        assertEquals(1, weeks[0][1]!!.day)
        // 1 Haziran 2026 Pazartesi -> bos hucre yok.
        val june = HistoryCalendarLogic.buildMonth(YearMonth.of(2026, 6), today, emptyMap())
        assertEquals(1, june[0][0]!!.day)
        // 1 Kasim 2026 Pazar -> 6 bos hucre.
        val nov = HistoryCalendarLogic.buildMonth(YearMonth.of(2026, 11), today, emptyMap())
        assertEquals(6, nov[0].count { it == null })
        assertEquals(1, nov[0][6]!!.day)
    }

    @Test fun monthLengthsAndLeapYear() {
        fun days(y: Int, m: Int) = HistoryCalendarLogic.buildMonth(YearMonth.of(y, m), today, emptyMap()).flatten().count { it != null }
        assertEquals(31, days(2026, 12))
        assertEquals(30, days(2026, 11))
        assertEquals(28, days(2027, 2))
        assertEquals(29, days(2028, 2))
    }

    @Test fun trailingCellsPadToFullWeek() {
        val weeks = HistoryCalendarLogic.buildMonth(YearMonth.of(2026, 12), today, emptyMap())
        // 31 Aralik Persembe -> son haftada 3 bos hucre.
        assertEquals(3, weeks.last().count { it == null })
        assertNull(weeks.last()[6])
    }

    @Test fun marksWorkoutActivityOnlyAndEmpty() {
        val infos = HistoryCalendarLogic.dayInfos(
            listOf(e(1, ed(2026, 12, 2)), e(2, ed(2026, 12, 3)), e(3, ed(2026, 12, 3)), e(4, ed(2026, 12, 3)), e(5, ed(2026, 12, 3)), e(6, ed(2026, 12, 3))),
            listOf(a(1, ed(2026, 12, 4)), a(2, ed(2026, 12, 2))),
        )
        assertEquals(DayMark.WORKOUT_LIGHT, HistoryCalendarLogic.markOf(infos[ed(2026, 12, 2)]))
        assertEquals(DayMark.WORKOUT_HEAVY, HistoryCalendarLogic.markOf(infos[ed(2026, 12, 3)]))
        assertEquals(DayMark.ACTIVITY_ONLY, HistoryCalendarLogic.markOf(infos[ed(2026, 12, 4)]))
        assertEquals(DayMark.NONE, HistoryCalendarLogic.markOf(infos[ed(2026, 12, 5)]))
        assertEquals(2, infos[ed(2026, 12, 2)]!!.total)
    }

    @Test fun futureDaysAreNotClickableTodayIs() {
        val weeks = HistoryCalendarLogic.buildMonth(YearMonth.of(2026, 12), today, emptyMap()).flatten().filterNotNull()
        assertTrue(weeks.first { it.day == 10 }.clickable)
        assertTrue(weeks.first { it.day == 10 }.isToday)
        assertTrue(weeks.first { it.day == 9 }.clickable)
        assertFalse(weeks.first { it.day == 11 }.clickable)
        assertFalse(weeks.first { it.day == 31 }.clickable)
        assertEquals(1, weeks.count { it.isToday })
    }

    @Test fun navigationBounds() {
        val infos = HistoryCalendarLogic.dayInfos(listOf(e(1, ed(2026, 9, 15))), emptyList())
        val earliest = HistoryCalendarLogic.earliestMonth(infos, today)
        assertEquals(YearMonth.of(2026, 9), earliest)
        assertFalse(HistoryCalendarLogic.canGoNext(YearMonth.of(2026, 12), today))
        assertTrue(HistoryCalendarLogic.canGoNext(YearMonth.of(2026, 11), today))
        assertFalse(HistoryCalendarLogic.canGoPrev(YearMonth.of(2026, 9), earliest))
        assertTrue(HistoryCalendarLogic.canGoPrev(YearMonth.of(2026, 10), earliest))
        assertEquals(YearMonth.of(2026, 12), HistoryCalendarLogic.earliestMonth(emptyMap(), today))
        assertEquals(YearMonth.of(2026, 12), HistoryCalendarLogic.clampMonth(YearMonth.of(2027, 3), earliest, today))
        assertEquals(earliest, HistoryCalendarLogic.clampMonth(YearMonth.of(2026, 1), earliest, today))
        // Gelecege yazilmis kayit en eski ayi bu aydan ileri itmez.
        val future = HistoryCalendarLogic.dayInfos(listOf(e(1, ed(2027, 5, 1))), emptyList())
        assertEquals(YearMonth.of(2026, 12), HistoryCalendarLogic.earliestMonth(future, today))
    }

    @Test fun monthSummaryCountsWorkoutDaysAndTonnageOnly() {
        val infos = HistoryCalendarLogic.dayInfos(
            listOf(e(1, ed(2026, 12, 2), 100.0), e(2, ed(2026, 12, 2), 50.0), e(3, ed(2026, 12, 5), 10.0), e(4, ed(2026, 11, 30), 999.0)),
            listOf(a(1, ed(2026, 12, 7))),
        )
        val s = HistoryCalendarLogic.monthSummary(YearMonth.of(2026, 12), infos)
        assertEquals(2, s.workoutDays) // yalniz aktivite olan 7 Aralik sayilmaz
        assertEquals(3 * 10 * 100.0 + 3 * 10 * 50.0 + 3 * 10 * 10.0, s.tonnage, 0.001)
    }

    @Test fun localDateBoundaryIsInclusiveOfToday() {
        val t = today.toEpochDay()
        assertTrue(HistoryCalendarLogic.isClickable(t, t))
        assertTrue(HistoryCalendarLogic.isClickable(t - 1, t))
        assertFalse(HistoryCalendarLogic.isClickable(t + 1, t))
    }
}
