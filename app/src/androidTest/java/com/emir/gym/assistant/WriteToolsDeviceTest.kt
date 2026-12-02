package com.emir.gym.assistant

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.BodyProfile
import com.emir.gym.data.PendingStatus
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.SettingsStore
import com.emir.gym.data.Sex
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Faz 19 yazma araclari gercek Room + gercek SettingsStore uzerinde (YALNIZCA emulator): olcu onayi DAO'ya yazar ve ayni gunun
 * ustune yazar; edit_plan add/remove/update PlanDao'da dogru sonuc verir; ikinci onay yazmaz; update_settings gercek
 * SettingsStore'a yazar; yasak anahtar hicbir seye dokunmaz. Ayarlar dosyasi test sonunda eski haline getirilir.
 */
class WriteToolsDeviceTest {
    private lateinit var ctx: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var repo: AssistantRepository
    private lateinit var exec: ToolExecutor
    private var saved: Map<String, *> = emptyMap<String, Any>()
    private val today = LocalDate.now()
    private val day = today.minusDays(1).toEpochDay()

    private fun prefs() = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Before fun open() {
        ctx = ApplicationProvider.getApplicationContext()
        saved = prefs().all.toMap()
        prefs().edit().clear().commit() // temiz baslangic (test sonunda geri yuklenir)
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        settings = SettingsStore(ctx)
        repo = AssistantRepository(
            db, { settings.goals.value }, profile = { settings.profile.value }, reminders = { settings.reminders.value },
            gateway = RoomWriteGateway(db, settings, ctx),
        )
        exec = ToolExecutor(repo.actions, repo.writer, { repo.readData() }, { true }, { today }, { 1L }) // otomatik ekle ACIK
        runBlocking {
            val plan = db.planDao()
            for (d in 1..7) plan.upsertDay(PlanDay(d, "Gün $d", if (d == 3) PlanDayType.YUZME else if (d >= 6) PlanDayType.DINLENME else PlanDayType.AGIRLIK))
        }
    }

