package com.emir.gym.assistant

import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyProfile
import com.emir.gym.data.CustomExercise
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.ReminderSettings
import com.emir.gym.data.Sex
import com.emir.gym.ui.CardEdit
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val T0 = LocalDate.of(2026, 12, 3) // Persembe

/** Bellek ici sahte uygulama: her yazma sayilir (yan etki yok mu kontrolu icin). */
private class WtGateway : WriteGateway {
    val measurements = HashMap<Long, BodyMeasurement>()
    var upserts = 0
    val days = (1..7).associateWith {
        PlanDay(it, "Gün $it", when (it) { 3 -> PlanDayType.YUZME; 6, 7 -> PlanDayType.DINLENME; else -> PlanDayType.AGIRLIK })
    }
    val plan = ArrayList<PlanExercise>()
    private var nextId = 1L
    val custom = ArrayList<CustomExercise>()
    var prof = BodyProfile(heightCm = 178.0, age = 28, sex = Sex.MALE)
    var rem = ReminderSettings()
    var goal = NutritionGoals()
    var tracker = false
    var notif = true
    var failUpsert = false
    var profileWrites = 0; var reminderWrites = 0; var goalWrites = 0; var trackerWrites = 0
    var planWrites = 0; var planChanged = 0; var settingChanged = 0

    val totalWrites get() = upserts + profileWrites + reminderWrites + goalWrites + trackerWrites + planWrites

    fun seed(weekday: Int, name: String, sets: Int = 3, reps: Int = 8, rest: Int = 90, note: String = "") {
        plan += PlanExercise(nextId++, weekday, plan.count { it.weekday == weekday }, name, "", sets, reps, rest, note)
    }

    fun data() = AssistantData(
        days.values.toList(), plan.toList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), goal,
        measurements = measurements.values.toList(), profile = prof, custom = custom.toList(), reminders = rem, persistentTracker = tracker,
    )

    override suspend fun measurementOn(epochDay: Long) = measurements[epochDay]
    override suspend fun upsertMeasurement(m: BodyMeasurement) {
        if (failUpsert) throw IllegalStateException("disk")
        upserts++; measurements[m.epochDay] = m
    }
    override suspend fun planDay(weekday: Int) = days[weekday]
    override suspend fun planExercises(weekday: Int) = plan.filter { it.weekday == weekday }.sortedBy { it.position }
    override suspend fun customExercises() = custom.toList()
    override suspend fun addPlan(ex: PlanExercise): Long {
        planWrites++
        val id = nextId++
        plan += ex.copy(id = id, position = plan.count { it.weekday == ex.weekday })
        return id
    }
    override suspend fun updatePlan(ex: PlanExercise) { planWrites++; val i = plan.indexOfFirst { it.id == ex.id }; plan[i] = ex }
    override suspend fun removePlan(ex: PlanExercise) {
        planWrites++
        plan.removeAll { it.id == ex.id }
        plan.filter { it.weekday == ex.weekday }.sortedBy { it.position }.forEachIndexed { i, e -> plan[plan.indexOf(e)] = e.copy(position = i) }
    }
    override fun profile() = prof
    override fun setProfile(p: BodyProfile): Boolean { profileWrites++; prof = p; return true }
    override fun reminders() = rem
    override fun setReminders(r: ReminderSettings): Boolean { reminderWrites++; rem = r; return true }
    override fun goals() = goal
    override fun setWaterGoal(ml: Int): Boolean { goalWrites++; goal = goal.copy(waterMl = ml); return true }
    override fun setCalorieGoal(kcal: Int?): Boolean { goalWrites++; goal = goal.copy(calories = kcal); return true }
    override fun persistentTracker() = tracker
    override fun setPersistentTracker(on: Boolean) { trackerWrites++; tracker = on }
    override fun notificationsEnabled() = notif
    override fun planChanged() { planChanged++ }
    override fun settingChanged() { settingChanged++ }
}

private class WtRig(auto: Boolean = false) {
    val gw = WtGateway()
    val store = FakeActionStore()
    val base = RecordingWriter()
    val writer = WriteToolsWriter(base, gw)
    var autoOn = auto
    val exec = ToolExecutor(store, writer, { gw.data() }, { autoOn }, { T0 }, { 1L })

    fun call(name: String, json: String) = runBlocking { exec.run(ToolCall("c", name, json)) }
    fun confirm(id: Long?) = runBlocking { exec.confirm(id!!) }
}

private fun valid(name: String, json: String, gw: WtGateway = WtGateway()): Validation =
    ToolValidator.validate(name, ToolValidator.parseArgs(json)!!, T0, gw.data())

private fun err(name: String, json: String, gw: WtGateway = WtGateway()): String = (valid(name, json, gw) as Validation.Invalid).message
private inline fun <reified T : ActionPayload> okp(name: String, json: String, gw: WtGateway = WtGateway()): T =
    (valid(name, json, gw) as Validation.Ok).payload as T

class MeasurementToolTest {
    private val M = ToolDefs.LOG_BODY_MEASUREMENT

    @Test fun okDefaultsToTodayAndRoundsOneDecimal() {
        val p = okp<ActionPayload.LogMeasurement>(M, """{"waist_cm":85.54,"neck_cm":"38,0"}""")
        assertEquals(T0.toEpochDay(), p.epochDay)
        assertEquals(85.5, p.waistCm, 0.0); assertEquals(38.0, p.neckCm, 0.0); assertNull(p.hipCm)
        val d = LocalDate.of(LocalDate.now().year, 12, 1).toEpochDay()
        assertEquals("Ölçü: bel 85.5 cm · boyun 38 cm · 1 Aralık", ToolValidator.describe(p.copy(epochDay = d)))
    }

