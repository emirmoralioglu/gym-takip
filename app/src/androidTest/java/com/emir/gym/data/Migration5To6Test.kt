package com.emir.gym.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class Migration5To6Test {
    private val dbName = "migration-5-6-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun v5DataSurvivesAndMeasurementsTableIsWritable() {
        helper.createDatabase(dbName, 5).apply {
            execSQL("INSERT INTO workout_entries (id, epochDay, exercise, sets, reps, weightKg, note, muscleGroup) VALUES (1, 20000, 'Bench press', 3, 8, 60.0, 'n', 'GOGUS')")
            execSQL("INSERT INTO body_weights (epochDay, kg) VALUES (20001, 79.5)")
            execSQL("INSERT INTO chat_messages (createdAt, role, contentJson, imagePath, provider, model) VALUES (1, 'USER', '{}', NULL, 'GEMINI', 'm')")
            close()
        }

        val db = helper.runMigrationsAndValidate(dbName, 6, true, MIGRATION_5_6)

        fun one(sql: String) = db.query(sql).use { c -> c.moveToFirst(); c.getString(0) }
        assertEquals("1", one("SELECT COUNT(*) FROM workout_entries"))
        assertEquals("Bench press", one("SELECT exercise FROM workout_entries WHERE id = 1"))
        assertEquals("79.5", one("SELECT kg FROM body_weights"))
        assertEquals("1", one("SELECT COUNT(*) FROM chat_messages"))
        assertEquals("0", one("SELECT COUNT(*) FROM body_measurements"))
        db.execSQL("INSERT INTO body_measurements (date, waist_cm, neck_cm, hip_cm) VALUES (20002, 85.5, 38.0, NULL)")
        db.execSQL("INSERT OR REPLACE INTO body_measurements (date, waist_cm, neck_cm, hip_cm) VALUES (20002, 84.0, 38.0, NULL)")
        assertEquals("1", one("SELECT COUNT(*) FROM body_measurements"))
        assertEquals(84.0, one("SELECT waist_cm FROM body_measurements WHERE date = 20002").toDouble(), 0.0)
    }
}
