package com.emir.gym.ui

import com.emir.gym.assistant.AssistantConfig
import com.emir.gym.assistant.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceInputTest {
    @Test fun intentParametersAreFixed() {
        val e = VoiceInput.extras("Konuş…")
        assertEquals("free_form", e["android.speech.extra.LANGUAGE_MODEL"])
        assertEquals("tr-TR", e["android.speech.extra.LANGUAGE"])
        assertEquals("tr-TR", e["android.speech.extra.LANGUAGE_PREFERENCE"])
        assertEquals("Konuş…", e["android.speech.extra.PROMPT"])
        assertEquals(5, e["android.speech.extra.MAX_RESULTS"])
        assertEquals(5, e.size)
    }

    @Test fun bestPicksFirstNonBlankCleanedSingleLine() {
        assertEquals("2 set chest press", VoiceInput.best(listOf("  ", "  2 set\n chest   press \n")))
        assertNull(VoiceInput.best(null))
        assertNull(VoiceInput.best(emptyList()))
        assertNull(VoiceInput.best(listOf("", " \n ")))
    }

    @Test fun cleanKeepsTurkishCase() {
        assertEquals("İyi Işık", VoiceInput.clean(" İyi\tIşık "))
    }

    @Test fun mergeIntoEmptyAndBlankField() {
        assertEquals(VoiceInput.Merge.Ok("merhaba"), VoiceInput.merge("", "merhaba", 100))
        assertEquals(VoiceInput.Merge.Ok("merhaba"), VoiceInput.merge("   ", "merhaba", 100))
    }

    @Test fun mergeAppendsWithSpaceAndNeverOverwrites() {
        assertEquals(VoiceInput.Merge.Ok("bugun 2 set 8 tekrar"), VoiceInput.merge("bugun", "2 set 8 tekrar", 100))
        // alan zaten bosluk/satir sonuyla bitiyorsa cift bosluk olmaz
        assertEquals(VoiceInput.Merge.Ok("bugun\nsu"), VoiceInput.merge("bugun\n", "su", 100))
        assertEquals(VoiceInput.Merge.Ok("a b"), VoiceInput.merge("a ", "b", 100))
    }

    @Test fun mergeEmptySpokenLeavesFieldAlone() {
        assertEquals(VoiceInput.Merge.Unchanged, VoiceInput.merge("abc", "  \n", 100))
    }

    @Test fun mergeTruncatesAtLimitAndRejectsWhenFull() {
        assertEquals(VoiceInput.Merge.Ok("abcde fgh"), VoiceInput.merge("abcde", "fgh", 9))
        assertEquals(VoiceInput.Merge.Truncated("abcde fg"), VoiceInput.merge("abcde", "fghij", 8))
        assertEquals(VoiceInput.Merge.NoRoom, VoiceInput.merge("abcde", "x", 5))
        assertEquals(VoiceInput.Merge.NoRoom, VoiceInput.merge("abcd", "x", 5)) // yalniz ayirici sigar
        assertEquals(VoiceInput.Merge.Truncated("abc"), VoiceInput.merge("", "abcdef", 3))
    }

    @Test fun autoSendOnlyWhenEnabledAndFits() {
        assertFalse(VoiceInput.shouldAutoSend(false, VoiceInput.Merge.Ok("x")))
        assertTrue(VoiceInput.shouldAutoSend(true, VoiceInput.Merge.Ok("x")))
        assertFalse(VoiceInput.shouldAutoSend(true, VoiceInput.Merge.Truncated("x")))
        assertFalse(VoiceInput.shouldAutoSend(true, VoiceInput.Merge.NoRoom))
        assertFalse(VoiceInput.shouldAutoSend(true, VoiceInput.Merge.Unchanged))
    }

    @Test fun autoSendDefaultIsOff() {
        val cfg = AssistantConfig(ProviderId.GEMINI, "m", "low", "", false, true, false, null)
        assertFalse(cfg.voiceAutoSend)
        val o = VoiceInput.process("", listOf("merhaba"), cfg.voiceAutoSend, 100)
        assertEquals("merhaba", o.draft)
        assertFalse(o.send)
    }

    @Test fun processCancelledOrEmptyDoesNothing() {
        for (r in listOf(null, emptyList(), listOf(" ", "\n"))) {
            val o = VoiceInput.process("elde var", r, true, 100)
            assertEquals(VoiceInput.Outcome("elde var", null, false), o)
        }
    }

    @Test fun processAppendsAndAutoSends() {
        val o = VoiceInput.process("bugun", listOf("2 set"), true, 100)
        assertEquals(VoiceInput.Outcome("bugun 2 set", null, true), o)
    }

    @Test fun processWarnsOnLongText() {
        assertEquals(VoiceInput.Outcome("abc d", VoiceInput.Warn.TOO_LONG, false), VoiceInput.process("abc", listOf("def"), true, 5))
        assertEquals(VoiceInput.Outcome("abcde", VoiceInput.Warn.NO_ROOM, false), VoiceInput.process("abcde", listOf("x"), true, 5))
    }

    @Test fun canStartNeedsConfiguredAndIdle() {
        assertTrue(VoiceInput.canStart(true, false))
        assertFalse(VoiceInput.canStart(true, true))
        assertFalse(VoiceInput.canStart(false, false))
    }

    @Test fun triggerFiresOnlyOnce() {
        val t = VoiceTrigger()
        assertFalse(t.consume())
        t.request()
        assertTrue(t.pending)
        assertTrue(t.consume())
        assertFalse(t.pending)
        assertFalse(t.consume()) // yeniden olusturma / geri donus: ikinci kez tetiklenmez
        t.request()
        assertTrue(t.consume())
    }
}