    @Test fun boundsAreSameAsBodyLogic() {
        okp<ActionPayload.LogMeasurement>(M, """{"waist_cm":40,"neck_cm":20,"hip_cm":50}""")
        okp<ActionPayload.LogMeasurement>(M, """{"waist_cm":250,"neck_cm":70,"hip_cm":250}""")
        for (bad in listOf("""{"waist_cm":39.9,"neck_cm":38}""", """{"waist_cm":250.1,"neck_cm":38}""", """{"waist_cm":85,"neck_cm":19.9}""",
            """{"waist_cm":85,"neck_cm":70.1}""", """{"waist_cm":85,"neck_cm":38,"hip_cm":49.9}""", """{"waist_cm":85,"neck_cm":38,"hip_cm":250.1}""",
            """{"waist_cm":"abc","neck_cm":38}""", """{"waist_cm":85,"neck_cm":38,"hip_cm":"x"}""")) {
            assertTrue(bad, err(M, bad).startsWith("Hata"))
        }
    }

    @Test fun missingValueTellsModelToAsk() {
        assertTrue(err(M, """{"neck_cm":38}""").contains("sor"))
        assertTrue(err(M, """{"waist_cm":85}""").contains("sor"))
        assertTrue(err(M, "{}").startsWith("Hata"))
    }

    @Test fun hipOptionalForAnySex() {
        val gw = WtGateway().also { it.prof = BodyProfile(sex = Sex.FEMALE) }
        assertNull(okp<ActionPayload.LogMeasurement>(M, """{"waist_cm":85,"neck_cm":38}""", gw).hipCm)
        assertEquals(95.0, okp<ActionPayload.LogMeasurement>(M, """{"waist_cm":85,"neck_cm":38,"hip_cm":95}""", gw).hipCm!!, 0.0)
    }

    @Test fun futureDateRejectedPastAccepted() {
        assertTrue(err(M, """{"date":"2026-12-04","waist_cm":85,"neck_cm":38}""").contains("gelecek"))
        assertEquals(LocalDate.of(2026, 12, 1).toEpochDay(), okp<ActionPayload.LogMeasurement>(M, """{"date":"2026-12-01","waist_cm":85,"neck_cm":38}""").epochDay)
    }

    @Test fun replacesFlagWhenDayHasMeasurement() {
        val gw = WtGateway().also { it.measurements[T0.toEpochDay()] = BodyMeasurement(T0.toEpochDay(), 90.0, 40.0) }
        val p = okp<ActionPayload.LogMeasurement>(M, """{"waist_cm":85,"neck_cm":38}""", gw)
        assertTrue(p.replaces)
        assertTrue(ToolValidator.describe(p).contains("üzerine yazılır"))
        assertFalse(okp<ActionPayload.LogMeasurement>(M, """{"date":"2026-12-01","waist_cm":85,"neck_cm":38}""", gw).replaces)
    }

    @Test fun codecRoundTripAndEditChecks() {
        val p = ActionPayload.LogMeasurement(T0.toEpochDay(), 85.5, 38.0, 95.0, true)
        assertEquals(p, ToolValidator.decode(M, ToolValidator.encode(p)))
        assertEquals(p.copy(hipCm = null), ToolValidator.decode(M, ToolValidator.encode(p.copy(hipCm = null))))
        assertNull(ActionEdit.check(p, T0))
        assertNotNull(ActionEdit.check(p.copy(waistCm = 39.0), T0))
        assertNotNull(ActionEdit.check(p.copy(neckCm = 71.0), T0))
        assertNotNull(ActionEdit.check(p.copy(hipCm = 251.0), T0))
        assertNotNull(ActionEdit.check(p.copy(epochDay = T0.toEpochDay() + 1), T0))
        assertEquals(85.6, (ActionEdit.normalize(p.copy(waistCm = 85.55)) as ActionPayload.LogMeasurement).waistCm, 0.0)
    }

    @Test fun cardEditUsesSameBoundsAndKeepsReplacesOnlyForSameDay() {
        val p = ActionPayload.LogMeasurement(T0.toEpochDay(), 85.5, 38.0, null, true)
        val f = CardEdit.formOf(p)
        assertEquals("85.5", f.waist); assertEquals("2026-12-03", f.date)
        assertEquals(p, (CardEdit.toPayload(p, f, T0) as CardEdit.Result.Ok).payload)
        fun fields(f2: com.emir.gym.ui.EditForm) = (CardEdit.toPayload(p, f2, T0) as CardEdit.Result.Invalid).fields
        assertEquals(setOf("waist"), fields(f.copy(waist = "39")))
        assertEquals(setOf("neck"), fields(f.copy(neck = "71")))
        assertEquals(setOf("hip"), fields(f.copy(hip = "49")))
        assertEquals(setOf("date"), fields(f.copy(date = "x")))
        assertTrue(CardEdit.toPayload(p, f.copy(date = "2026-12-04"), T0) is CardEdit.Result.Invalid)
        val moved = (CardEdit.toPayload(p, f.copy(date = "2026-12-01", hip = "96,25"), T0) as CardEdit.Result.Ok).payload as ActionPayload.LogMeasurement
        assertFalse(moved.replaces); assertEquals(96.3, moved.hipCm!!, 0.0)
    }

