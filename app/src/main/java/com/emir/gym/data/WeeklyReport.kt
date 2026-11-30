package com.emir.gym.data

import java.time.LocalDate
import kotlin.math.roundToInt

enum class RangeStatus { BELOW, IN, ABOVE }

/** Haftalik ozet raporu (Pzt-Paz). Veri olmayan alanlar null; uydurma deger yok. */
data class WeeklyReport(
    val weekStart: LocalDate,
    val hasData: Boolean,
    // Antrenman
    val plannedDays: Int,
    val doneDays: Int,
    val missedDays: List<LocalDate>,
    val totalSets: Int,
    val tonnageKg: Double,
    val prevTonnageKg: Double,
    /** Onceki hafta tonaji 0 ise null. */
    val tonnageDeltaPct: Int?,
    val recordExercises: List<String>,
    // Beslenme
    val proteinAvgG: Double?,
    val proteinDays: Int,
    val proteinRange: ClosedFloatingPointRange<Double>?,
    val proteinStatus: RangeStatus?,
    val caloriesAvg: Int?,
    val calorieDays: Int,
    // Su
    val waterAvgMl: Int?,
    val waterDays: Int,
    /** Su kaydi olan gunlerin hedef ortalamasi. */
    val waterGoalAvgMl: Int?,
    // Vucut
    val weightFirstKg: Double?,
    val weightLastKg: Double?,
    /** Haftada en az 2 tarti varsa son - ilk. */
    val weightChangeKg: Double?,
    // Yuzme / sauna / buhar
    val swimMinutes: Int,
    val swimDistanceM: Int,
    val saunaMinutes: Int,
    val steamMinutes: Int,
    val tips: List<String>,
)

object WeeklyReportLogic {
    const val TONNAGE_TIP_PCT = 15
    const val MAX_TIPS = 3

    fun compute(
        weekStartInput: LocalDate,
        today: LocalDate,
        entries: List<WorkoutEntry>,
        planDays: List<PlanDay>,
        activities: List<ActivityLog>,
        meals: List<Meal>,
        water: List<WaterLog>,
        weights: List<BodyWeight>,
        goals: NutritionGoals,
        creatine: Boolean,
    ): WeeklyReport {
        val weekStart = WeeklyStats.weekStart(weekStartInput)
        val s = weekStart.toEpochDay()
        val e = s + 6
        fun inWeek(day: Long) = day in s..e

        val progress = PlanLogic.weekProgress(weekStart, today, planDays, entries, activities)
        val cur = WeeklyStats.summarize(entries, weekStart)
        val prev = WeeklyStats.summarize(entries, weekStart.minusWeeks(1))
        val delta = if (prev.totalVolume <= 0.0) null else ((cur.totalVolume - prev.totalVolume) / prev.totalVolume * 100.0).roundToInt()

        val missed = progress.days.filter { it.status == DayStatus.KACIRILDI }.map { it.date }
        val planned = progress.plannedWeightDays + progress.plannedSwimDays
        val done = progress.doneWeightDays + progress.doneSwimDays

        // Protein / kalori: yalniz ogun girilen gunler.
        val weekMeals = meals.filter { inWeek(it.epochDay) }
        val mealDays = weekMeals.groupBy { it.epochDay }
        val protein = mealDays.values.map { d -> d.sumOf { it.proteinG } }.filter { it > 0.0 }
        val proteinAvg = if (protein.isEmpty()) null else protein.average()
        val range = goals.withEffectiveWeight(weights, e).proteinRange()
        val pStatus = if (proteinAvg == null || range == null) null else when {
            proteinAvg < range.start -> RangeStatus.BELOW
            proteinAvg > range.endInclusive -> RangeStatus.ABOVE
            else -> RangeStatus.IN
        }
        val kcal = mealDays.values.map { d -> d.sumOf { it.calories } }.filter { it > 0 }
        val kcalAvg = if (kcal.isEmpty()) null else kcal.average().roundToInt()

        // Su: yalniz kaydi olan gunler; hedef o gunun hedefi.
        val waterByDay = water.filter { inWeek(it.epochDay) }.groupBy { it.epochDay }.mapValues { (_, l) -> l.sumOf { it.ml } }
        val waterAvg = if (waterByDay.isEmpty()) null else waterByDay.values.average().roundToInt()
        val goalAvg = if (waterByDay.isEmpty()) null
        else waterByDay.keys.map { WaterTarget.forDay(goals.waterMl, creatine, it, activities).totalMl }.average().roundToInt()

        val wk = weights.filter { inWeek(it.epochDay) && it.kg > 0.0 }.sortedBy { it.epochDay }
        val wChange = if (wk.size >= 2) wk.last().kg - wk.first().kg else null

        val acts = activities.filter { inWeek(it.epochDay) }
        fun minutes(t: ActivityType) = acts.filter { it.type == t }.sumOf { it.minutes }
        val swimDist = acts.filter { it.type == ActivityType.YUZME }.sumOf { it.distanceM ?: 0 }

        val records = recordsBrokenIn(entries, s, e)

        val hasData = cur.totalSets > 0 || acts.isNotEmpty() || weekMeals.isNotEmpty() || waterByDay.isNotEmpty() || wk.isNotEmpty()

        val partial = WeeklyReport(
            weekStart, hasData, planned, done, missed, cur.totalSets, cur.totalVolume, prev.totalVolume, delta, records,
            proteinAvg, protein.size, range, pStatus, kcalAvg, kcal.size,
            waterAvg, waterByDay.size, goalAvg,
            wk.firstOrNull()?.kg, wk.lastOrNull()?.kg, wChange,
            minutes(ActivityType.YUZME), swimDist, minutes(ActivityType.SAUNA), minutes(ActivityType.BUHAR),
            emptyList(),
        )
        return partial.copy(tips = tips(partial))
    }

