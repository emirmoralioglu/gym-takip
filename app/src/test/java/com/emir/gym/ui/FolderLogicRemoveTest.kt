package com.emir.gym.ui

import com.emir.gym.data.PlanExercise
import com.emir.gym.data.PlanLogic
import com.emir.gym.data.WorkoutEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Ekstra set satirini silme: karar, yeniden numaralandirma ve reconcile uyumu. */
class FolderLogicRemoveTest {
    private val mon = LocalDate.of(2024, 1, 1)
    private val day = mon.toEpochDay()
    private val bench = PlanExercise(id = 7, weekday = 1, position = 0, name = "Bench press", muscleGroup = "GOGUS", sets = 3)
    private val other = PlanExercise(id = 8, weekday = 1, position = 1, name = "Seated cable row", muscleGroup = "SIRT", sets = 3)

    private fun e(id: Long, name: String = "Bench press", sets: Int = 1, reps: Int = 8, kg: Double = 60.0, d: Long = day) =
        WorkoutEntry(id, d, name, sets, reps, kg)

    private fun k(i: Int, p: PlanExercise = bench) = RowKey(p.id, day, i)

    private fun blank() = RowState("", "8")

    // --- hangi satir ekstra ---
    @Test fun planRowsAreNotExtra() {
        assertFalse(FolderLogic.isExtraRow(0, 3))
        assertFalse(FolderLogic.isExtraRow(2, 3))
        assertTrue(FolderLogic.isExtraRow(3, 3))
        assertTrue(FolderLogic.isExtraRow(4, 3))
    }

    @Test fun bulkEntryShrinksPlanRows() {
        // 2 setlik toplu kayit varken plan satiri 1 tane (0); 1. indeksten sonrasi ekstra.
        assertFalse(FolderLogic.isExtraRow(0, 3, bulkSets = 2))
        assertTrue(FolderLogic.isExtraRow(1, 3, bulkSets = 2))
        // Toplu kayit plani doldurduysa her satir ekstradir (silinebilir tek setlik).
        assertTrue(FolderLogic.isExtraRow(0, 3, bulkSets = 3))
    }

    @Test fun bulkSetsCountsOnlySameExerciseSameDay() {
        val list = listOf(e(1, sets = 3), e(2, sets = 1), e(3, name = "Seated cable row", sets = 4), e(4, sets = 2, d = day - 7))
        assertEquals(3, FolderLogic.bulkSets(list, "Bench press", day))
        assertEquals(4, FolderLogic.bulkSets(list, "Seated cable row", day))
    }

    // --- silme karari ---
    @Test fun unmarkedRowDeletesNoEntry() {
        assertEquals(FolderLogic.RemoveDecision.RowOnly, FolderLogic.removeDecision(blank(), listOf(e(1)), day, bench))
    }

    @Test fun markedSingleRowDeletesItsBoundEntry() {
        val entry = e(5)
        val d = FolderLogic.removeDecision(RowState("60", "8", 5), listOf(entry), day, bench)
        assertEquals(FolderLogic.RemoveDecision.DeleteEntryAndRow(entry), d)
    }

    @Test fun bulkEntryIsNeverDeleted() {
        val bulk = e(5, sets = 3)
        assertEquals(FolderLogic.RemoveDecision.NotSingle, FolderLogic.removeDecision(RowState("60", "8", 5), listOf(bulk), day, bench))
    }

    @Test fun entryOfAnotherDayOrExerciseIsNeverDeleted() {
        assertEquals(FolderLogic.RemoveDecision.NotSingle, FolderLogic.removeDecision(RowState("60", "8", 5), listOf(e(5, d = day - 7)), day, bench))
        assertEquals(FolderLogic.RemoveDecision.NotSingle, FolderLogic.removeDecision(RowState("60", "8", 5), listOf(e(5, name = "Seated cable row")), day, bench))
    }

    @Test fun notLoadedOrMissingDeletesNothing() {
        assertEquals(FolderLogic.RemoveDecision.NotLoaded, FolderLogic.removeDecision(RowState("60", "8", 5), null, day, bench))
        assertEquals(FolderLogic.RemoveDecision.NotLoaded, FolderLogic.removeDecision(RowState("60", "8", 5), emptyList(), day, bench))
        assertEquals(FolderLogic.RemoveDecision.Missing, FolderLogic.removeDecision(null, listOf(e(5)), day, bench))
    }