    @Test fun proposalDoesNotWriteConfirmWritesAndOverwritesSameDay() = runBlocking {
        val r = WtRig()
        val o = r.call(M, """{"waist_cm":85.5,"neck_cm":38}""")
        assertFalse(o.text, o.isError)
        assertTrue(o.text.contains("henüz kaydedilmedi"))
        assertEquals(0, r.gw.upserts); assertEquals("PENDING", r.store.rows[o.actionId]!!.status)
        val c = r.confirm(o.actionId) as ConfirmResult.Confirmed
        assertNull(c.record)
        assertEquals(BodyMeasurement(T0.toEpochDay(), 85.5, 38.0, null), r.gw.measurements[T0.toEpochDay()])
        // ikinci confirm yazmaz
        assertTrue(r.confirm(o.actionId) is ConfirmResult.AlreadyConfirmed)
        assertEquals(1, r.gw.upserts)
        // ayni gune ikinci oneri: kart notu + onayda uzerine yazar
        val o2 = r.call(M, """{"waist_cm":84,"neck_cm":37.5}""")
        assertTrue(o2.text.contains("üzerine yazılır"))
        val c2 = r.confirm(o2.actionId) as ConfirmResult.Confirmed
        assertTrue(c2.record!!.contains("üzerine yazıldı"))
        assertEquals(1, r.gw.measurements.size)
        assertEquals(84.0, r.gw.measurements[T0.toEpochDay()]!!.waistCm!!, 0.0)
    }

    @Test fun missingHipKeepsOldHipOfThatDay() = runBlocking {
        val r = WtRig()
        r.gw.measurements[T0.toEpochDay()] = BodyMeasurement(T0.toEpochDay(), 90.0, 40.0, 95.0)
        val o = r.call(M, """{"waist_cm":85,"neck_cm":38}""")
        assertTrue(o.text, o.text.contains("kalça verilmedi: eski kalça korunur"))
        val c = r.confirm(o.actionId) as ConfirmResult.Confirmed
        assertTrue(c.record!!.contains("eski kalça korunur"))
        assertEquals(BodyMeasurement(T0.toEpochDay(), 85.0, 38.0, 95.0), r.gw.measurements[T0.toEpochDay()])
        // kalca verilirse yenisi yazilir; eski olcu yoksa kalca bos kalir
        r.confirm(r.call(M, """{"waist_cm":84,"neck_cm":38,"hip_cm":100}""").actionId)
        assertEquals(100.0, r.gw.measurements[T0.toEpochDay()]!!.hipCm!!, 0.0)
        val r2 = WtRig()
        r2.confirm(r2.call(M, """{"waist_cm":85,"neck_cm":38}""").actionId)
        assertNull(r2.gw.measurements[T0.toEpochDay()]!!.hipCm)
    }

    @Test fun writeFailureLeavesPending() = runBlocking {
        val r = WtRig()
        r.gw.failUpsert = true
        val id = r.call(M, """{"waist_cm":85,"neck_cm":38}""").actionId
        assertTrue(r.confirm(id) is ConfirmResult.Failed)
        assertEquals("PENDING", r.store.rows[id]!!.status)
        assertEquals(0, r.gw.upserts)
    }

    @Test fun autoAddWritesMeasurementLikeOtherRecords() {
        val r = WtRig(auto = true)
        val o = r.call(M, """{"waist_cm":85,"neck_cm":38}""")
        assertTrue(o.written)
        assertEquals(1, r.gw.upserts)
    }
}

class ProfileToolTest {
    private val P = ToolDefs.UPDATE_PROFILE

    @Test fun partialUpdateKeepsOldValuesForCard() {
        val p = okp<ActionPayload.UpdateProfile>(P, """{"height_cm":180}""")
        assertEquals(180.0, p.heightCm!!, 0.0); assertNull(p.age); assertNull(p.sex)
        assertEquals(178.0, p.oldHeightCm!!, 0.0)
        assertEquals(listOf("Boy: 178 → 180 cm"), WriteText.profileLines(p))
        assertEquals(p, ToolValidator.decode(P, ToolValidator.encode(p)))
    }

    @Test fun boundsAndMissingFields() {
        okp<ActionPayload.UpdateProfile>(P, """{"height_cm":100}"""); okp<ActionPayload.UpdateProfile>(P, """{"height_cm":250}""")
        okp<ActionPayload.UpdateProfile>(P, """{"age":14}"""); okp<ActionPayload.UpdateProfile>(P, """{"age":100}""")
        for (bad in listOf("""{"height_cm":99.9}""", """{"height_cm":250.1}""", """{"age":13}""", """{"age":101}""", """{"age":30.5}""", """{"sex":"x"}""", """{"height_cm":"abc"}""", "{}", """{"height_cm":null}""")) {
            assertTrue(bad, err(P, bad).startsWith("Hata"))
        }
        assertTrue(err(P, "{}").contains("en az bir alan"))
    }

    @Test fun turkishSexWordsAreTranslated() {
        assertEquals(Sex.FEMALE, okp<ActionPayload.UpdateProfile>(P, """{"sex":"Kadın"}""").sex)
        assertEquals(Sex.FEMALE, okp<ActionPayload.UpdateProfile>(P, """{"sex":"female"}""").sex)
        val gw = WtGateway().also { it.prof = BodyProfile(sex = Sex.FEMALE) }
        assertEquals(Sex.MALE, okp<ActionPayload.UpdateProfile>(P, """{"sex":"ERKEK"}""", gw).sex)
    }

