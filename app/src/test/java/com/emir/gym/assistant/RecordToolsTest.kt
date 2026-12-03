package com.emir.gym.assistant

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.CustomExercise
import com.emir.gym.data.Meal
import com.emir.gym.data.MealType
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.ui.ActionTargets
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val D0: LocalDate = LocalDate.of(2026, 12, 3) // Persembe
private fun ep(s: String) = LocalDate.parse(s).toEpochDay()

/** Bellek ici sahte kayit deposu: her yazma/silme sayilir. */
private class RecFakeDb : RecordGateway {
    val workouts = ArrayList<WorkoutEntry>()
    val meals = ArrayList<Meal>()
    val waters = ArrayList<WaterLog>()
    val acts = ArrayList<ActivityLog>()
    val weights = ArrayList<BodyWeight>()
    val meas = ArrayList<BodyMeasurement>()
    var writes = 0
    var failWrites = false
    var changedCalls = 0
    var changedAtWrite = -1

    init {
        workouts += WorkoutEntry(1, ep("2026-12-02"), "Chest press machine", 1, 8, 35.0)
        workouts += WorkoutEntry(2, ep("2026-12-02"), "Chest press machine", 1, 8, 37.5)
        workouts += WorkoutEntry(3, ep("2026-12-01"), "Squat", 3, 5, 60.0)
        workouts += WorkoutEntry(4, ep("2026-11-30"), "Pull-up", 1, 10, 0.0)
        meals += Meal(1, ep("2026-12-02"), MealType.KAHVALTI, "Yulaf", 20.0, 600)
        meals += Meal(2, ep("2026-12-02"), MealType.OGLE, "Tavuk pilav", 40.0, 700, 80.0, 15.0)
        meals += Meal(3, ep("2026-12-01"), MealType.AKSAM, "Makarna", 25.0, 800)
        waters += WaterLog(1, ep("2026-12-02"), 250)
        waters += WaterLog(2, ep("2026-12-03"), 500)
        acts += ActivityLog(1, ep("2026-12-02"), ActivityType.YUZME, 30, 1000, "sabah")
        acts += ActivityLog(2, ep("2026-12-01"), ActivityType.SAUNA, 15)
        weights += BodyWeight(ep("2026-12-01"), 82.5)
        weights += BodyWeight(ep("2026-11-30"), 83.0)
        meas += BodyMeasurement(ep("2026-12-01"), 85.0, 38.0, null)
        meas += BodyMeasurement(ep("2026-11-25"), 86.0, 38.5, 95.0)
    }

    fun data() = emptyData().copy(
        entries = workouts.sortedWith(compareByDescending<WorkoutEntry> { it.epochDay }.thenByDescending { it.id }),
        meals = meals.toList(), water = waters.toList(), activities = acts.toList(), weights = weights.toList(), measurements = meas.toList(),
        custom = emptyList<CustomExercise>(),
    )

    private fun w() { if (failWrites) throw IllegalStateException("disk"); writes++; changedAtWrite = changedCalls }

    override suspend fun workout(id: Long) = workouts.firstOrNull { it.id == id }
    override suspend fun meal(id: Long) = meals.firstOrNull { it.id == id }
    override suspend fun water(id: Long) = waters.firstOrNull { it.id == id }
    override suspend fun activity(id: Long) = acts.firstOrNull { it.id == id }
    override suspend fun weight(epochDay: Long) = weights.firstOrNull { it.epochDay == epochDay }
    override suspend fun measurement(epochDay: Long) = meas.firstOrNull { it.epochDay == epochDay }
    override suspend fun customExercises() = emptyList<CustomExercise>()
    override suspend fun saveMeal(m: Meal) { w(); meals.replaceAll { if (it.id == m.id) m else it } }
    override suspend fun deleteMeal(m: Meal) { w(); meals.removeAll { it.id == m.id } }
    override suspend fun saveWater(w: WaterLog) { w(); waters.replaceAll { if (it.id == w.id) w else it } }
    override suspend fun deleteWater(w: WaterLog) { w(); waters.removeAll { it.id == w.id } }
    override suspend fun saveActivity(a: ActivityLog) { w(); acts.replaceAll { if (it.id == a.id) a else it } }
    override suspend fun deleteActivity(a: ActivityLog) { w(); acts.removeAll { it.id == a.id } }
    override suspend fun saveWeight(w: BodyWeight) { w(); weights.removeAll { it.epochDay == w.epochDay }; weights += w }
    override suspend fun deleteWeight(w: BodyWeight) { w(); weights.removeAll { it.epochDay == w.epochDay } }
    override suspend fun saveMeasurement(m: BodyMeasurement) { w(); meas.removeAll { it.epochDay == m.epochDay }; meas += m }
    override suspend fun deleteMeasurement(m: BodyMeasurement) { w(); meas.removeAll { it.epochDay == m.epochDay } }
    override fun changed() { changedCalls++ }
}

/** Antrenman koprusu: antrenman satirlarina YALNIZCA buradan dokunulur (kopru kullanimini kanitlar). */
private class RecFakeBridge(private val db: RecFakeDb) : WorkoutMutator {
    val updates = ArrayList<WorkoutEntry>()
    val deletes = ArrayList<WorkoutEntry>()
    override suspend fun update(entry: WorkoutEntry) { updates += entry; db.workouts.replaceAll { if (it.id == entry.id) entry else it } }
    override suspend fun delete(entry: WorkoutEntry) { deletes += entry; db.workouts.removeAll { it.id == entry.id } }
}

private class RecRig(auto: Boolean = false, withBridge: Boolean = true) {
    val db = RecFakeDb()
    val bridge = RecFakeBridge(db)
    val store = FakeActionStore()
    val base = RecordingWriter()
    var today = D0
    val writer = RecordChangeWriter(base, db, if (withBridge) bridge else null, { today })
    var autoOn = auto
    val exec = ToolExecutor(store, writer, { db.data() }, { autoOn }, { D0 }, { 1L })

    fun call(name: String, json: String) = runBlocking { exec.run(ToolCall("c", name, json)) }
    fun edit(kind: String, id: Long, changes: String) = call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"$kind","id":$id,"changes":$changes}""")
    fun delete(kind: String, id: Long) = call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"$kind","id":$id}""")
    fun confirm(id: Long?) = runBlocking { exec.confirm(id!!) }
    fun status(id: Long?) = store.rows[id!!]!!.status
}

