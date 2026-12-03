package com.emir.gym.assistant

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.Meal
import com.emir.gym.data.MealType
import com.emir.gym.data.PendingStatus
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.ui.RowKey
import com.emir.gym.ui.RowState
import com.emir.gym.ui.SetGateway
import com.emir.gym.ui.SetNotice
import com.emir.gym.ui.SetRowsCore
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * Faz 20: kayit duzeltme/silme gercek Room (bellek ici) uzerinde, GERCEK onay yolu (Room islemi icinde) ve gercek kopru ile:
 * antrenman kaydi ViewModel'deki ile AYNI SetRowsCore korumali yolundan gecer (Ana is parcacigina atlayarak, islem icinden).
 * Duzeltme dogru satiri degistirir, silme yalniz o satiri siler, ikinci onay yazmaz, arada degisen kayitta islem yapilmaz.
 * YALNIZCA emulator.
 */
class WriteRecordsDeviceTest {
    private lateinit var ctx: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: AssistantRepository
    private lateinit var exec: ToolExecutor
    private lateinit var core: SetRowsCore
    private lateinit var scope: CoroutineScope
    private val today = LocalDate.now()
    private val yesterday = today.minusDays(1).toEpochDay()

    /** ViewModel'in SetGateway'i ile ayni islemler (dao.delete / dao.upsert). */
    private inner class DaoGateway : SetGateway {
        override fun entries(): List<WorkoutEntry>? = runBlocking { db.workoutDao().getAll() }
        override suspend fun deleteEntry(e: WorkoutEntry) = db.workoutDao().delete(e)
        override suspend fun writeEdited(e: WorkoutEntry, id: Long) { db.workoutDao().upsert(e) }
        override fun error(msg: String) {}
        override fun notice(n: SetNotice) {}
    }

