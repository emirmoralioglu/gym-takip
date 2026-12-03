package com.emir.gym.data

import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hafizada plan + sablon tablolari; transaction hata verince anlik goruntuye doner. Gecmis kayitlari da tutar. */
private class FakeStore : PlanTemplateStore {
    var days: List<PlanDay> = DefaultPlan.days
    var exercises: List<PlanExercise> = DefaultPlan.exercises
    var templates: List<PlanTemplate> = emptyList()
    var history: List<String> = listOf("20000|Bench press|3x8@60", "20001|Squat|5x5@100")
    private var nextId = 1L
    var failOnReplace = false
    var gate: CompletableDeferred<Unit>? = null
    var transactions = 0

    override suspend fun <T> inTransaction(block: suspend () -> T): T {
        transactions++
        val d = days; val e = exercises; val t = templates; val n = nextId
        try {
            return block()
        } catch (x: Throwable) {
            days = d; exercises = e; templates = t; nextId = n
            throw x
        }
    }

    override suspend fun readPlan() = days to exercises
    override suspend fun templates() = templates.sortedWith(compareByDescending<PlanTemplate> { it.createdAt }.thenByDescending { it.id })
    override suspend fun insert(t: PlanTemplate): Long { val id = nextId++; templates = templates + t.copy(id = id); return id }
    override suspend fun delete(id: Long): Boolean { val had = templates.any { it.id == id }; templates = templates.filter { it.id != id }; return had }
    override suspend fun rename(id: Long, name: String): Boolean {
        val had = templates.any { it.id == id }
        templates = templates.map { if (it.id == id) it.copy(name = name) else it }
        return had
    }
    override suspend fun replacePlan(days: List<PlanDay>, exercises: List<PlanExercise>) {
        gate?.await()
        this.days = emptyList(); this.exercises = emptyList() // yarim hal: once silinir
        if (failOnReplace) throw IllegalStateException("sahte hata")
        this.days = days; this.exercises = exercises
    }
}

class PlanTemplateServiceTest {
    private val zone = ZoneId.of("UTC")
    private var clock = 1_700_000_000_000L // 14.11.2023 22:13 UTC
    private fun svc(store: FakeStore, active: Boolean = false) =
        PlanTemplateService(store, { active }, { clock.also { clock += 60_000 } }, zone)

    private val full = BuiltInTemplates.byId("full_body_3")!!.data

    @Test fun applyBacksUpCurrentPlanThenReplaces() = runBlocking {
        val store = FakeStore()
        val out = svc(store).apply(full)
        assertEquals(ApplyOutcome.Applied("Önceki plan (14.11.2023 22:13)"), out)
        // Yeni plan sablonla ayni
        val (d, e) = PlanTemplateLogic.toPlan(full)
        assertEquals(d, store.days)
        assertEquals(e, store.exercises)
        // Yedek: eski plan, sablon olarak okunup geri uygulanabilir
        val backup = store.templates.single()
        val data = (PlanTemplateCodec.decode(backup.json) as DecodeResult.Ok).data
        val (od, oe) = PlanTemplateLogic.toPlan(data)
        assertEquals(DefaultPlan.days, od)
        assertEquals(DefaultPlan.exercises, oe)
    }

    @Test fun historyIsUntouched() = runBlocking {
        val store = FakeStore()
        val before = store.history
        svc(store).apply(full)
        assertEquals(before, store.history)
    }

    @Test fun rejectedWhileWorkoutSessionActive() = runBlocking {
        val store = FakeStore()
        val out = svc(store, active = true).apply(full)
        assertEquals(ApplyOutcome.SessionActive, out)
        assertEquals(DefaultPlan.days, store.days)
        assertEquals(DefaultPlan.exercises, store.exercises)
        assertTrue(store.templates.isEmpty())
        assertEquals(0, store.transactions)
    }

    @Test fun invalidTemplateIsRejectedBeforeAnyWrite() = runBlocking {
        val store = FakeStore()
        val bad = TemplateData(full.days.drop(1))
        assertTrue(svc(store).apply(bad) is ApplyOutcome.Invalid)
        assertTrue(store.templates.isEmpty())
        assertEquals(DefaultPlan.exercises, store.exercises)
    }

    @Test fun failureInTheMiddleLeavesOldPlanAndNoBackup() = runBlocking {
        val store = FakeStore().apply { failOnReplace = true }
        val s = svc(store)
        val out = s.apply(full)
        assertTrue(out is ApplyOutcome.Failed)
        assertEquals(DefaultPlan.days, store.days)
        assertEquals(DefaultPlan.exercises, store.exercises)
        assertTrue(store.templates.isEmpty())
        assertFalse(s.busy.value) // bayrak serbest kalir
        // Sonraki deneme calisir
        store.failOnReplace = false
        assertTrue(s.apply(full) is ApplyOutcome.Applied)
    }