    @Test fun unchangedValuesAreNotAChange() {
        assertTrue(err(P, """{"height_cm":178,"age":28,"sex":"male"}""").contains("değişiklik yok"))
        val p = okp<ActionPayload.UpdateProfile>(P, """{"height_cm":178,"age":29}""")
        assertNull(p.heightCm); assertEquals(29, p.age)
    }

    @Test fun proposalDoesNotWriteConfirmWritesOnlyGivenFields() = runBlocking {
        val r = WtRig()
        val o = r.call(P, """{"height_cm":180}""")
        assertTrue(o.text.contains("henüz uygulanmadı"))
        assertEquals(0, r.gw.profileWrites)
        assertTrue(r.confirm(o.actionId) is ConfirmResult.Confirmed)
        assertEquals(BodyProfile(180.0, 28, Sex.MALE), r.gw.prof)
        assertTrue(r.confirm(o.actionId) is ConfirmResult.AlreadyConfirmed)
        assertEquals(1, r.gw.profileWrites)
    }

    @Test fun editedConfirmIsRefused() = runBlocking {
        val r = WtRig()
        val o = r.call(P, """{"height_cm":180}""")
        val p = (r.store.rows[o.actionId]!!.payload) as ActionPayload.UpdateProfile
        assertTrue(confirmEditedWith(r.store, r.writer, o.actionId!!, p.copy(heightCm = 190.0), T0) is ConfirmResult.Failed)
        assertEquals(0, r.gw.profileWrites); assertEquals("PENDING", r.store.rows[o.actionId]!!.status)
    }
}

class PlanToolTest {
    private val E = ToolDefs.EDIT_PLAN
    private fun gw() = WtGateway().also {
        it.seed(5, "Calf raise"); it.seed(5, "Leg press", 3, 8, 90); it.seed(2, "Leg press", 3, 8, 90); it.seed(5, "Hip thrust")
    }

    @Test fun weekdayTranslation() {
        val g = gw()
        fun wd(v: String) = okp<ActionPayload.EditPlan>(E, """{"operation":"add","weekday":$v,"exercise":"Face pull"}""", g).weekday
        assertEquals(4, wd("4")); assertEquals(4, wd("\"Perşembe\"")); assertEquals(4, wd("\"persembe\"")); assertEquals(4, wd("\"THURSDAY\""))
        assertEquals(1, wd("\"monday\"")); assertEquals(2, wd("\"Salı\"")); assertEquals(5, wd("\"cuma\"")); assertEquals(4, wd("\"4\""))
        for (b in listOf("0", "8", "4.5", "\"funday\"", "null")) assertTrue(b, err(E, """{"operation":"add","weekday":$b,"exercise":"Face pull"}""", g).startsWith("Hata"))
    }

