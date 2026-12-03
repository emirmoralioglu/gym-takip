package com.emir.gym.reminder

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.Meal
import com.emir.gym.data.MealType
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.ReminderKind
import com.emir.gym.data.ReminderPlan
import com.emir.gym.data.ReminderRules
import com.emir.gym.data.ReminderSettings
import com.emir.gym.data.TokenStore
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MorningBriefLogicTest {
    private val thu = LocalDate.of(2026, 12, 3)   // Persembe
    private val days = listOf(
        PlanDay(1, "Upper A", PlanDayType.AGIRLIK),
        PlanDay(3, "Lower", PlanDayType.AGIRLIK),
        PlanDay(4, "Upper B", PlanDayType.AGIRLIK),
        PlanDay(5, "Yüzme", PlanDayType.YUZME, "~45 dk"),
    )
    private val ex = listOf(
        PlanExercise(1, 4, 0, "Bench press", "GOGUS", sets = 3, restSeconds = 90),
        PlanExercise(2, 4, 1, "Barbell row", "SIRT", sets = 3, restSeconds = 90),
    )
    private val goals = NutritionGoals(bodyWeightKg = 80.0) // protein 128-160 g, su 2500
    private fun d(date: LocalDate) = date.toEpochDay()
    private fun entry(date: LocalDate) = WorkoutEntry(epochDay = d(date), exercise = "Bench press", sets = 3, reps = 8, weightKg = 50.0)
    private fun meal(date: LocalDate, protein: Double) = Meal(epochDay = d(date), mealType = MealType.OGLE, proteinG = protein, calories = 600)

    private fun input(
        today: LocalDate = thu,
        entries: List<WorkoutEntry> = listOf(entry(LocalDate.of(2026, 11, 30)), entry(LocalDate.of(2026, 12, 2))),
        meals: List<Meal> = listOf(meal(thu.minusDays(1), 140.0)),
        water: List<WaterLog> = listOf(WaterLog(epochDay = d(thu.minusDays(1)), ml = 2500)),
        goals: NutritionGoals = this.goals,
        creatine: Boolean = false,
        activities: List<ActivityLog> = emptyList(),
        weights: List<BodyWeight> = emptyList(),
    ) = BriefInput(today, days, ex, entries, activities, meals, water, weights, goals, creatine)

    private fun lines(i: BriefInput) = MorningBriefLogic.compose(i).lines

    @Test fun weightDayTitleAndPlanLine() {
        val c = MorningBriefLogic.compose(input())
        assertEquals("Günaydın · Bugün Upper B", c.title)
        assertEquals("Perşembe · Upper B · 2 hareket · ~15 dk", c.lines[0])
        assertEquals("Günaydın · bugünün özeti hazır", c.publicTitle)
    }

    @Test fun swimAndRestDays() {
        val fri = LocalDate.of(2026, 12, 4)
        assertEquals("Yüzme günü · ~45 dk", lines(input(today = fri))[0])
        val sat = LocalDate.of(2026, 12, 5)
        assertEquals("Dinlenme günü", lines(input(today = sat))[0])
        assertEquals("Günaydın · Bugün dinlenme günü", MorningBriefLogic.compose(input(today = sat)).title)
    }

    @Test fun weekProgress() {
        // Pzt + Car kaydi var; Per planli -> 2/3; yuzme 0/1.
        assertTrue(lines(input()).contains("Bu hafta: 2/3 antrenman, 0/1 yüzme"))
    }

    @Test fun todayTargets() {
        val l = lines(input())
        assertTrue(l.toString(), l.contains("Su hedefi ~2500 ml (sauna/yüzmeyle artar)"))
        assertTrue(l.contains("Protein hedefi 128–160 g"))
        assertTrue(lines(input(creatine = true)).contains("Su hedefi ~3000 ml (sauna/yüzmeyle artar)"))
        assertTrue(lines(input(goals = NutritionGoals())).contains("Protein hedefi için kilo ekle"))
        // Kilo ayarda yok ama tartida var -> aralik hesaplanir.
        assertTrue(lines(input(goals = NutritionGoals(), weights = listOf(BodyWeight(d(thu), 80.0)))).contains("Protein hedefi 128–160 g"))
    }

    @Test fun yesterdayAllGoodHasNoDeficits() {
        val l = lines(input())
        assertTrue(l.toString(), l.contains("Dünden eksik görünmüyor"))
        assertFalse(l.any { it.startsWith("Dün ") })
    }

    @Test fun yesterdayProteinThreshold() {
        val y = thu.minusDays(1)
        assertTrue(lines(input(meals = listOf(meal(y, 100.0)))).contains("Dün protein 100 g (hedef ≥ 128)"))
        // Tam alt sinir: eksik sayilmaz.
        assertFalse(lines(input(meals = listOf(meal(y, 128.0)))).any { it.startsWith("Dün protein") })
        assertTrue(lines(input(meals = listOf(meal(y, 127.0)))).any { it.startsWith("Dün protein 127 g") })
    }

    @Test fun yesterdayWaterThreshold() {
        val y = d(thu.minusDays(1))
        // Hedef 2500: %70 = 1750; 1749 altinda, 1750 degil.
        assertTrue(lines(input(water = listOf(WaterLog(epochDay = y, ml = 1749)))).contains("Dün su 1749/2500 ml (hedefin %70'inin altında)"))
        assertFalse(lines(input(water = listOf(WaterLog(epochDay = y, ml = 1750)))).any { it.startsWith("Dün su") })
    }

    @Test fun yesterdayMissedWorkout() {
        // Car planli ama kayit yok.
        val l = lines(input(entries = listOf(entry(LocalDate.of(2026, 11, 30)))))
        assertTrue(l.contains("Dün planlı antrenman kaydı yok"))
        // Dun dinlenme gunuydu (Pazar): uyari yok.
        val mon = LocalDate.of(2026, 12, 7)
        assertFalse(lines(input(today = mon, entries = emptyList())).contains("Dün planlı antrenman kaydı yok"))
    }

    @Test fun noDataYesterdayIsNotInvented() {
        val l = lines(input(meals = emptyList(), water = emptyList()))
        assertTrue(l.contains("Dün öğün kaydı yok"))
        assertFalse(l.any { it.startsWith("Dün protein") || it.startsWith("Dün su") })
        assertFalse(l.contains("Dünden eksik görünmüyor"))
    }

    // ---- zamanlama ----

    private fun at(h: Int, m: Int, day: Int = 3) = LocalDateTime.of(2026, 12, day, h, m)

    @Test fun schedulingUsesNextDaily() {
        val off = ReminderSettings()
        assertFalse(off.briefEnabled)
        assertEquals(8 * 60 + 30, off.briefMin)
        assertNull(ReminderPlan.next(ReminderKind.MORNING_BRIEF, off, at(7, 0)))
        val on = off.copy(briefEnabled = true)
        assertEquals(at(8, 30), ReminderPlan.next(ReminderKind.MORNING_BRIEF, on, at(7, 0)))
        assertEquals(at(8, 30, day = 4), ReminderPlan.next(ReminderKind.MORNING_BRIEF, on, at(8, 30)))
        assertEquals(at(9, 0, day = 4), ReminderPlan.next(ReminderKind.MORNING_BRIEF, on.copy(briefMin = 540), at(9, 0)))
    }

    @Test fun settingsValidation() {
        assertNull(ReminderRules.validate(ReminderSettings(briefMin = 0)))
        assertNull(ReminderRules.validate(ReminderSettings(briefMin = 1439)))
        assertNotNull(ReminderRules.validate(ReminderSettings(briefMin = 1440)))
        assertNotNull(ReminderRules.validate(ReminderSettings(briefMin = -1)))
    }

    private class MemStore : TokenStore {
        var v: Long? = null
        override fun last() = v
        override fun put(token: Long) { v = token }
        override fun clear() { v = null }
    }

    @Test fun secondShowOnSameDayIsBlocked() {
        val s = MemStore()
        assertTrue(MorningBriefLogic.claim(s, 100))
        assertFalse(MorningBriefLogic.claim(s, 100))
        assertTrue(MorningBriefLogic.claim(s, 101))
        // Gosterim basarisizsa birakilir: ayni gun yeniden denenebilir.
        MorningBriefLogic.release(s, 101)
        assertTrue(MorningBriefLogic.claim(s, 101))
        // Baska gunun anahtari birakilmaz.
        MorningBriefLogic.release(s, 5)
        assertFalse(MorningBriefLogic.claim(s, 101))
    }
}