    @Before fun open() {
        ctx = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) // GymViewModel.viewModelScope ile ayni dagitici
        core = SetRowsCore(scope, DaoGateway(), 200)
        val bridge = object : WorkoutMutator {
            override suspend fun update(entry: WorkoutEntry) = core.updateEntryGuarded(entry, core.bridgeJoinTimeoutMs)
            override suspend fun delete(entry: WorkoutEntry) = core.deleteEntryGuarded(entry, core.bridgeJoinTimeoutMs)
        }
        repo = AssistantRepository(db, { com.emir.gym.data.NutritionGoals() }, workoutMutator = bridge)
        exec = ToolExecutor(repo.actions, repo.writer, { repo.readData() }, { true }, { today }, { 1L }) // otomatik ekle ACIK
    }

    @After fun close() { scope.cancel(); db.close() }

    private fun call(name: String, json: String) = runBlocking { exec.run(ToolCall("c", name, json)) }

    private suspend fun seedMeals(): List<Long> = listOf(
        db.trackingDao().upsertMeal(Meal(0, yesterday, MealType.KAHVALTI, "Yulaf", 20.0, 600)),
        db.trackingDao().upsertMeal(Meal(0, yesterday, MealType.OGLE, "Pilav", 30.0, 700)),
        db.trackingDao().upsertMeal(Meal(0, yesterday - 1, MealType.AKSAM, "Makarna", 25.0, 800)),
    )

    @Test fun editChangesTheRightRowOnlyAndSecondConfirmWritesNothing() = runBlocking {
        val ids = seedMeals()
        val o = call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"meal","id":${ids[0]},"changes":{"calories_kcal":450}}""")
        assertFalse(o.text, o.isError); assertFalse("otomatik ekle acik olsa bile uygulanmaz", o.written)
        assertEquals(PendingStatus.PENDING, db.chatDao().action(o.actionId!!)!!.status)
        assertEquals(600, db.trackingDao().mealById(ids[0])!!.calories) // oneri yazmaz

        assertTrue(repo.confirm(o.actionId!!) is ConfirmResult.Confirmed)
        assertEquals(450, db.trackingDao().mealById(ids[0])!!.calories)
        assertEquals("Yulaf", db.trackingDao().mealById(ids[0])!!.description)
        assertEquals(700, db.trackingDao().mealById(ids[1])!!.calories)
        assertEquals(800, db.trackingDao().mealById(ids[2])!!.calories)

        // sonradan elle degistirilse bile ikinci onay hicbir seye dokunmaz
        db.trackingDao().upsertMeal(db.trackingDao().mealById(ids[0])!!.copy(calories = 555))
        assertTrue(repo.confirm(o.actionId!!) is ConfirmResult.AlreadyConfirmed)
        assertEquals(555, db.trackingDao().mealById(ids[0])!!.calories)
    }

    @Test fun deleteRemovesOnlyThatRowAndChangedRecordIsNotTouched() = runBlocking {
        val ids = seedMeals()
        val d = call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"meal","id":${ids[1]}}""")
        assertFalse(d.text, d.isError); assertFalse(d.written)
        assertEquals(3, db.trackingDao().observeMeals().first().size)
        assertTrue(repo.confirm(d.actionId!!) is ConfirmResult.Confirmed)
        assertNull(db.trackingDao().mealById(ids[1]))
        assertEquals(setOf(ids[0], ids[2]), db.trackingDao().observeMeals().first().map { it.id }.toSet())

        // arada degisen kayit: silinmez, oneri gecersiz olur
        val e = call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"meal","id":${ids[0]}}""")
        exec.beginTurn()
        db.trackingDao().upsertMeal(db.trackingDao().mealById(ids[0])!!.copy(calories = 601))
        val r = repo.confirm(e.actionId!!)
        assertTrue(r.toString(), r is ConfirmResult.Failed)
        assertEquals(RecordText.STALE, (r as ConfirmResult.Failed).message)
        assertEquals(601, db.trackingDao().mealById(ids[0])!!.calories)
        assertEquals(PendingStatus.REJECTED, db.chatDao().action(e.actionId!!)!!.status)

        // arada silinen kayit: duzeltme de uygulanmaz
        val f = call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"meal","id":${ids[2]},"changes":{"calories_kcal":1}}""")
        db.trackingDao().deleteMeal(db.trackingDao().mealById(ids[2])!!)
        assertTrue(repo.confirm(f.actionId!!) is ConfirmResult.Failed)
        assertNull(db.trackingDao().mealById(ids[2]))
    }

    @Test fun workoutGoesThroughTheGuardedBridgeInsideTheRealTransaction() = runBlocking {
        val dao = db.workoutDao()
        val a = dao.upsert(WorkoutEntry(0, yesterday, "Chest press machine", 1, 8, 35.0))
        val b = dao.upsert(WorkoutEntry(0, yesterday, "Chest press machine", 1, 8, 40.0))
        // Bagli set satiri + delay icindeki (kaydedilmemis) duzenleme: duzeltmenin ustune yazmamali. (Yazmaya baslamis isin
        // beklenmesi, yani cancelAndJoin yarisi, burada DEGIL SetRowsGuardedTest'te kanitlanir.)
        val plan = com.emir.gym.data.PlanExercise(id = 7, weekday = 1, position = 0, name = "Chest press machine", muscleGroup = "GOGUS", sets = 2)
        core.rows.value = mapOf(RowKey(7, yesterday, 0) to RowState("35", "8", a), RowKey(7, yesterday, 1) to RowState("40", "8", b))
        core.editRow(RowKey(7, yesterday, 0), plan, "99", "8")

        val e = call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"workout","id":$a,"changes":{"weight_kg":36.5,"reps":9}}""")
        assertFalse(e.text, e.isError)
        assertTrue(repo.confirm(e.actionId!!) is ConfirmResult.Confirmed)
        assertEquals(36.5, dao.byId(a)!!.weightKg, 0.0); assertEquals(9, dao.byId(a)!!.reps)
        assertEquals(40.0, dao.byId(b)!!.weightKg, 0.0)
        Thread.sleep(700)
        assertEquals("bekleyen eski metin (99) duzeltmenin ustune yazilmamali", 36.5, dao.byId(a)!!.weightKg, 0.0)

        exec.beginTurn()
        val d = call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"workout","id":$a}""")
        assertTrue(repo.confirm(d.actionId!!) is ConfirmResult.Confirmed)
        assertNull(dao.byId(a))
        assertEquals(40.0, dao.byId(b)!!.weightKg, 0.0) // yalniz o satir silindi
        assertTrue(a in core.deletedIds) // korumali yol: hayalet satir olmasin
        assertNull(core.rows.value.getValue(RowKey(7, yesterday, 0)).entryId)
        assertEquals(b, core.rows.value.getValue(RowKey(7, yesterday, 1)).entryId)
        assertTrue(repo.confirm(d.actionId!!) is ConfirmResult.AlreadyConfirmed)
    }

    @Test fun weightDateMoveIsAtomicAndNeverOverwritesAnotherDay() = runBlocking {
        val t = db.trackingDao()
        val d1 = yesterday; val d0 = yesterday - 1
        t.upsertBodyWeight(BodyWeight(d1, 82.5)); t.upsertBodyWeight(BodyWeight(d0, 83.0))
        // dolu gune tasima oneri asamasinda reddedilir
        assertTrue(call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"weight","id":$d1,"changes":{"date":"${LocalDate.ofEpochDay(d0)}"}}""").isError)
        exec.beginTurn()
        val o = call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"weight","id":$d1,"changes":{"date":"${LocalDate.ofEpochDay(d1 - 5)}","kg":81.0}}""")
        assertFalse(o.text, o.isError)
        assertTrue(repo.confirm(o.actionId!!) is ConfirmResult.Confirmed)
        assertNull(t.bodyWeightOn(d1))
        assertEquals(81.0, t.bodyWeightOn(d1 - 5)!!.kg, 0.0)
        assertEquals(83.0, t.bodyWeightOn(d0)!!.kg, 0.0)
        // su: duzeltme ve silme
        exec.beginTurn()
        val w = t.upsertWater(WaterLog(0, yesterday, 250)); val w2 = t.upsertWater(WaterLog(0, yesterday, 300))
        assertTrue(repo.confirm(call(ToolDefs.PROPOSE_EDIT_RECORD, """{"kind":"water","id":$w,"changes":{"ml":400}}""").actionId!!) is ConfirmResult.Confirmed)
        assertTrue(repo.confirm(call(ToolDefs.PROPOSE_DELETE_RECORD, """{"kind":"water","id":$w2}""").actionId!!) is ConfirmResult.Confirmed)
        assertEquals(400, t.waterById(w)!!.ml); assertNull(t.waterById(w2))
    }
}
