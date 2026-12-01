package com.emir.gym.data

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** "Gunu sil": getByDay + deleteByDay tam gun esitligi ve tek islemde atomiklik. */
class DayDeleteDaoTest {
    private lateinit var db: AppDatabase

    @Before fun open() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
    }

    @After fun close() = db.close()

    private suspend fun seed() {
        val w = db.workoutDao(); val t = db.trackingDao()
        w.upsert(WorkoutEntry(epochDay = 100, exercise = "Bench press", sets = 3, reps = 8, weightKg = 60.0))
        w.upsert(WorkoutEntry(epochDay = 100, exercise = "Squat", sets = 3, reps = 5, weightKg = 80.0))
        w.upsert(WorkoutEntry(epochDay = 101, exercise = "Bench press", sets = 3, reps = 8, weightKg = 60.0))
        t.upsertActivity(ActivityLog(epochDay = 100, type = ActivityType.YUZME, minutes = 30))
        t.upsertActivity(ActivityLog(epochDay = 101, type = ActivityType.SAUNA, minutes = 15))
    }

    @Test fun deletesOnlyThatDayInOneTransaction() = runBlocking {
        seed()
        assertEquals(2, db.workoutDao().getByDay(100).size)
        assertEquals(1, db.trackingDao().countActivitiesByDay(100))
        db.withTransaction {
            db.workoutDao().deleteByDay(100)
            db.trackingDao().deleteActivitiesByDay(100)
        }
        assertEquals(0, db.workoutDao().getByDay(100).size)
        assertEquals(0, db.trackingDao().countActivitiesByDay(100))
        assertEquals(1, db.workoutDao().getByDay(101).size)
        assertEquals(1, db.trackingDao().countActivitiesByDay(101))
    }

    @Test fun failureInsideTransactionRollsBackBothTables() = runBlocking {
        seed()
        try {
            db.withTransaction {
                db.workoutDao().deleteByDay(100)
                throw IllegalStateException("boom")
            }
        } catch (_: IllegalStateException) { }
        assertEquals(2, db.workoutDao().getByDay(100).size)
        assertEquals(1, db.trackingDao().countActivitiesByDay(100))
    }
}
