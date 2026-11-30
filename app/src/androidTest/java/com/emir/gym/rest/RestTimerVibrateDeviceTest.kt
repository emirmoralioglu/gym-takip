package com.emir.gym.rest

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.emir.gym.data.RestTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * RestTimer.vibrate() gövdesi yeniden düzenlendi (vibrateWith): varsayılan titreşimin kullanımı (UNKNOWN) ve deseni
 * eskisiyle aynı kalmalı; yalnız vibrateAsAlarm USAGE_ALARM kullanır. Kanıt: dumpsys vibrator_manager.
 */
@RunWith(AndroidJUnit4::class)
class RestTimerVibrateDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext

    private fun dump(): List<String> {
        val pfd = inst.uiAutomation.executeShellCommand("dumpsys vibrator_manager")
        return java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().readLines().also { pfd.close() }
    }

    private fun mine(lines: List<String>, usage: String) =
        lines.count { it.contains("usage: $usage") && it.contains(ctx.packageName) && it.contains("Step=600ms") && it.contains("Step=400ms") }

    @Test fun defaultVibrationKeepsUnknownUsageAndPatternAlarmUsesAlarmUsage() {
        val v = ctx.getSystemService(android.os.VibratorManager::class.java).defaultVibrator
        if (!v.hasVibrator()) return
        val u0 = mine(dump(), "UNKNOWN"); val a0 = mine(dump(), "ALARM")
        RestTimer.vibrate(ctx)
        Thread.sleep(2_500)
        val afterDefault = dump()
        assertTrue("varsayilan titresim UNKNOWN kullanimi, ayni desen", mine(afterDefault, "UNKNOWN") > u0)
        assertEquals(a0, mine(afterDefault, "ALARM"))
        RestTimer.vibrateAsAlarm(ctx)
        Thread.sleep(2_500)
        val afterAlarm = dump()
        assertTrue("alarm titresimi USAGE_ALARM, ayni desen", mine(afterAlarm, "ALARM") > a0)
    }
}
