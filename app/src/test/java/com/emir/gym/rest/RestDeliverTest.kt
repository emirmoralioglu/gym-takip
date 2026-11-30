package com.emir.gym.rest

import org.junit.Assert.assertEquals
import org.junit.Test

/** fire() karari: bildirim gonderilemezse yedek (USAGE_ALARM) titresim; asla cift titresim. */
class RestDeliverTest {
    private var vib = 0
    private var alarmVib = 0
    private fun run(fg: Boolean, posted: Boolean): Int {
        var posts = 0
        RestAlarmLogic.deliver(fg, post = { posts++; posted }, vibrate = { vib++ }, vibrateAlarm = { alarmVib++ })
        return posts
    }

    @Test fun foregroundOnlyVibratesNoNotification() {
        assertEquals(0, run(true, true))
        assertEquals(1, vib); assertEquals(0, alarmVib)
    }

    @Test fun backgroundWithNotificationLeavesVibrationToTheChannel() {
        assertEquals(1, run(false, true))
        assertEquals(0, vib); assertEquals(0, alarmVib)
    }

    @Test fun backgroundWithoutNotificationFallsBackToAlarmVibration() {
        assertEquals(1, run(false, false))
        assertEquals(0, vib); assertEquals(1, alarmVib)
    }
}
