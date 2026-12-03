package com.emir.gym.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkoutDao {
    @Query("SELECT * FROM workout_entries ORDER BY epochDay DESC, id DESC")
    fun observeAll(): Flow<List<WorkoutEntry>>

    // id=0 ise yeni kayit, degilse ayni id uzerine yazar (duzenleme).
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WorkoutEntry): Long

    // Liste tek islemde yazilir: ya hepsi ya hicbiri (kopyalama).
    @Insert
    suspend fun insertAll(entries: List<WorkoutEntry>)

    // Asistan seti: ayni islemde N satir yazar, id'leri doner (hepsi ya da hicbiri).
    @Insert
    suspend fun insertAllReturningIds(entries: List<WorkoutEntry>): List<Long>

    // Tek seferlik okuma (islem icinde Flow beklenmez).
    @Query("SELECT * FROM workout_entries")
    suspend fun getAll(): List<WorkoutEntry>

    @Query("SELECT * FROM custom_exercises")
    suspend fun getCustom(): List<CustomExercise>

    @Delete
    suspend fun delete(entry: WorkoutEntry)

    // Asistan duzeltme/silme: kayit onay aninda kimligiyle yeniden okunur (bayat liste degil).
    @Query("SELECT * FROM workout_entries WHERE id = :id")
    suspend fun byId(id: Long): WorkoutEntry?

    // "Gunu sil" oncesi o gunun gercek kayitlari (bayat arayuz listesi degil).
    @Query("SELECT * FROM workout_entries WHERE epochDay = :epochDay ORDER BY id")
    suspend fun getByDay(epochDay: Long): List<WorkoutEntry>

    // Bir gunun tum antrenman kayitlari ("Gunu sil"); aktivite silme ile ayni islemde cagrilir.
    @Query("DELETE FROM workout_entries WHERE epochDay = :epochDay")
    suspend fun deleteByDay(epochDay: Long): Int

    @Query("SELECT * FROM custom_exercises ORDER BY name")
    fun observeCustom(): Flow<List<CustomExercise>>

    // Ayni ad varsa yazmaz, -1 doner.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCustom(exercise: CustomExercise): Long
}