    @Test fun doubleTapIsIgnoredWhileBusy() = runBlocking {
        val store = FakeStore().apply { gate = CompletableDeferred() }
        val s = svc(store)
        val first = async { s.apply(full) }
        var spins = 0
        while (store.transactions == 0 && spins++ < 1000) kotlinx.coroutines.yield()
        assertTrue(s.busy.value)
        assertEquals(ApplyOutcome.Busy, s.apply(full))
        store.gate!!.complete(Unit)
        assertTrue(first.await() is ApplyOutcome.Applied)
        assertEquals(1, store.templates.size) // tek yedek
        assertFalse(s.busy.value)
    }

    @Test fun backupsAreCappedAtFiveOldestDropped() = runBlocking {
        val store = FakeStore()
        val s = svc(store)
        repeat(7) { assertTrue(s.apply(full) is ApplyOutcome.Applied) }
        val backups = store.templates.filter { PlanTemplateLogic.isBackup(it.name) }
        assertEquals(5, backups.size)
        // en eskiler (ilk 2) silindi: kalanlarin en eskisi 3. uygulama
        assertEquals(1_700_000_000_000L + 2 * 60_000L, backups.minOf { it.createdAt })
    }

    @Test fun manualTemplatesAreNeverPrunedAsBackups() = runBlocking {
        val store = FakeStore()
        val s = svc(store)
        assertTrue(s.saveCurrent("Benim planim") is SaveOutcome.Saved)
        repeat(6) { s.apply(full) }
        assertEquals(1, store.templates.count { it.name == "Benim planim" })
        assertEquals(5, store.templates.count { PlanTemplateLogic.isBackup(it.name) })
    }

    @Test fun userTemplateLimitBlocksApplyWithoutChange() = runBlocking {
        val store = FakeStore()
        val s = svc(store)
        repeat(20) { assertTrue(s.saveCurrent("Sablon $it") is SaveOutcome.Saved) }
        assertEquals(SaveOutcome.LimitReached, s.saveCurrent("Fazla"))
        assertEquals(20, store.templates.size)
        assertEquals(ApplyOutcome.LimitReached, s.apply(full))
        assertEquals(DefaultPlan.exercises, store.exercises)
        assertEquals(20, store.templates.size)
    }

    @Test fun oldBackupIsReplacedWhenAtLimitWithFiveBackups() = runBlocking {
        val store = FakeStore()
        val s = svc(store)
        repeat(15) { s.saveCurrent("Sablon $it") }
        repeat(5) { assertTrue(s.apply(full) is ApplyOutcome.Applied) }
        assertEquals(20, store.templates.size)
        assertTrue(s.apply(full) is ApplyOutcome.Applied) // en eski yedek duser, yenisi girer
        assertEquals(20, store.templates.size)
    }

    @Test fun restoreFromBackupBringsOldPlanBack() = runBlocking {
        val store = FakeStore()
        val s = svc(store)
        s.apply(full)
        val backup = store.templates.single()
        val data = (PlanTemplateCodec.decode(backup.json) as DecodeResult.Ok).data
        assertTrue(s.apply(data) is ApplyOutcome.Applied)
        assertEquals(DefaultPlan.days, store.days)
        assertEquals(DefaultPlan.exercises, store.exercises)
        assertEquals(2, store.templates.size) // tam sablon geri donuste de yedeklenir
    }

    @Test fun savedCurrentPlanRoundTrips() = runBlocking {
        val store = FakeStore()
        assertTrue(svc(store).saveCurrent("  Kisin  ") is SaveOutcome.Saved)
        val t = store.templates.single()
        assertEquals("Kisin", t.name)
        val data = (PlanTemplateCodec.decode(t.json) as DecodeResult.Ok).data
        assertEquals(PlanTemplateLogic.fromPlan(DefaultPlan.days, DefaultPlan.exercises), data)
    }

    // --- ad kurallari, yeniden adlandirma, silme ---
    private fun tpl(id: Long, name: String, at: Long = id) = PlanTemplate(id, name, at, "{}")

    @Test fun nameRules() {
        val ex = listOf(tpl(1, "Kış planı"))
        assertEquals(TemplateNameError.EMPTY, PlanTemplateLogic.checkName("   ", ex))
        assertEquals(TemplateNameError.TOO_LONG, PlanTemplateLogic.checkName("a".repeat(61), ex))
        assertNull(PlanTemplateLogic.checkName("a".repeat(60), ex))
        assertEquals(TemplateNameError.TAKEN, PlanTemplateLogic.checkName("kış PLANI ", ex))
        assertNull(PlanTemplateLogic.checkName("Kış planı", ex, selfId = 1)) // kendi adi
        assertEquals(TemplateNameError.RESERVED, PlanTemplateLogic.checkName("Önceki plan (01.01.2024 10:00)", ex))
        assertNull(PlanTemplateLogic.checkName("Önceki plan", ex))
    }

