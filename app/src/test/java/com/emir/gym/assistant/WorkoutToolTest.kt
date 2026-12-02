package com.emir.gym.assistant

import com.emir.gym.data.TrackingDao
import com.emir.gym.data.WorkoutDao
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.ui.CardEdit
import com.emir.gym.ui.EditForm
import java.lang.reflect.Proxy
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val T0 = LocalDate.of(2026, 12, 3) // Persembe

class WorkoutToolValidationTest {
    private fun v(json: String) = ToolValidator.validate(ToolDefs.LOG_WORKOUT, ToolValidator.parseArgs(json)!!, T0)
    private fun ok(json: String) = (v(json) as Validation.Ok).payload as ActionPayload.LogWorkout
    private fun bad(json: String) = (v(json) as Validation.Invalid).message

    private fun w(extra: String = "", ex: String = "Chest press machine", sets: String = "2", reps: String = "8", kg: String = "\"weight_kg\":35") =
        """{"exercise":"$ex","sets":$sets,"reps":$reps${if (kg.isEmpty()) "" else ",$kg"}$extra}"""

    @Test fun okDefaultsToToday() {
        val p = ok(w())
        assertEquals(T0.toEpochDay(), p.epochDay)
        assertEquals("Chest press machine", p.exercise)
        assertEquals(2, p.sets); assertEquals(8, p.reps); assertEquals(35.0, p.weightKg, 0.0)
        assertTrue(p.inCatalog)
        assertTrue(ToolDefs.LOG_WORKOUT in ToolDefs.WRITE_TOOLS)
    }

    @Test fun boundaries() {
        ok(w(sets = "10", reps = "100", kg = "\"weight_kg\":500"))
        assertTrue(bad(w(sets = "0")).startsWith("Hata"))
        assertTrue(bad(w(sets = "11")).startsWith("Hata"))
        assertTrue(bad(w(sets = "2.5")).startsWith("Hata"))
        assertTrue(bad(w(reps = "0")).startsWith("Hata"))
        assertTrue(bad(w(reps = "101")).startsWith("Hata"))
        assertTrue(bad(w(kg = "\"weight_kg\":500.5")).startsWith("Hata"))
        assertTrue(bad(w(kg = "\"weight_kg\":-5")).startsWith("Hata"))
        assertTrue(bad(w(kg = "\"weight_kg\":\"NaN\"")).startsWith("Hata"))
        assertTrue(bad(w(ex = "")).startsWith("Hata"))
        assertTrue(bad(w(ex = "x".repeat(61))).startsWith("Hata"))
    }

    @Test fun missingWeightIsErrorTellingModelToAsk() {
        val m = bad(w(kg = ""))
        assertTrue(m, m.startsWith("Hata") && m.contains("sor"))
        assertTrue(bad(w(kg = "\"weight_kg\":null")).contains("sor"))
        // Acik niyet olmadan 0 kg yazilmaz.
        assertTrue(bad(w(kg = "\"weight_kg\":0")).contains("sor"))
        assertTrue(bad(w(kg = "\"weight_kg\":0", extra = ",\"bodyweight\":false")).startsWith("Hata"))
        val bw = ok(w(kg = "\"weight_kg\":0", extra = ",\"bodyweight\":true", ex = "Push-up"))
        assertEquals(0.0, bw.weightKg, 0.0)
    }

    @Test fun futureDateRejectedPastAccepted() {
        assertTrue(bad(w(extra = ",\"date\":\"2026-12-04\"")).contains("gelecek"))
        assertEquals(LocalDate.of(2026, 12, 1).toEpochDay(), ok(w(extra = ",\"date\":\"2026-12-01\"")).epochDay)
        assertEquals(T0.toEpochDay(), ok(w(extra = ",\"date\":\"2026-12-03\"")).epochDay)
    }

    @Test fun catalogMatchAliasAndUnknown() {
        assertEquals("Bench press", ok(w(ex = "  BENCH PRESS ")).exercise)
        // Eski Turkce takma ad kanonik Ingilizce ada gider.
        val legacy = com.emir.gym.data.LEGACY_EXERCISE_RENAMES.entries.first()
        assertEquals(legacy.value, ok(w(ex = legacy.key)).exercise)
        val unknown = ok(w(ex = "Zorlu Kabarik Hareket"))
        assertEquals("Zorlu Kabarik Hareket", unknown.exercise)
        assertFalse(unknown.inCatalog)
    }

