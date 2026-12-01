package com.emir.gym.ui

import com.emir.gym.data.WaterLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterUndoLogicTest {
    private fun w(id: Long, day: Long, ml: Int) = WaterLog(id, day, ml)

    private class FakeStore(var t: UndoToken? = null) : UndoStore {
        override fun get() = t
        override fun set(t: UndoToken) { this.t = t }
        override fun clear() { t = null }
    }

    @Test fun lastIsHighestIdOfThatDayOnly() {
        // 100 numarali kayit baska gunde: bugunun (10) son kaydi 3 olmali.
        val logs = listOf(w(1, 10, 250), w(3, 10, 500), w(2, 10, 250), w(9, 11, 1000))
        assertEquals(3L, WaterUndoLogic.lastOfDay(logs, 10)?.id)
        assertEquals(9L, WaterUndoLogic.lastOfDay(logs, 11)?.id)
    }

    @Test fun noRecordTodayMeansNothingToUndo() {
        assertNull(WaterUndoLogic.lastOfDay(listOf(w(5, 9, 250)), 10))
        assertNull(WaterUndoLogic.lastOfDay(emptyList(), 10))
    }

    @Test fun summaryCountsAndSumsOneDay() {
        val logs = listOf(w(1, 10, 250), w(2, 10, 500), w(3, 11, 1000))
        assertEquals(WaterSummary(2, 750), WaterUndoLogic.summary(logs, 10))
        assertTrue(WaterUndoLogic.summary(logs, 12).isEmpty)
    }

    @Test fun resetProceedsOnlyWhenSummaryMatches() {
        val shown = WaterSummary(2, 750)
        assertEquals(WaterResetDecision.Proceed, WaterUndoLogic.decideReset(shown, WaterSummary(2, 750)))
        assertEquals(WaterResetDecision.Mismatch(WaterSummary(3, 1000)), WaterUndoLogic.decideReset(shown, WaterSummary(3, 1000)))
        // Sayi ayni, ml farkli (duzenleme): yine uyusmazlik.
        assertTrue(WaterUndoLogic.decideReset(shown, WaterSummary(2, 800)) is WaterResetDecision.Mismatch)
        assertTrue(WaterUndoLogic.decideReset(shown, WaterSummary(0, 0)) is WaterResetDecision.Mismatch)
    }

    @Test fun undoClaimIsOnlyForItsOwnTokenAndOnlyOnce() {
        val s = FakeStore(UndoToken(token = 42, recordId = 7))
        assertNull(WaterUndoLogic.claimUndo(s, 41))
        assertEquals(UndoToken(42, 7), s.t)
        assertEquals(7L, WaterUndoLogic.claimUndo(s, 42))
        assertNull(WaterUndoLogic.claimUndo(s, 42)) // cift tiklama
    }

    @Test fun undoClaimIgnoresZeroTokenAndEmptyStore() {
        assertNull(WaterUndoLogic.claimUndo(FakeStore(), 5))
        assertNull(WaterUndoLogic.claimUndo(FakeStore(UndoToken(0, 3)), 0))
    }

    @Test fun restoreAllowsRetryButNeverOverwritesNewer() {
        val s = FakeStore(UndoToken(1, 1))
        WaterUndoLogic.claimUndo(s, 1)
        WaterUndoLogic.restoreUndo(s, UndoToken(1, 1))
        assertEquals(1L, WaterUndoLogic.claimUndo(s, 1))
        s.t = UndoToken(2, 2)
        WaterUndoLogic.restoreUndo(s, UndoToken(1, 1))
        assertEquals(UndoToken(2, 2), s.t)
    }
}
