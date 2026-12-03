package com.emir.gym.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Sablon uygulamasi gercek Room DAO'larinda: plan degisir, gecmis kalir, yedek olusur, hata ortasinda geri alinir. */
class PlanTemplateDeviceTest {
    private lateinit var db: AppDatabase

    @Before fun open() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .addCallback(AppDatabase.seedOnCreate).allowMainThreadQueries().build()
    }

    @After fun close() = db.close()

    private fun service(store: PlanTemplateStore = RoomPlanTemplateStore(db), active: Boolean = false) =
        PlanTemplateService(store, { active })

    private suspend fun seedHistory() {
        val dao = db.workoutDao()
        dao.insertAll(listOf(WorkoutEntry(0, 20000, "Chest press machine", 3, 8, 60.0, "a", "GOGUS"), WorkoutEntry(0, 20001, "Leg press", 4, 10, 120.0, "b", "BACAK")))
    }

    private suspend fun history() = db.workoutDao().observeAll().first()

    @Test fun applyReplacesPlanKeepsHistoryAndCreatesBackup() = runBlocking {
        seedHistory()
        val before = history()
        val full = BuiltInTemplates.byId("full_body_3")!!.data
        val out = service().apply(full)
        assertTrue(out.toString(), out is ApplyOutcome.Applied)

        val (d, e) = PlanTemplateLogic.toPlan(full)
        assertEquals(d, db.planDao().observeDays().first())
        val exs = db.planDao().observeExercises().first()
        assertEquals(e.map { it.copy(id = 0) }, exs.map { it.copy(id = 0) })
        assertEquals(before, history())

        val backup = db.planTemplateDao().all().single()
        assertTrue(backup.name.startsWith("Önceki plan ("))
        val old = (PlanTemplateCodec.decode(backup.json) as DecodeResult.Ok).data
        val (od, oe) = PlanTemplateLogic.toPlan(old)
        assertEquals(DefaultPlan.days, od)
        assertEquals(DefaultPlan.exercises, oe)

        // Geri donus: yedek uygulanir, eski plan geri gelir.
        assertTrue(service().apply(old) is ApplyOutcome.Applied)
        assertEquals(DefaultPlan.days, db.planDao().observeDays().first())
        assertEquals(DefaultPlan.exercises.map { it.copy(id = 0) }, db.planDao().observeExercises().first().map { it.copy(id = 0) })
        assertEquals(before, history())
        assertEquals(2, db.planTemplateDao().all().size)
    }

    @Test fun failureMidwayRollsEverythingBack() = runBlocking {
        seedHistory()
        val beforeDays = db.planDao().observeDays().first()
        val beforeExs = db.planDao().observeExercises().first()
        val real = RoomPlanTemplateStore(db)
        val failing = object : PlanTemplateStore by real {
            override suspend fun replacePlan(days: List<PlanDay>, exercises: List<PlanExercise>) {
                // Gercek silme yapilir, sonra "hata": islem geri alinmali.
                db.planTemplateDao().deleteAllExercises()
                db.planTemplateDao().deleteAllDays()
                throw IllegalStateException("sahte hata")
            }
        }
        val out = service(failing).apply(BuiltInTemplates.byId("push_pull_legs_3")!!.data)
        assertTrue(out.toString(), out is ApplyOutcome.Failed)
        assertEquals(beforeDays, db.planDao().observeDays().first())
        assertEquals(beforeExs, db.planDao().observeExercises().first())
        assertTrue(db.planTemplateDao().all().isEmpty()) // yedek de geri alindi
        assertEquals(2, history().size)
    }

    @Test fun activeSessionRejectsWithoutAnyWrite() = runBlocking {
        val beforeExs = db.planDao().observeExercises().first()
        val out = service(active = true).apply(BuiltInTemplates.byId("full_body_3")!!.data)
        assertEquals(ApplyOutcome.SessionActive, out)
        assertEquals(beforeExs, db.planDao().observeExercises().first())
        assertTrue(db.planTemplateDao().all().isEmpty())
    }

    @Test fun userTemplateCrudOnRealDao() = runBlocking {
        val s = service()
        val saved = s.saveCurrent("Kış planı")
        assertTrue(saved is SaveOutcome.Saved)
        assertEquals(SaveOutcome.NameInvalid(TemplateNameError.TAKEN)::class, s.saveCurrent("kış PLANI")::class)
        val id = (saved as SaveOutcome.Saved).id
        assertEquals(EditOutcome.Done, s.rename(id, "Yaz planı"))
        assertEquals("Yaz planı", db.planTemplateDao().all().single().name)
        assertEquals(EditOutcome.Done, s.delete(id))
        assertFalse(db.planTemplateDao().all().any())
        // Plan etkilenmedi
        assertEquals(17, db.planDao().observeExercises().first().size)
    }

    @Test fun planIdsKeepWorkingAfterReplace() = runBlocking {
        service().apply(BuiltInTemplates.byId("full_body_3")!!.data)
        // Plan DAO'su yeni planda normal calisir (sira sikistirma, ekleme).
        val dao = db.planDao()
        val monday = dao.exercisesOf(1)
        assertEquals((0 until monday.size).toList(), monday.map { it.position })
        dao.add(PlanExercise(weekday = 1, position = 99, name = "Crunch", muscleGroup = "KARIN"))
        assertEquals(monday.size + 1, dao.exercisesOf(1).size)
        dao.remove(dao.exercisesOf(1).first())
        assertEquals((0 until monday.size).toList(), dao.exercisesOf(1).map { it.position })
    }
}