private fun find(args: String, d: AssistantData = RecFakeDb().data(), today: LocalDate = D0): ReadResult =
    ReadTools.run(ReadTools.FIND_RECORDS, Js.parse(args)!!, today, d)!!

class FindRecordsTest {
    @Test fun workoutLinesCarryStableIdAndAreNewestFirst() {
        val r = find("""{"kind":"workout"}""")
        assertFalse(r.text, r.isError)
        val lines = r.text.lines().filter { it.startsWith("id ") }
        assertEquals("id 2 · 2026-12-02 · Chest press machine 1×8 @ 37.5 kg", lines[0])
        assertEquals("id 1 · 2026-12-02 · Chest press machine 1×8 @ 35 kg", lines[1])
        assertEquals("id 3 · 2026-12-01 · Squat 3×5 @ 60 kg", lines[2])
        assertTrue(lines[3], lines[3].contains("Pull-up 1×10 (vücut ağırlığı)"))
    }

    @Test fun everyKindIsListed() {
        val m = find("""{"kind":"meal"}""").text
        assertTrue(m, m.contains("id 2 · 2026-12-02 · Öğle: Tavuk pilav · 40 g protein · 700 kcal · 80 g karbonhidrat · 15 g yağ"))
        assertTrue(find("""{"kind":"water"}""").text.contains("id 2 · 2026-12-03 · Su 500 ml"))
        val a = find("""{"kind":"activity"}""").text
        assertTrue(a, a.contains("id 1 · 2026-12-02 · Yüzme 30 dk · 1000 m · sabah"))
        assertTrue(a, a.contains("id 2 · 2026-12-01 · Sauna 15 dk"))
        val w = find("""{"kind":"weight"}""").text
        assertTrue(w, w.contains("id ${ep("2026-12-01")} · 2026-12-01 · Kilo 82.5 kg"))
        assertTrue(w.contains("id = tarihin gün numarası"))
        val ms = find("""{"kind":"measurement"}""").text
        assertTrue(ms, ms.contains("2026-12-01 · Ölçü: bel 85 cm · boyun 38 cm"))
        assertTrue(ms, ms.contains("kalça 95 cm"))
    }

    @Test fun limitDefaultsToTenAndIsCappedAtTwenty() {
        val many = RecFakeDb().also { for (i in 10L..60L) it.waters += WaterLog(i, ep("2026-11-01") + i % 20, 100) }.data()
        fun count(args: String) = find(args, many).text.lines().count { it.startsWith("id ") }
        assertEquals(10, count("""{"kind":"water"}"""))
        assertEquals(20, count("""{"kind":"water","limit":500}"""))
        assertEquals(1, count("""{"kind":"water","limit":1}"""))
        assertEquals(1, count("""{"kind":"water","limit":0}""")) // en az 1
        assertTrue(find("""{"kind":"water"}""", many).text.contains("ilk 10 gösteriliyor"))
    }

    @Test fun limitOneIsTheNewestByDateThenId() {
        val one = find("""{"kind":"workout","limit":1}""").text.lines().filter { it.startsWith("id ") }
        assertEquals(listOf("id 2 · 2026-12-02 · Chest press machine 1×8 @ 37.5 kg"), one)
    }

    @Test fun queryFiltersByExerciseAndMealText() {
        val w = find("""{"kind":"workout","query":"squat"}""").text.lines().filter { it.startsWith("id ") }
        assertEquals(1, w.size); assertTrue(w[0].contains("Squat"))
        val m = find("""{"kind":"meal","query":"tavuk"}""").text.lines().filter { it.startsWith("id ") }
        assertEquals(1, m.size); assertTrue(m[0].startsWith("id 2 "))
        assertTrue(find("""{"kind":"meal","query":"yok böyle"}""").text.contains("kayıt yok"))
    }

    @Test fun dateRangeFiltersAndFutureIsClamped() {
        val d = RecFakeDb().also { it.waters += WaterLog(9, ep("2026-12-10"), 999) }.data() // gelecek kayit
        val all = find("""{"kind":"water"}""", d).text
        assertFalse("gelecek tarihli kayit listelenmez", all.contains("id 9 "))
        val one = find("""{"kind":"water","from":"2026-12-03","to":"2027-06-01"}""", d)
        assertTrue(one.text, one.text.contains("id 2 ") && !one.text.contains("id 1 ") && !one.text.contains("id 9 "))
        assertTrue(one.text, one.text.contains("bugüne kırpıldı"))
        assertTrue(find("""{"kind":"water","from":"2026-12-02","to":"2026-12-02"}""").text.contains("id 1 "))
        assertTrue(find("""{"kind":"water","from":"abc"}""").isError)
    }

    @Test fun outputIsCappedAt3000Chars() {
        val fat = RecFakeDb().also {
            for (i in 10L..80L) it.meals += Meal(i, ep("2026-11-20"), MealType.OGLE, "x".repeat(80), 10.0, 100, 1.0, 1.0)
        }.data()
        val t = find("""{"kind":"meal","limit":20}""", fat).text
        assertTrue(t.length.toString(), t.length <= ReadToolsCore.MAX_CHARS)
    }

    @Test fun badArgsAreErrors() {
        assertTrue(find("{}").isError)
        assertTrue(find("""{"kind":"plan"}""").isError)
        assertTrue(find("""{"kind":"meal","limit":"x"}""").isError)
        assertTrue(find("""{"kind":"meal","query":5}""").isError)
    }

    @Test fun executorRoutesItAsReadToolWithoutProposal() {
        val r = RecRig().call(ReadTools.FIND_RECORDS, """{"kind":"meal","limit":1}""")
        assertFalse(r.isError); assertNull(r.actionId); assertFalse(r.written)
        assertTrue(ReadTools.FIND_RECORDS in ToolDefs.READ_TOOLS)
        assertFalse(ReadTools.FIND_RECORDS in ToolDefs.WRITE_TOOLS)
    }
}

class EditRecordValidationTest {
    private fun err(kind: String, id: Long, ch: String, rig: RecRig = RecRig()): String {
        val r = rig.edit(kind, id, ch)
        assertTrue(r.text, r.isError); assertNull(r.actionId)
        return r.text
    }

