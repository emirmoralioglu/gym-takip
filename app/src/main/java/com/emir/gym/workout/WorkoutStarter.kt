package com.emir.gym.workout

import android.content.Context
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.PlanLogic
import com.emir.gym.widget.WidgetUpdater
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock

/**
 * ViewModel'siz antrenman baslatici (widget): mevcut oturum + bildirim yolunu ([WorkoutSession.start],
 * [WorkoutModeNotifier.refreshLocked]) paylasir; karar [WorkoutStartLogic]'te. Idempotent: aktifse hicbir sey yapmaz.
 */
object WorkoutStarter {
    enum class Result { STARTED, ALREADY_ACTIVE, NOT_STARTABLE, OPEN_APP }

    suspend fun startFromWidget(
        ctx: Context,
        nowMs: Long = System.currentTimeMillis(),
        today: LocalDate = LocalDate.now(),
    ): Result {
        val app = ctx.applicationContext
        WorkoutModeNotifier.ensureChannel(app)
        val epoch = today.toEpochDay()
        val result = WorkoutModeNotifier.lock.withLock {
            val db = AppDatabase.get(app)
            val plan = PlanLogic.planFor(today, db.planDao().observeDays().first(), db.planDao().observeExercises().first())
            val session = WorkoutSession(app)
            val d = WorkoutStartLogic.decide(
                session.load(), nowMs, epoch,
                startable = WorkoutModeCore.startable(plan?.day, plan?.exercises.orEmpty()),
                canNotify = WorkoutModeNotifier.canNotify(app),
            )
            when (d) {
                WorkoutStartLogic.Decision.START -> {
                    session.start(epoch, today.dayOfWeek.value, nowMs)
                    WorkoutModeNotifier.refreshLocked(app, false, nowMs, epoch)
                    Result.STARTED
                }
                WorkoutStartLogic.Decision.ALREADY_ACTIVE -> Result.ALREADY_ACTIVE
                WorkoutStartLogic.Decision.NOT_STARTABLE -> Result.NOT_STARTABLE
                WorkoutStartLogic.Decision.OPEN_APP -> Result.OPEN_APP
            }
        }
        if (result == Result.STARTED) WidgetUpdater.requestUpdate(app)
        return result
    }
}
