package com.emir.gym.ui

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import com.emir.gym.data.FormResult
import com.emir.gym.data.WorkoutEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HistoryAllLogicTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun e(id: Long, day: Long, name: String = "Bench press", sets: Int = 3, reps: Int = 8, kg: Double = 60.0) =
        WorkoutEntry(id, day, name, sets, reps, kg)

    // 2026-11-25 Carsamba, 11-26 Persembe, 11-28 Cumartesi, 11-29 Pazar, 10-31 Cumartesi
    private val wed = day(2026, 11, 25)
    private val thu = day(2026, 11, 26)
    private val sat = day(2026, 11, 28)
    private val sun = day(2026, 11, 29)
    private val oct = day(2026, 10, 31)

    @Test fun groupsEveryWeekdayNewestFirstWithMonths() {
        val months = HistoryAllLogic.group(
            listOf(e(1, thu), e(2, wed), e(3, sat), e(4, sun), e(5, oct)), emptyList(),
        )
        assertEquals(listOf(2026 to 11, 2026 to 10), months.map { it.year to it.month })
        assertEquals(listOf(sun, sat, thu, wed), months[0].days.map { it.epochDay })
        assertEquals(listOf(7, 6, 4, 3), months[0].days.map { it.weekday })
    }

    @Test fun tonnageAndCountPerDay() {
        val m = HistoryAllLogic.group(listOf(e(1, wed, kg = 60.0), e(2, wed, "Squat", 2, 5, 100.0)), emptyList())
        val d = m.single().days.single()
        assertEquals(3 * 8 * 60.0 + 2 * 5 * 100.0, d.tonnage, 0.0001)
        assertEquals(2, d.entries.size)
    }

    @Test fun activitiesJoinSameDayAndCreateOwnDay() {
        val act = listOf(
            ActivityLog(1, wed, ActivityType.YUZME, 30),
            ActivityLog(2, sun, ActivityType.SAUNA, 15),
        )
        val m = HistoryAllLogic.group(listOf(e(1, wed)), act).single().days
        assertEquals(listOf(sun, wed), m.map { it.epochDay })
        assertEquals(1, m[1].activities.size)
        assertTrue(m[0].entries.isEmpty())
    }

    @Test fun searchIsCaseAndTurkishFolded() {
        val list = listOf(e(1, wed, "Bench press"), e(2, thu, "Squat"))
        val m = HistoryAllLogic.group(list, listOf(ActivityLog(1, wed, ActivityType.YUZME, 20)), "BENCH")
        assertEquals(listOf(wed), m.single().days.map { it.epochDay })
        assertTrue(m.single().days.single().activities.isEmpty())
        assertTrue(HistoryAllLogic.matches("Incline press", "İNCLİNE"))
        assertTrue(HistoryAllLogic.group(list, emptyList(), "zzz").isEmpty())
    }

    @Test fun daySummaryCountsOnlyThatDay() {
        val s = HistoryAllLogic.daySummary(
            wed, listOf(e(1, wed), e(2, wed), e(3, thu)),
            listOf(ActivityLog(1, wed, ActivityType.BUHAR, 10), ActivityLog(2, thu, ActivityType.BUHAR, 10)),
        )
        assertEquals(DaySummary(2, 1), s)
    }

    @Test fun editRejectsFutureDateButAllowsToday() {
        val o = e(5, wed)
        val today = thu
        assertTrue(HistoryAllLogic.validateEdit(o, today + 1, today, "Bench press", "3", "8", "60", "") is FormResult.Error)
        val ok = HistoryAllLogic.validateEdit(o, today, today, "Bench press", "3", "8", "62,5", "x") as FormResult.Ok
        assertEquals(today, ok.entry.epochDay)
        assertEquals(5L, ok.entry.id)
        assertEquals(62.5, ok.entry.weightKg, 0.0)
    }

    @Test fun editKeepsEntryFormLimits() {
        val o = e(5, wed)
        assertTrue(HistoryAllLogic.validateEdit(o, wed, thu, "Bench press", "0", "8", "60", "") is FormResult.Error)
        assertTrue(HistoryAllLogic.validateEdit(o, wed, thu, " ", "3", "8", "60", "") is FormResult.Error)
        assertTrue(HistoryAllLogic.validateEdit(o, wed, thu, "Bench press", "3", "8", "1001", "") is FormResult.Error)
    }

    @Test fun dayDeleteProceedsOnlyWhenIdsAndCountsMatch() {
        val exp = DaySummary(2, 1)
        assertEquals(DayDeleteDecision.Proceed, HistoryAllLogic.decideDayDelete(exp, setOf(1, 2), setOf(1, 2), 1))
        // arada yeni kayit eklendi: bayat id kumesi + sayi farki -> silinmez
        assertEquals(DayDeleteDecision.Mismatch(DaySummary(3, 1)), HistoryAllLogic.decideDayDelete(exp, setOf(1, 2), setOf(1, 2, 3), 1))
        // sayi ayni ama id farkli (biri silinip biri eklendi) -> silinmez
        assertEquals(DayDeleteDecision.Mismatch(DaySummary(2, 1)), HistoryAllLogic.decideDayDelete(exp, setOf(1, 2), setOf(1, 3), 1))
        // aktivite sayisi degisti -> silinmez
        assertEquals(DayDeleteDecision.Mismatch(DaySummary(2, 2)), HistoryAllLogic.decideDayDelete(exp, setOf(1, 2), setOf(1, 2), 2))
    }

    @Test fun deleteDayHiddenWhileSearching() {
        assertTrue(HistoryAllLogic.canDeleteDay(""))
        assertTrue(HistoryAllLogic.canDeleteDay("  "))
        assertTrue(!HistoryAllLogic.canDeleteDay("bench"))
    }

    @Test fun entryLabelFormat() {
        assertEquals("Bench press 3×8 @ 60", HistoryAllLogic.entryLabel(e(1, wed)))
        assertEquals("Bench press 3×8", HistoryAllLogic.entryLabel(e(1, wed, kg = 0.0)))
    }
}
