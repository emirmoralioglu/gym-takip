package com.emir.gym.data

import kotlin.math.roundToInt

/** Aktivite duzeyi ve katsayisi (TDEE = BMR x katsayi). */
enum class ActivityLevel(val factor: Double, val label: String) {
    SEDENTARY(1.2, "Hareketsiz"),
    LIGHT(1.375, "Hafif"),
    MODERATE(1.55, "Orta"),
    HIGH(1.725, "Yüksek"),
    VERY_HIGH(1.9, "Çok yüksek"),
}

/** Hedef ve kalori farki. */
enum class CalorieGoalMode(val delta: Int, val label: String) {
    MAINTAIN(0, "Koru"),
    GAIN(250, "Kas kazan"),
    LOSE(-400, "Yağ ver"),
}

/** Kullanici secimi (SettingsStore'da saklanir); varsayilan Orta + Koru. */
data class CalorieChoice(val activity: ActivityLevel = ActivityLevel.MODERATE, val goal: CalorieGoalMode = CalorieGoalMode.MAINTAIN)

data class CalorieNeeds(val bmr: Int, val maintenance: Int, val target: Int)

sealed interface CalorieResult {
    data class Ok(val needs: CalorieNeeds) : CalorieResult
    /** Hesap icin eksik bilgiler (Turkce adlar: kilo, boy, yaş, cinsiyet). */
    data class Missing(val fields: List<String>) : CalorieResult
}

/** Mifflin-St Jeor tahmini (saf, Android'siz). Tibbi tavsiye degildir. */
object CalorieNeedsLogic {
    const val MIN_KCAL = 1000
    const val MAX_KCAL = 6000
    const val WEIGHT_MAX = 500.0

    fun compute(weightKg: Double?, profile: BodyProfile, choice: CalorieChoice = CalorieChoice()): CalorieResult {
        val missing = buildList {
            if (weightKg == null || !weightKg.isFinite() || weightKg <= 0.0 || weightKg > WEIGHT_MAX) add("kilo")
            if (!BodyLogic.validHeight(profile.heightCm)) add("boy")
            if (!BodyLogic.validAge(profile.age)) add("yaş")
            if (profile.sex == null) add("cinsiyet")
        }
        if (missing.isNotEmpty()) return CalorieResult.Missing(missing)
        val base = 10.0 * weightKg!! + 6.25 * profile.heightCm!! - 5.0 * profile.age!!
        val bmr = base + when (profile.sex!!) { Sex.MALE -> 5.0; Sex.FEMALE -> -161.0 }
        val tdee = bmr * choice.activity.factor
        val target = (tdee + choice.goal.delta).coerceIn(MIN_KCAL.toDouble(), MAX_KCAL.toDouble())
        return CalorieResult.Ok(CalorieNeeds(bmr.roundToInt(), round10(tdee), round10(target)))
    }

    private fun round10(v: Double): Int = (Math.round(v / 10.0) * 10).toInt()

    /** 'BMR 1780 · Bakım ~2760 · Hedef ~3010 kcal'. */
    fun summary(n: CalorieNeeds): String = "BMR ${n.bmr} · Bakım ~${n.maintenance} · Hedef ~${n.target} kcal"

    /** Eksik bilgi mesaji (Turkce). */
    fun missingText(fields: List<String>): String = "Eksik bilgi: ${fields.joinToString(", ")}"
}