    @Test fun noteIsCleanedAndLimited() {
        assertEquals("agir", ok(w(extra = ",\"note\":\"a\\u200Egir\\n\"")).note)
        ok(w(extra = ",\"note\":\"${"n".repeat(80)}\""))
        assertTrue(bad(w(extra = ",\"note\":\"${"n".repeat(81)}\"")).startsWith("Hata"))
    }

    @Test fun encodeDecodeRoundTrip() {
        val p = ActionPayload.LogWorkout(T0.toEpochDay(), "Bench press", 3, 10, 62.5, "iyi")
        assertEquals(p, ToolValidator.decode(ToolDefs.LOG_WORKOUT, ToolValidator.encode(p)))
        assertTrue(ToolValidator.describe(p).contains("3 set × 10 tekrar @ 62,5 kg") || ToolValidator.describe(p).contains("62.5"))
    }

    @Test fun actionEditLimits() {
        fun chk(p: ActionPayload.LogWorkout) = ActionEdit.check(p, T0)
        val p = ActionPayload.LogWorkout(T0.toEpochDay(), "Bench press", 2, 8, 35.0, "")
        assertNull(chk(p))
        assertNull(chk(p.copy(sets = 10, reps = 100, weightKg = 500.0)))
        assertNull(chk(p.copy(weightKg = 0.0)))
        assertNotNull(chk(p.copy(sets = 0)))
        assertNotNull(chk(p.copy(sets = 11)))
        assertNotNull(chk(p.copy(reps = 101)))
        assertNotNull(chk(p.copy(weightKg = 500.1)))
        assertNotNull(chk(p.copy(weightKg = -1.0)))
        assertNotNull(chk(p.copy(weightKg = Double.NaN)))
        assertNotNull(chk(p.copy(exercise = " ")))
        assertNotNull(chk(p.copy(note = "n".repeat(81))))
        assertNotNull(chk(p.copy(epochDay = T0.toEpochDay() + 1)))
        assertEquals("Bench press", (ActionEdit.normalize(p.copy(exercise = " bench  PRESS")) as ActionPayload.LogWorkout).exercise)
    }

    @Test fun cardEditUsesSameLimitsAndSingleSource() {
        val p = ActionPayload.LogWorkout(T0.toEpochDay(), "Bench press", 2, 8, 35.0, "")
        val f = CardEdit.formOf(p)
        assertEquals("2026-12-03", f.date)
        assertEquals(p, (CardEdit.toPayload(p, f, T0) as CardEdit.Result.Ok).payload)
        fun fields(f2: EditForm) = (CardEdit.toPayload(p, f2, T0) as CardEdit.Result.Invalid).fields
        assertEquals(setOf("sets"), fields(f.copy(sets = "11")))
        assertEquals(setOf("reps"), fields(f.copy(reps = "101")))
        assertEquals(setOf("kg"), fields(f.copy(kg = "501")))
        assertEquals(setOf("date"), fields(f.copy(date = "03.12.2026")))
        assertEquals(setOf("exercise"), fields(f.copy(exercise = " ")))
        // Gelecek tarih son kapida reddedilir.
        assertTrue(CardEdit.toPayload(p, f.copy(date = "2026-12-04"), T0) is CardEdit.Result.Invalid)
        val ed = (CardEdit.toPayload(p, f.copy(sets = "3", kg = "37,5", date = "2026-12-01"), T0) as CardEdit.Result.Ok).payload as ActionPayload.LogWorkout
        assertEquals(3, ed.sets); assertEquals(37.5, ed.weightKg, 0.0); assertEquals(LocalDate.of(2026, 12, 1).toEpochDay(), ed.epochDay)
    }
}

/** Room'suz sahte DAO: yalnizca antrenman sorgulari. */
private class FakeWorkoutDb(val existing: List<WorkoutEntry> = emptyList()) {
    val inserted = ArrayList<WorkoutEntry>()
    var insertCalls = 0
    var failInsert = false

