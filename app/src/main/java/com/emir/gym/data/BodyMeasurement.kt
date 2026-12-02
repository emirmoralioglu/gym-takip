package com.emir.gym.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Gunde tek olcu kaydi (epochDay = date): ayni gune yazmak eskisinin ustune yazar. */
@Entity(tableName = "body_measurements")
data class BodyMeasurement(
    @PrimaryKey @ColumnInfo(name = "date") val epochDay: Long,
    @ColumnInfo(name = "waist_cm") val waistCm: Double? = null,
    @ColumnInfo(name = "neck_cm") val neckCm: Double? = null,
    @ColumnInfo(name = "hip_cm") val hipCm: Double? = null,
)

@Dao
interface BodyMeasurementDao {
    @Query("SELECT * FROM body_measurements ORDER BY date")
    fun observeAll(): Flow<List<BodyMeasurement>>

    /** Tek gunun olcusu (yoksa null). */
    @Query("SELECT * FROM body_measurements WHERE date = :epochDay")
    suspend fun on(epochDay: Long): BodyMeasurement?

    /** Ekle ya da ayni gunun ustune yaz. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(m: BodyMeasurement)

    @Delete
    suspend fun delete(m: BodyMeasurement)
}
