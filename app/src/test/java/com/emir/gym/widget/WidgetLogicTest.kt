package com.emir.gym.widget

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.Meal
import com.emir.gym.data.MealType
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLogicTest {
    // 2026-12-04 Cuma (weekday 5).
    private val friday = LocalDate.of(2026, 12, 4)
    private val epoch = friday.toEpochDay()
    private val days = listOf(
        PlanDay(5, "Lower B", PlanDayType.AGIRLIK),
        PlanDay(6, "Yüzme", PlanDayType.YUZME),
        PlanDay(7, "Dinlenme", PlanDayType.DINLENME),
    )
    private val ex = listOf(
        PlanExercise(1, 5, 0, "Squat", "BACAK", sets = 3),
        PlanExercise(2, 5, 1, "Leg Press", "BACAK", sets = 2),
        PlanExercise(3, 5, 2, "Calf Raise", "BACAK", sets = 4),
    )

    private fun entry(name: String, sets: Int, day: Long = epoch) =
        WorkoutEntry(epochDay = day, exercise = name, sets = sets, reps = 8, weightKg = 50.0)

    private fun state(
        date: LocalDate = friday,
        entries: List<WorkoutEntry> = emptyList(),
        activities: List<ActivityLog> = emptyList(),
        meals: List<Meal> = emptyList(),
        water: List<WaterLog> = emptyList(),
        weights: List<BodyWeight> = emptyList(),
        goals: NutritionGoals = NutritionGoals(),
        creatine: Boolean = false,
        restEnd: Long? = null,
        planDays: List<PlanDay> = days,
        planEx: List<PlanExercise> = ex,
    ) = WidgetLogic.compute(date, 1_000L, planDays, planEx, entries, activities, meals, water, weights, goals, creatine, restEnd)

    @Test fun emptyData_noPlan_isRest() {
        val s = state(planDays = emptyList(), planEx = emptyList())
        assertEquals(WidgetPlan.Rest, s.plan)
        assertEquals(0, s.waterMl)
        assertEquals(2500, s.waterGoalMl)
        assertNull(s.proteinTargetG)
        assertNull(s.restEndAtMs)
        assertNull(s.openWeekday)
    }

    @Test fun liftDay_progressAndNext() {
        val s = state(entries = listOf(entry("Squat", 3), entry("Leg Press", 1)))
        val p = s.plan as WidgetPlan.Lift
        assertEquals("Lower B", p.title)
        assertEquals(3, p.exerciseCount)
        assertEquals(9, p.plannedSets)
        assertEquals(4, p.doneSets)
        assertEquals("Leg Press", p.next)
        assertFalse(p.allDone)
        assertEquals(5, s.openWeekday)
    }

    @Test fun nextIsFirstIncomplete_notFirstUntouched() {
        // Squat tamam, Leg Press hic yok, Calf yarim: sirada Leg Press.
        val s = state(entries = listOf(entry("Squat", 3), entry("Calf Raise", 2)))
        assertEquals("Leg Press", (s.plan as WidgetPlan.Lift).next)
    }

    @Test fun extraSetsDoNotInflateProgress() {
        val s = state(entries = listOf(entry("Squat", 7)))
        assertEquals(3, (s.plan as WidgetPlan.Lift).doneSets)
    }

    @Test fun otherDaysEntriesIgnored() {
        val s = state(entries = listOf(entry("Squat", 3, epoch - 7)))
        assertEquals(0, (s.plan as WidgetPlan.Lift).doneSets)
        assertEquals("Squat", (s.plan as WidgetPlan.Lift).next)
    }

    @Test fun allDone() {
        val s = state(entries = listOf(entry("Squat", 3), entry("Leg Press", 2), entry("Calf Raise", 4)))
        val p = s.plan as WidgetPlan.Lift
        assertTrue(p.allDone)
        assertNull(p.next)
        assertEquals(9, p.doneSets)
    }

    @Test fun swimDay_minutesSummed() {
        val sat = friday.plusDays(1)
        val acts = listOf(
            ActivityLog(1, sat.toEpochDay(), ActivityType.YUZME, 20),
            ActivityLog(2, sat.toEpochDay(), ActivityType.YUZME, 15),
            ActivityLog(3, sat.toEpochDay(), ActivityType.SAUNA, 10),
        )
        val p = state(date = sat, activities = acts).plan as WidgetPlan.Swim
        assertEquals(35, p.minutes)
        assertNull((state(date = sat).plan as WidgetPlan.Swim).minutes)
    }

    @Test fun restDay() {
        val s = state(date = friday.plusDays(2))
        assertEquals(WidgetPlan.Rest, s.plan)
        assertNull(s.openWeekday)
    }

    @Test fun waterGoal_isAdditive() {
        val acts = listOf(
            ActivityLog(1, epoch, ActivityType.SAUNA, 10),
            ActivityLog(2, epoch, ActivityType.YUZME, 30),
        )
        val s = state(activities = acts, creatine = true, water = listOf(WaterLog(1, epoch, 750), WaterLog(2, epoch - 1, 900)))
        assertEquals(2500 + 500 + 500 + 500, s.waterGoalMl)
        assertEquals(750, s.waterMl)
    }

    @Test fun waterFull_ratioClamped() {
        val s = state(water = listOf(WaterLog(1, epoch, 4000)))
        assertEquals(1f, WidgetLogic.ratio(s.waterMl.toDouble(), s.waterGoalMl.toDouble()), 0f)
    }

    @Test fun protein_noWeight_onlyIntake() {
        val s = state(meals = listOf(Meal(1, epoch, MealType.OGLE, proteinG = 42.5)))
        assertEquals(42.5, s.proteinG, 0.0)
        assertNull(s.proteinTargetG)
        assertEquals(0f, WidgetLogic.ratio(s.proteinG, s.proteinTargetG), 0f)
    }

    @Test fun protein_withWeight_usesLowerBound() {
        val s = state(
            meals = listOf(Meal(1, epoch, MealType.OGLE, proteinG = 80.0)),
            weights = listOf(BodyWeight(epoch, 75.0)),
        )
        assertEquals(120.0, s.proteinTargetG!!, 1e-9)
    }

    @Test fun restTimer_onlyWhileRunning() {
        assertEquals(5_000L, state(restEnd = 5_000L).restEndAtMs)
        assertNull(state(restEnd = 1_000L).restEndAtMs)
        assertNull(state(restEnd = 10L).restEndAtMs)
    }

    @Test fun clickGuard() {
        assertTrue(WidgetLogic.clickAllowed(null, 5_000))
        assertFalse(WidgetLogic.clickAllowed(5_000, 5_300))
        assertTrue(WidgetLogic.clickAllowed(5_000, 6_000))
        assertTrue(WidgetLogic.clickAllowed(5_000, 4_000))
    }
}