    @Test fun payloadCarriesFullSnapshotSignatureAndOnlyChangedFields() {
        val rig = RecRig()
        val r = rig.edit("meal", 1, """{"calories_kcal":450,"description":"Yulaf"}""")
        assertFalse(r.text, r.isError)
        val p = rig.store.rows[r.actionId!!]!!.payload as EditRecord
        assertEquals(RecordKind.MEAL, p.kind); assertEquals(1L, p.recordId)
        assertEquals(mapOf("calories_kcal" to "450"), p.changes) // ayni deger degisiklik sayilmaz
        assertEquals("600", p.before["calories_kcal"]); assertEquals("Yulaf", p.before["description"]); assertEquals("2026-12-02", p.before["date"])
        assertEquals(RecSnaps.of(rig.db.meals[0]).signature, p.signature)
        assertEquals(0, rig.db.writes)
    }

    @Test fun editableFieldsPerKind() {
        val rig = RecRig()
        fun ok(kind: String, id: Long, ch: String) {
            rig.exec.beginTurn()
            val r = rig.edit(kind, id, ch)
            assertFalse(r.text, r.isError)
        }
        ok("workout", 1, """{"exercise":"Bench press","reps":10,"weight_kg":40,"date":"2026-12-01","note":"iyi"}""")
        ok("meal", 2, """{"meal_type":"aksam","description":"Pilav","protein_g":30.55,"calories_kcal":500,"carbs_g":70,"fat_g":10,"date":"2026-12-01"}""")
        ok("water", 1, """{"ml":300,"date":"2026-12-01"}""")
        ok("activity", 1, """{"minutes":45,"distance_m":1500,"note":"x","date":"2026-12-01"}""")
        ok("weight", ep("2026-12-01"), """{"kg":81.2,"date":"2026-11-29"}""")
        ok("measurement", ep("2026-12-01"), """{"waist_cm":84.5,"neck_cm":37,"hip_cm":96,"date":"2026-11-29"}""")
    }

    @Test fun disallowedFieldsAreRejected() {
        assertTrue(err("meal", 1, """{"ml":300}""").contains("değiştirilemez"))
        assertTrue(err("water", 1, """{"minutes":3}""").contains("izinli alanlar"))
        assertTrue(err("activity", 1, """{"type":"SAUNA"}""").contains("değiştirilemez")) // tur degismez
        assertTrue(err("workout", 1, """{"muscleGroup":"x"}""").contains("değiştirilemez"))
        assertTrue(err("weight", ep("2026-12-01"), """{"id":5}""").contains("değiştirilemez"))
    }

    @Test fun setsOfBulkRecordCannotChange() {
        assertTrue(err("workout", 3, """{"sets":4}""").contains("toplu kayıt"))
        // tek setlik kayitta izinli
        assertFalse(RecRig().edit("workout", 1, """{"sets":2}""").isError)
    }

    @Test fun limitsMatchTheWriteTools() {
        assertTrue(err("meal", 1, """{"protein_g":300.5}""").startsWith("Hata"))
        assertTrue(err("meal", 1, """{"calories_kcal":5001}""").startsWith("Hata"))
        assertTrue(err("meal", 1, """{"calories_kcal":450.5}""").startsWith("Hata"))
        assertTrue(err("meal", 1, """{"carbs_g":1001}""").startsWith("Hata"))
        assertTrue(err("meal", 1, """{"fat_g":501}""").startsWith("Hata"))
        assertTrue(err("meal", 1, """{"description":"${"a".repeat(81)}"}""").startsWith("Hata"))
        assertTrue(err("meal", 1, """{"description":"   "}""").startsWith("Hata"))
        assertTrue(err("meal", 1, """{"meal_type":"gece"}""").startsWith("Hata"))
        assertTrue(err("water", 1, """{"ml":5001}""").startsWith("Hata"))
        assertTrue(err("water", 1, """{"ml":0}""").startsWith("Hata"))
        assertTrue(err("weight", ep("2026-12-01"), """{"kg":501}""").startsWith("Hata"))
        assertTrue(err("weight", ep("2026-12-01"), """{"kg":0}""").startsWith("Hata"))
        assertTrue(err("workout", 1, """{"weight_kg":501}""").startsWith("Hata"))
        assertTrue(err("workout", 1, """{"reps":101}""").startsWith("Hata"))
        assertTrue(err("workout", 1, """{"weight_kg":0}""").contains("vücut ağırlığı")) // sessiz 0 yok
        assertTrue(err("activity", 1, """{"minutes":1001}""").startsWith("Hata"))
        assertTrue(err("activity", 1, """{"distance_m":100001}""").startsWith("Hata"))
        assertTrue(err("activity", 2, """{"distance_m":500}""").contains("yüzme")) // sauna: mesafe yok
        assertTrue(err("activity", 1, """{"note":"${"n".repeat(81)}"}""").startsWith("Hata"))
        assertTrue(err("measurement", ep("2026-12-01"), """{"waist_cm":39}""").startsWith("Hata"))
        assertTrue(err("measurement", ep("2026-12-01"), """{"neck_cm":71}""").startsWith("Hata"))
        assertTrue(err("measurement", ep("2026-12-01"), """{"hip_cm":251}""").startsWith("Hata"))
        // sinirda kabul
        val rig = RecRig()
        assertFalse(rig.edit("meal", 1, """{"protein_g":300,"calories_kcal":5000,"carbs_g":1000,"fat_g":500}""").isError)
        assertFalse(rig.edit("water", 2, """{"ml":5000}""").isError)
    }

    @Test fun zeroKgAllowedWhenRecordIsAlreadyBodyweight() {
        assertFalse(RecRig().edit("workout", 4, """{"reps":12,"weight_kg":0}""").isError)
    }