    val workoutDao: WorkoutDao = Proxy.newProxyInstance(WorkoutDao::class.java.classLoader, arrayOf(WorkoutDao::class.java)) { _, m, a ->
        when (m.name) {
            "insertAllReturningIds" -> {
                insertCalls++
                if (failInsert) throw IllegalStateException("disk")
                @Suppress("UNCHECKED_CAST") val list = a[0] as List<WorkoutEntry>
                inserted += list
                list.indices.map { (inserted.size - list.size + it + 1).toLong() }
            }
            "getAll" -> existing + inserted
            "getCustom" -> emptyList<Any>()
            else -> throw UnsupportedOperationException(m.name)
        }
    } as WorkoutDao

    val trackingDao: TrackingDao = Proxy.newProxyInstance(TrackingDao::class.java.classLoader, arrayOf(TrackingDao::class.java)) { _, m, _ ->
        throw UnsupportedOperationException(m.name)
    } as TrackingDao

    val writer get() = TrackingRecordWriter(trackingDao, workoutDao)
}

class WorkoutToolConfirmTest {
    private val store = FakeActionStore()
    private val db = FakeWorkoutDb()
    private fun exec(auto: Boolean = false) = ToolExecutor(store, db.writer, { emptyData() }, { auto }, { T0 }, { 1L })
    private fun call(e: ToolExecutor, json: String) = runBlocking { e.run(ToolCall("c", ToolDefs.LOG_WORKOUT, json)) }
    private val json = """{"date":"2026-12-01","exercise":"chest press machine","sets":2,"reps":8,"weight_kg":35}"""

    @Test fun proposalDoesNotWrite() {
        val e = exec()
        val o = call(e, json)
        assertFalse(o.text, o.isError)
        assertTrue(o.text.contains("henüz kaydedilmedi"))
        assertEquals(0, db.insertCalls)
        assertEquals("PENDING", store.rows[o.actionId]!!.status)
    }

    @Test fun parallelCallsMakeSeparateCards() {
        val e = exec()
        val a = call(e, json)
        val b = call(e, """{"exercise":"Shoulder press machine","sets":1,"reps":8,"weight_kg":15}""")
        assertTrue(a.actionId != b.actionId)
        assertEquals(2, store.rows.size)
    }

    @Test fun invalidCallCreatesNoCard() {
        val o = call(exec(), """{"exercise":"Chest press machine","sets":2,"reps":8}""")
        assertTrue(o.isError)
        assertTrue(o.text.contains("sor"))
        assertTrue(store.rows.isEmpty())
    }

    @Test fun confirmWritesNSingleSetRowsAndIsIdempotent() = runBlocking {
        val e = exec()
        val id = call(e, json).actionId!!
        val r = e.confirm(id)
        assertTrue(r.toString(), r is ConfirmResult.Confirmed)
        assertEquals(2, db.inserted.size)
        db.inserted.forEach {
            assertEquals(1, it.sets); assertEquals(8, it.reps); assertEquals(35.0, it.weightKg, 0.0)
            assertEquals("Chest press machine", it.exercise); assertEquals("GOGUS", it.muscleGroup)
            assertEquals(LocalDate.of(2026, 12, 1).toEpochDay(), it.epochDay)
        }
        assertEquals("workout:1,2", (r as ConfirmResult.Confirmed).ref)
        assertTrue(e.confirm(id) is ConfirmResult.AlreadyConfirmed)
        assertEquals(1, db.insertCalls)
        assertEquals(2, db.inserted.size)
    }

    @Test fun unknownExerciseWritesEmptyGroup() = runBlocking {
        val e = exec()
        val id = call(e, """{"exercise":"Zorlu Hareket","sets":1,"reps":5,"weight_kg":10}""").actionId!!
        e.confirm(id)
        assertEquals("", db.inserted.single().muscleGroup)
        assertEquals("Zorlu Hareket", db.inserted.single().exercise)
    }

    @Test fun editedConfirmWritesEditedValueOnly() = runBlocking {
        val id = call(exec(), json).actionId!!
        val edited = ActionPayload.LogWorkout(LocalDate.of(2026, 12, 2).toEpochDay(), "Chest press machine", 3, 10, 40.0, "")
        val r = confirmEditedWith(store, db.writer, id, edited, T0)
        assertTrue(r.toString(), r is ConfirmResult.Confirmed)
        assertEquals(3, db.inserted.size)
        assertTrue(db.inserted.all { it.reps == 10 && it.weightKg == 40.0 && it.epochDay == edited.epochDay })
        assertEquals(edited, ActionRef.edited(ToolDefs.LOG_WORKOUT, store.rows[id]!!.ref))
        assertTrue(confirmEditedWith(store, db.writer, id, edited, T0) is ConfirmResult.AlreadyConfirmed)
        assertEquals(3, db.inserted.size)
    }