    // --- yeniden numaralandirma ---
    @Test fun removeRowShiftsLaterRowsDownKeepingBindings() {
        val rows = linkedMapOf(
            k(0) to RowState("60", "8", 1), k(1) to RowState("62", "8", 2), k(2) to blank(),
            k(3) to RowState("50", "10", 4), k(4) to RowState("45", "10", 5),
        )
        val out = FolderLogic.removeRow(rows, k(3))
        assertEquals(listOf(0, 1, 2, 3), out.keys.map { it.index })
        assertEquals(5L, out.getValue(k(3)).entryId) // eski 4. satir 3'e kaydi, baglantisi korundu
        assertEquals(5, rows.size) // girdi harita degismez
    }

    @Test fun removeRowLeavesOtherExercisesAndDaysAlone() {
        val rows = linkedMapOf(
            k(0) to blank(), k(1) to blank(), k(2) to blank(), k(3) to blank(),
            k(0, other) to blank(), k(3, other) to RowState("1", "1", 9),
            RowKey(bench.id, day - 7, 3) to RowState("1", "1", 8),
        )
        val out = FolderLogic.removeRow(rows, k(1))
        assertEquals(rows.size - 1, out.size)
        assertEquals(9L, out.getValue(k(3, other)).entryId)
        assertEquals(8L, out.getValue(RowKey(bench.id, day - 7, 3)).entryId)
        assertEquals(listOf(0, 1, 2), out.keys.filter { it.planId == bench.id && it.epochDay == day }.map { it.index })
    }

    @Test fun removeUnknownKeyIsNoOp() {
        val rows = mapOf(k(0) to blank())
        assertEquals(rows, FolderLogic.removeRow(rows, k(5)))
    }

    @Test fun shiftedKeyMatchesRemoveRow() {
        assertNull(FolderLogic.shiftedKey(k(3), k(3)))
        assertEquals(k(3), FolderLogic.shiftedKey(k(4), k(3)))
        assertEquals(k(2), FolderLogic.shiftedKey(k(2), k(3)))
        assertEquals(k(4, other), FolderLogic.shiftedKey(k(4, other), k(3)))
    }

    // --- reconcile ile uyum ---
    @Test fun reconcileAfterRemovingMarkedExtraDoesNotResurrectIt() {
        // 3 plan seti + 2 ekstra, hepsi isaretli (5 kayit). 4. satir (index 3) silinir.
        val entries = (1L..5L).map { e(it, reps = 8, kg = 60.0 + it) }
        val rows = (0..4).associate { k(it) to RowState(FolderLogic.kgText(61.0 + it), "8", it + 1L) }
        val afterRows = FolderLogic.removeRow(rows, k(3))
        val afterEntries = entries.filter { it.id != 4L }
        val rec = FolderLogic.reconcile(afterRows, listOf(bench), day, afterEntries)
        assertEquals(4, rec.size)
        assertEquals(listOf(1L, 2L, 3L, 5L), rec.toSortedMap(compareBy { it.index }).values.map { it.entryId })
        // Akis henuz guncellenmeden (silinen kayit hala listede) deletedIds ile yeniden baglanmaz.
        val stale = FolderLogic.reconcile(afterRows, listOf(bench), day, entries, ignoreIds = setOf(4L))
        assertEquals(4, stale.size)
        assertTrue(stale.values.none { it.entryId == 4L })
    }

    @Test fun reconcileKeepsUnmarkedExtraRowsAfterRemoval() {
        val rows = linkedMapOf(k(0) to blank(), k(1) to blank(), k(2) to blank(), k(3) to RowState("5", "8"), k(4) to RowState("6", "8"))
        val after = FolderLogic.removeRow(rows, k(3))
        val rec = FolderLogic.reconcile(after, listOf(bench), day, emptyList())
        assertEquals(4, rec.size)
        assertEquals("6", rec.getValue(k(3)).kg)
    }

    @Test fun removingLastExtraReturnsToPlanCount() {
        val rows = linkedMapOf(k(0) to blank(), k(1) to blank(), k(2) to blank(), k(3) to blank())
        val rec = FolderLogic.reconcile(FolderLogic.removeRow(rows, k(3)), listOf(bench), day, emptyList())
        assertEquals(3, rec.size)
    }

    // --- ilerleme (x/3) kayitlardan hesaplandigi icin silme sonrasi dogru ---
    @Test fun progressDropsAfterEntryDeleted() {
        val before = (1L..4L).map { e(it) }
        assertEquals(4, PlanLogic.exerciseProgress(bench, mon, before).doneSets)
        val after = before.filter { it.id != 4L }
        assertEquals(3, PlanLogic.exerciseProgress(bench, mon, after).doneSets)
    }
}
