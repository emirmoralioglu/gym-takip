package com.emir.gym.reminder

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.emir.gym.data.AppDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Su bildirimi eylemi: water_logs'a yazar, ayni bildirimin eylemi iki kez islenmez (yalnizca emulator). */
@RunWith(AndroidJUnit4::class)
class WaterActionDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext
    private val dao = AppDatabase.get(ctx).trackingDao()
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val marker = 777 // gercek kayitlarla karismasin

    private fun rows() = runBlocking { dao.observeWater().first().filter { it.ml == marker } }

    private fun clean() = runBlocking { rows().forEach { dao.deleteWater(it) } }

    @Before fun setUp() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, "android.permission.POST_NOTIFICATIONS")
        ReminderNotifier.ensureChannels(ctx)
        nm.cancelAll()
        clean()
    }

    @After fun tearDown() {
        clean()
        nm.cancelAll()
        ctx.getSharedPreferences("water_actions", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun handleWritesOnceAndIsIdempotent() {
        val token = System.nanoTime()
        assertTrue(runBlocking { WaterActionReceiver.handle(ctx, marker, token) })
        assertFalse(runBlocking { WaterActionReceiver.handle(ctx, marker, token) })
        assertEquals(1, rows().size)
        // Yeni bildirim (yeni belirtec) yeniden eklenebilir.
        assertTrue(runBlocking { WaterActionReceiver.handle(ctx, marker, token + 1) })
        assertEquals(2, rows().size)
    }

    @Test fun undoDeletesOnlyThatActionsRecordAndOnlyOnce() {
        val a = System.nanoTime()
        val b = a + 1
        assertTrue(runBlocking { WaterActionReceiver.handle(ctx, marker, a) })
        assertTrue(runBlocking { WaterActionReceiver.handle(ctx, marker, b) })
        assertEquals(2, rows().size)
        val keep = rows().minOf { it.id }
        // Eski bildirimin belirteci artik gecerli degil: hicbir sey silinmez.
        assertFalse(runBlocking { WaterUndo.undoByToken(ctx, a) })
        assertEquals(2, rows().size)
        // Son eylem geri alinir; ikinci tiklama bir sey silmez.
        assertTrue(runBlocking { WaterUndo.undoByToken(ctx, b) })
        assertFalse(runBlocking { WaterUndo.undoByToken(ctx, b) })
        assertEquals(listOf(keep), rows().map { it.id })
        val n = nm.activeNotifications.first { it.id == ReminderNotifier.ID_WATER }.notification
        assertTrue(n.extras.getCharSequence("android.text").toString().startsWith("Geri alındı"))
    }

    @Test fun undoDoesNothingWhenRecordAlreadyDeleted() {
        val t = System.nanoTime()
        assertTrue(runBlocking { WaterActionReceiver.handle(ctx, marker, t) })
        runBlocking { rows().forEach { dao.deleteWater(it) } }
        assertFalse(runBlocking { WaterUndo.undoByToken(ctx, t) })
        assertEquals(0, rows().size)
    }

    @Test fun addedNotificationCarriesUndoActionAndLongTimeout() {
        val t = System.nanoTime()
        assertTrue(runBlocking { WaterActionReceiver.handle(ctx, marker, t) })
        val n = nm.activeNotifications.first { it.id == ReminderNotifier.ID_WATER }.notification
        assertEquals(listOf("Geri al"), n.actions.map { it.title.toString() })
        assertTrue(n.timeoutAfter in 50_000L..60_000L)
    }

    @Test fun widgetUndoRemovesOnlyTodaysLastRecord() {
        // Bugunun son kaydi (en buyuk id) silinir; dunun kaydina dokunulmaz.
        val today = java.time.LocalDate.of(2020, 1, 15) // gercek 'bugun' kayitlarina dokunmasin
        runBlocking {
            dao.upsertWater(com.emir.gym.data.WaterLog(epochDay = today.minusDays(1).toEpochDay(), ml = marker))
            dao.upsertWater(com.emir.gym.data.WaterLog(epochDay = today.toEpochDay(), ml = marker))
            dao.upsertWater(com.emir.gym.data.WaterLog(epochDay = today.toEpochDay(), ml = marker))
        }
        val before = rows()
        assertEquals(3, before.size)
        assertTrue(runBlocking { WaterUndo.undoLastOfDay(ctx, today) })
        val after = rows()
        assertEquals(2, after.size)
        assertFalse(after.any { it.id == before.maxOf { r -> r.id } })
        assertEquals(1, after.count { it.epochDay == today.toEpochDay() })
        assertTrue(runBlocking { WaterUndo.undoLastOfDay(ctx, today) })
        assertFalse(runBlocking { WaterUndo.undoLastOfDay(ctx, today) }) // bugun kayit kalmadi
        assertEquals(listOf(today.minusDays(1).toEpochDay()), rows().map { it.epochDay })
    }

    @Test fun invalidAmountWritesNothing() {
        assertFalse(runBlocking { WaterActionReceiver.handle(ctx, 0, 5L) })
        assertFalse(runBlocking { WaterActionReceiver.handle(ctx, 999_999, 6L) })
        assertEquals(0, rows().size)
    }

    @Test fun broadcastTwiceWritesOneRow() {
        val token = System.nanoTime()
        val i = Intent(ctx, WaterActionReceiver::class.java).setAction(WaterActionReceiver.ACTION_ADD)
            .putExtra(WaterActionReceiver.EXTRA_ML, marker).putExtra(WaterActionReceiver.EXTRA_TOKEN, token)
        ctx.sendBroadcast(i)
        ctx.sendBroadcast(i)
        val until = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < until && rows().isEmpty()) Thread.sleep(100)
        Thread.sleep(1500) // ikinci yayin da islensin
        assertEquals(1, rows().size)
    }

    @Test fun notificationHasBothActionsAndGenericPublicVersion() {
        assertTrue(ReminderNotifier.postWater(ctx, 500, 3000, 300, 1L, suggested = true))
        val n = nm.activeNotifications.first { it.id == ReminderNotifier.ID_WATER }.notification
        assertEquals(listOf("+300 ml", "+500 ml"), n.actions.map { it.title.toString() })
        assertNotNull(n.publicVersion)
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, n.visibility)
        assertTrue(n.extras.getCharSequence("android.text").toString().startsWith("Önerilen: 300 ml"))
    }
}