    @Test fun invalidEditedValueWritesNothing() = runBlocking {
        val id = call(exec(), json).actionId!!
        val bad = ActionPayload.LogWorkout(T0.toEpochDay(), "Chest press machine", 11, 8, 35.0, "")
        assertTrue(confirmEditedWith(store, db.writer, id, bad, T0) is ConfirmResult.Failed)
        assertEquals(0, db.insertCalls)
        assertEquals("PENDING", store.rows[id]!!.status)
    }

    @Test fun writeFailureLeavesPending() = runBlocking {
        db.failInsert = true
        val e = exec()
        val id = call(e, json).actionId!!
        assertTrue(e.confirm(id) is ConfirmResult.Failed)
        assertEquals("PENDING", store.rows[id]!!.status)
        assertTrue(db.inserted.isEmpty())
    }

    @Test fun autoAddWritesThroughSamePath() {
        val o = call(exec(auto = true), json)
        assertTrue(o.written)
        assertEquals(2, db.inserted.size)
    }

    @Test fun newRecordNoteWhenHeavierThanBefore() = runBlocking {
        val prior = WorkoutEntry(1, T0.toEpochDay() - 7, "Chest press machine", 1, 8, 30.0)
        val d = FakeWorkoutDb(listOf(prior))
        val s = FakeActionStore()
        val e = ToolExecutor(s, d.writer, { emptyData() }, { false }, { T0 }, { 1L })
        val id = e.run(ToolCall("c", ToolDefs.LOG_WORKOUT, json)).actionId!!
        val r = e.confirm(id) as ConfirmResult.Confirmed
        assertNotNull(r.record)
        assertTrue(r.record!!, r.record!!.startsWith("Yeni rekor") && r.record!!.contains("35"))
        // Esit/dusuk kg rekor degil; ilk kayit da rekor degil.
        val d2 = FakeWorkoutDb(listOf(prior.copy(weightKg = 50.0)))
        val s2 = FakeActionStore()
        val e2 = ToolExecutor(s2, d2.writer, { emptyData() }, { false }, { T0 }, { 1L })
        assertNull((e2.confirm(e2.run(ToolCall("c", ToolDefs.LOG_WORKOUT, json)).actionId!!) as ConfirmResult.Confirmed).record)
        val d3 = FakeWorkoutDb()
        val e3 = ToolExecutor(FakeActionStore(), d3.writer, { emptyData() }, { false }, { T0 }, { 1L })
        assertNull((e3.confirm(e3.run(ToolCall("c", ToolDefs.LOG_WORKOUT, json)).actionId!!) as ConfirmResult.Confirmed).record)
    }
}

class WorkoutToolWireTest {
    private val tools = ToolDefs.all
    private val msg = listOf(ChatMessage(Role.USER, listOf(Block.Text("selam"))))
    private val r = LlmRequest("m", "SISTEM", msg, tools, 1000, "medium") { "QUJD" }

    @Test fun toolInAllProviderBodies() {
        val a = Js.parse(AnthropicWire.buildBody(r))!!.get("tools").first { it.get("name").asText() == "log_workout" }
        assertTrue(a.get("input_schema").get("properties").has("weight_kg"))
        assertEquals("sets", a.get("input_schema").get("required").get(1).asText())
        val g = Js.parse(GeminiWire.buildBody(r))!!.get("tools").get(0).get("functionDeclarations").first { it.get("name").asText() == "log_workout" }
        assertEquals("BOOLEAN", g.get("parameters").get("properties").get("bodyweight").get("type").asText())
        assertFalse(g.toString().contains("additionalProperties"))
        val o = Js.parse(OpenAiWire.buildBody(r, true))!!.get("tools").first { it.get("function").get("name").asText() == "log_workout" }
        assertTrue(o.get("function").get("parameters").get("properties").has("exercise"))
    }

    @Test fun systemPromptTeachesToolAndProposalWording() {
        val s = SystemPrompt.FIXED
        assertTrue(s.contains("log_workout"))
        assertTrue(s.contains("onaylarsan eklenir"))
        assertTrue(s.contains("GEÇMİŞ"))
    }
}