    @Test fun noChangesIsAnError() {
        assertTrue(err("meal", 1, "{}").contains("changes boş"))
        assertTrue(err("meal", 1, """{"calories_kcal":600}""").contains("değişiklik yok"))
        assertTrue(err("meal", 1, """{"calories_kcal":null}""").contains("changes boş"))
        val r = RecRig().call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"meal","id":1}""")
        assertTrue(r.text, r.isError && r.text.contains("changes"))
    }

    @Test fun futureAndAncientDatesRejected() {
        assertTrue(err("meal", 1, """{"date":"2026-12-04"}""").contains("gelecek"))
        assertTrue(err("meal", 1, """{"date":"2020-01-01"}""").contains("eski"))
        assertTrue(err("meal", 1, """{"date":"dün"}""").contains("YYYY-MM-DD"))
        assertFalse(RecRig().edit("meal", 1, """{"date":"2026-12-03"}""").isError) // bugun serbest
    }

    @Test fun textIsCleaned() {
        val rig = RecRig()
        val r = rig.edit("meal", 1, "{\"description\":\"Yu\\u200Blaf\\n  yeni\"}")
        val p = rig.store.rows[r.actionId!!]!!.payload as EditRecord
        assertEquals("Yulaf yeni", p.changes["description"])
    }

    @Test fun unknownIdOrKindMismatchIsAnError() {
        assertTrue(err("meal", 999, """{"calories_kcal":1}""").contains("bulunamadı"))
        // id 3 hem antrenman hem ogun hem... su (id 1,2) icin 3 yok: tur uyusmazligi
        assertTrue(err("water", 3, """{"ml":10}""").contains("bulunamadı"))
        assertTrue(err("activity", 3, """{"minutes":10}""").contains("bulunamadı"))
        assertTrue(err("plan", 1, """{"x":1}""").contains("kind"))
        assertTrue(err("weight", 1, """{"kg":80}""").contains("bulunamadı")) // kilo id'si tarih gun numarasidir
        val r = RecRig().call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"meal","id":"abc","changes":{"ml":1}}""")
        assertTrue(r.isError)
    }

    @Test fun weightAndMeasurementDateCannotCollide() {
        val rig = RecRig()
        assertTrue(err("weight", ep("2026-12-01"), """{"date":"2026-11-30"}""", rig).contains("günde tek kayıt"))
        assertTrue(err("measurement", ep("2026-12-01"), """{"date":"2026-11-25"}""", rig).contains("günde tek kayıt"))
    }
}

class DeleteRecordValidationTest {
    @Test fun proposalCarriesFullSnapshotAndDoesNotDelete() {
        val rig = RecRig()
        val r = rig.delete("meal", 2)
        assertFalse(r.text, r.isError)
        val p = rig.store.rows[r.actionId!!]!!.payload as DeleteRecord
        assertEquals(RecordKind.MEAL, p.kind); assertEquals(2L, p.recordId)
        assertEquals("Tavuk pilav", p.before["description"]); assertEquals("700", p.before["calories_kcal"])
        assertEquals(RecSnaps.of(rig.db.meals[1]).signature, p.signature)
        assertEquals(3, rig.db.meals.size)
        assertTrue(r.text.contains("uygulanmadı"))
    }

    @Test fun idMissingKindMismatchAndBulkAreErrors() {
        val rig = RecRig()
        assertTrue(rig.delete("meal", 999).isError)
        assertTrue(rig.delete("water", 3).isError) // id 3 yalniz oguns/antrenmanda var
        assertTrue(rig.call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"meal"}""").isError)
        assertTrue(rig.call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"meal","id":[1,2]}""").isError)
        assertTrue(rig.call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"meal","id":1,"all":true}""").isError)
        assertTrue(rig.call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"plan","id":1}""").isError)
        assertTrue(rig.call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"meal","id":1,"date":"2026-12-02"}""").isError)
        assertTrue(rig.store.rows.isEmpty())
    }

    @Test fun atMostFiveCardsPerMessageAndNoDuplicates() {
        val rig = RecRig()
        val ok = (1..5).map { rig.delete("workout", it.toLong().coerceAtMost(4)) }
        // 1..4 farkli kayit, 5. cagri 4'u tekrar eder
        assertTrue(ok.take(4).none { it.isError })
        assertTrue(ok[4].text, ok[4].isError && ok[4].text.contains("zaten"))
        assertFalse(rig.delete("meal", 1).isError) // 5. kart
        val sixth = rig.delete("meal", 2)
        assertTrue(sixth.text, sixth.isError && sixth.text.contains("en çok 5"))
        assertEquals(5, rig.store.rows.size)
        // yeni kullanici mesaji: sayac sifirlanir
        rig.exec.beginTurn()
        assertFalse(rig.delete("meal", 2).isError)
    }

    @Test fun editAndDeleteShareTheSameLimit() {
        val rig = RecRig()
        repeat(3) { assertFalse(rig.edit("meal", 1L + it, """{"calories_kcal":${100 + it}}""").isError) }
        assertFalse(rig.delete("water", 1).isError)
        assertFalse(rig.edit("water", 2, """{"ml":100}""").isError)
        assertTrue(rig.delete("activity", 1).isError)
    }

    @Test fun engineResetsTheLimitForEachUserMessage() = runBlocking {
        val rig = RecRig()
        val chat = FakeChatStore()
        fun calls(vararg ids: Int) = LlmResult(Status.COMPLETED, "", ids.map { ToolCall("c$it", ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"meal","id":$it}""") })
        val provider = ScriptedProvider(
            listOf(calls(1, 2), LlmResult(Status.COMPLETED, "tamam"), calls(1, 2), LlmResult(Status.COMPLETED, "tamam")),
        )
        val cfg = AssistantConfig(ProviderId.GEMINI, "gemini-test", "medium", "https://x/v1", false, true, false, null)
        val engine = AssistantEngine(
            chat, rig.exec, MemoryUsageStore(), { "test-key-123" }, { cfg }, { _, _ -> provider }, { _, _ -> "CTX" },
            today = { D0 }, now = { 5L },
        )
        val first = engine.send("sil")
        val second = engine.send("tekrar sil") // ayni kayitlar: sayac sifirlandigi icin 'zaten' hatasi OLMAMALI
        assertEquals(2, first.actionIds.size)
        assertEquals(2, second.actionIds.size)
    }
}

