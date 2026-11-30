package com.emir.gym.data

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemindersTest {
    private val s = ReminderSettings() // 10:00-21:00, 60 dk, 250 ml
    private fun at(h: Int, m: Int = 0, day: Int = 1) = LocalDateTime.of(2026, 12, day, h, m)

    @Test fun defaultsAreOffAndAsAgreed() {
        assertFalse(s.waterEnabled); assertFalse(s.weeklyEnabled); assertFalse(s.sleepEnabled); assertFalse(s.creatine)
        assertEquals(600, s.waterStartMin); assertEquals(1260, s.waterEndMin)
        assertEquals(60, s.waterIntervalMin); assertEquals(250, s.waterAmountMl)
        assertEquals(7, s.weeklyDay); assertEquals(1200, s.weeklyMin); assertEquals(1380, s.sleepMin)
        assertNull(ReminderRules.validate(s))
    }

    // ---- Zamanlama ----

    @Test fun nextReminderStepsAndDayBoundary() {
        assertEquals(at(10), ReminderLogic.nextReminder(at(9), s))
        assertEquals(at(11), ReminderLogic.nextReminder(at(10), s)) // tam slot: kesin sonraki
        assertEquals(at(11), ReminderLogic.nextReminder(at(10, 30), s))
        assertEquals(at(21), ReminderLogic.nextReminder(at(20, 59), s))
        assertEquals(at(10, day = 2), ReminderLogic.nextReminder(at(21), s)) // bitis dolu -> ertesi gun
        assertEquals(at(10, day = 2), ReminderLogic.nextReminder(at(23, 30), s))
        assertEquals(at(10), ReminderLogic.nextReminder(at(0, 5), s))
    }

    @Test fun nextReminderWithUnalignedEnd() {
        val w = s.copy(waterIntervalMin = 120) // 10,12,14,16,18,20; 22 > 21
        assertEquals(listOf(600, 720, 840, 960, 1080, 1200), ReminderLogic.waterSlots(w))
        assertEquals(at(10, day = 2), ReminderLogic.nextReminder(at(20, 30), w))
    }

    @Test fun nextReminderMonthEnd() {
        assertEquals(LocalDateTime.of(2027, 1, 1, 10, 0), ReminderLogic.nextReminder(LocalDateTime.of(2026, 12, 31, 22, 0), s))
    }

    @Test fun nextDailyAndWeekly() {
        assertEquals(at(23), ReminderLogic.nextDaily(at(22), 23 * 60))
        assertEquals(at(23, day = 2), ReminderLogic.nextDaily(at(23), 23 * 60))
        // 2026-12-01 Sali; Pazar 20:00 -> 2026-12-06
        assertEquals(LocalDateTime.of(2026, 12, 6, 20, 0), ReminderLogic.nextWeekly(at(9), 7, 1200))
        // Pazar 20:00'da kesin sonraki: 7 gun sonra
        assertEquals(LocalDateTime.of(2026, 12, 13, 20, 0), ReminderLogic.nextWeekly(LocalDateTime.of(2026, 12, 6, 20, 0), 7, 1200))
        assertEquals(LocalDateTime.of(2026, 12, 6, 21, 0), ReminderLogic.nextWeekly(LocalDateTime.of(2026, 12, 6, 20, 0), 7, 1260))
        // Sali 10:00'dan Sali icin gecmis saat -> gelecek hafta
        assertEquals(LocalDateTime.of(2026, 12, 8, 9, 0), ReminderLogic.nextWeekly(at(10), 2, 540))
    }

    @Test fun planIsNullWhenDisabled() {
        assertNull(ReminderPlan.next(ReminderKind.WATER, s, at(9)))
        assertNull(ReminderPlan.next(ReminderKind.WEEKLY, s, at(9)))
        assertNull(ReminderPlan.next(ReminderKind.SLEEP, s, at(9)))
        assertEquals(at(10), ReminderPlan.next(ReminderKind.WATER, s.copy(waterEnabled = true), at(9)))
        assertNotNull(ReminderPlan.next(ReminderKind.SLEEP, s.copy(sleepEnabled = true), at(9)))
    }

    // ---- Akilli atlama ----

    @Test fun smartSkip() {
        val goal = 3000
        // 15:30 = pencerenin yarisi -> beklenen 1500
        val mid = 15 * 60 + 30
        assertEquals(WaterDecision.SHOW, ReminderLogic.waterDecision(mid, s, 1400, goal))
        assertEquals(WaterDecision.SHOW, ReminderLogic.waterDecision(mid, s, 1500, goal))
        assertEquals(WaterDecision.SKIP_AHEAD, ReminderLogic.waterDecision(mid, s, 1501, goal))
        assertEquals(WaterDecision.SKIP_DONE, ReminderLogic.waterDecision(mid, s, 3000, goal))
        assertEquals(WaterDecision.SHOW, ReminderLogic.waterDecision(600, s, 0, goal)) // baslangic: beklenen 0
        assertEquals(WaterDecision.SKIP_AHEAD, ReminderLogic.waterDecision(600, s, 1, goal))
        assertEquals(WaterDecision.SHOW, ReminderLogic.waterDecision(1260, s, 2999, goal)) // bitis: beklenen %100
        assertEquals(WaterDecision.SKIP_OUTSIDE, ReminderLogic.waterDecision(9 * 60, s, 0, goal))
        assertEquals(WaterDecision.SKIP_OUTSIDE, ReminderLogic.waterDecision(21 * 60 + 1, s, 0, goal))
    }

    @Test fun expectedFractionIsLinear() {
        assertEquals(0.0, ReminderLogic.expectedFraction(600, 600, 1260), 1e-9)
        assertEquals(0.5, ReminderLogic.expectedFraction(930, 600, 1260), 1e-9)
        assertEquals(1.0, ReminderLogic.expectedFraction(1300, 600, 1260), 1e-9)
    }

    // ---- Otomatik miktar ----

    @Test fun autoAmountExamples() {
        assertTrue(s.waterAuto)
        assertEquals(12, ReminderLogic.remainingSlots(600, s)) // 10..21
        assertEquals(300, ReminderLogic.suggestedAmount(600, s, 0, 4000)) // 3600/12 = 300
        assertEquals(250, ReminderLogic.suggestedAmount(600, s, 0, 3500)) // 3150/12 = 262 -> 250
    }

    @Test fun autoAmountAdaptsToGoalChangeAndSkips() {
        // 15:00: kalan slot 15..21 = 7
        assertEquals(7, ReminderLogic.remainingSlots(900, s))
        assertEquals(7, ReminderLogic.remainingSlots(907, s)) // gec teslim ayni slot
        assertEquals(300, ReminderLogic.suggestedAmount(900, s, 1000, 3500)) // 2150/7 = 307
        assertEquals(350, ReminderLogic.suggestedAmount(900, s, 1000, 4000)) // sauna kaydi: hedef artti, 2600/7 = 371
        // Atlanan slotlar yuzunden kalan sayi azalir: 20:00'da 2 slot
        assertEquals(2, ReminderLogic.remainingSlots(1200, s))
        assertEquals(400, ReminderLogic.suggestedAmount(1200, s, 2800, 4000)) // 800/2
        assertEquals(12, ReminderLogic.remainingSlots(9 * 60, s)) // pencere oncesi: ilk slot
    }

    @Test fun autoAmountRoundingAndBounds() {
        assertNull(ReminderLogic.suggestedAmount(1260, s, 3600, 4000)) // ihtiyac 0 -> gosterilmez
        assertNull(ReminderLogic.suggestedAmount(1260, s, 3900, 4000))
        assertEquals(100, ReminderLogic.suggestedAmount(1260, s, 3550, 4000)) // 50 -> alt sinir 100
        assertEquals(1000, ReminderLogic.suggestedAmount(1260, s, 0, 6000)) // 5400 -> ust sinir
        assertEquals(150, ReminderLogic.suggestedAmount(1260, s, 3450, 4000)) // 150 tam
        assertEquals(200, ReminderLogic.suggestedAmount(1260, s, 3410, 4000)) // 190 -> 200
    }

    // ---- Hedef (toplamsal) ----

    @Test fun waterTargetIsAdditive() {
        assertEquals(2500, WaterTarget.goal(2500, false, false, false).totalMl)
        assertEquals(3000, WaterTarget.goal(2500, true, false, false).totalMl)
        assertEquals(3000, WaterTarget.goal(2500, false, true, false).totalMl)
        assertEquals(3000, WaterTarget.goal(2500, false, false, true).totalMl)
        assertEquals(4000, WaterTarget.goal(2500, true, true, true).totalMl)
        val g = WaterTarget.goal(2500, true, true, false)
        assertEquals(3500, g.totalMl)
        assertEquals("Bugünün hedefi: 3500 ml (temel 2500 + kreatin 500 + sauna 500)", WaterTarget.describe(g))
    }

    @Test fun waterTargetIsCapped() {
        assertEquals(6000, WaterTarget.goal(5500, true, true, true).totalMl)
        assertEquals(7000, WaterTarget.goal(7000, true, true, true).totalMl) // temel ustu ek verilmez
    }

    @Test fun waterTargetForDayUsesThatDaysActivities() {
        val acts = listOf(
            ActivityLog(1, 5, ActivityType.SAUNA, 20),
            ActivityLog(2, 5, ActivityType.YUZME, 30),
            ActivityLog(3, 5, ActivityType.BUHAR, 10),
            ActivityLog(4, 6, ActivityType.SAUNA, 20),
        )
        assertEquals(3500, WaterTarget.forDay(2500, false, 5, acts).totalMl)
        assertEquals(3000, WaterTarget.forDay(2500, false, 6, acts).totalMl)
        assertEquals(2500, WaterTarget.forDay(2500, false, 7, acts).totalMl)
    }

    // ---- Dogrulama ----

    @Test fun validation() {
        assertNull(ReminderRules.validate(s.copy(waterIntervalMin = 30)))
        assertNull(ReminderRules.validate(s.copy(waterIntervalMin = 360)))
        assertNotNull(ReminderRules.validate(s.copy(waterIntervalMin = 29)))
        assertNotNull(ReminderRules.validate(s.copy(waterIntervalMin = 361)))
        assertNull(ReminderRules.validate(s.copy(waterAmountMl = 100)))
        assertNull(ReminderRules.validate(s.copy(waterAmountMl = 1000)))
        assertNotNull(ReminderRules.validate(s.copy(waterAmountMl = 99)))
        assertNotNull(ReminderRules.validate(s.copy(waterAmountMl = 1001)))
        assertNotNull(ReminderRules.validate(s.copy(waterStartMin = 600, waterEndMin = 600)))
        assertNotNull(ReminderRules.validate(s.copy(waterStartMin = 700, waterEndMin = 600)))
        assertNotNull(ReminderRules.validate(s.copy(weeklyDay = 8)))
        assertNotNull(ReminderRules.validate(s.copy(sleepMin = 1440)))
    }

    // ---- Eylem tekrari ----

    private class MemStore : TokenStore {
        var v: Long? = null
        override fun last() = v
        override fun put(token: Long) { v = token }
        override fun clear() { v = null }
    }

    @Test fun actionIsIdempotentPerToken() {
        val st = MemStore()
        assertTrue(ActionDedup.claim(st, 100))
        assertFalse(ActionDedup.claim(st, 100))
        assertTrue(ActionDedup.claim(st, 101))
        ActionDedup.release(st, 101)
        assertTrue(ActionDedup.claim(st, 101)) // basarisiz yazma sonrasi yeniden denenebilir
    }

    @Suppress("unused") private val d = LocalDate.of(2026, 12, 1)
}
