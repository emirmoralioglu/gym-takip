package com.emir.gym.assistant

import android.app.NotificationManager
import android.content.Context
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyProfile
import com.emir.gym.data.CustomExercise
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.ReminderSettings
import com.emir.gym.data.SettingsStore

/**
 * Gercek uygulama: Room DAO'lari + [SettingsStore] (Ayarlar ekraniyla AYNI ornek) + alarm / widget / su takibi yan etkileri.
 * [settings] ya da [app] yoksa (yalniz veritabani) ayar islemleri reddedilir.
 */
class RoomWriteGateway(
    private val db: AppDatabase,
    private val settings: SettingsStore? = null,
    private val app: Context? = null,
) : WriteGateway {
    private fun store() = settings ?: throw WriteRejected("Ayarlar bu bağlamda yazılamaz.")

    override suspend fun measurementOn(epochDay: Long): BodyMeasurement? = db.bodyMeasurementDao().on(epochDay)
    override suspend fun upsertMeasurement(m: BodyMeasurement) = db.bodyMeasurementDao().upsert(m)

    override suspend fun planDay(weekday: Int): PlanDay? = db.planDao().dayOf(weekday)
    override suspend fun planExercises(weekday: Int): List<PlanExercise> = db.planDao().exercisesOf(weekday)
    override suspend fun customExercises(): List<CustomExercise> = db.workoutDao().getCustom()
    override suspend fun addPlan(ex: PlanExercise): Long = db.planDao().add(ex)
    override suspend fun updatePlan(ex: PlanExercise) = db.planDao().update(ex)
    override suspend fun removePlan(ex: PlanExercise) = db.planDao().remove(ex)

    override fun profile(): BodyProfile = store().profile.value
    override fun setProfile(p: BodyProfile): Boolean = store().setProfile(p)
    override fun reminders(): ReminderSettings = store().reminders.value

    override fun setReminders(r: ReminderSettings): Boolean {
        if (!store().setReminders(r)) return false
        // Ayarlar ekraniyla ayni: alarmlar yeniden kurulur (kapaliysa iptal edilir).
        app?.let { com.emir.gym.reminder.ReminderScheduler.rescheduleAll(it) }
        return true
    }

    override fun goals(): NutritionGoals = store().goals.value
    override fun setWaterGoal(ml: Int): Boolean = store().setWaterGoal(ml)
    override fun setCalorieGoal(kcal: Int?): Boolean = store().setCalorieGoal(kcal)

    override fun persistentTracker(): Boolean = app?.let { com.emir.gym.reminder.WaterTracker.isEnabled(it) } ?: false

    override fun setPersistentTracker(on: Boolean) {
        val ctx = app ?: throw WriteRejected("Ayarlar bu bağlamda yazılamaz.")
        com.emir.gym.reminder.WaterTracker.setEnabled(ctx, on)
    }

    override fun notificationsEnabled(): Boolean =
        app?.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: true

    override fun planChanged() { app?.let { com.emir.gym.widget.WidgetUpdater.requestUpdate(it) } }
    override fun settingChanged() { app?.let { com.emir.gym.widget.WidgetUpdater.requestUpdate(it) } }
}
