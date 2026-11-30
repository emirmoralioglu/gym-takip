package com.emir.gym.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeklyReportTest {
    private val ws = LocalDate.of(2026, 11, 23) // Pazartesi
    private val s = ws.toEpochDay()
    private val today = LocalDate.of(2026, 12, 1)
    private val goals = NutritionGoals(bodyWeightKg = 80.0) // protein 128..160

    private fun e(day: Long, name: String = "Bench", sets: Int = 3, reps: Int = 10, kg: Double = 100.0, id: Long = 0) =
        WorkoutEntry(id = id, epochDay = day, exercise = name, sets = sets, reps = reps, weightKg = kg)

    private fun report(
        entries: List<WorkoutEntry> = emptyList(),
        days: List<PlanDay> = emptyList(),
        acts: List<ActivityLog> = emptyList(),
        meals: List<Meal> = emptyList(),
        water: List<WaterLog> = emptyList(),
        weights: List<BodyWeight> = emptyList(),
        creatine: Boolean = false,
    ) = WeeklyReportLogic.compute(ws, today, entries, days, acts, meals, water, weights, goals, creatine)

    private fun meal(day: Long, p: Double, kcal: Int = 0) = Meal(epochDay = day, mealType = MealType.OGLE, proteinG = p, calories = kcal)

    @Test fun emptyWeekHasNoDataNoTipsNoMadeUpValues() {
        val r = report()
        assertFalse(r.hasData)
        assertTrue(r.tips.isEmpty())
        assertNull(r.proteinAvgG); assertNull(r.waterAvgMl); assertNull(r.caloriesAvg); assertNull(r.weightChangeKg)
        assertEquals(0, r.totalSets)
    }

    @Test fun weekBoundariesMondayToSundayInclusive() {
        val r = report(entries = listOf(
            e(s - 1, sets = 1, reps = 1, kg = 10.0),      // onceki Pazar: haftaya girmez
            e(s, sets = 1, reps = 1, kg = 10.0),          // Pazartesi
            e(s + 6, sets = 1, reps = 1, kg = 10.0),      // Pazar
            e(s + 7, sets = 1, reps = 1, kg = 10.0),      // sonraki Pazartesi
        ))
        assertEquals(2, r.totalSets)
        assertEquals(20.0, r.tonnageKg, 1e-9)
        assertEquals(10.0, r.prevTonnageKg, 1e-9)
        assertEquals(100, r.tonnageDeltaPct)
    }

    @Test fun mealWaterWeightActivityBoundaries() {
        val r = report(
            meals = listOf(meal(s - 1, 500.0), meal(s, 100.0), meal(s + 6, 120.0), meal(s + 7, 900.0)),
            water = listOf(WaterLog(1, s - 1, 9000), WaterLog(2, s + 6, 2000), WaterLog(3, s + 7, 9000)),
            weights = listOf(BodyWeight(s - 1, 99.0), BodyWeight(s, 80.0), BodyWeight(s + 6, 79.0), BodyWeight(s + 7, 50.0)),
            acts = listOf(ActivityLog(1, s + 6, ActivityType.SAUNA, 10), ActivityLog(2, s + 7, ActivityType.SAUNA, 50)),
        )
        assertEquals(110.0, r.proteinAvgG!!, 1e-9)
        assertEquals(2, r.proteinDays)
        assertEquals(2000, r.waterAvgMl)
        assertEquals(1, r.waterDays)
        assertEquals(-1.0, r.weightChangeKg!!, 1e-9)
        assertEquals(10, r.saunaMinutes)
    }

    @Test fun proteinAveragesOnlyDaysWithMeals() {
        val r = report(meals = listOf(meal(s, 100.0, 2000), meal(s, 20.0, 400), meal(s + 2, 140.0, 2600)))
        assertEquals(130.0, r.proteinAvgG!!, 1e-9) // (120 + 140) / 2, 7'ye bolunmez
        assertEquals(2, r.proteinDays)
        assertEquals(RangeStatus.IN, r.proteinStatus)
        assertEquals(2500, r.caloriesAvg)
    }

    @Test fun waterAveragesOnlyLoggedDaysAgainstThatDaysGoal() {
        val acts = listOf(ActivityLog(1, s + 1, ActivityType.SAUNA, 20))
        val r = report(
            acts = acts, creatine = true,
            water = listOf(WaterLog(1, s, 2000), WaterLog(2, s, 500), WaterLog(3, s + 1, 3000)),
        )
        assertEquals(2750, r.waterAvgMl) // (2500 + 3000) / 2
        assertEquals(2, r.waterDays)
        assertEquals(3250, r.waterGoalAvgMl) // (3000 + 3500) / 2
    }

    @Test fun weightChangeFirstToLast() {
        val r = report(weights = listOf(BodyWeight(s + 1, 81.0), BodyWeight(s + 5, 80.2), BodyWeight(s - 3, 90.0)))
        assertEquals(-0.8, r.weightChangeKg!!, 1e-9)
        assertEquals(81.0, r.weightFirstKg!!, 1e-9)
        val one = report(weights = listOf(BodyWeight(s + 1, 81.0)))
        assertNull(one.weightChangeKg)
        assertEquals(81.0, one.weightLastKg!!, 1e-9)
    }

    @Test fun swimSaunaSteam() {
        val r = report(acts = listOf(
            ActivityLog(1, s, ActivityType.YUZME, 30, 1000), ActivityLog(2, s + 3, ActivityType.YUZME, 20, 600),
            ActivityLog(3, s + 1, ActivityType.SAUNA, 15), ActivityLog(4, s + 2, ActivityType.BUHAR, 10),
            ActivityLog(5, s + 9, ActivityType.SAUNA, 99),
        ))
        assertEquals(50, r.swimMinutes); assertEquals(1600, r.swimDistanceM)
        assertEquals(15, r.saunaMinutes); assertEquals(10, r.steamMinutes)
    }

    @Test fun missedAndPlannedDays() {
        val days = listOf(PlanDay(1, "A", PlanDayType.AGIRLIK), PlanDay(3, "B", PlanDayType.AGIRLIK), PlanDay(5, "Yuzme", PlanDayType.YUZME))
        val r = report(entries = listOf(e(s + 2)), days = days) // yalniz Carsamba yapildi
        assertEquals(3, r.plannedDays)
        assertEquals(1, r.doneDays)
        assertEquals(listOf(ws, ws.plusDays(4)), r.missedDays)
    }

    @Test fun recordsBrokenInWeekOnly() {
        val entries = listOf(
            e(s - 10, "Bench", kg = 60.0, id = 1),
            e(s + 1, "Bench", kg = 70.0, id = 2),   // rekor
            e(s + 2, "Squat", kg = 100.0, id = 3),  // ilk kayit: rekor sayilmaz
            e(s - 5, "Row", kg = 50.0, id = 4),
            e(s - 4, "Row", kg = 55.0, id = 5),     // onceki haftada kirildi: sayilmaz
        )
        assertEquals(listOf("Bench"), WeeklyReportLogic.recordsBrokenIn(entries, s, s + 6))
    }

    // ---- Oneriler ----

    @Test fun tipsRulesAndLimit() {
        // Protein alt sinirin altinda + kacirilan gun + tonaj dususu + su gerisi: 4 kural, en cok 3 oneri (su atilir).
        val days = listOf(PlanDay(1, "A", PlanDayType.AGIRLIK), PlanDay(3, "B", PlanDayType.AGIRLIK))
        val r = report(
            entries = listOf(e(s - 7, sets = 10, reps = 10, kg = 10.0), e(s + 2, sets = 1, reps = 10, kg = 10.0)),
            days = days,
            meals = listOf(meal(s, 100.0)),
            water = listOf(WaterLog(1, s, 1000)),
        )
        assertEquals(3, r.tips.size)
        assertTrue(r.tips[0].startsWith("Protein"))
        assertTrue(r.tips[1].contains("kaçırıldı"))
        assertTrue(r.tips[2].contains("düştü"))
    }

    @Test fun waterTipWhenNothingElseFires() {
        val r = report(entries = listOf(e(s, sets = 1, reps = 1, kg = 10.0)), water = listOf(WaterLog(1, s, 1000)))
        assertEquals(1, r.tips.size)
        assertTrue(r.tips[0].startsWith("Su"))
    }

    @Test fun tonnageTipThresholds() {
        fun delta(prev: Double, cur: Double) = report(entries = listOf(e(s - 7, sets = 1, reps = 1, kg = prev), e(s, sets = 1, reps = 1, kg = cur))).tips
        assertTrue(delta(100.0, 85.0).any { it.contains("düştü") })  // -15 -> sinirda tetikler
        assertTrue(delta(100.0, 86.0).none { it.contains("düştü") }) // -14
        assertTrue(delta(100.0, 115.0).any { it.contains("arttı") })
        assertTrue(delta(100.0, 114.0).none { it.contains("arttı") })
    }

    @Test fun noProteinTipWhenWeightUnknown() {
        val r = WeeklyReportLogic.compute(ws, today, emptyList(), emptyList(), emptyList(), listOf(meal(s, 10.0)), emptyList(), emptyList(), NutritionGoals(), false)
        assertNull(r.proteinStatus)
        assertTrue(r.tips.none { it.startsWith("Protein") })
    }

    @Test fun summaryTextHasNumbersOnly() {
        val r = report(entries = listOf(e(s, sets = 3, reps = 10, kg = 100.0)))
        val t = WeeklyReportLogic.summaryText(r)
        assertTrue(t.contains("Toplam set: 3"))
        assertTrue(t.contains("tonaj: 3000 kg"))
        assertTrue(t.contains("Protein ort.: veri yok"))
    }
}
