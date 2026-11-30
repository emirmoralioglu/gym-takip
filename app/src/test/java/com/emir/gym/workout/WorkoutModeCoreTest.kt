package com.emir.gym.workout

import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.workout.WorkoutModeCore.ActionKind
import com.emir.gym.workout.WorkoutModeCore.Next
import com.emir.gym.workout.WorkoutModeCore.SetDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutModeCoreTest {
    private val day = 20000L
    private fun ex(id: Long, name: String, sets: Int = 3, reps: Int = 8) =
        PlanExercise(id = id, weekday = 1, position = id.toInt(), name = name, muscleGroup = "GOGUS", sets = sets, targetReps = reps)
    private fun entry(id: Long, name: String, kg: Double, sets: Int = 1, d: Long = day, reps: Int = 8) =
        WorkoutEntry(id, d, name, sets, reps, kg)
    private val plan = listOf(ex(1, "Bench press"), ex(2, "Barbell row", sets = 2))
    private val state = SessionState(active = true, epochDay = day, weekday = 1, seq = 5, startedAtMs = 0, lastEventMs = 0)

    private fun pending(n: Next) = (n as Next.Pending).ready

    @Test fun firstSetOfFirstExercise() {
        val r = pending(WorkoutModeCore.next(plan, listOf(entry(1, "Bench press", 60.0, d = day - 7)), day, emptySet()))
        assertEquals("Bench press", r.exercise.name)
        assertEquals(1, r.setNumber); assertEquals(3, r.totalSets)
        assertEquals(60.0, r.kg!!, 0.0); assertEquals(8, r.reps)
    }

    @Test fun nextSetCountsTodaysEntriesCaseFolded() {
        val es = listOf(entry(1, "BENCH PRESS", 60.0), entry(2, "bench press", 62.5))
        val r = pending(WorkoutModeCore.next(plan, es, day, emptySet()))
        assertEquals(3, r.setNumber)
        assertEquals(62.5, r.kg!!, 0.0) // bugunku son kayit
    }

    @Test fun completedExerciseMovesToNext() {
        val es = listOf(entry(1, "Bench press", 60.0), entry(2, "Bench press", 60.0), entry(3, "Bench press", 60.0))
        val r = pending(WorkoutModeCore.next(plan, es, day, emptySet()))
        assertEquals("Barbell row", r.exercise.name)
        assertEquals(1, r.setNumber)
    }

    @Test fun bulkEntryCountsAllSets() {
        val es = listOf(entry(1, "Bench press", 60.0, sets = 3))
        assertEquals("Barbell row", pending(WorkoutModeCore.next(plan, es, day, emptySet())).exercise.name)
        // fazla toplu kayit (ekstra) da tamam sayilir
        val over = listOf(entry(1, "Bench press", 60.0, sets = 5))
        assertEquals("Barbell row", pending(WorkoutModeCore.next(plan, over, day, emptySet())).exercise.name)
    }

    @Test fun extraSetsDoNotPushOtherExercises() {
        val es = (1L..4L).map { entry(it, "Bench press", 60.0) } // plan 3, 4 yazilmis
        assertEquals("Barbell row", pending(WorkoutModeCore.next(plan, es, day, emptySet())).exercise.name)
    }

    @Test fun otherDaysEntriesDoNotCount() {
        val es = listOf(entry(1, "Bench press", 60.0, d = day - 1), entry(2, "Bench press", 60.0, d = day + 1))
        assertEquals(1, pending(WorkoutModeCore.next(plan, es, day, emptySet())).setNumber)
    }

    @Test fun allDoneAndEmptyPlan() {
        val es = listOf(entry(1, "Bench press", 60.0, sets = 3), entry(2, "Barbell row", 40.0, sets = 2))
        assertEquals(Next.AllDone, WorkoutModeCore.next(plan, es, day, emptySet()))
        assertEquals(Next.NoWorkout, WorkoutModeCore.next(emptyList(), es, day, emptySet()))
    }

    @Test fun skippedExerciseIsPassedAndNothingWritten() {
        val s = WorkoutModeCore.onSkip(state, 5, plan, emptyList(), 100)!!
        assertEquals(6, s.seq)
        assertEquals("Barbell row", pending(WorkoutModeCore.next(plan, emptyList(), day, s.skipped)).exercise.name)
        val s2 = WorkoutModeCore.onSkip(s, 6, plan, emptyList(), 200)!!
        assertEquals(Next.AllDone, WorkoutModeCore.next(plan, emptyList(), day, s2.skipped))
        assertNull(WorkoutModeCore.onSkip(s2, 7, plan, emptyList(), 300)) // atlanacak hareket kalmadi
    }

    @Test fun skipWithStaleSeqIsIgnored() {
        assertNull(WorkoutModeCore.onSkip(state, 4, plan, emptyList(), 1))
    }

    @Test fun kgFromTodayThenHistoryThenUnknown() {
        assertEquals(50.0, WorkoutModeCore.resolveKg("Bench press", listOf(entry(1, "Bench press", 50.0, d = day - 3)), day)!!, 0.0)
        // bugunku kayit gecmisi yener (id'si daha kucuk olsa da tarih ustun degil; bugunku son kayit)
        val es = listOf(entry(9, "Bench press", 50.0, d = day - 3), entry(2, "Bench press", 55.0), entry(3, "Bench press", 57.5))
        assertEquals(57.5, WorkoutModeCore.resolveKg("Bench press", es, day)!!, 0.0)
        assertNull(WorkoutModeCore.resolveKg("Bench press", emptyList(), day))
        // 0 kg ve gelecek tarihli kayit sayilmaz
        assertNull(WorkoutModeCore.resolveKg("Bench press", listOf(entry(1, "Bench press", 0.0), entry(2, "Bench press", 80.0, d = day + 2)), day))
    }

    @Test fun setDoneWritesOneSingleEntry() {
        val es = listOf(entry(1, "Bench press", 60.0, d = day - 7))
        val d = WorkoutModeCore.onSetDone(state, 5, plan, es) as SetDecision.Write
        assertEquals(1, d.entry.sets); assertEquals(8, d.entry.reps); assertEquals(60.0, d.entry.weightKg, 0.0)
        assertEquals(day, d.entry.epochDay); assertEquals("Bench press", d.entry.exercise); assertEquals("GOGUS", d.entry.muscleGroup)
        assertEquals(0L, d.entry.id)
    }

    @Test fun unknownKgNeverWrites() {
        assertEquals(SetDecision.NeedKg, WorkoutModeCore.onSetDone(state, 5, plan, emptyList()))
        // sadece 0 kg gecmisi de bilinmiyor sayilir
        assertEquals(SetDecision.NeedKg, WorkoutModeCore.onSetDone(state, 5, plan, listOf(entry(1, "Bench press", 0.0, d = day - 1))))
    }

    @Test fun staleOrDuplicateSeqIsIgnored() {
        val es = listOf(entry(1, "Bench press", 60.0, d = day - 7))
        assertEquals(SetDecision.Ignore, WorkoutModeCore.onSetDone(state, 4, plan, es))
        assertEquals(SetDecision.Ignore, WorkoutModeCore.onSetDone(state, 6, plan, es))
        assertEquals(SetDecision.Ignore, WorkoutModeCore.onSetDone(state.copy(active = false), 5, plan, es))
        // yazimdan sonra seq artar: ayni eylem ikinci kez yok sayilir
        val after = WorkoutModeCore.afterWrite(state, 10)
        assertEquals(6, after.seq)
        assertEquals(SetDecision.Ignore, WorkoutModeCore.onSetDone(after, 5, plan, es))
    }

    @Test fun nothingLeftWhenAllDone() {
        val es = listOf(entry(1, "Bench press", 60.0, sets = 3), entry(2, "Barbell row", 40.0, sets = 2))
        assertEquals(SetDecision.NothingLeft, WorkoutModeCore.onSetDone(state, 5, plan, es))
    }

    @Test fun invalidWeightFromHistoryIsRejectedByFormLimits() {
        val es = listOf(entry(1, "Bench press", 5000.0, d = day - 1))
        assertTrue(WorkoutModeCore.onSetDone(state, 5, plan, es) is SetDecision.Invalid)
    }

    @Test fun addRestNeedsRunningRestAndSeq() {
        assertNull(WorkoutModeCore.onAddRest(state, 5, restRunning = false, nowMs = 1))
        assertNull(WorkoutModeCore.onAddRest(state, 4, restRunning = true, nowMs = 1))
        assertEquals(6, WorkoutModeCore.onAddRest(state, 5, true, 1)!!.seq)
    }

    @Test fun actionsPerState() {
        val known = Next.Pending(WorkoutModeCore.Ready(plan[0], 1, 3, 60.0, 8))
        val unknown = Next.Pending(WorkoutModeCore.Ready(plan[0], 1, 3, null, 8))
        assertEquals(listOf(ActionKind.SET_DONE, ActionKind.SKIP, ActionKind.FINISH), WorkoutModeCore.actions(known, false))
        assertEquals(listOf(ActionKind.SET_DONE, ActionKind.ADD30, ActionKind.FINISH), WorkoutModeCore.actions(known, true))
        assertEquals(listOf(ActionKind.OPEN_APP, ActionKind.SKIP, ActionKind.FINISH), WorkoutModeCore.actions(unknown, false))
        assertFalse(ActionKind.SET_DONE in WorkoutModeCore.actions(unknown, true))
        assertEquals(listOf(ActionKind.FINISH, ActionKind.OPEN_APP), WorkoutModeCore.actions(Next.AllDone, false))
        assertTrue(WorkoutModeCore.actions(known, true).size <= 3)
    }

    @Test fun startableOnlyOnWeightDayWithMoves() {
        assertTrue(WorkoutModeCore.startable(PlanDay(1, "A", PlanDayType.AGIRLIK), plan))
        assertFalse(WorkoutModeCore.startable(PlanDay(1, "Yuzme", PlanDayType.YUZME), plan))
        assertFalse(WorkoutModeCore.startable(PlanDay(1, "Dinlenme", PlanDayType.DINLENME), emptyList()))
        assertFalse(WorkoutModeCore.startable(PlanDay(1, "A", PlanDayType.AGIRLIK), emptyList()))
        assertFalse(WorkoutModeCore.startable(null, plan))
    }

    @Test fun autoEndOnDayChangeOrFourHours() {
        val s = state.copy(lastEventMs = 1_000)
        assertFalse(WorkoutModeCore.shouldAutoEnd(s, 1_000 + WorkoutModeCore.AUTO_END_MS - 1, day))
        assertTrue(WorkoutModeCore.shouldAutoEnd(s, 1_000 + WorkoutModeCore.AUTO_END_MS, day))
        assertTrue(WorkoutModeCore.shouldAutoEnd(s, 2_000, day + 1))
        assertFalse(WorkoutModeCore.shouldAutoEnd(s.copy(active = false), 2_000, day + 1))
    }

    @Test fun contentKeyChangesWithSetAndRest() {
        val a = Next.Pending(WorkoutModeCore.Ready(plan[0], 1, 3, 60.0, 8))
        val b = Next.Pending(WorkoutModeCore.Ready(plan[0], 2, 3, 60.0, 8))
        assertFalse(WorkoutModeCore.contentKey(a, false) == WorkoutModeCore.contentKey(b, false))
        assertFalse(WorkoutModeCore.contentKey(a, false) == WorkoutModeCore.contentKey(a, true))
    }
}
