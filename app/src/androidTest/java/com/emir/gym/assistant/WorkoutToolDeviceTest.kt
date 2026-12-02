package com.emir.gym.assistant

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PendingStatus
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** log_workout onayi gercek Room uzerinde: N tek setlik satir, ikinci onay yazmaz, hata durumunda hicbir sey yazilmaz. */
class WorkoutToolDeviceTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: AssistantRepository
    private val day = LocalDate.now().minusDays(1).toEpochDay()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
        repo = AssistantRepository(db, { NutritionGoals() })
    }

    @After fun close() { db.close() }

    private fun p(sets: Int, kg: Double = 35.0) = ActionPayload.LogWorkout(day, "Chest press machine", sets, 8, kg, "")

    @Test fun confirmWritesNSingleSetRowsOnce() = runBlocking {
        val id = repo.actions.insert(p(2), 1L)
        assertEquals(0, db.workoutDao().getAll().size)
        val r = repo.confirm(id)
        assertTrue(r.toString(), r is ConfirmResult.Confirmed)
        val rows = db.workoutDao().observeAll().first()
        assertEquals(2, rows.size)
        rows.forEach {
            assertEquals(1, it.sets); assertEquals(8, it.reps); assertEquals(35.0, it.weightKg, 0.0)
            assertEquals("Chest press machine", it.exercise); assertEquals("GOGUS", it.muscleGroup); assertEquals(day, it.epochDay)
        }
        assertTrue(repo.confirm(id) is ConfirmResult.AlreadyConfirmed)
        assertTrue(repo.confirmEdited(id, p(5)) is ConfirmResult.AlreadyConfirmed)
        assertEquals(2, db.workoutDao().getAll().size)
        assertEquals(PendingStatus.CONFIRMED, db.chatDao().action(id)!!.status)
    }

    @Test fun editedConfirmWritesEditedAndLimitViolationWritesNothing() = runBlocking {
        val id = repo.actions.insert(p(1, 15.0), 1L)
        assertTrue(repo.confirmEdited(id, p(11)) is ConfirmResult.Failed)
        assertEquals(0, db.workoutDao().getAll().size)
        assertEquals(PendingStatus.PENDING, db.chatDao().action(id)!!.status)
        assertTrue(repo.confirmEdited(id, p(3, 40.0)) is ConfirmResult.Confirmed)
        val rows = db.workoutDao().getAll()
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.weightKg == 40.0 })
    }
}