    @Test fun renameRules() = runBlocking {
        val store = FakeStore()
        val s = svc(store)
        s.saveCurrent("A"); s.saveCurrent("B")
        val a = store.templates.first { it.name == "A" }
        assertEquals(EditOutcome.Done, s.rename(a.id, "  C "))
        assertEquals("C", store.templates.first { it.id == a.id }.name)
        assertEquals(EditOutcome.NameInvalid(TemplateNameError.TAKEN), s.rename(a.id, "b"))
        assertEquals(EditOutcome.NameInvalid(TemplateNameError.EMPTY), s.rename(a.id, ""))
        assertEquals(EditOutcome.NotFound, s.rename(999, "X"))
        // Yedek yeniden adlandirilinca kalici sablon olur (budanmaz)
        repeat(7) { s.apply(full) }
        val oldest = store.templates.filter { PlanTemplateLogic.isBackup(it.name) }.minBy { it.createdAt }
        assertEquals(EditOutcome.Done, s.rename(oldest.id, "Sakla"))
        repeat(7) { s.apply(full) }
        assertEquals(1, store.templates.count { it.name == "Sakla" })
    }

    @Test fun deleteRules() = runBlocking {
        val store = FakeStore()
        val s = svc(store)
        s.saveCurrent("A")
        val id = store.templates.single().id
        assertEquals(EditOutcome.Done, s.delete(id))
        assertTrue(store.templates.isEmpty())
        assertEquals(EditOutcome.NotFound, s.delete(id))
        // plan etkilenmez
        assertEquals(DefaultPlan.exercises, store.exercises)
    }

    @Test fun backupNameFormat() {
        assertEquals("Önceki plan (14.11.2023 22:13)", PlanTemplateLogic.backupName(1_700_000_000_000L, zone))
    }

    @Test fun fromPlanSanitizesOutOfRangeValuesSoBackupIsAlwaysValid() {
        val days = DefaultPlan.days.map { if (it.weekday == 1) it.copy(note = "n".repeat(500), title = "t".repeat(90)) else it }
        val exs = DefaultPlan.exercises.map { if (it.weekday == 1 && it.position == 0) it.copy(sets = 0, targetReps = 500, restSeconds = 1, note = "x".repeat(300)) else it } +
            PlanExercise(weekday = 3, position = 0, name = "Ozel hareket", muscleGroup = "YOK") +
            PlanExercise(weekday = 7, position = 0, name = "  ", muscleGroup = "")
        val data = PlanTemplateLogic.fromPlan(days, exs)
        assertNull(PlanTemplateCodec.validate(data))
        assertEquals(1, data.days[2].exercises.size)
        assertEquals("", data.days[2].exercises[0].muscleGroup)
        assertTrue(data.days[6].exercises.isEmpty())
    }

    @Test fun fromPlanFillsMissingDaysAndDropsOrphanExercises() {
        val data = PlanTemplateLogic.fromPlan(emptyList(), DefaultPlan.exercises)
        assertNull(PlanTemplateCodec.validate(data))
        assertTrue(data.days.all { it.type == PlanDayType.DINLENME && it.exercises.isEmpty() })
    }

    @Test fun toPlanCompactsPositions() {
        val (_, exs) = PlanTemplateLogic.toPlan(full)
        (1..7).forEach { d -> assertEquals((0 until exs.count { it.weekday == d }).toList(), exs.filter { it.weekday == d }.map { it.position }) }
        assertTrue(exs.all { it.id == 0L })
    }

    @Test fun backupKeepsLongTextExactlyAndRestoresIt() = runBlocking {
        val note300 = "n".repeat(300); val title100 = "t".repeat(100); val exNote = "x".repeat(450)
        val store = FakeStore()
        store.days = DefaultPlan.days.map { if (it.weekday == 1) it.copy(title = title100, note = note300) else it }
        store.exercises = DefaultPlan.exercises.map { if (it.weekday == 1 && it.position == 0) it.copy(note = exNote) else it }
        val origDays = store.days; val origExs = store.exercises
        val s = svc(store)
        assertTrue(s.apply(full) is ApplyOutcome.Applied)
        val backup = (PlanTemplateCodec.decode(store.templates.single().json) as DecodeResult.Ok).data
        assertTrue(backup.lenient)
        assertTrue(s.apply(backup) is ApplyOutcome.Applied) // yedekten geri don
        assertEquals(origDays, store.days)
        assertEquals(origExs, store.exercises)
        assertEquals(title100, store.days.first { it.weekday == 1 }.title)
    }

    @Test fun manualSaveAndStrictTemplatesKeepStrictLimits() = runBlocking {
        val long = DefaultPlan.days.map { if (it.weekday == 1) it.copy(note = "n".repeat(300)) else it }
        val data = PlanTemplateLogic.fromPlan(long, DefaultPlan.exercises)
        assertFalse(data.lenient)
        assertEquals(200, data.days[0].note.length)
        val tooLong = data.copy(days = data.days.map { if (it.weekday == 1) it.copy(note = "n".repeat(300)) else it })
        assertNotNull(PlanTemplateCodec.validate(tooLong))
        assertNull(PlanTemplateCodec.validate(tooLong.copy(lenient = true)))
        assertNotNull(PlanTemplateCodec.validate(tooLong.copy(lenient = true, days = tooLong.days.map { it.copy(note = "n".repeat(5001)) })))
        // bayrak olmayan JSON'da sert kural gecerli
        val json = PlanTemplateCodec.encode(tooLong)
        assertTrue(PlanTemplateCodec.decode(json) is DecodeResult.Err)
    }
}
