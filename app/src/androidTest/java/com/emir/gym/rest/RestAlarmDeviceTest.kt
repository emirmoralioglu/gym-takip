package com.emir.gym.rest

import android.app.NotificationManager
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Gercek AlarmManager + bildirim yonetimi (yalnizca emulatorde calistirilir). */
@RunWith(AndroidJUnit4::class)
class RestAlarmDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val prefs get() = ctx.getSharedPreferences(RestAlarm.PREFS, Context.MODE_PRIVATE)

    @Before fun setUp() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, "android.permission.POST_NOTIFICATIONS")
        inst.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").close()
        RestNotifier.ensureChannel(ctx)
        nm.cancelAll()
        RestAlarm.sync(ctx, null)
        prefs.edit().remove(RestAlarm.KEY_END).commit()
        AppForeground.visible = false
    }

    @After fun tearDown() {
        RestAlarm.sync(ctx, null)
        prefs.edit().remove(RestAlarm.KEY_END).commit()
        nm.cancelAll()
        AppForeground.visible = false
    }

    private fun arm(end: Long) {
        prefs.edit().putLong(RestAlarm.KEY_END, end).commit()
        RestAlarm.sync(ctx, end)
    }

    private fun posted() = nm.activeNotifications.any { it.id == RestNotifier.NOTIF_ID }

    private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) { if (cond()) return true; Thread.sleep(200) }
        return cond()
    }

    @Test fun channelIsHighImportanceWithVibration() {
        val ch = nm.getNotificationChannel(RestNotifier.CHANNEL_ID)!!
        assertEquals(NotificationManager.IMPORTANCE_HIGH, ch.importance)
        assertTrue(ch.shouldVibrate())
        // Android 15+ kanal duzeyindeki kilit ekrani gorunurlugunu geri vermeyebilir (-1000 = varsayilan);
        // bildirimin kendisi VISIBILITY_PUBLIC ile gonderilir (asagidaki testte dogrulanir).
        assertTrue(ch.lockscreenVisibility == android.app.Notification.VISIBILITY_PUBLIC || ch.lockscreenVisibility == -1000)
    }

    @Test fun alarmPostsNotificationInBackground() {
        arm(System.currentTimeMillis() + 3_000)
        assertFalse(posted())
        assertTrue("3 sn sonra bildirim gelmeli", waitFor(10_000) { posted() })
        val n = nm.activeNotifications.first { it.id == RestNotifier.NOTIF_ID }.notification
        assertEquals("Dinlenme bitti", n.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertEquals("Sıradaki sete geç", n.extras.getString(android.app.Notification.EXTRA_TEXT))
        assertEquals(RestNotifier.CHANNEL_ID, n.channelId)
        assertEquals(android.app.Notification.VISIBILITY_PUBLIC, n.visibility)
        assertTrue(n.flags and android.app.Notification.FLAG_AUTO_CANCEL != 0)
        assertTrue(n.contentIntent != null)
        // Bitis sahiplenildi: kayitli bitis silindi.
        assertFalse(prefs.contains(RestAlarm.KEY_END))
    }

    @Test fun cancelledAlarmPostsNothing() {
        arm(System.currentTimeMillis() + 3_000)
        // Iptal: kayit silinir + alarm iptal.
        prefs.edit().remove(RestAlarm.KEY_END).commit()
        RestAlarm.sync(ctx, null)
        Thread.sleep(6_000)
        assertFalse(posted())
    }

    @Test fun staleAlarmWithoutStoredEndPostsNothing() {
        // Alarm iptal edilemese bile (yaris) kayitli bitis yoksa susar.
        arm(System.currentTimeMillis() + 3_000)
        prefs.edit().remove(RestAlarm.KEY_END).commit()
        Thread.sleep(6_000)
        assertFalse(posted())
    }

    @Test fun addTimeMovesAlarmToNewEnd() {
        val now = System.currentTimeMillis()
        arm(now + 3_000)
        arm(now + 9_000) // +30 sn benzeri: yeni bitis, ayni PendingIntent guncellenir
        Thread.sleep(5_500)
        assertFalse("eski bitiste bildirim gelmemeli", posted())
        assertTrue(waitFor(8_000) { posted() })
    }

    @Test fun foregroundAppDoesNotNotifyButStillClaimsOnce() {
        AppForeground.visible = true
        arm(System.currentTimeMillis() + 3_000)
        Thread.sleep(6_000)
        assertFalse("uygulama onde: yalniz titresim, bildirim yok", posted())
        assertFalse("bitis sahiplenildi", prefs.contains(RestAlarm.KEY_END))
    }

    @Test fun onlyOneSideClaimsTheFinish() {
        val end = System.currentTimeMillis() + 60_000
        prefs.edit().putLong(RestAlarm.KEY_END, end).commit()
        assertTrue(RestAlarm.claim(ctx, end))
        assertFalse(RestAlarm.claim(ctx, end))
    }

    @Test fun claimIgnoresDifferentEnd() {
        prefs.edit().putLong(RestAlarm.KEY_END, 5_000L).commit()
        assertFalse(RestAlarm.claim(ctx, 4_000L))
        assertTrue(prefs.contains(RestAlarm.KEY_END))
    }

    @Test fun expiredEndSchedulesNothing() {
        RestAlarm.sync(ctx, System.currentTimeMillis() - 1_000)
        Thread.sleep(1_500)
        assertNull(nm.activeNotifications.firstOrNull { it.id == RestNotifier.NOTIF_ID })
    }
}