    @Test fun addDefaultsAndLimits() {
        val g = gw()
        val p = okp<ActionPayload.EditPlan>(E, """{"operation":"add","weekday":4,"exercise":"face pull"}""", g)
        assertEquals("Face pull", p.exercise); assertEquals(3, p.sets); assertEquals(8, p.reps); assertEquals(90, p.restSec); assertTrue(p.inCatalog)
        assertEquals("Perşembe planına eklenecek: Face pull 3×8 · 90 sn", WriteText.plan(p))
        okp<ActionPayload.EditPlan>(E, """{"operation":"add","weekday":4,"exercise":"Face pull","sets":20,"reps":100,"rest_sec":3600}""", g)
        okp<ActionPayload.EditPlan>(E, """{"operation":"add","weekday":4,"exercise":"Face pull","sets":1,"reps":1,"rest_sec":10}""", g)
        for (b in listOf(""""sets":0""", """"sets":21""", """"reps":0""", """"reps":101""", """"rest_sec":9""", """"rest_sec":3601""", """"sets":2.5""", """"sets":"x"""")) {
            assertTrue(b, err(E, """{"operation":"add","weekday":4,"exercise":"Face pull",$b}""", g).startsWith("Hata"))
        }
        assertTrue(err(E, """{"operation":"add","weekday":4,"exercise":"x"}""".replace("\"x\"", "\"" + "x".repeat(61) + "\""), g).startsWith("Hata"))
        assertTrue(err(E, """{"operation":"add","weekday":4,"exercise":"  "}""", g).startsWith("Hata"))
        assertTrue(err(E, """{"operation":"bogus","weekday":4,"exercise":"Face pull"}""", g).startsWith("Hata"))
    }

    @Test fun onlyWeightDaysAcceptNewExercises() {
        val g = gw()
        for (wd in listOf(3, 6, 7)) {
            val m = err(E, """{"operation":"add","weekday":$wd,"exercise":"Face pull"}""", g)
            assertTrue(m, m.contains("bu gün ağırlık günü değil"))
        }
        for (wd in listOf(1, 2, 4, 5)) okp<ActionPayload.EditPlan>(E, """{"operation":"add","weekday":$wd,"exercise":"Face pull"}""", g)
        // plan_days'te hic satir yoksa da ekleme yapilmaz
        val none = ToolValidator.validate(E, ToolValidator.parseArgs("""{"operation":"add","weekday":4,"exercise":"Face pull"}""")!!, T0, emptyData())
        assertTrue(none is Validation.Invalid)
    }

    @Test fun duplicateAddIsRejectedCaseAndAliasInsensitive() {
        val g = gw()
        val m = err(E, """{"operation":"add","weekday":5,"exercise":"calf RAISE"}""", g)
        assertTrue(m, m.contains("zaten var"))
        // baska gunde ayni hareket serbest
        okp<ActionPayload.EditPlan>(E, """{"operation":"add","weekday":4,"exercise":"Calf raise"}""", g)
    }

    @Test fun unknownExerciseAcceptedAsWrittenWithCatalogNote() {
        val p = okp<ActionPayload.EditPlan>(E, """{"operation":"add","weekday":4,"exercise":"Zorlu Hareket"}""", gw())
        assertEquals("Zorlu Hareket", p.exercise); assertFalse(p.inCatalog)
        assertTrue(WriteText.plan(p).contains("katalogda yok"))
        val g = gw().also { it.custom += CustomExercise("Zorlu Hareket", "BACAK") }
        assertTrue(okp<ActionPayload.EditPlan>(E, """{"operation":"add","weekday":4,"exercise":"Zorlu Hareket"}""", g).inCatalog)
    }

    @Test fun removeRequiresExistingAndNotesHistoryKept() {
        val g = gw()
        val p = okp<ActionPayload.EditPlan>(E, """{"operation":"remove","weekday":5,"exercise":"Calf raise"}""", g)
        assertEquals("Cuma planından çıkarılacak: Calf raise (geçmiş kayıtların silinmez)", WriteText.plan(p))
        val m = err(E, """{"operation":"remove","weekday":4,"exercise":"Calf raise"}""", g)
        assertTrue(m, m.contains("yok"))
    }

    @Test fun updateOnlyGivenFieldsAndShowsBeforeAfter() {
        val g = gw()
        val p = okp<ActionPayload.EditPlan>(E, """{"operation":"update","weekday":2,"exercise":"Leg press","sets":4}""", g)
        assertEquals(4, p.sets); assertNull(p.reps); assertNull(p.restSec)
        assertEquals("Salı planında güncellenecek: Leg press 3×8 → 4×8", WriteText.plan(p))
        assertTrue(WriteText.plan(okp<ActionPayload.EditPlan>(E, """{"operation":"update","weekday":2,"exercise":"Leg press","rest_sec":120}""", g)).contains("90 → 120 sn"))
        assertTrue(err(E, """{"operation":"update","weekday":2,"exercise":"Leg press"}""", g).contains("sets, reps"))
        assertTrue(err(E, """{"operation":"update","weekday":2,"exercise":"Leg press","sets":3}""", g).contains("değişiklik yok"))
        assertTrue(err(E, """{"operation":"update","weekday":4,"exercise":"Leg press","sets":4}""", g).contains("yok"))
        assertEquals(p, ToolValidator.decode(E, ToolValidator.encode(p)))
    }

    @Test fun confirmAddRemoveUpdateAndCompaction() = runBlocking {
        val r = WtRig().also { it.gw.seed(5, "Calf raise"); it.gw.seed(5, "Leg press"); it.gw.seed(5, "Hip thrust") }
        // add
        val a = r.call(E, """{"operation":"add","weekday":4,"exercise":"face pull","rest_sec":60}""")
        assertTrue(a.text.contains("henüz uygulanmadı")); assertEquals(0, r.gw.planWrites)
        assertTrue(r.confirm(a.actionId) is ConfirmResult.Confirmed)
        val face = r.gw.plan.single { it.weekday == 4 }
        assertEquals("Face pull", face.name); assertEquals("OMUZ", face.muscleGroup); assertEquals(60, face.restSeconds); assertEquals(0, face.position)
        assertTrue(r.confirm(a.actionId) is ConfirmResult.AlreadyConfirmed)
        assertEquals(1, r.gw.planWrites)
        // ikinci add (ayni hareket) artik reddedilir
        assertTrue(r.call(E, """{"operation":"add","weekday":4,"exercise":"Face pull"}""").isError)
        // remove -> sira sikisir
        val rm = r.call(E, """{"operation":"remove","weekday":5,"exercise":"Calf raise"}""")
        assertTrue(r.confirm(rm.actionId) is ConfirmResult.Confirmed)
        assertEquals(listOf("Leg press" to 0, "Hip thrust" to 1), r.gw.plan.filter { it.weekday == 5 }.sortedBy { it.position }.map { it.name to it.position })
        // update
        val up = r.call(E, """{"operation":"update","weekday":5,"exercise":"Leg press","sets":4,"note":"agir"}""")
        assertTrue(r.confirm(up.actionId) is ConfirmResult.Confirmed)
        val lp = r.gw.plan.single { it.name == "Leg press" }
        assertEquals(4, lp.sets); assertEquals(8, lp.targetReps); assertEquals(90, lp.restSeconds); assertEquals("agir", lp.note)
        assertEquals(3, r.gw.planChanged)
    }

    @Test fun confirmRechecksStateChangedSinceProposal() = runBlocking {
        val r = WtRig()
        val a = r.call(E, """{"operation":"add","weekday":4,"exercise":"Face pull"}""")
        r.gw.seed(4, "Face pull") // arada kullanici ekledi
        val res = r.confirm(a.actionId)
        assertTrue(res.toString(), res is ConfirmResult.Failed && res.message.contains("zaten"))
        assertEquals("PENDING", r.store.rows[a.actionId]!!.status)
        assertEquals(0, r.gw.planWrites)
    }

    @Test fun autoAddOnStillNeedsConfirmation() {
        val r = WtRig(auto = true)
        r.gw.seed(5, "Calf raise")
        for (json in listOf(
            """{"operation":"add","weekday":4,"exercise":"Face pull"}""",
            """{"operation":"remove","weekday":5,"exercise":"Calf raise"}""",
            """{"operation":"update","weekday":5,"exercise":"Calf raise","sets":5}""",
        )) {
            val o = r.call(E, json)
            assertFalse(o.text, o.isError); assertFalse(o.written)
            assertEquals("PENDING", r.store.rows[o.actionId]!!.status)
        }
        assertEquals(0, r.gw.planWrites)
    }

    @Test fun editedConfirmIsRefused() = runBlocking {
        val r = WtRig()
        val o = r.call(E, """{"operation":"add","weekday":4,"exercise":"Face pull"}""")
        val p = r.store.rows[o.actionId]!!.payload as ActionPayload.EditPlan
        assertTrue(confirmEditedWith(r.store, r.writer, o.actionId!!, p.copy(sets = 5), T0) is ConfirmResult.Failed)
        assertEquals(0, r.gw.planWrites)
    }
}

class SettingsToolTest {
    private val S = ToolDefs.UPDATE_SETTINGS

