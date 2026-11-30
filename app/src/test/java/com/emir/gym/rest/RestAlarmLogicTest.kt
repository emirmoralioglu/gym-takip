package com.emir.gym.rest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestAlarmLogicTest {
    private val now = 1_000_000L

    @Test fun runningTimerSchedulesExactWhenAllowed() {
        assertEquals(AlarmPlan.Schedule(now + 90_000, true), RestAlarmLogic.nextAlarmPlan(now + 90_000, now, true))
    }

    @Test fun runningTimerSchedulesBestEffortWithoutExactPermission() {
        assertEquals(AlarmPlan.Schedule(now + 90_000, false), RestAlarmLogic.nextAlarmPlan(now + 90_000, now, false))
    }

    @Test fun noTimerOrPausedCancels() {
        assertEquals(AlarmPlan.Cancel, RestAlarmLogic.nextAlarmPlan(null, now, true))
    }

    @Test fun expiredTimerCancelsInsteadOfSchedulingInThePast() {
        assertEquals(AlarmPlan.Cancel, RestAlarmLogic.nextAlarmPlan(now, now, true))
        assertEquals(AlarmPlan.Cancel, RestAlarmLogic.nextAlarmPlan(now - 1, now, true))
    }

    @Test fun addTimeMovesTheAlarmToTheNewEnd() {
        val first = RestAlarmLogic.nextAlarmPlan(now + 60_000, now, true) as AlarmPlan.Schedule
        val extended = RestAlarmLogic.nextAlarmPlan(now + 90_000, now, true) as AlarmPlan.Schedule
        assertEquals(30_000, extended.triggerAtMs - first.triggerAtMs)
    }

    // --- bitisi kim sahiplenir (cift titresim yok, iptal sonrasi gelen alarm bos) ---
    @Test fun fireOnlyWhenStoredEndMatches() {
        assertTrue(RestAlarmLogic.mayFire(5_000, 5_000))
    }

    @Test fun cancelledOrPausedTimerDoesNotFire() {
        assertFalse(RestAlarmLogic.mayFire(null, 5_000))
    }

    @Test fun staleAlarmAfterAddTimeDoesNotFire() {
        // +30 sn sonrasi kayitli bitis degisti; eski alarm gelirse susar.
        assertFalse(RestAlarmLogic.mayFire(35_000, 5_000))
    }

    // --- bildirim izni akisi ---
    @Test fun permissionAlreadyGrantedDoesNothing() {
        assertEquals(NotifStep.NOTHING, RestAlarmLogic.notifStep(34, true, false))
    }

    @Test fun firstTimeOnAndroid13AsksOnce() {
        assertEquals(NotifStep.ASK, RestAlarmLogic.notifStep(33, false, false))
        assertTrue(RestAlarmLogic.shouldAskOnTimerStart(36, false, false))
    }

    @Test fun afterDenialOpensSettingsAndDoesNotAskAgain() {
        assertEquals(NotifStep.OPEN_SETTINGS, RestAlarmLogic.notifStep(36, false, true))
        assertFalse(RestAlarmLogic.shouldAskOnTimerStart(36, false, true))
    }

    @Test fun olderAndroidHasNoRuntimePermissionSoOpensSettings() {
        assertEquals(NotifStep.OPEN_SETTINGS, RestAlarmLogic.notifStep(32, false, false))
        assertFalse(RestAlarmLogic.shouldAskOnTimerStart(32, false, false))
    }
}
