package com.emir.gym.assistant

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantWaterGoalTest {
    private val day = LocalDate.of(2026, 12, 4)

    @Test fun contextUsesAdditiveGoal() {
        val data = emptyData().copy(
            activities = listOf(ActivityLog(1, day.toEpochDay(), ActivityType.SAUNA, 10)),
            creatine = true,
        )
        // temel 2500 + kreatin 500 + sauna 500
        assertTrue(AssistantContext.build(day, data, true).contains("su 0 / 3500 ml"))
        assertTrue(AssistantContext.daySummary(day, data).contains("su 0 / 3500 ml"))
    }

    @Test fun contextWithoutExtrasKeepsBase() {
        assertTrue(AssistantContext.build(day, emptyData(), true).contains("su 0 / 2500 ml"))
    }
}