    /** Asistanin ASLA degistiremeyecegi ayarlar (ve adi benzer varyantlar). */
    private val forbidden = listOf(
        "auto_add", "autoAdd", "AUTO_ADD", " auto_add ", "api_key", "apiKey", "anthropic_api_key", "gemini_api_key", "openai_api_key", "key",
        "provider", "model", "base_url", "baseUrl", "supports_images", "supports_tools", "image_enabled", "tools_enabled",
        "daily_limit", "dailyLimit", "daily_count", "usage_count", "request_count",
        "show_exercise_on_lock", "lockscreen_exercise_name", "lock_screen_show_exercise",
        "notification_permission", "notifications_enabled", "privacy", "analytics", "body_photos", "body_photo_enabled", "body_photo_lock", "photo_privacy",
        "theme", "dark_mode", "accent", "body_weight_kg", "protein_per_kg_min", "waterEnabled", "water_reminder", "rem_water_on", "",
        "water_reminder_enabled2", "water_reminder_enabled;auto_add", "../auto_add",
    )

    @Test fun everyForbiddenKeyIsRejectedWithNoSideEffects() = runBlocking {
        val r = WtRig(auto = true) // otomatik ekle acik olsa bile
        for (k in forbidden) {
            val o = r.call(S, """{"setting":"$k","value":"true"}""")
            assertTrue("'$k' kabul edildi: ${o.text}", o.isError)
            assertTrue(o.text.startsWith("Hata"))
            assertNull(k, o.actionId)
        }
        assertTrue(r.store.rows.isEmpty())
        assertEquals(0, r.gw.totalWrites); assertEquals(0, r.gw.settingChanged)
        assertEquals(ReminderSettings(), r.gw.rem); assertEquals(NutritionGoals(), r.gw.goal)
        // key eksik / turu yanlis
        assertTrue(r.call(S, """{"value":"true"}""").isError)
        assertTrue(r.call(S, """{"setting":123,"value":"true"}""").isError)
        assertTrue(r.store.rows.isEmpty())
    }

    @Test fun forbiddenKeyIsAlsoRefusedAtConfirmAndOnDecode() = runBlocking {
        // Elle sokulmus (bozuk) satir: decode null; yazici da reddeder.
        val forged = ActionPayload.UpdateSetting(T0.toEpochDay(), "auto_add", "true", "false")
        assertNull(ToolValidator.decode(ToolDefs.UPDATE_SETTINGS, ToolValidator.encode(forged)))
        val r = WtRig()
        val id = r.store.insert(forged, 1L)
        val res = runBlocking { r.exec.confirm(id) }
        assertTrue(res.toString(), res is ConfirmResult.Failed)
        assertEquals(0, r.gw.totalWrites)
        assertEquals("PENDING", r.store.rows[id]!!.status)
    }

    @Test fun whitelistIsExactlyTheSpecifiedKeys() {
        assertEquals(
            setOf(
                "water_reminder_enabled", "water_reminder_start", "water_reminder_end", "water_reminder_interval_min", "water_reminder_amount_ml",
                "water_auto_amount", "creatine", "water_base_goal_ml", "calorie_goal", "weekly_report_enabled", "weekly_report_day",
                "weekly_report_time", "sleep_reminder_enabled", "sleep_reminder_time", "persistent_water_tracker",
            ),
            SettingKey.KEYS.toSet(),
        )
        // sema enum'u ayni liste
        val spec = ToolDefs.all.first { it.name == S }
        assertEquals(SettingKey.KEYS, Js.parse(spec.parametersJson)!!.get("properties").get("setting").get("enum").map { it.asText() })
    }