class ConfirmRecordChangeTest {
    @Test fun autoAddOnStillLeavesEditAndDeletePending() {
        val rig = RecRig(auto = true) // 'otomatik ekle' ACIK
        val e = rig.edit("meal", 1, """{"calories_kcal":450}""")
        val d = rig.delete("water", 1)
        assertFalse(e.written); assertFalse(d.written)
        assertEquals("PENDING", rig.status(e.actionId)); assertEquals("PENDING", rig.status(d.actionId))
        assertEquals(600, rig.db.meals[0].calories)
        assertEquals(2, rig.db.waters.size)
        assertEquals(0, rig.db.writes)
        assertTrue(ToolDefs.CHANGE_TOOLS.none { ToolDefs.autoApplies(it) })
        assertTrue(ToolDefs.CHANGE_TOOLS.none { it in ToolDefs.RECORD_TOOLS })
        // kayit araci ayni anda otomatik uygulanmaya devam eder (istisna yalniz bunlara)
        assertTrue(ToolDefs.autoApplies(ToolDefs.ADD_MEAL))
    }

    @Test fun editChangesOnlyThatRecord() {
        val rig = RecRig()
        val o = rig.edit("meal", 1, """{"calories_kcal":450,"date":"2026-12-03"}""")
        val c = rig.confirm(o.actionId) as ConfirmResult.Confirmed
        assertTrue(c.summary, c.summary.contains("Kalori: 600 → 450 kcal"))
        assertEquals(450, rig.db.meals[0].calories); assertEquals(ep("2026-12-03"), rig.db.meals[0].epochDay)
        assertEquals("Yulaf", rig.db.meals[0].description) // dokunulmayan alan
        assertEquals(700, rig.db.meals[1].calories); assertEquals(800, rig.db.meals[2].calories)
        assertEquals(3, rig.db.meals.size)
        assertEquals(1, rig.db.writes)
        assertEquals("edit:meal:1", c.ref)
        assertTrue(rig.db.changedCalls > 0)
    }

    @Test fun everyKindEditsTheRightRow() {
        val rig = RecRig()
        rig.confirm(rig.edit("water", 2, """{"ml":750}""").actionId)
        assertEquals(listOf(250, 750), rig.db.waters.map { it.ml })
        rig.confirm(rig.edit("activity", 1, """{"minutes":45,"distance_m":1200,"note":""}""").actionId)
        assertEquals(ActivityLog(1, ep("2026-12-02"), ActivityType.YUZME, 45, 1200, ""), rig.db.acts[0])
        assertEquals(15, rig.db.acts[1].minutes)
        rig.confirm(rig.edit("weight", ep("2026-12-01"), """{"kg":81.25}""").actionId)
        assertEquals(81.25, rig.db.weights.first { it.epochDay == ep("2026-12-01") }.kg, 0.0)
        assertEquals(83.0, rig.db.weights.first { it.epochDay == ep("2026-11-30") }.kg, 0.0)
        rig.confirm(rig.edit("measurement", ep("2026-12-01"), """{"waist_cm":84.5}""").actionId)
        val m = rig.db.meas.first { it.epochDay == ep("2026-12-01") }
        assertEquals(84.5, m.waistCm!!, 0.0); assertEquals(38.0, m.neckCm!!, 0.0); assertNull(m.hipCm)
    }

    @Test fun weightDateMoveDeletesOldKeyAndWritesNew() {
        val rig = RecRig()
        rig.confirm(rig.edit("weight", ep("2026-12-01"), """{"date":"2026-11-29"}""").actionId)
        assertEquals(setOf(ep("2026-11-29"), ep("2026-11-30")), rig.db.weights.map { it.epochDay }.toSet())
        assertEquals(82.5, rig.db.weights.first { it.epochDay == ep("2026-11-29") }.kg, 0.0)
    }

    @Test fun deleteRemovesOnlyThatRow() {
        val rig = RecRig()
        val c = rig.confirm(rig.delete("meal", 2).actionId) as ConfirmResult.Confirmed
        assertEquals(listOf(1L, 3L), rig.db.meals.map { it.id })
        assertEquals("delete:meal:2", c.ref)
        rig.confirm(rig.delete("water", 1).actionId)
        assertEquals(listOf(2L), rig.db.waters.map { it.id })
        rig.confirm(rig.delete("weight", ep("2026-11-30")).actionId)
        assertEquals(listOf(ep("2026-12-01")), rig.db.weights.map { it.epochDay })
        rig.confirm(rig.delete("measurement", ep("2026-11-25")).actionId)
        assertEquals(1, rig.db.meas.size)
        rig.confirm(rig.delete("activity", 2).actionId)
        assertEquals(listOf(1L), rig.db.acts.map { it.id })
    }

    @Test fun secondConfirmWritesNothing() {
        val rig = RecRig()
        val o = rig.delete("meal", 1)
        assertTrue(rig.confirm(o.actionId) is ConfirmResult.Confirmed)
        val writes = rig.db.writes
        // ayni id yeniden eklenmis olsa bile ikinci onay hicbir seye dokunmaz
        rig.db.meals += Meal(1, ep("2026-12-02"), MealType.KAHVALTI, "Yeni", 1.0, 1)
        assertTrue(rig.confirm(o.actionId) is ConfirmResult.AlreadyConfirmed)
        assertEquals(writes, rig.db.writes)
        assertEquals("Yeni", rig.db.meals.last().description)
    }

    @Test fun changedMeanwhileMakesTheProposalInvalidAndWritesNothing() {
        val rig = RecRig()
        val o = rig.edit("meal", 1, """{"calories_kcal":450}""")
        rig.db.meals[0] = rig.db.meals[0].copy(proteinG = 25.0) // arada baska yerden degisti
        val r = rig.confirm(o.actionId)
        assertTrue(r.toString(), r is ConfirmResult.Failed)
        assertEquals(RecordText.STALE, (r as ConfirmResult.Failed).message)
        assertEquals(600, rig.db.meals[0].calories)
        assertEquals(0, rig.db.writes)
        assertEquals("REJECTED", rig.status(o.actionId)) // oneri artik gecersiz
        assertTrue(rig.confirm(o.actionId) is ConfirmResult.AlreadyRejected)
    }

