package com.emir.gym.ui

import com.emir.gym.data.PlanExercise
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ekstra set silme + bekleyen duzenleme yarislari: sahte SetGateway ile Android'siz. */
class SetRowsCoreTest {
    private val date = LocalDate.of(2024, 1, 1)
    private val day = date.toEpochDay()
    private val bench = PlanExercise(id = 7, weekday = 1, position = 0, name = "Bench press", muscleGroup = "GOGUS", sets = 3)
    private fun k(i: Int) = RowKey(bench.id, day, i)
    private fun e(id: Long, kg: Double = 60.0, sets: Int = 1) = WorkoutEntry(id, day, "Bench press", sets, 8, kg)

    private class Gw(var list: List<WorkoutEntry>?) : SetGateway {
        val deleted = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val written = java.util.Collections.synchronizedList(mutableListOf<WorkoutEntry>())
        val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
        val notices = java.util.Collections.synchronizedList(mutableListOf<SetNotice>())

        /** true: silme sonrasi liste guncellenmez (akis gecikmesi/bayat liste). */
        var stale = false
        override fun entries() = list
        override suspend fun deleteEntry(e: WorkoutEntry) {
            deleted += e.id
            if (!stale) list = list?.filter { it.id != e.id }
        }
        override suspend fun writeEdited(e: WorkoutEntry, id: Long) { written += e }
        override fun error(msg: String) { errors += msg }
        override fun notice(n: SetNotice) { notices += n }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    private fun waitUntil(ms: Long = 5_000, cond: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) { if (cond()) return true; Thread.sleep(20) }
        return cond()
    }

    private fun initialRows(markExtras: Boolean): Map<RowKey, RowState> {
        val m = LinkedHashMap<RowKey, RowState>()
        for (i in 0..2) m[k(i)] = RowState("", "8")
        m[k(3)] = if (markExtras) RowState("60", "8", 4) else RowState("", "8")
        m[k(4)] = if (markExtras) RowState("60", "8", 5) else RowState("", "8")
        return m
    }

    /** 3 plan + 2 ekstra satir; ekstralar (3,4) isaretliyse kayit 4 ve 5. */
    private fun setup(gw: SetGateway, markExtras: Boolean = true): SetRowsCore {
        val core = SetRowsCore(scope, gw, 150)
        core.rows.value = initialRows(markExtras)
        return core
    }

    private fun entriesFor(vararg ids: Long) = ids.map { e(it) }

    @Test fun unmarkedExtraRowDropsWithoutTouchingRecords() {
        val gw = Gw(emptyList()); val core = setup(gw, markExtras = false)
        core.removeExtraSet(k(3), bench, null)
        assertEquals(listOf(0, 1, 2, 3), core.rows.value.keys.map { it.index })
        assertTrue(gw.deleted.isEmpty())
    }

    @Test fun markedExtraRowDeletesItsEntryAndRenumbers() {
        val gw = Gw(entriesFor(1, 2, 3, 4, 5)); val core = setup(gw)
        core.removeExtraSet(k(3), bench, 4)
        assertTrue(waitUntil { core.rows.value.size == 4 })
        assertEquals(listOf(4L), gw.deleted)
        assertEquals(5L, core.rows.value.getValue(k(3)).entryId) // eski 5. satir 4. oldu
        assertTrue(waitUntil { core.pendingRows.isEmpty() })
    }

    @Test fun staleEntryListDoesNotResurrectDeletedEntry() {
        // Silinen kayit akista hala gorunuyor (bayat liste): deletedIds yeniden baglanmasini onlemeli.
        val gw = Gw(entriesFor(1, 2, 3, 4, 5)); gw.stale = true
        val core = setup(gw)
        core.removeExtraSet(k(3), bench, 4)
        assertTrue(waitUntil { gw.deleted == listOf(4L) && core.pendingRows.isEmpty() && core.busyScopes.isEmpty() })
        core.syncRows(date, listOf(bench))
        assertEquals("hayalet satir olusmamali", 4, core.rows.value.size)
        assertTrue(core.rows.value.values.none { it.entryId == 4L })
        assertTrue(4L in core.deletedIds)
    }

