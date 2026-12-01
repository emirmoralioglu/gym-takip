package com.emir.gym.data

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Su sifirlama: deleteWaterByDay yalniz o gunu siler, tek islemde atomik (bellek ici DB). */
class WaterDayDaoTest {
    private lateinit var db: AppDatabase

    @Before fun open() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
    }

    @After fun close() = db.close()

    private suspend fun seed() {
        val t = db.trackingDao()
        t.upsertWater(WaterLog(epochDay = 100, ml = 250))
        t.upsertWater(WaterLog(epochDay = 100, ml = 500))
        t.upsertWater(WaterLog(epochDay = 101, ml = 1000))
    }

    @Test fun deletesOnlyThatDay() = runBlocking {
        seed()
        val t = db.trackingDao()
        assertEquals(2, t.countWaterByDay(100))
        assertEquals(750, t.getWaterByDay(100).sumOf { it.ml })
        assertEquals(2, t.deleteWaterByDay(100))
        assertEquals(0, t.countWaterByDay(100))
        assertEquals(1, t.countWaterByDay(101))
    }

    @Test fun deleteByIdReturnsZeroWhenAlreadyGone() = runBlocking {
        seed()
        val t = db.trackingDao()
        val id = t.getWaterByDay(100).last().id
        assertEquals(1, t.deleteWaterById(id))
        assertEquals(0, t.deleteWaterById(id))
        assertEquals(1, t.countWaterByDay(100))
    }

    @Test fun failureInsideTransactionRollsBack() = runBlocking {
        seed()
        try {
            db.withTransaction {
                db.trackingDao().deleteWaterByDay(100)
                throw IllegalStateException("boom")
            }
        } catch (_: IllegalStateException) { }
        assertEquals(2, db.trackingDao().countWaterByDay(100))
    }
}