    @Test fun deletedMeanwhileMakesEditAndDeleteInvalid() {
        val rig = RecRig()
        val e = rig.edit("water", 1, """{"ml":300}""")
        rig.exec.beginTurn()
        val d = rig.delete("water", 1)
        rig.db.waters.removeAll { it.id == 1L }
        assertEquals(RecordText.STALE, (rig.confirm(e.actionId) as ConfirmResult.Failed).message)
        assertEquals(RecordText.STALE, (rig.confirm(d.actionId) as ConfirmResult.Failed).message)
        assertEquals(1, rig.db.waters.size)
        assertEquals(0, rig.db.writes)
    }

    @Test fun deleteIsRefusedIfRecordChangedAfterTheProposal() {
        val rig = RecRig()
        val o = rig.delete("activity", 1)
        rig.db.acts[0] = rig.db.acts[0].copy(minutes = 31)
        assertTrue(rig.confirm(o.actionId) is ConfirmResult.Failed)
        assertEquals(2, rig.db.acts.size)
    }

    @Test fun datesAndLimitsAreCheckedAgainAtConfirmTime() {
        val rig = RecRig()
        val o = rig.edit("meal", 1, """{"date":"2026-12-03"}""")
        rig.today = D0.minusDays(1) // onay aninda 'bugun' daha eski: tarih artik gelecekte
        val r = rig.confirm(o.actionId)
        assertTrue(r.toString(), r is ConfirmResult.Failed)
        assertEquals("PENDING", rig.status(o.actionId)) // basarisiz: PENDING'e doner
        assertEquals(0, rig.db.writes)
        rig.today = D0
        assertTrue(rig.confirm(o.actionId) is ConfirmResult.Confirmed)
    }

    @Test fun writeFailureReturnsToPending() {
        val rig = RecRig()
        val o = rig.edit("meal", 1, """{"calories_kcal":450}""")
        rig.db.failWrites = true
        assertTrue(rig.confirm(o.actionId) is ConfirmResult.Failed)
        assertEquals("PENDING", rig.status(o.actionId))
        rig.db.failWrites = false
        assertTrue(rig.confirm(o.actionId) is ConfirmResult.Confirmed)
        assertEquals(450, rig.db.meals[0].calories)
    }

    @Test fun workoutEditAndDeleteGoThroughTheBridgeOnly() {
        val rig = RecRig()
        val e = rig.edit("workout", 1, """{"reps":10,"weight_kg":40,"exercise":"bench press"}""")
        rig.confirm(e.actionId)
        assertEquals(1, rig.bridge.updates.size)
        val u = rig.bridge.updates[0]
        assertEquals(1L, u.id); assertEquals(10, u.reps); assertEquals(40.0, u.weightKg, 0.0); assertEquals("Bench press", u.exercise)
        assertEquals(ep("2026-12-02"), u.epochDay)
        assertTrue("grup yeniden hesaplanir", u.muscleGroup.isNotEmpty())
        assertEquals(37.5, rig.db.workouts.first { it.id == 2L }.weightKg, 0.0) // komsu satir dokunulmadi
        val d = rig.delete("workout", 2)
        rig.confirm(d.actionId)
        assertEquals(listOf(2L), rig.bridge.deletes.map { it.id })
        assertEquals(listOf(1L, 3L, 4L), rig.db.workouts.map { it.id }.sorted())
        assertEquals(0, rig.db.writes) // genel kayit yolu antrenmana yazmaz
    }

    @Test fun workoutWithoutABridgeIsRefusedNotWrittenDirectly() {
        val rig = RecRig(withBridge = false)
        val e = rig.edit("workout", 1, """{"reps":10}""")
        val d = rig.delete("workout", 2)
        assertTrue(rig.confirm(e.actionId) is ConfirmResult.Failed)
        assertTrue(rig.confirm(d.actionId) is ConfirmResult.Failed)
        assertEquals(8, rig.db.workouts.first { it.id == 1L }.reps)
        assertEquals(4, rig.db.workouts.size)
        assertEquals("PENDING", rig.status(e.actionId))
    }

    @Test fun bridgeFailureLeavesTheProposalPending() {
        val rig = RecRig()
        val failing = object : WorkoutMutator {
            override suspend fun update(entry: WorkoutEntry) = throw IllegalStateException("bekleyen düzenleme")
            override suspend fun delete(entry: WorkoutEntry) = throw IllegalStateException("bekleyen düzenleme")
        }
        val writer = RecordChangeWriter(rig.base, rig.db, failing) { D0 }
        val o = rig.delete("workout", 1)
        val r = runBlocking { rig.store.confirmSafely(o.actionId!!, writer) }
        assertTrue(r is ConfirmResult.Failed)
        assertEquals("PENDING", rig.status(o.actionId))
        assertEquals(4, rig.db.workouts.size)
    }

    @Test fun workoutSetsGuardAppliesAtConfirmTimeToo() {
        val rig = RecRig()
        val e = rig.edit("workout", 1, """{"sets":2}""")
        assertFalse(e.isError)
        // arada kayit toplu oldu -> imza degisti -> gecersiz (sets korumasi imzadan once calismaz, imza tum alani kapsar)
        rig.db.workouts[0] = rig.db.workouts[0].copy(sets = 3)
        assertTrue(rig.confirm(e.actionId) is ConfirmResult.Failed)
        assertEquals(3, rig.db.workouts[0].sets)
        assertTrue(rig.bridge.updates.isEmpty())
    }
}

class RecordCardTextTest {
    @Test fun editCardShowsOldToNew() {
        val rig = RecRig()
        val o = rig.edit("meal", 1, """{"calories_kcal":450,"protein_g":25,"date":"2026-12-03","meal_type":"ogle"}""")
        val p = rig.store.rows[o.actionId!!]!!.payload as EditRecord
        val lines = RecordText.editLines(p.kind, p.before, p.changes)
        assertEquals("Öğün: Kahvaltı → Öğle", lines[0])
        assertEquals("Protein: 20 → 25 g", lines[1])
        assertEquals("Kalori: 600 → 450 kcal", lines[2])
        assertEquals("Tarih: ${WriteText.dayMonth(ep("2026-12-02"))} → ${WriteText.dayMonth(ep("2026-12-03"))}", lines[3])
        assertTrue(RecordText.edit(p).contains("Kalori: 600 → 450 kcal"))
        val w = rig.edit("workout", 1, """{"weight_kg":40,"note":"iyi"}""")
        val wl = (rig.store.rows[w.actionId!!]!!.payload as EditRecord).let { RecordText.editLines(it.kind, it.before, it.changes) }
        assertEquals(listOf("Ağırlık: 35 → 40 kg", "Not: — → iyi"), wl)
    }