    @Test fun failedDeleteKeepsRowAndForgetsDeletedId() {
        val gw = Gw(entriesFor(1, 2, 3, 4, 5))
        val failing = object : SetGateway by gw {
            override suspend fun deleteEntry(e: WorkoutEntry) { throw IllegalStateException("disk") }
        }
        val core = SetRowsCore(scope, failing, 150)
        core.rows.value = initialRows(true)
        core.removeExtraSet(k(3), bench, 4)
        assertTrue(waitUntil { gw.errors.isNotEmpty() })
        assertEquals(5, core.rows.value.size)
        assertFalse(4L in core.deletedIds)
    }

    @Test fun pendingEditOfDeletedRowNeverWritesAGhost() {
        val gw = Gw(entriesFor(1, 2, 3, 4, 5)); val core = setup(gw)
        core.editRow(k(3), bench, "99", "8") // bekleyen gecikmeli yazma
        core.removeExtraSet(k(3), bench, 4)
        Thread.sleep(600)
        assertTrue("silinen kayda yazilmamali", gw.written.none { it.id == 4L })
    }

    @Test fun pendingEditsShiftToTheRightRowWhenARowAboveIsRemoved() {
        val gw = Gw(entriesFor(1, 2, 3, 4, 5)); val core = setup(gw)
        core.editRow(k(4), bench, "80", "8")       // 5. satir (kayit 5) bekliyor
        core.removeExtraSet(k(3), bench, 4)        // ustteki satir silinir -> 5. satir artik k(3)
        assertTrue(waitUntil { core.rows.value.size == 4 })
        // Kullanici ayni satirda yazmaya devam eder (artik k(3)): eski bekleyen is iptal olmali, tek yazma.
        core.editRow(k(3), bench, "85", "8")
        assertTrue(waitUntil { gw.written.isNotEmpty() })
        Thread.sleep(500)
        assertEquals("tek yazma, son deger", listOf(85.0), gw.written.map { it.weightKg })
        assertEquals(5L, gw.written.single().id)
    }

    @Test fun pendingEditSurvivesShiftAndLandsOnItsOwnEntry() {
        val gw = Gw(entriesFor(1, 2, 3, 4, 5)); val core = setup(gw)
        core.editRow(k(4), bench, "80", "8")
        core.removeExtraSet(k(3), bench, 4)
        assertTrue(waitUntil { gw.written.isNotEmpty() })
        assertEquals(5L, gw.written.single().id)
        assertEquals(80.0, gw.written.single().weightKg, 0.0)
    }

    @Test fun staleExpectedEntryIdDoesNotDeleteAnything() {
        val gw = Gw(entriesFor(1, 2, 3, 4, 5)); val core = setup(gw)
        // Eski kompozisyondan kalan tik: dokunulan satir baska kayitliydi, arada siralar kaydi.
        core.removeExtraSet(k(3), bench, 5)
        Thread.sleep(200)
        assertTrue(gw.deleted.isEmpty())
        assertEquals(5, core.rows.value.size)
    }

    @Test fun bulkEntryIsNeverDeletedAndUserIsNotified() {
        val gw = Gw(listOf(e(1, sets = 3), e(4, sets = 2), e(5)))
        val core = setup(gw)
        core.removeExtraSet(k(3), bench, 4)
        Thread.sleep(200)
        assertTrue(gw.deleted.isEmpty())
        assertEquals(listOf(SetNotice.NOT_SINGLE), gw.notices)
        assertEquals(5, core.rows.value.size)
    }

    @Test fun planRowsCannotBeRemoved() {
        val gw = Gw(entriesFor(1, 2, 3, 4, 5)); val core = setup(gw)
        core.removeExtraSet(k(1), bench, null)
        assertEquals(5, core.rows.value.size)
        assertTrue(gw.deleted.isEmpty())
    }

    @Test fun removalWhileAnotherRowIsBusyIsRefused() {
        val gw = Gw(entriesFor(1, 2, 3, 4, 5)); val core = setup(gw)
        core.pendingRows += k(4) // isaretleme yaziliyor
        core.removeExtraSet(k(3), bench, 4)
        assertEquals(listOf(SetNotice.BUSY), gw.notices)
        assertEquals(5, core.rows.value.size)
    }

    @Test fun unloadedEntriesDeleteNothingForMarkedRow() {
        val gw = Gw(null); val core = setup(gw)
        core.removeExtraSet(k(3), bench, 4)
        assertEquals(listOf(SetNotice.NOT_LOADED), gw.notices)
        assertEquals(5, core.rows.value.size)
    }
}
