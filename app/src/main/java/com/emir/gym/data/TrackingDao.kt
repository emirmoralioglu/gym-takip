package com.emir.gym.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackingDao {
    @Query("SELECT * FROM activity_logs ORDER BY epochDay DESC, id DESC")
    fun observeActivities(): Flow<List<ActivityLog>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertActivity(log: ActivityLog): Long

    @Delete
    suspend fun deleteActivity(log: ActivityLog)

    @Query("SELECT COUNT(*) FROM activity_logs WHERE epochDay = :epochDay")
    suspend fun countActivitiesByDay(epochDay: Long): Int

    @Query("DELETE FROM activity_logs WHERE epochDay = :epochDay")
    suspend fun deleteActivitiesByDay(epochDay: Long): Int

    @Query("SELECT * FROM meals ORDER BY epochDay DESC, id DESC")
    fun observeMeals(): Flow<List<Meal>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeal(meal: Meal): Long

    @Delete
    suspend fun deleteMeal(meal: Meal)

    @Query("SELECT * FROM water_logs ORDER BY epochDay DESC, id DESC")
    fun observeWater(): Flow<List<WaterLog>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWater(log: WaterLog): Long

    @Delete
    suspend fun deleteWater(log: WaterLog)

    @Query("SELECT * FROM water_logs WHERE epochDay = :epochDay ORDER BY id")
    suspend fun getWaterByDay(epochDay: Long): List<WaterLog>

    @Query("SELECT COUNT(*) FROM water_logs WHERE epochDay = :epochDay")
    suspend fun countWaterByDay(epochDay: Long): Int

    @Query("DELETE FROM water_logs WHERE epochDay = :epochDay")
    suspend fun deleteWaterByDay(epochDay: Long): Int

    /** Doner: silinen satir (0: kayit zaten yok). */
    @Query("DELETE FROM water_logs WHERE id = :id")
    suspend fun deleteWaterById(id: Long): Int

    // Asistan duzeltme/silme: kayit onay aninda kimligiyle yeniden okunur.
    @Query("SELECT * FROM meals WHERE id = :id")
    suspend fun mealById(id: Long): Meal?

    @Query("SELECT * FROM water_logs WHERE id = :id")
    suspend fun waterById(id: Long): WaterLog?

    @Query("SELECT * FROM activity_logs WHERE id = :id")
    suspend fun activityById(id: Long): ActivityLog?

    @Query("SELECT * FROM body_weights WHERE epochDay = :epochDay")
    suspend fun bodyWeightOn(epochDay: Long): BodyWeight?

    @Query("SELECT * FROM body_weights ORDER BY epochDay")
    fun observeBodyWeights(): Flow<List<BodyWeight>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBodyWeight(w: BodyWeight)

    @Delete
    suspend fun deleteBodyWeight(w: BodyWeight)
}
