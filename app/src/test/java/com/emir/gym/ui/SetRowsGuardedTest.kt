package com.emir.gym.ui

import com.emir.gym.data.PlanExercise
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Asistanin antrenman kaydi duzeltme/silme koprusunun dayandigi korumali yollar (Gecmis ekrani ile ayni kod):
 * deletedIds, bekleyen duzenlemeler icin cancelAndJoin, satir baglantisi.
 */
class SetRowsGuardedTest {
    private val day = LocalDate.of(2024, 1, 1).toEpochDay()
    private val bench = PlanExercise(id = 7, weekday = 1, position = 0, name = "Bench press", muscleGroup = "GOGUS", sets = 3)
    private fun k(i: Int) = RowKey(bench.id, day, i)
    private fun e(id: Long, kg: Double = 60.0) = WorkoutEntry(id, day, "Bench press", 1, 8, kg)

    private class Gw(var list: List<WorkoutEntry>?) : SetGateway {
        val deleted = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val written = java.util.Collections.synchronizedList(mutableListOf<WorkoutEntry>())
        var failDelete = false
        override fun entries() = list
        override suspend fun deleteEntry(e: WorkoutEntry) {
            if (failDelete) throw IllegalStateException("disk")
            deleted += e.id
        }
        override suspend fun writeEdited(e: WorkoutEntry, id: Long) { written += e }
        override fun error(msg: String) {}
        override fun notice(n: SetNotice) {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    private fun core(gw: Gw): SetRowsCore {
        val c = SetRowsCore(scope, gw, 200)
        c.rows.value = mapOf(k(0) to RowState("60", "8", 1), k(1) to RowState("60", "8", 2), k(2) to RowState("", "8"))
        return c
    }

    @Test fun guardedDeleteStopsPendingEditsMarksIdUnbindsRowAndDeletes() = runBlocking {
        val gw = Gw(listOf(e(1), e(2))); val c = core(gw)
        c.editRow(k(0), bench, "99", "8") // bekleyen gecikmeli yazma (kayit 1)
        assertTrue(c.editJobs.containsKey(k(0)))
        c.deleteEntryGuarded(e(1))
        assertEquals(listOf(1L), gw.deleted)
        assertTrue(1L in c.deletedIds)
        assertEquals(null, c.rows.value.getValue(k(0)).entryId)
        assertEquals(2L, c.rows.value.getValue(k(1)).entryId) // komsu satir dokunulmadi
        assertTrue(c.editJobs.isEmpty())
        Thread.sleep(600)
        assertTrue("silinen kayda hayalet yazma olmamali", gw.written.isEmpty())
    }

    @Test fun guardedDeleteFailureForgetsTheIdAndRethrows() = runBlocking {
        val gw = Gw(listOf(e(1))).also { it.failDelete = true }; val c = core(gw)
        try { c.deleteEntryGuarded(e(1)); fail("hata yutulmamali") } catch (x: IllegalStateException) { assertEquals("disk", x.message) }
        assertFalse(1L in c.deletedIds)
        assertEquals(1L, c.rows.value.getValue(k(0)).entryId) // baglanti korunur
    }

    @Test fun guardedUpdateStopsPendingEditsSoStaleTextNeverOverwrites() = runBlocking {
        val gw = Gw(listOf(e(1), e(2))); val c = core(gw)
        c.editRow(k(0), bench, "99", "8") // kullanici 99 yazdi, henuz kaydedilmedi
        c.updateEntryGuarded(e(1, kg = 40.0))
        assertEquals(listOf(40.0), gw.written.map { it.weightKg })
        assertTrue(c.editJobs.isEmpty())
        Thread.sleep(600)
        assertEquals("eski metin yeni degerin ustune yazilmamali", listOf(40.0), gw.written.map { it.weightKg })
    }

    @Test fun guardedUpdateRefusesAnEntryThatIsBeingDeleted() = runBlocking {
        val gw = Gw(listOf(e(1))); val c = core(gw)
        c.deletedIds += 1L
        try { c.updateEntryGuarded(e(1, kg = 40.0)); fail("silinen kayit guncellenmemeli") } catch (x: IllegalStateException) { }
        assertTrue(gw.written.isEmpty())
    }
}
