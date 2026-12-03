package com.emir.gym.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Yerel ayarlar (SharedPreferences). Kilo ve kalori hedefi varsayilan olarak bos. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _goals = MutableStateFlow(read())
    val goals: StateFlow<NutritionGoals> = _goals

    private val _profile = MutableStateFlow(readProfile())
    val profile: StateFlow<BodyProfile> = _profile

    private fun readProfile() = BodyProfile(
        heightCm = prefs.getString(K_HEIGHT, null)?.toDoubleOrNull()?.takeIf { BodyLogic.validHeight(it) },
        age = if (prefs.contains(K_AGE)) prefs.getInt(K_AGE, 0).takeIf { BodyLogic.validAge(it) } else null,
        sex = prefs.getString(K_SEX, null)?.let { s -> Sex.entries.firstOrNull { it.name == s } },
    )

    /** Profil (boy 100-250 cm, yas 14-100, cinsiyet); null alanlar temizlenir. Gecersizse false, kaydetmez. */
    fun setProfile(p: BodyProfile): Boolean {
        if (!BodyLogic.validProfile(p)) return false
        prefs.edit().apply {
            if (p.heightCm == null) remove(K_HEIGHT) else putString(K_HEIGHT, p.heightCm.toString())
            if (p.age == null) remove(K_AGE) else putInt(K_AGE, p.age)
            if (p.sex == null) remove(K_SEX) else putString(K_SEX, p.sex.name)
        }.apply()
        _profile.value = readProfile()
        return true
    }

    private fun read(): NutritionGoals {
        val d = NutritionGoals()
        return NutritionGoals(
            bodyWeightKg = prefs.getString(K_WEIGHT, null)?.toDoubleOrNull(),
            proteinPerKgMin = prefs.getString(K_PMIN, null)?.toDoubleOrNull() ?: d.proteinPerKgMin,
            proteinPerKgMax = prefs.getString(K_PMAX, null)?.toDoubleOrNull() ?: d.proteinPerKgMax,
            waterMl = prefs.getInt(K_WATER, d.waterMl),
            calories = if (prefs.contains(K_KCAL)) prefs.getInt(K_KCAL, 0) else null,
        )
    }

    /** Kilo (kg); null = temizle. Gecersizse (<=0, >500) false doner, kaydetmez. */
    fun setBodyWeight(kg: Double?): Boolean {
        if (kg != null && (kg <= 0.0 || kg > 500.0 || kg.isNaN())) return false
        prefs.edit().apply { if (kg == null) remove(K_WEIGHT) else putString(K_WEIGHT, kg.toString()) }.apply()
        _goals.value = read()
        return true
    }

    /** g/kg araligi; min>0 ve max>=min olmali. */
    fun setProteinRange(min: Double, max: Double): Boolean {
        if (min.isNaN() || max.isNaN() || min <= 0.0 || max < min || max > 10.0) return false
        prefs.edit().putString(K_PMIN, min.toString()).putString(K_PMAX, max.toString()).apply()
        _goals.value = read()
        return true
    }

    fun setWaterGoal(ml: Int): Boolean {
        if (ml <= 0 || ml > 20_000) return false
        prefs.edit().putInt(K_WATER, ml).apply()
        _goals.value = read()
        return true
    }

    /** Kalori hedefi; null = temizle. */
    fun setCalorieGoal(kcal: Int?): Boolean {
        if (kcal != null && (kcal <= 0 || kcal > 20_000)) return false
        prefs.edit().apply { if (kcal == null) remove(K_KCAL) else putInt(K_KCAL, kcal) }.apply()
        _goals.value = read()
        return true
    }

    // ---- Hatirlatmalar (su, haftalik ozet, uyku): hepsi varsayilan kapali ----

    private val _reminders = MutableStateFlow(readReminders())
    val reminders: StateFlow<ReminderSettings> = _reminders

    private fun readReminders(): ReminderSettings {
        val d = ReminderSettings()
        val r = ReminderSettings(
            waterEnabled = prefs.getBoolean(R_WATER_ON, d.waterEnabled),
            waterStartMin = prefs.getInt(R_WATER_START, d.waterStartMin),
            waterEndMin = prefs.getInt(R_WATER_END, d.waterEndMin),
            waterIntervalMin = prefs.getInt(R_WATER_INT, d.waterIntervalMin),
            waterAmountMl = prefs.getInt(R_WATER_AMT, d.waterAmountMl),
            creatine = prefs.getBoolean(R_CREATINE, d.creatine),
            waterAuto = prefs.getBoolean(R_WATER_AUTO, d.waterAuto),
            weeklyEnabled = prefs.getBoolean(R_WEEK_ON, d.weeklyEnabled),
            weeklyDay = prefs.getInt(R_WEEK_DAY, d.weeklyDay),
            weeklyMin = prefs.getInt(R_WEEK_MIN, d.weeklyMin),
            sleepEnabled = prefs.getBoolean(R_SLEEP_ON, d.sleepEnabled),
            sleepMin = prefs.getInt(R_SLEEP_MIN, d.sleepMin),
            briefEnabled = prefs.getBoolean(R_BRIEF_ON, d.briefEnabled),
            briefMin = prefs.getInt(R_BRIEF_MIN, d.briefMin),
        )
        // Bozuk kayit varsayilana doner (alarm zincirini bozmasin).
        return if (ReminderRules.validate(r) == null) r else d
    }

    /** Hatirlatma ayarlarini yazar; gecersizse false, kaydetmez. Alarmlari cagiran yeniden kurar. */
    fun setReminders(r: ReminderSettings): Boolean {
        if (ReminderRules.validate(r) != null) return false
        prefs.edit()
            .putBoolean(R_WATER_ON, r.waterEnabled).putInt(R_WATER_START, r.waterStartMin).putInt(R_WATER_END, r.waterEndMin)
            .putInt(R_WATER_INT, r.waterIntervalMin).putInt(R_WATER_AMT, r.waterAmountMl).putBoolean(R_CREATINE, r.creatine)
            .putBoolean(R_WATER_AUTO, r.waterAuto)
            .putBoolean(R_WEEK_ON, r.weeklyEnabled).putInt(R_WEEK_DAY, r.weeklyDay).putInt(R_WEEK_MIN, r.weeklyMin)
            .putBoolean(R_SLEEP_ON, r.sleepEnabled).putInt(R_SLEEP_MIN, r.sleepMin)
            .putBoolean(R_BRIEF_ON, r.briefEnabled).putInt(R_BRIEF_MIN, r.briefMin)
            .commit()
        _reminders.value = readReminders()
        return true
    }

    // ---- Gunluk kalori ihtiyaci secimi (aktivite duzeyi + hedef) ----

    private val _calorieChoice = MutableStateFlow(readCalorieChoice())
    val calorieChoice: StateFlow<CalorieChoice> = _calorieChoice

    private fun readCalorieChoice() = CalorieChoice(
        activity = prefs.getString(K_CAL_ACTIVITY, null)?.let { s -> ActivityLevel.entries.firstOrNull { it.name == s } } ?: ActivityLevel.MODERATE,
        goal = prefs.getString(K_CAL_MODE, null)?.let { s -> CalorieGoalMode.entries.firstOrNull { it.name == s } } ?: CalorieGoalMode.MAINTAIN,
    )

    fun setCalorieChoice(c: CalorieChoice) {
        prefs.edit().putString(K_CAL_ACTIVITY, c.activity.name).putString(K_CAL_MODE, c.goal.name).apply()
        _calorieChoice.value = readCalorieChoice()
    }

    private companion object {
        const val R_BRIEF_ON = "rem_brief_on"
        const val R_BRIEF_MIN = "rem_brief_min"
        const val K_CAL_ACTIVITY = "cal_need_activity"
        const val K_CAL_MODE = "cal_need_goal_mode"
        const val R_WATER_ON = "rem_water_on"
        const val R_WATER_START = "rem_water_start"
        const val R_WATER_END = "rem_water_end"
        const val R_WATER_INT = "rem_water_interval"
        const val R_WATER_AMT = "rem_water_amount"
        const val R_CREATINE = "rem_creatine"
        const val R_WATER_AUTO = "rem_water_auto"
        const val R_WEEK_ON = "rem_week_on"
        const val R_WEEK_DAY = "rem_week_day"
        const val R_WEEK_MIN = "rem_week_min"
        const val R_SLEEP_ON = "rem_sleep_on"
        const val R_SLEEP_MIN = "rem_sleep_min"
        const val K_WEIGHT = "body_weight_kg"
        const val K_PMIN = "protein_per_kg_min"
        const val K_PMAX = "protein_per_kg_max"
        const val K_WATER = "water_goal_ml"
        const val K_KCAL = "calorie_goal"
        const val K_HEIGHT = "profile_height_cm"
        const val K_AGE = "profile_age"
        const val K_SEX = "profile_sex"
    }
}
