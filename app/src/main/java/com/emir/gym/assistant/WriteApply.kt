package com.emir.gym.assistant

import com.emir.gym.data.BodyLogic
import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyProfile
import com.emir.gym.data.CustomExercise
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.PlanLogic
import com.emir.gym.data.ReminderRules
import com.emir.gym.data.ReminderSettings

/** Onay aninda uygulanamayan oneri: mesaj kullaniciya gosterilir, oneri PENDING'e doner (hicbir sey yazilmaz). */
open class WriteRejected(message: String) : Exception(message)

/** Duzeltme/silme onerisinin kaydi onay aninda degismis ya da silinmis: hicbir sey yazilmaz, oneri gecersiz olur. */
class RecordStale(message: String = RecordText.STALE) : WriteRejected(message)

/**
 * Olcu, profil, plan ve ayar yazimlarinin dis dunya yuzeyi (Room + SettingsStore + alarm/widget yan etkileri).
 * Saf birim testlerde sahte uygulama kullanilir.
 */
interface WriteGateway {
    suspend fun measurementOn(epochDay: Long): BodyMeasurement?
    suspend fun upsertMeasurement(m: BodyMeasurement)

    suspend fun planDay(weekday: Int): PlanDay?
    suspend fun planExercises(weekday: Int): List<PlanExercise>
    suspend fun customExercises(): List<CustomExercise>
    suspend fun addPlan(ex: PlanExercise): Long
    suspend fun updatePlan(ex: PlanExercise)
    suspend fun removePlan(ex: PlanExercise)

    fun profile(): BodyProfile
    fun setProfile(p: BodyProfile): Boolean
    fun reminders(): ReminderSettings
    /** Ayarlar ekraniyla ayni: dogrular, yazar ve alarmlari yeniden kurar. */
    fun setReminders(r: ReminderSettings): Boolean
    fun goals(): NutritionGoals
    fun setWaterGoal(ml: Int): Boolean
    fun setCalorieGoal(kcal: Int?): Boolean
    fun persistentTracker(): Boolean
    fun setPersistentTracker(on: Boolean)
    fun notificationsEnabled(): Boolean

    /** Plan degisti: widget / antrenman modu bildirimi yenilensin. */
    fun planChanged()
    /** Ayar degisti: widget ve kalici su takibi bildirimi yenilensin. */
    fun settingChanged()
}

/** Olcu, profil, plan ve ayar onerilerini yazar; diger turleri [base]'e birakir. */
class WriteToolsWriter(private val base: RecordWriter, private val gw: WriteGateway) : RecordWriter {
    override suspend fun recordNote(p: ActionPayload): String? = when (p) {
        is ActionPayload.LogMeasurement ->
            if (gw.measurementOn(p.epochDay) != null) "Bu güne kayıtlı ölçünün üzerine yazıldı" + (if (p.hipCm == null) " (kalça verilmedi: eski kalça korunur)." else ".") else null
        is ActionPayload.UpdateSetting -> {
            val k = SettingKey.of(p.key)
            val turningOff = k?.kind == SettingKind.BOOL && p.value == "false"
            if (k != null && k.notifRelated && !turningOff && !gw.notificationsEnabled()) {
                "Not: bildirim izni kapalı olabilir; hatırlatmalar görünmeyebilir."
            } else null
        }
        else -> base.recordNote(p)
    }

    override suspend fun write(p: ActionPayload): String = when (p) {
        is ActionPayload.LogMeasurement -> measurement(p)
        is ActionPayload.UpdateProfile -> profile(p)
        is ActionPayload.EditPlan -> plan(p)
        is ActionPayload.UpdateSetting -> setting(p)
        else -> base.write(p)
    }

    private suspend fun measurement(p: ActionPayload.LogMeasurement): String {
        // Kalca verilmediyse o gune kayitli eski kalca REPLACE ile silinmesin.
        val hip = p.hipCm ?: gw.measurementOn(p.epochDay)?.hipCm
        val m = BodyMeasurement(p.epochDay, p.waistCm, p.neckCm, hip)
        if (!BodyLogic.validMeasurement(m)) throw WriteRejected("Ölçü sınırların dışında.")
        gw.upsertMeasurement(m) // ayni gune yazmak eskisinin ustune yazar (REPLACE)
        return "measure:${p.epochDay}"
    }

