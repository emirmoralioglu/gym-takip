package com.emir.gym.data

import androidx.room.withTransaction

/** [PlanTemplateStore] icin Room uygulamasi. Yazimlar yalniz plan_days, plan_exercises ve plan_templates'a gider. */
class RoomPlanTemplateStore(private val db: AppDatabase) : PlanTemplateStore {
    private val dao get() = db.planTemplateDao()

    override suspend fun <T> inTransaction(block: suspend () -> T): T = db.withTransaction { block() }
    override suspend fun readPlan(): Pair<List<PlanDay>, List<PlanExercise>> = dao.allDays() to dao.allExercises()
    override suspend fun templates(): List<PlanTemplate> = dao.all()
    override suspend fun insert(t: PlanTemplate): Long = dao.insert(t)
    override suspend fun delete(id: Long): Boolean = dao.deleteById(id) > 0
    override suspend fun rename(id: Long, name: String): Boolean = dao.rename(id, name) > 0
    override suspend fun replacePlan(days: List<PlanDay>, exercises: List<PlanExercise>) = dao.replacePlan(days, exercises)
}
