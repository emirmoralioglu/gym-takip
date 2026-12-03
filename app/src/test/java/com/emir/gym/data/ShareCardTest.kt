package com.emir.gym.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareCardTest {
    private val ws = LocalDate.of(2026, 11, 30)

    private fun report(hasData: Boolean = true, records: List<String> = listOf("Bench", "Squat")) = WeeklyReport(
        weekStart = ws, hasData = hasData, plannedDays = 4, doneDays = 3, missedDays = emptyList(),
        totalSets = 42, tonnageKg = 12345.6, prevTonnageKg = 0.0, tonnageDeltaPct = null, recordExercises = records,
        proteinAvgG = 140.4, proteinDays = 5, proteinRange = null, proteinStatus = null, caloriesAvg = 2300, calorieDays = 5,
        waterAvgMl = 2500, waterDays = 6, waterGoalAvgMl = 3000,
        weightFirstKg = 80.0, weightLastKg = 79.2, weightChangeKg = -0.8,
        swimMinutes = 0, swimDistanceM = 0, saunaMinutes = 0, steamMinutes = 0, tips = emptyList(),
    )

    @Test fun buildsFromReport() {
        val m = ShareCardLogic.build(report(), includeBody = false)
        assertEquals(ws.plusDays(6), m.weekEnd)
        assertEquals(3, m.doneDays); assertEquals(4, m.plannedDays)
        assertEquals(42, m.totalSets); assertEquals(12346, m.tonnageKg)
        assertEquals(2, m.recordCount)
        assertEquals(140, m.proteinAvgG); assertEquals(2300, m.caloriesAvg); assertEquals(2500, m.waterAvgMl)
    }

    @Test fun weightHiddenByDefault() {
        val m = ShareCardLogic.build(report(), includeBody = false)
        assertNull(m.weightFirstKg); assertNull(m.weightLastKg); assertNull(m.weightChangeKg)
        assertFalse(m.showsBody)
    }

    @Test fun weightShownWhenEnabled() {
        val m = ShareCardLogic.build(report(), includeBody = true)
        assertEquals(80.0, m.weightFirstKg!!, 0.0); assertEquals(79.2, m.weightLastKg!!, 0.0)
        assertEquals(-0.8, m.weightChangeKg!!, 0.0)
        assertTrue(m.showsBody)
    }

    @Test fun weightEnabledButNoWeightData() {
        val r = report().copy(weightFirstKg = null, weightLastKg = null, weightChangeKg = null)
        assertFalse(ShareCardLogic.build(r, true).showsBody)
    }

    @Test fun emptyWeek() {
        val r = report(hasData = false, records = emptyList()).copy(
            totalSets = 0, tonnageKg = 0.0, doneDays = 0, proteinAvgG = null, caloriesAvg = null, waterAvgMl = null,
            weightFirstKg = null, weightLastKg = null, weightChangeKg = null,
        )
        val m = ShareCardLogic.build(r, true)
        assertFalse(m.hasData); assertEquals(0, m.recordCount); assertEquals(0, m.tonnageKg)
        assertNull(m.proteinAvgG); assertNull(m.waterAvgMl); assertNull(m.caloriesAvg)
    }

    @Test fun recordCountZero() {
        assertEquals(0, ShareCardLogic.build(report(records = emptyList()), false).recordCount)
    }

    @Test fun fileNameAndStaleFiles() {
        assertEquals("spor-gunlugu-2026-11-30.png", ShareCardLogic.fileName(ws))
        val existing = listOf("spor-gunlugu-2026-11-23.png", "spor-gunlugu-2026-11-30.png", "photo.jpg", "notes.png", "spor-gunlugu-x.txt")
        assertEquals(listOf("spor-gunlugu-2026-11-23.png", "spor-gunlugu-2026-11-30.png"), ShareCardLogic.staleFiles(existing))
        assertTrue(ShareCardLogic.staleFiles(emptyList()).isEmpty())
        assertTrue(ShareCardLogic.isShareCardFile(ShareCardLogic.fileName(ws)))
    }
}