    @Test fun deleteCardShowsFullContentAndIrreversibleNote() {
        val rig = RecRig()
        val o = rig.delete("meal", 2)
        val p = rig.store.rows[o.actionId!!]!!.payload as DeleteRecord
        val lines = RecordText.fullLines(p.snap)
        assertTrue(lines.toString(), lines.contains("Açıklama: Tavuk pilav") && lines.contains("Kalori: 700 kcal") && lines.contains("Yağ: 15 g"))
        assertTrue(lines[0].startsWith("Tarih: "))
        assertEquals("Geri alınamaz.", RecordText.IRREVERSIBLE)
        assertTrue(RecordText.delete(p).startsWith("Silme — Öğün"))
        assertTrue(ActionTargets.isChange(p)); assertFalse(ActionTargets.isControl(p))
        assertTrue(ActionTargets.isChange(rig.store.rows[rig.edit("water", 1, """{"ml":1}""").actionId!!]!!.payload))
    }

    @Test fun payloadRoundTripAndTamperDetection() {
        val rig = RecRig()
        val e = rig.store.rows[rig.edit("meal", 1, """{"calories_kcal":450}""").actionId!!]!!.payload as EditRecord
        val d = rig.store.rows[rig.delete("water", 2).actionId!!]!!.payload as DeleteRecord
        assertEquals(e, ToolValidator.decode(e.type, ToolValidator.encode(e)))
        assertEquals(d, ToolValidator.decode(d.type, ToolValidator.encode(d)))
        // saklanan goruntu kurcalanirsa (imza uymaz) onay okunamaz
        val tampered = ToolValidator.encode(d).replace("\"ml\":\"500\"", "\"ml\":\"501\"")
        assertNotNull(ToolValidator.decode(d.type, ToolValidator.encode(d)))
        assertNull(ToolValidator.decode(d.type, tampered))
        assertNull(ToolValidator.decode(d.type, "{\"epochDay\":1}"))
        assertEquals(WriteCodec.NOT_EDITABLE, ActionEdit.check(e, D0.plusYears(1)))
    }

    @Test fun signatureChangesWithAnyField() {
        val m = Meal(1, ep("2026-12-02"), MealType.OGLE, "a", 1.0, 100)
        val s = RecSnaps.of(m).signature
        assertEquals(s, RecSnaps.of(m.copy()).signature)
        for (x in listOf(m.copy(description = "b"), m.copy(calories = 101), m.copy(proteinG = 2.0), m.copy(carbsG = 1.0), m.copy(epochDay = m.epochDay + 1), m.copy(mealType = MealType.ARA))) {
            assertTrue(s != RecSnaps.of(x).signature)
        }
        assertTrue(s != RecSnaps.of(m.copy(id = 2)).signature)
    }
}

class RecordSchemaTest {
    private val names = listOf(ReadTools.FIND_RECORDS, ToolDefs.PROPOSE_EDIT_RECORD, ToolDefs.PROPOSE_DELETE_RECORD)
    private val msg = listOf(ChatMessage(Role.USER, listOf(Block.Text("selam"))))
    private val req = LlmRequest("m", SystemPrompt.FIXED, msg, ToolDefs.all, 1000, "medium") { "QUJD" }

    @Test fun toolsAreDefinedWithValidSchemas() {
        for (n in names) {
            val t = ToolDefs.all.single { it.name == n }
            val j = Js.parse(t.parametersJson)
            assertNotNull(n, j)
            assertEquals("object", j!!.get("type").asText())
            assertFalse(t.parametersJson.contains("additionalProperties"))
        }
        assertEquals(ToolDefs.all.size, ToolDefs.all.map { it.name }.toSet().size)
        for (n in listOf(ToolDefs.PROPOSE_EDIT_RECORD, ToolDefs.PROPOSE_DELETE_RECORD)) {
            assertTrue(ToolDefs.all.single { it.name == n }.description.contains("ÖNERİ"))
            assertTrue(n in ToolDefs.WRITE_TOOLS && n in ToolDefs.CHANGE_TOOLS && n in ToolDefs.NEEDS_CONTEXT)
        }
        val edit = Js.parse(ToolDefs.all.single { it.name == ToolDefs.PROPOSE_EDIT_RECORD }.parametersJson)!!
        assertEquals(listOf("kind", "id", "changes"), edit.get("required").map { it.asText() })
        assertEquals("object", edit.get("properties").get("changes").get("type").asText())
        assertEquals(RecordKind.KEYS, edit.get("properties").get("kind").get("enum").map { it.asText() })
        // izinli alanlarin tamami semada var; 'type' (etkinlik turu) yok
        val props = edit.get("properties").get("changes").get("properties")
        for (k in RecordKind.entries) for (f in RecordFields.editable(k)) assertTrue("$k.$f", props.has(f))
        assertFalse(props.has("type"))
    }

    @Test fun inAllProviderBodiesAndGeminiSubsetIsValid() {
        val a = Js.parse(AnthropicWire.buildBody(req))!!.get("tools")
        val g = Js.parse(GeminiWire.buildBody(req))!!.get("tools").get(0).get("functionDeclarations")
        val o = Js.parse(OpenAiWire.buildBody(req, true))!!.get("tools")
        for (n in names) {
            assertTrue(n, a.any { it.get("name").asText() == n })
            assertTrue(n, g.any { it.get("name").asText() == n })
            assertTrue(n, o.any { it.get("function").get("name").asText() == n })
        }
        assertFalse(g.toString().contains("additionalProperties"))
        val ge = g.first { it.get("name").asText() == ToolDefs.PROPOSE_EDIT_RECORD }.get("parameters")
        assertEquals("OBJECT", ge.get("properties").get("changes").get("type").asText())
        assertEquals("INTEGER", ge.get("properties").get("changes").get("properties").get("calories_kcal").get("type").asText())
        assertEquals("STRING", ge.get("properties").get("kind").get("type").asText())
        fun enumsAreStrings(n: com.fasterxml.jackson.databind.JsonNode) {
            if (n.has("enum")) n.get("enum").forEach { assertTrue(it.isTextual) }
            n.forEach { enumsAreStrings(it) }
        }
        enumsAreStrings(Js.parse(GeminiWire.buildBody(req))!!)
    }

