package com.emir.gym.data

import kotlin.math.log10
import kotlin.math.roundToLong

enum class Sex { MALE, FEMALE }

/** Ayarlardaki profil; bos birakilabilir. */
data class BodyProfile(val heightCm: Double? = null, val age: Int? = null, val sex: Sex? = null)

enum class BmiCategory { LOW, NORMAL, OVER, OBESE }

/** VKI ve yag orani tahmini (saf mantik). Gecersiz girdi null doner ("hesaplanamadi"). */
object BodyLogic {
    const val HEIGHT_MIN = 100.0
    const val HEIGHT_MAX = 250.0
    const val AGE_MIN = 14
    const val AGE_MAX = 100
    val WAIST = 40.0..250.0
    val NECK = 20.0..70.0
    val HIP = 50.0..250.0
    const val FAT_MIN = 2.0
    const val FAT_MAX = 60.0

    fun validHeight(cm: Double?): Boolean = cm != null && cm.isFinite() && cm in HEIGHT_MIN..HEIGHT_MAX
    fun validAge(age: Int?): Boolean = age != null && age in AGE_MIN..AGE_MAX

    /** Profil alanlari bos (null) olabilir; dolu olanlar aralikta olmali. */
    fun validProfile(p: BodyProfile): Boolean =
        (p.heightCm == null || validHeight(p.heightCm)) && (p.age == null || validAge(p.age))

    /** Olcu: her deger null ya da kendi araliginda. */
    fun validMeasurement(m: BodyMeasurement): Boolean =
        (m.waistCm == null || m.waistCm in WAIST) &&
            (m.neckCm == null || m.neckCm in NECK) &&
            (m.hipCm == null || m.hipCm in HIP)

    /** Metin -> cm: virgul ya da nokta; 1 ondaliga yuvarlanir. Bos/gecersiz null. */
    fun parseCm(text: String): Double? {
        val v = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        return if (v.isFinite()) round1(v) else null
    }

    /** Girdi sanitesi: rakam ve tek ayirac, en cok 3 tam + 1 ondalik hane; virgul noktaya cevrilir. */
    fun sanitizeCm(input: String): String {
        val sb = StringBuilder()
        var dot = false
        var ints = 0
        var decs = 0
        for (raw in input) {
            val ch = if (raw == ',') '.' else raw
            when {
                ch == '.' && !dot -> { dot = true; if (ints == 0) { sb.append('0'); ints = 1 }; sb.append('.') }
                ch.isDigit() && !dot && ints < 3 -> { sb.append(ch); ints++ }
                ch.isDigit() && dot && decs < 1 -> { sb.append(ch); decs++ }
            }
        }
        return sb.toString()
    }

    fun round1(v: Double): Double = (v * 10.0).roundToLong() / 10.0

    private fun rawBmi(kg: Double?, heightCm: Double?): Double? {
        if (kg == null || !kg.isFinite() || kg <= 0.0 || !validHeight(heightCm)) return null
        val m = heightCm!! / 100.0
        return kg / (m * m)
    }

    /** VKI = kg / (boy_m)^2, 1 ondalik. Kilo ya da boy yoksa/gecersizse null. */
    fun bmi(kg: Double?, heightCm: Double?): Double? = rawBmi(kg, heightCm)?.let(::round1)

    /** Kategori, gosterilen (1 ondalik) degere gore. */
    fun category(bmi: Double): BmiCategory = when {
        bmi < 18.5 -> BmiCategory.LOW
        bmi < 25.0 -> BmiCategory.NORMAL
        bmi < 30.0 -> BmiCategory.OVER
        else -> BmiCategory.OBESE
    }

    private fun fatOrNull(v: Double): Double? {
        if (!v.isFinite()) return null
        val r = round1(v)
        return r.takeIf { it in FAT_MIN..FAT_MAX }
    }

    /**
     * ABD Donanmasi yontemi (cm). Erkek: bel ve boyun; kadin: bel, kalca, boyun.
     * log argumani <= 0 ya da girdi aralik disi ise null.
     */
    fun navyBodyFat(sex: Sex?, heightCm: Double?, waistCm: Double?, neckCm: Double?, hipCm: Double?): Double? {
        if (sex == null || !validHeight(heightCm)) return null
        if (waistCm == null || waistCm !in WAIST || neckCm == null || neckCm !in NECK) return null
        val h = heightCm!!
        val v = when (sex) {
            Sex.MALE -> {
                val d = waistCm - neckCm
                if (d <= 0.0) return null
                495.0 / (1.0324 - 0.19077 * log10(d) + 0.15456 * log10(h)) - 450.0
            }
            Sex.FEMALE -> {
                if (hipCm == null || hipCm !in HIP) return null
                val d = waistCm + hipCm - neckCm
                if (d <= 0.0) return null
                495.0 / (1.29579 - 0.35004 * log10(d) + 0.22100 * log10(h)) - 450.0
            }
        }
        return fatOrNull(v)
    }

    /** Deurenberg: 1.20*VKI + 0.23*yas - 10.8*cinsiyet(erkek=1) - 5.4. */
    fun deurenbergBodyFat(kg: Double?, heightCm: Double?, age: Int?, sex: Sex?): Double? {
        if (sex == null || !validAge(age)) return null
        val b = rawBmi(kg, heightCm) ?: return null
        val s = if (sex == Sex.MALE) 1.0 else 0.0
        return fatOrNull(1.20 * b + 0.23 * age!! - 10.8 * s - 5.4)
    }

    /** Kilo: en son body_weights, yoksa ayardaki kilo, ikisi de yoksa null (uydurma yok). */
    fun weightKg(weights: List<BodyWeight>, settingsKg: Double?): Double? =
        NutritionLogic.effectiveWeightKg(weights, settingsKg)
}
