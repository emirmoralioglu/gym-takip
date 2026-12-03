package com.emir.gym.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Kullanicinin kaydettigi plan sablonu (otomatik "Onceki plan" yedekleri dahil). json: [PlanTemplateCodec] bicimi. */
@Entity(tableName = "plan_templates")
data class PlanTemplate(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
    val json: String,
)

@Dao
abstract class PlanTemplateDao {
    @Query("SELECT * FROM plan_templates ORDER BY createdAt DESC, id DESC")
    abstract fun observeAll(): Flow<List<PlanTemplate>>

    @Query("SELECT * FROM plan_templates ORDER BY createdAt DESC, id DESC")
    abstract suspend fun all(): List<PlanTemplate>

    @Insert
    abstract suspend fun insert(t: PlanTemplate): Long

    @Query("DELETE FROM plan_templates WHERE id = :id")
    abstract suspend fun deleteById(id: Long): Int

    @Query("UPDATE plan_templates SET name = :name WHERE id = :id")
    abstract suspend fun rename(id: Long, name: String): Int

    // --- Plani toptan degistirme (yalniz plan_days / plan_exercises; kayit tablolarina dokunmaz) ---
    @Query("SELECT * FROM plan_days ORDER BY weekday")
    abstract suspend fun allDays(): List<PlanDay>

    @Query("SELECT * FROM plan_exercises ORDER BY weekday, position, id")
    abstract suspend fun allExercises(): List<PlanExercise>

    @Query("DELETE FROM plan_days")
    abstract suspend fun deleteAllDays()

    @Query("DELETE FROM plan_exercises")
    abstract suspend fun deleteAllExercises()

    @Insert
    abstract suspend fun insertDays(days: List<PlanDay>)

    @Insert
    abstract suspend fun insertExercises(exercises: List<PlanExercise>)

    /** Tek islemde: eski plan silinir, yenisi yazilir (hepsi ya da hicbiri). */
    @Transaction
    open suspend fun replacePlan(days: List<PlanDay>, exercises: List<PlanExercise>) {
        require(days.map { it.weekday }.sorted() == (1..7).toList()) { "Plan 7 gunu icermeli" }
        require(exercises.all { it.weekday in 1..7 }) { "Hafta gunu 1..7 olmali" }
        deleteAllExercises()
        deleteAllDays()
        insertDays(days)
        insertExercises(exercises)
    }
}