    @Test fun valueTypesBoundsAndCrossFieldRules() {
        val g = WtGateway()
        fun ok(k: String, v: String) = okp<ActionPayload.UpdateSetting>(S, """{"setting":"$k","value":$v}""", g)
        fun bad(k: String, v: String) = err(S, """{"setting":"$k","value":$v}""", g)
        assertEquals("09:00", ok("water_reminder_start", "\"9:00\"").value)
        assertEquals("true", ok("water_reminder_enabled", "true").value); assertEquals("true", ok("water_reminder_enabled", "\"açık\"").value)
        assertEquals("30", ok("water_reminder_interval_min", "30").value); assertEquals("360", ok("water_reminder_interval_min", "\"360\"").value)
        assertEquals("100", ok("water_reminder_amount_ml", "100").value); assertEquals("1000", ok("water_reminder_amount_ml", "1000").value)
        assertEquals("1500", ok("water_base_goal_ml", "1500").value); assertEquals("6000", ok("water_base_goal_ml", "6000").value)
        assertEquals("1000", ok("calorie_goal", "1000").value); assertEquals("6000", ok("calorie_goal", "6000").value)
        g.goal = g.goal.copy(calories = 2200)
        assertEquals("off", ok("calorie_goal", "\"off\"").value)
        assertEquals("1", ok("weekly_report_day", "1").value); assertEquals("4", ok("weekly_report_day", "\"Perşembe\"").value)
        assertEquals("true", ok("creatine", "true").value)
        for ((k, v) in listOf(
            "water_reminder_interval_min" to "29", "water_reminder_interval_min" to "361", "water_reminder_amount_ml" to "99", "water_reminder_amount_ml" to "1001",
            "water_base_goal_ml" to "1499", "water_base_goal_ml" to "6001", "calorie_goal" to "999", "calorie_goal" to "6001", "calorie_goal" to "0",
            "weekly_report_day" to "0", "weekly_report_day" to "8", "water_reminder_start" to "\"25:00\"", "water_reminder_start" to "\"9\"",
            "water_reminder_start" to "\"09:60\"", "weekly_report_time" to "\"abc\"", "sleep_reminder_time" to "true",
            "water_reminder_enabled" to "\"belki\"", "water_reminder_enabled" to "5", "creatine" to "\"x\"", "water_reminder_interval_min" to "45.5",
            "water_reminder_interval_min" to "\"abc\"", "water_reminder_enabled" to "null", "water_reminder_enabled" to "[true]",
        )) assertTrue("$k=$v", bad(k, v).startsWith("Hata"))
        // bitis > baslangic kurali (mevcut Reminders.kt dogrulayicisi)
        assertTrue(bad("water_reminder_end", "\"09:00\"").contains("Bitiş"))
        assertTrue(bad("water_reminder_start", "\"21:00\"").contains("Bitiş"))
        assertTrue(bad("water_reminder_start", "\"10:00\"").contains("değişiklik yok"))
    }

    @Test fun cardShowsOldToNew() {
        val g = WtGateway()
        assertEquals("Ayar: Su hatırlatması başlangıcı 10:00 → 09:00", WriteText.setting(okp(S, """{"setting":"water_reminder_start","value":"09:00"}""", g)))
        assertEquals("Ayar: Su hatırlatması kapalı → açık", WriteText.setting(okp(S, """{"setting":"water_reminder_enabled","value":true}""", g)))
        assertEquals("Ayar: Kalori hedefi kapalı → 2200 kcal", WriteText.setting(okp(S, """{"setting":"calorie_goal","value":2200}""", g)))
        assertEquals("Ayar: Haftalık özet günü Pazar → Perşembe", WriteText.setting(okp(S, """{"setting":"weekly_report_day","value":4}""", g)))
    }

    @Test fun proposalDoesNotWriteAndAutoAddCannotApply() = runBlocking {
        for (auto in listOf(false, true)) {
            val r = WtRig(auto)
            val o = r.call(S, """{"setting":"water_reminder_start","value":"09:00"}""")
            assertFalse(o.text, o.isError); assertFalse(o.written)
            assertTrue(o.text.contains("henüz uygulanmadı"))
            assertEquals("PENDING", r.store.rows[o.actionId]!!.status)
            assertEquals(0, r.gw.totalWrites)
        }
    }

    @Test fun confirmAppliesWithSideEffectsAndIsIdempotent() = runBlocking {
        val r = WtRig()
        val o = r.call(S, """{"setting":"water_reminder_start","value":"09:00"}""")
        val c = r.confirm(o.actionId) as ConfirmResult.Confirmed
        assertEquals(9 * 60, r.gw.rem.waterStartMin); assertEquals(1, r.gw.reminderWrites); assertEquals(1, r.gw.settingChanged)
        assertNull(c.record)
        assertTrue(r.confirm(o.actionId) is ConfirmResult.AlreadyConfirmed)
        assertEquals(1, r.gw.reminderWrites)
        // diger turler
        r.confirm(r.call(S, """{"setting":"water_base_goal_ml","value":3000}""").actionId); assertEquals(3000, r.gw.goal.waterMl)
        r.confirm(r.call(S, """{"setting":"calorie_goal","value":2200}""").actionId); assertEquals(2200, r.gw.goal.calories)
        r.confirm(r.call(S, """{"setting":"calorie_goal","value":"off"}""").actionId); assertNull(r.gw.goal.calories)
        r.confirm(r.call(S, """{"setting":"persistent_water_tracker","value":true}""").actionId); assertTrue(r.gw.tracker)
        r.confirm(r.call(S, """{"setting":"creatine","value":true}""").actionId); assertTrue(r.gw.rem.creatine)
        r.confirm(r.call(S, """{"setting":"weekly_report_enabled","value":true}""").actionId); assertTrue(r.gw.rem.weeklyEnabled)
        r.confirm(r.call(S, """{"setting":"sleep_reminder_time","value":"22:30"}""").actionId); assertEquals(22 * 60 + 30, r.gw.rem.sleepMin)
    }