    @After fun close() {
        db.close()
        val e = prefs().edit().clear()
        for ((k, v) in saved) when (v) {
            is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v); is String -> e.putString(k, v)
        }
        e.commit()
    }

    private fun call(name: String, json: String) = runBlocking { exec.run(ToolCall("c", name, json)) }
    private suspend fun names(weekday: Int) = db.planDao().exercisesOf(weekday).map { it.name to it.position }

    @Test fun measurementConfirmWritesOnceAndOverwritesSameDay() = runBlocking {
        val dao = db.bodyMeasurementDao()
        val id1 = repo.actions.insert(ActionPayload.LogMeasurement(day, 85.5, 38.0, null), 1L)
        assertEquals(0, dao.observeAll().first().size) // oneri yazmaz
        assertTrue(repo.confirm(id1) is ConfirmResult.Confirmed)
        val m = dao.on(day)!!
        assertEquals(85.5, m.waistCm!!, 0.0); assertEquals(38.0, m.neckCm!!, 0.0); assertNull(m.hipCm)
        assertTrue(repo.confirm(id1) is ConfirmResult.AlreadyConfirmed)
        assertEquals(1, dao.observeAll().first().size)

        // ayni gune ikinci olcu: uzerine yazar, tek satir kalir; sonuc notu soyler
        val id2 = repo.actions.insert(ActionPayload.LogMeasurement(day, 84.0, 37.5, 95.0, true), 2L)
        val r = repo.confirm(id2) as ConfirmResult.Confirmed
        assertTrue(r.record!!.contains("üzerine yazıldı"))
        val all = dao.observeAll().first()
        assertEquals(1, all.size)
        assertEquals(84.0, all[0].waistCm!!, 0.0); assertEquals(95.0, all[0].hipCm!!, 0.0)
        // kalca verilmeyen ayni gun olcusu eski kalcayi korur
        val id3 = repo.actions.insert(ActionPayload.LogMeasurement(day, 83.0, 37.0, null, true), 3L)
        assertTrue(repo.confirm(id3) is ConfirmResult.Confirmed)
        assertEquals(83.0, dao.on(day)!!.waistCm!!, 0.0); assertEquals(95.0, dao.on(day)!!.hipCm!!, 0.0)
        // ikinci onay (hem normal hem duzenlenmis) eskiyi geri getirmez
        assertTrue(repo.confirm(id1) is ConfirmResult.AlreadyConfirmed)
        assertTrue(repo.confirmEdited(id1, ActionPayload.LogMeasurement(day, 60.0, 30.0, null)) is ConfirmResult.AlreadyConfirmed)
        assertEquals(83.0, dao.on(day)!!.waistCm!!, 0.0)
        assertEquals(PendingStatus.CONFIRMED, db.chatDao().action(id1)!!.status)
    }

    @Test fun measurementEditedConfirmChecksBounds() = runBlocking {
        val id = repo.actions.insert(ActionPayload.LogMeasurement(day, 85.5, 38.0, null), 1L)
        assertTrue(repo.confirmEdited(id, ActionPayload.LogMeasurement(day, 39.0, 38.0, null)) is ConfirmResult.Failed)
        assertEquals(PendingStatus.PENDING, db.chatDao().action(id)!!.status)
        assertNull(db.bodyMeasurementDao().on(day))
        assertTrue(repo.confirmEdited(id, ActionPayload.LogMeasurement(day, 86.0, 38.0, null)) is ConfirmResult.Confirmed)
        assertEquals(86.0, db.bodyMeasurementDao().on(day)!!.waistCm!!, 0.0)
    }

    @Test fun editPlanAddRemoveUpdateOnRealPlanDao() = runBlocking {
        val plan = db.planDao()
        plan.add(PlanExercise(weekday = 5, position = 0, name = "Calf raise", muscleGroup = "BACAK"))
        plan.add(PlanExercise(weekday = 5, position = 0, name = "Leg press", muscleGroup = "BACAK"))
        plan.add(PlanExercise(weekday = 5, position = 0, name = "Hip thrust", muscleGroup = "BACAK"))

        // Otomatik ekle ACIK: plan onerisi yine de PENDING, DB degismez
        val add = call(ToolDefs.EDIT_PLAN, """{"operation":"add","weekday":4,"exercise":"face pull","rest_sec":60}""")
        assertFalse(add.text, add.isError); assertFalse(add.written)
        assertEquals(PendingStatus.PENDING, db.chatDao().action(add.actionId!!)!!.status)
        assertTrue(names(4).isEmpty())
        assertTrue(repo.confirm(add.actionId!!) is ConfirmResult.Confirmed)
        val face = plan.exercisesOf(4).single()
        assertEquals("Face pull", face.name); assertEquals("OMUZ", face.muscleGroup)
        assertEquals(3, face.sets); assertEquals(8, face.targetReps); assertEquals(60, face.restSeconds)
        assertTrue(repo.confirm(add.actionId!!) is ConfirmResult.AlreadyConfirmed)
        assertEquals(1, plan.exercisesOf(4).size)

        // cift ekleme ve yuzme gunu reddedilir (kart olusmaz)
        assertTrue(call(ToolDefs.EDIT_PLAN, """{"operation":"add","weekday":4,"exercise":"Face pull"}""").isError)
        assertTrue(call(ToolDefs.EDIT_PLAN, """{"operation":"add","weekday":3,"exercise":"Face pull"}""").text.contains("ağırlık günü değil"))

        // remove: ortadaki degil basindaki; sira sikisir
        val rm = call(ToolDefs.EDIT_PLAN, """{"operation":"remove","weekday":5,"exercise":"Calf raise"}""")
        assertTrue(repo.confirm(rm.actionId!!) is ConfirmResult.Confirmed)
        assertEquals(listOf("Leg press" to 0, "Hip thrust" to 1), names(5))
        assertTrue(repo.confirm(rm.actionId!!) is ConfirmResult.AlreadyConfirmed)

        // update: yalniz verilen alanlar
        val up = call(ToolDefs.EDIT_PLAN, """{"operation":"update","weekday":5,"exercise":"Leg press","sets":4}""")
        assertTrue(repo.confirm(up.actionId!!) is ConfirmResult.Confirmed)
        val lp = plan.exercisesOf(5).first { it.name == "Leg press" }
        assertEquals(4, lp.sets); assertEquals(8, lp.targetReps); assertEquals(90, lp.restSeconds); assertEquals(0, lp.position)

        // olmayan hareketin silinmesi
        assertTrue(call(ToolDefs.EDIT_PLAN, """{"operation":"remove","weekday":5,"exercise":"Calf raise"}""").isError)
    }

    @Test fun editPlanChangedSinceProposalIsRefusedAndStaysPending() = runBlocking {
        val add = call(ToolDefs.EDIT_PLAN, """{"operation":"add","weekday":4,"exercise":"Face pull"}""")
        db.planDao().add(PlanExercise(weekday = 4, position = 0, name = "Face pull", muscleGroup = "OMUZ")) // arada baska yoldan eklendi
        val r = repo.confirm(add.actionId!!)
        assertTrue(r.toString(), r is ConfirmResult.Failed)
        assertEquals(PendingStatus.PENDING, db.chatDao().action(add.actionId!!)!!.status)
        assertEquals(1, db.planDao().exercisesOf(4).size)
    }

    @Test fun updateSettingsWritesRealStoreAndForbiddenKeyTouchesNothing() = runBlocking {
        val o = call(ToolDefs.UPDATE_SETTINGS, """{"setting":"water_reminder_start","value":"09:00"}""")
        assertFalse(o.text, o.isError); assertFalse(o.written) // otomatik ekle acik olsa da onay bekler
        assertEquals(10 * 60, settings.reminders.value.waterStartMin)
        val r = repo.confirm(o.actionId!!)
        assertTrue(r.toString(), r is ConfirmResult.Confirmed)
        assertEquals(9 * 60, settings.reminders.value.waterStartMin)
        assertEquals(9 * 60, SettingsStore(ctx).reminders.value.waterStartMin) // diskten tekrar okununca da
        assertTrue(repo.confirm(o.actionId!!) is ConfirmResult.AlreadyConfirmed)

        assertTrue(repo.confirm(call(ToolDefs.UPDATE_SETTINGS, """{"setting":"water_base_goal_ml","value":3000}""").actionId!!) is ConfirmResult.Confirmed)
        assertEquals(3000, settings.goals.value.waterMl)
        assertTrue(repo.confirm(call(ToolDefs.UPDATE_SETTINGS, """{"setting":"calorie_goal","value":2200}""").actionId!!) is ConfirmResult.Confirmed)
        assertEquals(2200, settings.goals.value.calories)
        assertTrue(repo.confirm(call(ToolDefs.UPDATE_SETTINGS, """{"setting":"calorie_goal","value":"off"}""").actionId!!) is ConfirmResult.Confirmed)
        assertNull(settings.goals.value.calories)
        assertTrue(repo.confirm(call(ToolDefs.UPDATE_SETTINGS, """{"setting":"creatine","value":true}""").actionId!!) is ConfirmResult.Confirmed)
        assertTrue(settings.reminders.value.creatine)
        // bitis <= baslangic reddedilir: kart olusmaz
        assertTrue(call(ToolDefs.UPDATE_SETTINGS, """{"setting":"water_reminder_end","value":"08:00"}""").isError)

        // yasak anahtarlar: hata, kart yok, ayar dosyasi degismez
        val before = prefs().all.toMap()
        val cards = db.chatDao().observeActions().first().size
        for (k in listOf("auto_add", "api_key", "provider", "base_url", "daily_limit", "show_exercise_on_lock", "theme")) {
            val f = call(ToolDefs.UPDATE_SETTINGS, """{"setting":"$k","value":"true"}""")
            assertTrue("$k: ${f.text}", f.isError)
        }
        assertEquals(before, prefs().all.toMap())
        assertEquals(cards, db.chatDao().observeActions().first().size)
        // elle sokulmus satir da yazilmaz
        val forgedId = repo.actions.insert(ActionPayload.UpdateSetting(day, "auto_add", "true", "false"), 3L)
        assertTrue(repo.confirm(forgedId) is ConfirmResult.Failed)
        assertEquals(before, prefs().all.toMap())
    }

    @Test fun updateProfileWritesStoreAndAssistantContextSeesIt() = runBlocking {
        settings.setProfile(BodyProfile(178.0, 28, Sex.MALE))
        val o = call(ToolDefs.UPDATE_PROFILE, """{"height_cm":180,"sex":"kadın"}""")
        assertFalse(o.isError); assertFalse(o.written)
        assertEquals(178.0, settings.profile.value.heightCm!!, 0.0)
        assertTrue(repo.confirm(o.actionId!!) is ConfirmResult.Confirmed)
        assertEquals(BodyProfile(180.0, 28, Sex.FEMALE), settings.profile.value)
        assertEquals(BodyProfile(180.0, 28, Sex.FEMALE), repo.readData().profile) // sonraki istekte asistan baglami
        assertTrue(repo.confirm(o.actionId!!) is ConfirmResult.AlreadyConfirmed)
    }
}
