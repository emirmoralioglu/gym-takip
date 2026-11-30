package com.emir.gym.workout

import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.rest.PrefsEndStore
import com.emir.gym.rest.SystemAlarmScheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Antrenman modu eylem isleyicisi (yalniz emulator): bir 'Set tamam' DB'ye tek kayit yazar, ayni seq ikinci kez
 * yok sayilir, kg bilinmiyorsa hicbir sey yazilmaz. Gercek kayitlarla karismasin diye 1972 tarihi kullanilir.
 */
@RunWith(AndroidJUnit4::class)
class WorkoutActionDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext
    private val db = AppDatabase.get(ctx)
    private val dao = db.workoutDao()
    private val testDay = 1000L
    private val histDay = 999L
    private val now = System.currentTimeMillis()

    private fun rowsOn(day: Long) = runBlocking { dao.observeAll().first().filter { it.epochDay == day } }
    private fun clean() = runBlocking {
        (rowsOn(testDay) + rowsOn(histDay)).forEach { dao.delete(it) }
    }

    private fun firstPlan(): Pair<Int, PlanExercise> = runBlocking {
        val days = db.planDao().observeDays().first().filter { it.type == PlanDayType.AGIRLIK }
        val exs = db.planDao().observeExercises().first()
        val d = days.first { day -> exs.any { it.weekday == day.weekday } }
        d.weekday to exs.filter { it.weekday == d.weekday }.minWith(compareBy({ it.position }, { it.id }))
    }

    @Before fun setUp() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, "android.permission.POST_NOTIFICATIONS")
        WorkoutModeNotifier.ensureChannel(ctx)
        clean()
    }

    @After fun tearDown() {
        clean()
        WorkoutSession(ctx).end()
        ctx.getSystemService(NotificationManager::class.java).cancel(WorkoutModeNotifier.NOTIF_ID)
        PrefsEndStore(ctx).clear()
        SystemAlarmScheduler(ctx).sync(null)
    }

    @Test fun setDoneWritesExactlyOneRowAndIsIdempotent() {
        val (weekday, ex) = firstPlan()
        runBlocking { dao.upsert(WorkoutEntry(0, histDay, ex.name, 1, 8, 50.0)) }
        val s = WorkoutSession(ctx).start(testDay, weekday, now)
        val r1 = runBlocking { WorkoutActions.handle(ctx, WorkoutActionReceiver.ACTION_SET_DONE, s.seq, now, testDay) }
        assertEquals(ActionOutcome.WROTE, r1)
        val rows = rowsOn(testDay)
        assertEquals(1, rows.size)
        assertEquals(1, rows[0].sets); assertEquals(50.0, rows[0].weightKg, 0.0); assertEquals(ex.targetReps, rows[0].reps)
        assertEquals(s.seq + 1, WorkoutSession(ctx).load().seq)
        // cift dokunus / eski bildirim: ayni seq ikinci kez yok sayilir
        val r2 = runBlocking { WorkoutActions.handle(ctx, WorkoutActionReceiver.ACTION_SET_DONE, s.seq, now + 10, testDay) }
        assertEquals(ActionOutcome.IGNORED, r2)
        assertEquals(1, rowsOn(testDay).size)
        // dinlenme sayaci baslatildi (plan dinlenmesi)
        if (ex.restSeconds > 0) assertNotNull(PrefsEndStore(ctx).get())
        // bildirim yayinlandi
        val nm = ctx.getSystemService(NotificationManager::class.java)
        var shown = false
        repeat(30) { if (!shown) { shown = nm.activeNotifications.any { it.id == WorkoutModeNotifier.NOTIF_ID }; if (!shown) Thread.sleep(100) } }
        assertTrue("antrenman bildirimi yayinlanmadi (enabled=${nm.areNotificationsEnabled()})", shown)
    }

    @Test fun unknownKgWritesNothing() {
        val (weekday, _) = firstPlan()
        val s = WorkoutSession(ctx).start(testDay, weekday, now)
        val r = runBlocking { WorkoutActions.handle(ctx, WorkoutActionReceiver.ACTION_SET_DONE, s.seq, now, testDay) }
        assertEquals(ActionOutcome.NEEDS_APP, r)
        assertEquals(0, rowsOn(testDay).size)
        assertEquals(s.seq, WorkoutSession(ctx).load().seq)
    }

    @Test fun finishEndsSessionWithoutTouchingRest() {
        val (weekday, _) = firstPlan()
        val s = WorkoutSession(ctx).start(testDay, weekday, now)
        val end = System.currentTimeMillis() + 60_000
        PrefsEndStore(ctx).put(end)
        val r = runBlocking { WorkoutActions.handle(ctx, WorkoutActionReceiver.ACTION_FINISH, s.seq, now, testDay) }
        assertEquals(ActionOutcome.FINISHED, r)
        assertTrue(!WorkoutSession(ctx).load().active)
        assertEquals(end, PrefsEndStore(ctx).get())
    }
}