    @Test fun noToolOrPromptTextCarriesTheWordKey() {
        // Govde sizinti testi 'key' kelimesini arar: parametre adi ya da metin bunu icermemeli.
        for (t in ToolDefs.all.filter { it.name in names }) {
            assertFalse(t.name, (t.name + t.description + t.parametersJson).lowercase().contains("key"))
        }
        assertFalse(SystemPrompt.FIXED.lowercase().contains("key"))
        for (body in listOf(AnthropicWire.buildBody(req), GeminiWire.buildBody(req), OpenAiWire.buildBody(req, true))) {
            assertFalse(body.contains("key"))
        }
    }

    @Test fun systemPromptTeachesTheRules() {
        val s = SystemPrompt.FIXED
        for (n in names) assertTrue(n, s.contains(n))
        assertTrue(s.contains("ÖNCE find_records") && s.contains("ZORUNDASIN"))
        assertTrue(s.contains("uydurma"))
        assertTrue(s.contains("HANGİSİ"))
        assertTrue(s.contains("limit 1"))
        assertTrue(s.contains("TOPLU SİLMEYİ REDDET") && s.contains("Geçmiş ekranına"))
        assertTrue(s.contains("en çok 5"))
        assertTrue(s.contains("\"Sildim\"") && s.contains("onaylarsan uygulanır"))
        assertTrue(s.contains("plan satırı") || s.contains("Plan satırı"))
    }
}

class RecordCommitSafetyTest {
    @Test fun weightDateTakenAfterTheProposalIsNeverOverwrittenAtConfirm() {
        val rig = RecRig()
        val o = rig.edit("weight", ep("2026-12-01"), """{"date":"2026-11-29"}""")
        assertFalse(o.text, o.isError) // oneri aninda gun bos
        rig.db.weights += BodyWeight(ep("2026-11-29"), 79.0) // arada kullanici o gune tarti girdi
        val r = rig.confirm(o.actionId)
        assertTrue(r.toString(), r is ConfirmResult.Failed)
        assertEquals(79.0, rig.db.weights.first { it.epochDay == ep("2026-11-29") }.kg, 0.0)
        assertEquals(82.5, rig.db.weights.first { it.epochDay == ep("2026-12-01") }.kg, 0.0) // kaynak da silinmedi
        assertEquals(0, rig.db.writes)
        assertEquals("PENDING", rig.status(o.actionId))
    }

    @Test fun measurementDateTakenAfterTheProposalIsNeverOverwrittenAtConfirm() {
        val rig = RecRig()
        val o = rig.edit("measurement", ep("2026-12-01"), """{"date":"2026-11-29"}""")
        assertFalse(o.text, o.isError)
        rig.db.meas += BodyMeasurement(ep("2026-11-29"), 80.0, 36.0, null)
        val r = rig.confirm(o.actionId)
        assertTrue(r.toString(), r is ConfirmResult.Failed)
        assertEquals(80.0, rig.db.meas.first { it.epochDay == ep("2026-11-29") }.waistCm!!, 0.0)
        assertEquals(85.0, rig.db.meas.first { it.epochDay == ep("2026-12-01") }.waistCm!!, 0.0)
        assertEquals(0, rig.db.writes)
    }

    @Test fun unchangedFieldsKeepTheirFullStoredPrecision() {
        val rig = RecRig()
        rig.db.workouts[0] = rig.db.workouts[0].copy(weightKg = 35.123)
        rig.db.meals[0] = rig.db.meals[0].copy(proteinG = 20.043)
        rig.db.meas[0] = rig.db.meas[0].copy(waistCm = 85.043)
        rig.confirm(rig.edit("workout", 1, """{"reps":10}""").actionId)
        assertEquals(35.123, rig.bridge.updates.single().weightKg, 0.0)
        rig.confirm(rig.edit("meal", 1, """{"calories_kcal":450}""").actionId)
        assertEquals(20.043, rig.db.meals[0].proteinG, 0.0)
        rig.confirm(rig.edit("measurement", ep("2026-12-01"), """{"neck_cm":37}""").actionId)
        val m = rig.db.meas.first { it.epochDay == ep("2026-12-01") }
        assertEquals(85.043, m.waistCm!!, 0.0); assertEquals(37.0, m.neckCm!!, 0.0)
    }

    @Test fun sideEffectsRunAfterTheWriteAndOnlyOnSuccess() {
        val rig = RecRig()
        val o = rig.edit("meal", 1, """{"calories_kcal":450}""")
        assertEquals(0, rig.db.changedCalls)
        rig.confirm(o.actionId)
        assertEquals("yazma sirasinda henuz yenilenmemis olmali", 0, rig.db.changedAtWrite)
        assertEquals(1, rig.db.changedCalls)
        // basarisiz onay yenileme tetiklemez
        val rig2 = RecRig()
        val s = rig2.edit("water", 1, """{"ml":300}""")
        rig2.db.waters[0] = rig2.db.waters[0].copy(ml = 251)
        rig2.confirm(s.actionId)
        assertEquals(0, rig2.db.changedCalls)
    }

    @Test fun bridgeBusyMessageReachesTheUser() {
        val rig = RecRig()
        val busy = object : WorkoutMutator {
            override suspend fun update(entry: WorkoutEntry) = throw com.emir.gym.ui.SetRowsCore.WorkoutBusyException("Bekleyen düzenleme tamamlanamadı; tekrar dene")
            override suspend fun delete(entry: WorkoutEntry) = throw com.emir.gym.ui.SetRowsCore.WorkoutBusyException("Bekleyen düzenleme tamamlanamadı; tekrar dene")
        }
        val writer = RecordChangeWriter(rig.base, rig.db, busy) { D0 }
        val o = rig.delete("workout", 1)
        val r = runBlocking { rig.store.confirmSafely(o.actionId!!, writer) } as ConfirmResult.Failed
        assertTrue(r.message, r.message.contains("Bekleyen düzenleme tamamlanamadı"))
        assertEquals("PENDING", rig.status(o.actionId))
        assertEquals(4, rig.db.workouts.size)
    }
}
