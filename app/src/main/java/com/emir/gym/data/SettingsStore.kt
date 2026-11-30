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

    private companion object {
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
