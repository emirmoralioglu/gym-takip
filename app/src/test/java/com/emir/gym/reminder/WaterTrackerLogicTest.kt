package com.emir.gym.reminder

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterTrackerLogicTest {
    @Test fun normalProgress() = assertEquals(WaterTrackerLogic.Display(1250, 3500, 3500, 1250), WaterTrackerLogic.display(1250, 3500))
    @Test fun overGoalClampsProgressButKeepsText() = assertEquals(WaterTrackerLogic.Display(4000, 3500, 3500, 3500), WaterTrackerLogic.display(4000, 3500))
    @Test fun zeroGoalHasNoBar() = assertEquals(WaterTrackerLogic.Display(500, 0, 0, 0), WaterTrackerLogic.display(500, 0))
    @Test fun negativeInputsClamped() = assertEquals(WaterTrackerLogic.Display(0, 0, 0, 0), WaterTrackerLogic.display(-5, -1))

    @Test fun onlyWidgetAmountsAllowed() {
        assertTrue(WaterTrackerLogic.amountAllowed(250)); assertTrue(WaterTrackerLogic.amountAllowed(500))
        assertFalse(WaterTrackerLogic.amountAllowed(0)); assertFalse(WaterTrackerLogic.amountAllowed(-250)); assertFalse(WaterTrackerLogic.amountAllowed(300))
    }

    @Test fun goalIncludesCreatineSaunaSwim() {
        val day = 20000L
        val acts = listOf(ActivityLog(epochDay = day, type = ActivityType.SAUNA, minutes = 15), ActivityLog(epochDay = day, type = ActivityType.YUZME, minutes = 30))
        assertEquals(2500, WaterTrackerLogic.goalFor(2500, false, day, emptyList()))
        assertEquals(3000, WaterTrackerLogic.goalFor(2500, true, day, emptyList()))
        assertEquals(4000, WaterTrackerLogic.goalFor(2500, true, day, acts))
        assertEquals(2500, WaterTrackerLogic.goalFor(2500, false, day + 1, acts)) // baska gunun etkinligi sayilmaz
    }
}
