package com.emir.gym.reminder

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.emir.gym.data.ReminderKind
import com.emir.gym.data.ReminderSettings
import com.emir.gym.data.SettingsStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Sabah brifingi bildirimi: kanal, kilit ekrani surumu, icerik, gunde bir kez, izin yoksa gostermeme (yalnizca emulator). */
@RunWith(AndroidJUnit4::class)
class MorningBriefDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val prefs = ctx.getSharedPreferences("morning_brief", Context.MODE_PRIVATE)
    private val store = SettingsStore(ctx)
    private var savedReminders: ReminderSettings = store.reminders.value
    private var savedDay: Long? = null
    private val noon = LocalDateTime.of(LocalDate.of(2026, 12, 3), LocalTime.of(8, 30))

    /** Bildirim iptali bildirim servisinde eszamansiz islenir: kalkana kadar (en cok 3 sn) bekler. */
    private fun cancelBrief() {
        nm.cancel(ReminderNotifier.ID_BRIEF)
        val end = System.currentTimeMillis() + 3000
        while (brief() != null && System.currentTimeMillis() < end) Thread.sleep(50)
    }

    private fun brief() = nm.activeNotifications.firstOrNull { it.id == ReminderNotifier.ID_BRIEF }

    @Before fun setUp() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, "android.permission.POST_NOTIFICATIONS")
        savedReminders = store.reminders.value
        savedDay = if (prefs.contains("day")) prefs.getLong("day", 0L) else null
        store.setReminders(savedReminders.copy(briefEnabled = true))
        prefs.edit().clear().commit()
        ReminderNotifier.ensureChannels(ctx)
        cancelBrief()
    }

    @After fun tearDown() {
        nm.cancel(ReminderNotifier.ID_BRIEF)
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, "android.permission.POST_NOTIFICATIONS")
        store.setReminders(savedReminders)
        prefs.edit().apply { if (savedDay == null) clear() else putLong("day", savedDay!!) }.commit()
    }

    private fun deliver(now: LocalDateTime = noon) = runBlocking { ReminderReceiver.deliver(ctx, ReminderKind.MORNING_BRIEF, now) }

    @Test fun postsBriefOnItsChannelWithGenericLockscreenVersion() {
        assertTrue(deliver())
        val sbn = brief()
        assertNotNull(sbn)
        val n = sbn!!.notification
        assertEquals("morning_brief", n.channelId)
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        assertTrue(title, title.startsWith("Günaydın · "))
        val big = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(big, big.contains("Su hedefi") && big.contains("Protein hedefi"))
        assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertNotNull(n.contentIntent)
        val pub = n.publicVersion
        assertNotNull(pub)
        assertEquals("Günaydın · bugünün özeti hazır", pub.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNull(pub.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        val ch = nm.getNotificationChannel("morning_brief")
        assertEquals("Sabah brifingi", ch.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, ch.importance)
        assertNull(ch.sound)
    }

    @Test fun secondTriggerSameDayPostsNothingNextDayPosts() {
        assertTrue(deliver())
        cancelBrief()
        assertFalse(deliver(noon.plusMinutes(5)))
        assertNull(brief())
        assertTrue(deliver(noon.plusDays(1)))
        assertNotNull(brief())
    }

    // Gercek izin geri alma uygulama surecini oldurur; bu yuzden izin kapisi enjekte edilerek denenir.
    @Test fun noPermissionPostsNothingAndDoesNotConsumeTheDay() {
        val day = noon.toLocalDate()
        assertFalse(runBlocking { MorningBriefDelivery.deliver(ctx, day, canPost = { false }) })
        assertNull(brief())
        assertFalse(prefs.contains("day"))
        assertTrue(deliver())
    }

    @Test fun disabledSettingPostsNothing() {
        store.setReminders(store.reminders.value.copy(briefEnabled = false))
        assertFalse(deliver())
        assertNull(brief())
    }
}
