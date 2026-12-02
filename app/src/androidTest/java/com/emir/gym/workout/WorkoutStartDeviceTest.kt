package com.emir.gym.workout

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.PlanDayType
import com.emir.gym.reminder.WaterTracker
import com.emir.gym.reminder.WaterTrackerReceiver
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Kilit ekrani kolayliklari (yalniz emulator): widget baslaticisi tek oturum acar, ikinci cagri yok sayilir;
 * su takibi bildiriminden +250 tek kayit yazar (hizli cift yayin ve gecersiz miktar yazmaz).
 */
@RunWith(AndroidJUnit4::class)
class WorkoutStartDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext
    private val db = AppDatabase.get(ctx)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val waterBefore = runBlocking { db.trackingDao().observeWater().first().map { it.id }.toSet() }

    private fun newWater() = runBlocking { db.trackingDao().observeWater().first().filter { it.id !in waterBefore } }

    /** Planda agirlik gunu olan bir hafta gunu ve o gune denk gelen (bu haftaki) tarih. */
    private fun liftDate(): LocalDate = runBlocking {
        val days = db.planDao().observeDays().first().filter { it.type == PlanDayType.AGIRLIK }
        val exs = db.planDao().observeExercises().first()
        val wd = days.first { d -> exs.any { it.weekday == d.weekday } }.weekday
        LocalDate.now().let { it.minusDays((it.dayOfWeek.value - wd).toLong()) }
    }

    @Before fun setUp() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, "android.permission.POST_NOTIFICATIONS")
        WorkoutModeNotifier.ensureChannel(ctx)
        WaterTracker.ensureChannel(ctx)
        WorkoutSession(ctx).end()
        nm.cancel(WorkoutModeNotifier.NOTIF_ID)
    }

    @After fun tearDown() {
        runBlocking { newWater().forEach { db.trackingDao().deleteWater(it) } }
        WaterTracker.setEnabled(ctx, false)
        WorkoutSession(ctx).end()
        nm.cancel(WorkoutModeNotifier.NOTIF_ID)
        nm.cancel(WaterTracker.NOTIF_ID)
    }

    @Test fun widgetStartOpensOneSessionAndSecondCallIsIgnored() {
        val date = liftDate()
        val seqBefore = WorkoutSession(ctx).load().seq
        assertEquals(WorkoutStarter.Result.STARTED, runBlocking { WorkoutStarter.startFromWidget(ctx, today = date) })
        val s1 = WorkoutSession(ctx).load()
        assertTrue(s1.active); assertEquals(seqBefore + 1, s1.seq); assertEquals(date.toEpochDay(), s1.epochDay)
        assertEquals(1, nm.activeNotifications.count { it.id == WorkoutModeNotifier.NOTIF_ID })

        assertEquals(WorkoutStarter.Result.ALREADY_ACTIVE, runBlocking { WorkoutStarter.startFromWidget(ctx, today = date) })
        assertEquals(s1.seq, WorkoutSession(ctx).load().seq) // ikinci oturum/seq artisi yok
        assertEquals(1, nm.activeNotifications.count { it.id == WorkoutModeNotifier.NOTIF_ID })

        runBlocking { WorkoutActions.finish(ctx) }
        assertTrue(!WorkoutSession(ctx).load().active)
    }

    @Test fun waterTrackerAddWritesOneRowAndRejectsInvalid() {
        WaterTracker.setEnabled(ctx, true)
        runBlocking { WaterTracker.refresh(ctx) }
        val shown = nm.activeNotifications.first { it.id == WaterTracker.NOTIF_ID }.notification
        assertTrue(shown.extras.getCharSequence("android.title").toString().startsWith("Su · "))
        assertEquals(listOf("+250", "+500", "↩ Geri al"), shown.actions.map { it.title.toString() })

        fun send(ml: Int) = ctx.sendBroadcast(
            Intent(ctx, WaterTrackerReceiver::class.java).setAction(WaterTrackerReceiver.ACTION_ADD).putExtra(WaterTrackerReceiver.EXTRA_ML, ml)
        )
        send(300) // gecersiz miktar
        Thread.sleep(1500)
        assertEquals(0, newWater().size)

        send(250); send(250) // hizli cift yayin
        val until = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < until && newWater().isEmpty()) Thread.sleep(100)
        Thread.sleep(1500)
        assertEquals(listOf(250), newWater().map { it.ml })
    }
}