    private fun profile(p: ActionPayload.UpdateProfile): String {
        val cur = gw.profile()
        val next = BodyProfile(p.heightCm ?: cur.heightCm, p.age ?: cur.age, p.sex ?: cur.sex)
        if (!BodyLogic.validProfile(next)) throw WriteRejected("Profil değerleri sınırların dışında.")
        if (!gw.setProfile(next)) throw WriteRejected("Profil kaydedilemedi.")
        return "profile"
    }

    private suspend fun plan(p: ActionPayload.EditPlan): String {
        if (p.weekday !in 1..7) throw WriteRejected("Geçersiz gün.")
        val key = ExerciseCatalog.key(p.exercise)
        val existing = gw.planExercises(p.weekday).firstOrNull { ExerciseCatalog.key(it.name) == key }
        fun range(v: Int?, min: Int, max: Int) = v == null || v in min..max
        if (!range(p.sets, 1, PlanLimits.SETS_MAX) || !range(p.reps, 1, PlanLimits.REPS_MAX) || !range(p.restSec, PlanLimits.REST_MIN, PlanLimits.REST_MAX)) {
            throw WriteRejected("Plan değerleri sınırların dışında.")
        }
        when (p.op) {
            PlanOp.ADD -> {
                val day = gw.planDay(p.weekday)
                if (day == null || day.type != PlanDayType.AGIRLIK) throw WriteRejected("Bu gün ağırlık günü değil.")
                if (existing != null) throw WriteRejected("Bu hareket planda zaten var.")
                val group = ExerciseCatalog.groupOfName(p.exercise, gw.customExercises())?.name.orEmpty()
                gw.addPlan(
                    PlanExercise(
                        weekday = p.weekday, position = 0, name = p.exercise, muscleGroup = group,
                        sets = p.sets ?: PlanLogic.DEFAULT_SETS, targetReps = p.reps ?: PlanLogic.DEFAULT_REPS,
                        restSeconds = p.restSec ?: PlanLimits.DEFAULT_REST, note = p.note.orEmpty(),
                    )
                )
            }
            PlanOp.REMOVE -> gw.removePlan(existing ?: throw WriteRejected("Bu hareket planda yok."))
            PlanOp.UPDATE -> {
                val cur = existing ?: throw WriteRejected("Bu hareket planda yok.")
                gw.updatePlan(
                    cur.copy(
                        sets = p.sets ?: cur.sets, targetReps = p.reps ?: cur.targetReps,
                        restSeconds = p.restSec ?: cur.restSeconds, note = p.note ?: cur.note,
                    )
                )
            }
        }
        gw.planChanged()
        return "plan:${p.op.key}:${p.weekday}"
    }

    private fun setting(p: ActionPayload.UpdateSetting): String {
        // Beyaz liste: bilinmeyen anahtar asla yazilmaz.
        val k = SettingKey.of(p.key) ?: throw WriteRejected("Bu ayar asistan tarafından değiştirilemez.")
        val v = (SettingRules.parseText(k, p.value) as? SettingRules.Parsed.Ok)?.canonical ?: throw WriteRejected("Ayar değeri geçersiz.")
        val ok = when (k) {
            SettingKey.WATER_BASE -> gw.setWaterGoal(v.toInt())
            SettingKey.CALORIE -> gw.setCalorieGoal(if (v == "off") null else v.toInt())
            SettingKey.TRACKER -> { gw.setPersistentTracker(v.toBoolean()); true }
            else -> {
                val next = SettingRules.withValue(k, v, gw.reminders()) ?: throw WriteRejected("Ayar değeri geçersiz.")
                ReminderRules.validate(next)?.let { throw WriteRejected("$it.") }
                gw.setReminders(next)
            }
        }
        if (!ok) throw WriteRejected("Ayar kaydedilemedi.")
        gw.settingChanged()
        return "setting:${k.key}"
    }
}
