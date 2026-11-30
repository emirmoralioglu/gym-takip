package com.emir.gym.rest

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RestControllerTest {
    private class FakeStore(var end: Long? = null) : EndStore {
        override fun get() = end
        override fun put(ms: Long) { end = ms }
        override fun clear() { end = null }
    }

    private class FakeAlarms : AlarmScheduler {
        val calls = mutableListOf<Long?>()
        override fun sync(endAtMs: Long?) { calls += endAtMs }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = 1_000_000L
    @Volatile private var fired = 0
    @Volatile private var done = 0

    @After fun tearDown() { scope.cancel() }

    private fun controller(store: FakeStore, alarms: FakeAlarms, clock: () -> Long = { now }) =
        RestController(store, alarms, scope, fire = { fired++ }, onDone = { done++ }, clock = clock)

    private fun waitUntil(ms: Long = 5_000, cond: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) { if (cond()) return true; Thread.sleep(20) }
        return cond()
    }

    @Test fun startStoresEndAndSchedulesAlarmAtEnd() {
        val store = FakeStore(); val alarms = FakeAlarms()
        val c = controller(store, alarms)
        c.start(90)
        assertEquals(now + 90_000, store.end)
        assertEquals(now + 90_000, alarms.calls.last())
        assertEquals(now + 90_000, c.endAt.value)
        assertEquals(1, c.starts.value)
    }

    @Test fun addTimeMovesStoredEndAndAlarm() {
        val store = FakeStore(); val alarms = FakeAlarms()
        val c = controller(store, alarms)
        c.start(60)
        c.add(30)
        assertEquals(now + 90_000, store.end)
        assertEquals("alarm yeni bitise tasinmali", now + 90_000, alarms.calls.last())
        assertEquals(90, c.totalSeconds.value)
    }

    @Test fun pauseCancelsAlarmAndResumeSchedulesFromRemaining() {
        val store = FakeStore(); val alarms = FakeAlarms()
        val c = controller(store, alarms)
        c.start(60)
        now += 20_000
        c.pause()
        assertNull(alarms.calls.last())
        assertNull(store.end)
        assertEquals(40_000L, c.pausedLeftMs.value)
        now += 100_000 // duraklatmada gecen sure sayilmaz
        c.resume()
        assertEquals(now + 40_000, alarms.calls.last())
        assertEquals(now + 40_000, store.end)
    }

    @Test fun addWhilePausedKeepsAlarmCancelled() {
        val store = FakeStore(); val alarms = FakeAlarms()
        val c = controller(store, alarms)
        c.start(60); c.pause()
        val before = alarms.calls.size
        c.add(30)
        assertEquals(before, alarms.calls.size)
        assertNull(store.end)
        assertEquals(90_000L, c.pausedLeftMs.value)
    }

    @Test fun cancelClearsStoreAndAlarm() {
        val store = FakeStore(); val alarms = FakeAlarms()
        val c = controller(store, alarms)
        c.start(60)
        c.cancel()
        assertNull(store.end)
        assertNull(alarms.calls.last())
        assertNull(c.endAt.value)
    }

    @Test fun restoreFromStoreReschedulesAlarmForSavedEnd() {
        val store = FakeStore(now + 45_000); val alarms = FakeAlarms()
        val c = controller(store, alarms)
        assertEquals(now + 45_000, c.endAt.value)
        assertEquals(listOf<Long?>(now + 45_000), alarms.calls)
        assertEquals(45, c.totalSeconds.value)
        assertEquals("yeniden aciliste izin istegi sayaci artmaz", 0, c.starts.value)
    }

    @Test fun restoreExpiredEndClearsStoreAndCancelsStaleAlarm() {
        val store = FakeStore(now - 5_000); val alarms = FakeAlarms()
        val c = controller(store, alarms)
        assertNull(store.end)
        assertEquals(listOf<Long?>(null), alarms.calls)
        assertNull(c.endAt.value)
    }

    @Test fun finishFiresOnceAndCancelsAlarm() {
        val real = { System.currentTimeMillis() }
        val store = FakeStore(real() + 300); val alarms = FakeAlarms()
        val c = controller(store, alarms, real)
        assertTrue(waitUntil { done == 1 })
        assertEquals(1, fired)
        assertNull(c.endAt.value)
        assertNull(store.end)
        assertNull(alarms.calls.last())
    }

    @Test fun finishDoesNotFireWhenAlarmAlreadyClaimedIt() {
        val real = { System.currentTimeMillis() }
        val end = real() + 400
        val store = FakeStore(end); val alarms = FakeAlarms()
        val c = controller(store, alarms, real)
        // Alarm alicisi once davrandi: bitisi sahiplendi (titresimi o verir).
        assertTrue(RestAlarmLogic.claim(store, end))
        assertTrue(waitUntil { done == 1 })
        assertEquals("cift titresim olmamali", 0, fired)
        assertNull(c.endAt.value)
    }

    @Test fun pausedTimerNeverFires() {
        val real = { System.currentTimeMillis() }
        val store = FakeStore(real() + 300); val alarms = FakeAlarms()
        val c = controller(store, alarms, real)
        c.pause()
        Thread.sleep(700)
        assertEquals(0, fired)
        assertEquals(0, done)
        assertFalse(c.endAt.value != null)
    }
}
