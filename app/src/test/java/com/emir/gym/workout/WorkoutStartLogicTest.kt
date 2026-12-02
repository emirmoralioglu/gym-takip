package com.emir.gym.workout

import com.emir.gym.workout.WorkoutStartLogic.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkoutStartLogicTest {
    private val day = 20000L
    private val now = 1_000_000L
    private val idle = SessionState()
    private val live = SessionState(active = true, epochDay = day, weekday = 1, seq = 3, startedAtMs = now - 1000, lastEventMs = now - 1000)

    @Test fun idleAndStartableStarts() =
        assertEquals(Decision.START, WorkoutStartLogic.decide(idle, now, day, startable = true, canNotify = true))

    @Test fun activeSessionIsNotStartedTwice() =
        assertEquals(Decision.ALREADY_ACTIVE, WorkoutStartLogic.decide(live, now, day, startable = true, canNotify = true))

    @Test fun activeWinsEvenWhenNotStartable() =
        assertEquals(Decision.ALREADY_ACTIVE, WorkoutStartLogic.decide(live, now, day, startable = false, canNotify = false))

    @Test fun staleSessionFromYesterdayCanRestart() =
        assertEquals(Decision.START, WorkoutStartLogic.decide(live, now, day + 1, startable = true, canNotify = true))

    @Test fun notStartableDay() =
        assertEquals(Decision.NOT_STARTABLE, WorkoutStartLogic.decide(idle, now, day, startable = false, canNotify = true))

    @Test fun noNotificationPermissionOpensApp() =
        assertEquals(Decision.OPEN_APP, WorkoutStartLogic.decide(idle, now, day, startable = true, canNotify = false))
}