    /**
     * Hafta icinde (epochDay [s]..[e]) kirilan rekor hareketleri. Her kayit, kendisinden onceki tum kayitlarla
     * ([Records.check]) kiyaslanir; ilk kayit rekor sayilmaz.
     */
    fun recordsBrokenIn(entries: List<WorkoutEntry>, s: Long, e: Long): List<String> {
        val out = LinkedHashSet<String>()
        entries.filter { it.weightKg > 0 }.groupBy { ExerciseCatalog.key(it.exercise) }.values.forEach { group ->
            val sorted = group.sortedWith(compareBy({ it.epochDay }, { it.id }))
            sorted.forEachIndexed { i, en ->
                if (en.epochDay in s..e) {
                    Records.check(sorted.subList(0, i), en)?.let { out += it.exercise }
                }
            }
        }
        return out.toList().sorted()
    }

    /** Kural tabanli, en cok [MAX_TIPS] kisa oneri. Oncelik: protein, kacirilan gun, tonaj, su. */
    fun tips(r: WeeklyReport): List<String> {
        val t = ArrayList<String>()
        if (r.proteinStatus == RangeStatus.BELOW && r.proteinAvgG != null && r.proteinRange != null) {
            t += "Protein ortalaman ${r.proteinAvgG.roundToInt()} g; alt hedef ${r.proteinRange.start.roundToInt()} g. Her öğüne bir protein kaynağı ekle."
        }
        if (r.missedDays.isNotEmpty()) {
            t += "${r.missedDays.size} planlı gün kaçırıldı. Gelecek hafta planı daha hafif bir güne sığdırmayı dene."
        }
        val d = r.tonnageDeltaPct
        if (d != null && d <= -TONNAGE_TIP_PCT) {
            t += "Tonaj geçen haftaya göre %${-d} düştü. Uyku ve dinlenmeyi kontrol et."
        } else if (d != null && d >= TONNAGE_TIP_PCT) {
            t += "Tonaj geçen haftaya göre %$d arttı. Toparlanmaya dikkat et, artışı kademeli tut."
        }
        if (r.waterAvgMl != null && r.waterGoalAvgMl != null && r.waterAvgMl < r.waterGoalAvgMl) {
            t += "Su ortalaman ${r.waterAvgMl} ml, hedef ${r.waterGoalAvgMl} ml. Gün içine yay, hatırlatmaları aç."
        }
        return t.take(MAX_TIPS)
    }

    /** Asistana gonderilecek duz metin ozet (fotograf yok, yalniz hesaplanan sayilar). */
    fun summaryText(r: WeeklyReport): String = buildString {
        val end = r.weekStart.plusDays(6)
        appendLine("Hafta: ${r.weekStart} – $end")
        appendLine("Antrenman günü: ${r.doneDays} / ${r.plannedDays}; kaçırılan: ${r.missedDays.size}")
        appendLine("Toplam set: ${r.totalSets}; tonaj: ${r.tonnageKg.roundToInt()} kg" +
            (r.tonnageDeltaPct?.let { " (geçen haftaya göre %${if (it > 0) "+$it" else "$it"})" } ?: " (geçen hafta verisi yok)"))
        appendLine("Kırılan rekor: " + if (r.recordExercises.isEmpty()) "yok" else r.recordExercises.joinToString(", "))
        appendLine("Protein ort.: " + (r.proteinAvgG?.let { "${it.roundToInt()} g (${r.proteinDays} gün)" } ?: "veri yok") +
            (r.proteinRange?.let { "; hedef ${it.start.roundToInt()}–${it.endInclusive.roundToInt()} g" } ?: ""))
        appendLine("Kalori ort.: " + (r.caloriesAvg?.let { "$it kcal (${r.calorieDays} gün)" } ?: "veri yok"))
        appendLine("Su ort.: " + (r.waterAvgMl?.let { "$it ml (${r.waterDays} gün); hedef ort. ${r.waterGoalAvgMl} ml" } ?: "veri yok"))
        appendLine("Kilo: " + when {
            r.weightChangeKg != null -> "${fmt(r.weightFirstKg!!)} → ${fmt(r.weightLastKg!!)} kg (değişim ${fmt(r.weightChangeKg)} kg)"
            r.weightLastKg != null -> "${fmt(r.weightLastKg)} kg (tek tartı)"
            else -> "veri yok"
        })
        appendLine("Yüzme: ${r.swimMinutes} dk, ${r.swimDistanceM} m; sauna: ${r.saunaMinutes} dk; buhar: ${r.steamMinutes} dk")
    }.trim()

    private fun fmt(v: Double) = "%.1f".format(java.util.Locale.US, v)
}