    @Test fun invalidAtConfirmTimeIsRefusedAndStaysPending() = runBlocking {
        val r = WtRig()
        val o = r.call(S, """{"setting":"water_reminder_end","value":"21:30"}""")
        r.gw.rem = r.gw.rem.copy(waterStartMin = 22 * 60) // arada baslangic ilerletildi
        val res = r.confirm(o.actionId)
        assertTrue(res.toString(), res is ConfirmResult.Failed)
        assertEquals("PENDING", r.store.rows[o.actionId]!!.status)
        assertEquals(0, r.gw.reminderWrites)
    }

    @Test fun notificationPermissionNoteOnlyWhenRelevant() = runBlocking {
        val r = WtRig().also { it.gw.notif = false }
        val c = r.confirm(r.call(S, """{"setting":"water_reminder_enabled","value":true}""").actionId) as ConfirmResult.Confirmed
        assertTrue(c.record!!, c.record!!.contains("bildirim izni kapalı olabilir"))
        assertTrue(r.gw.rem.waterEnabled) // ayar yine kaydedilir
        val c2 = r.confirm(r.call(S, """{"setting":"water_base_goal_ml","value":3000}""").actionId) as ConfirmResult.Confirmed
        assertNull(c2.record)
        val c3 = r.confirm(r.call(S, """{"setting":"water_reminder_enabled","value":false}""").actionId) as ConfirmResult.Confirmed
        assertNull(c3.record)
        val ok = WtRig() // izin acik: not yok
        assertNull((ok.confirm(ok.call(S, """{"setting":"water_reminder_enabled","value":true}""").actionId) as ConfirmResult.Confirmed).record)
    }
}

class WriteToolsSchemaTest {
    private val names = listOf(ToolDefs.LOG_BODY_MEASUREMENT, ToolDefs.UPDATE_PROFILE, ToolDefs.EDIT_PLAN, ToolDefs.UPDATE_SETTINGS)
    private val msg = listOf(ChatMessage(Role.USER, listOf(Block.Text("selam"))))
    private val r = LlmRequest("m", "SISTEM", msg, ToolDefs.all, 1000, "medium") { "QUJD" }

    @Test fun toolsAreRegisteredNeutrallyAndSchemasAreValidJson() {
        for (n in names) {
            val t = ToolDefs.all.single { it.name == n }
            val j = Js.parse(t.parametersJson)
            assertNotNull(n, j)
            assertEquals("object", j!!.get("type").asText())
            assertTrue(n in ToolDefs.WRITE_TOOLS)
            assertTrue(t.description.contains("ÖNERİ"))
        }
        assertEquals(ToolDefs.all.size, ToolDefs.all.map { it.name }.toSet().size)
        assertEquals(setOf(ToolDefs.UPDATE_PROFILE, ToolDefs.EDIT_PLAN, ToolDefs.UPDATE_SETTINGS), ToolDefs.CONTROL_TOOLS)
        assertTrue(ToolDefs.LOG_BODY_MEASUREMENT in ToolDefs.RECORD_TOOLS)
        assertTrue(ToolDefs.CONTROL_TOOLS.none { ToolDefs.autoApplies(it) })
    }

    @Test fun inAllProviderBodiesAndGeminiSubset() {
        val a = Js.parse(AnthropicWire.buildBody(r))!!.get("tools")
        val g = Js.parse(GeminiWire.buildBody(r))!!.get("tools").get(0).get("functionDeclarations")
        val o = Js.parse(OpenAiWire.buildBody(r, true))!!.get("tools")
        for (n in names) {
            assertTrue(n, a.any { it.get("name").asText() == n })
            assertTrue(n, g.any { it.get("name").asText() == n })
            assertTrue(n, o.any { it.get("function").get("name").asText() == n })
        }
        val gp = g.toString()
        assertFalse(gp.contains("additionalProperties"))
        val edit = g.first { it.get("name").asText() == ToolDefs.EDIT_PLAN }.get("parameters")
        assertEquals("STRING", edit.get("properties").get("operation").get("type").asText())
        assertEquals(listOf("add", "remove", "update"), edit.get("properties").get("operation").get("enum").map { it.asText() })
        assertEquals("INTEGER", edit.get("properties").get("weekday").get("type").asText())
        assertEquals(listOf("operation", "weekday", "exercise"), edit.get("required").map { it.asText() })
        val set = g.first { it.get("name").asText() == ToolDefs.UPDATE_SETTINGS }.get("parameters")
        assertEquals("STRING", set.get("properties").get("value").get("type").asText())
        // enum'lar yalniz string
        fun enumsAreStrings(n: com.fasterxml.jackson.databind.JsonNode) {
            if (n.has("enum")) n.get("enum").forEach { assertTrue(it.isTextual) }
            n.forEach { enumsAreStrings(it) }
        }
        enumsAreStrings(Js.parse(GeminiWire.buildBody(r))!!)
    }

    @Test fun systemPromptTeachesProposalWordingAndWeekdays() {
        val s = SystemPrompt.FIXED
        for (n in names) assertTrue(n, s.contains(n))
        assertTrue(s.contains("onaylarsan uygulanır"))
        assertTrue(s.contains("Perşembe 4"))
        assertTrue(s.contains("DEĞİŞTİREMEZSİN"))
        assertTrue(SettingKey.KEYS.all { s.contains(it) })
        assertFalse(s.contains("auto_add,"))
    }
}
