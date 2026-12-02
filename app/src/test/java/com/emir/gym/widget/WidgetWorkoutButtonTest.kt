package com.emir.gym.widget

import com.emir.gym.data.PlanExercise
import com.emir.gym.workout.SessionState
import com.emir.gym.workout.WorkoutModeCore
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetWorkoutButtonTest {
    private val day = 20000L
    private val now = 1_000_000L
    private val lift = WidgetPlan.Lift("Gogus", exerciseCount = 2, plannedSets = 6, doneSets = 1, next = "Bench press")
    private val live = SessionState(active = true, epochDay = day, weekday = 1, seq = 2, startedAtMs = now - 1000, lastEventMs = now - 1000)
    private val ex = PlanExercise(id = 1, weekday = 1, position = 1, name = "Bench press", muscleGroup = "GOGUS", sets = 3, targetReps = 8)
    private val pending = WorkoutModeCore.next(listOf(ex), emptyList(), day, emptySet())

    private fun btn(plan: WidgetPlan, s: SessionState?, next: WorkoutModeCore.Next? = null) =
        WidgetLogic.workoutButton(plan, s, now, day, next)

    @Test fun liftDayWithoutSessionShowsStart() = assertEquals(WorkoutButton.Start, btn(lift, null))
    @Test fun inactiveSessionShowsStart() = assertEquals(WorkoutButton.Start, btn(lift, SessionState()))
    @Test fun swimDayHidden() = assertEquals(WorkoutButton.Hidden, btn(WidgetPlan.Swim("Yuzme", null), null))
    @Test fun restDayHidden() = assertEquals(WorkoutButton.Hidden, btn(WidgetPlan.Rest, null))
    @Test fun liftDayWithoutExercisesHidden() =
        assertEquals(WorkoutButton.Hidden, btn(WidgetPlan.Lift("Bos", 0, 0, 0, null), null))

    @Test fun activeShowsNextSet() =
        assertEquals(WorkoutButton.Active(1, 3, false), btn(lift, live, pending))
    @Test fun activeAllDone() =
        assertEquals(WorkoutButton.Active(null, null, true), btn(lift, live, WorkoutModeCore.Next.AllDone))
    @Test fun activeOnRestDayStillFinishable() =
        assertEquals(WorkoutButton.Active(null, null, false), btn(WidgetPlan.Rest, live, null))
    @Test fun expiredSessionIsNotActive() =
        assertEquals(WorkoutButton.Start, WidgetLogic.workoutButton(lift, live, now, day + 1, null))
}
