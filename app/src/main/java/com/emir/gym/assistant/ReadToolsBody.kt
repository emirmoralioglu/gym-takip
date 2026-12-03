package com.emir.gym.assistant

import com.emir.gym.data.BodyLogic
import com.emir.gym.data.BmiCategory
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.NutritionLogic
import com.emir.gym.data.PlanLogic
import com.emir.gym.data.RangeStatus
import com.emir.gym.data.WaterTarget
import com.emir.gym.data.WeeklyReportLogic
import com.emir.gym.data.WeeklyStats
import java.time.LocalDate
import kotlin.math.roundToInt

/** Beslenme, vucut, haftalik rapor ve kalan hedef araclarinin saf mantigi. Not metni, foto, boy/yas/cinsiyet degerleri donmez. */
object ReadToolsBody {
    private fun kg(v: Double) = ReadToolsCore.num(v)
    private fun g(v: Double) = ReadToolsCore.num(Math.round(v * 10) / 10.0)
    private fun day(e: Long) = LocalDate.ofEpochDay(e).toString()
    const val MAX_SERIES_POINTS = 20

    // ---- 4) get_nutrition_range ----

    fun nutrition(d: AssistantData, r: ReadToolsCore.Range.Ok): String {
        val head = "Beslenme ${r.from} – ${r.to}"
        val lines = ArrayList<String>()
        val protein = ArrayList<Double>()
        val kcal = ArrayList<Int>()
        val water = ArrayList<Int>()
        var empty = 0
        for (e in r.from.toEpochDay()..r.to.toEpochDay()) {
            val date = LocalDate.ofEpochDay(e)
            val n = NutritionLogic.daily(date, d.meals, d.water, d.goals, d.weights)
            if (n.proteinG <= 0.0 && n.calories <= 0 && n.waterMl <= 0) { empty++; continue }
            val goalMl = WaterTarget.forDay(d.goals.waterMl, d.creatine, e, d.activities).totalMl
            if (n.proteinG > 0.0) protein += n.proteinG
            if (n.calories > 0) kcal += n.calories
            if (n.waterMl > 0) water += n.waterMl
            lines += "$date: protein ${g(n.proteinG)} g, ${n.calories} kcal, su ${n.waterMl}/$goalMl ml"
        }
        if (lines.isEmpty()) return ReadToolsCore.withNotes("$head: ${ReadToolsCore.EMPTY}.", r.notes)
        val range = d.goals.withEffectiveWeight(d.weights, r.to.toEpochDay()).proteinRange()
        val sb = StringBuilder("$head: ${lines.size} günde kayıt var, $empty günde yok.\n")
        sb.appendLine(
            "Hedefler: protein " + (range?.let { "${g(it.start)}-${g(it.endInclusive)} g" } ?: "yok (kilo bilinmiyor)") +
                "; kalori " + (d.goals.calories?.let { "$it kcal" } ?: "yok") + "; su temel ${d.goals.waterMl} ml (günlük hedef ek ihtiyaçla artabilir)"
        )
        lines.forEach { sb.appendLine(it) }
        val pAvg = protein.takeIf { it.isNotEmpty() }?.average()
        val status = if (pAvg == null || range == null) "" else when {
            pAvg < range.start -> ", hedef aralığının altında"
            pAvg > range.endInclusive -> ", hedef aralığının üstünde"
            else -> ", hedef aralığında"
        }
        sb.append(
            "Ortalamalar (yalnız kaydı olan günler): protein " + (pAvg?.let { "${g(it)} g (${protein.size} gün)$status" } ?: "veri yok") +
                "; kalori " + (kcal.takeIf { it.isNotEmpty() }?.let { "${it.average().roundToInt()} kcal (${it.size} gün)" } ?: "veri yok") +
                "; su " + (water.takeIf { it.isNotEmpty() }?.let { "${it.average().roundToInt()} ml (${it.size} gün)" } ?: "veri yok") + "."
        )
        return ReadToolsCore.withNotes(sb.toString(), r.notes)
    }

    // ---- 5) get_body_trend ----

    /** En cok [max] nokta: ilk ve son korunur, aradakiler esit aralikla secilir. */
    fun <T> sample(list: List<T>, max: Int): List<T> {
        if (list.size <= max || max < 2) return list
        return (0 until max).map { i -> list[Math.round(i.toDouble() * (list.size - 1) / (max - 1)).toInt()] }.distinct()
    }

    private fun bmiLabel(c: BmiCategory) = when (c) {
        BmiCategory.LOW -> "düşük"; BmiCategory.NORMAL -> "normal"; BmiCategory.OVER -> "fazla kilolu"; BmiCategory.OBESE -> "obez aralığı"
    }

    fun bodyTrend(d: AssistantData, r: ReadToolsCore.Range.Ok): String {
        val s = r.from.toEpochDay()
        val e = r.to.toEpochDay()
        val head = "Vücut eğilimi ${r.from} – ${r.to}"
        val ws = d.weights.filter { it.epochDay in s..e && it.kg > 0.0 }.sortedBy { it.epochDay }
        val ms = d.measurements.filter { it.epochDay in s..e }.sortedBy { it.epochDay }
        val out = ArrayList<String>()
        if (ws.isEmpty()) out += "Kilo: ${ReadToolsCore.EMPTY}."
        else {
            val shown = sample(ws, MAX_SERIES_POINTS)
            out += "Kilo (${ws.size} tartı${if (shown.size < ws.size) ", ${shown.size} nokta gösteriliyor" else ""}): " +
                shown.joinToString("; ") { "${day(it.epochDay)} ${kg(it.kg)}" } + " kg"
            out += if (ws.size >= 2) "Kilo değişimi (ilk→son): ${kg(ws.first().kg)} → ${kg(ws.last().kg)} kg (${signed(ws.last().kg - ws.first().kg)} kg)"
            else "Kilo değişimi: hesaplanamadı (tek tartı)."
        }
        fun series(label: String, pick: (com.emir.gym.data.BodyMeasurement) -> Double?) {
            val l = ms.mapNotNull { m -> pick(m)?.let { m.epochDay to it } }
            if (l.isEmpty()) { out += "$label: ${ReadToolsCore.EMPTY}."; return }
            val shown = sample(l, MAX_SERIES_POINTS)
            out += "$label: " + shown.joinToString("; ") { "${day(it.first)} ${kg(it.second)}" } + " cm" +
                if (l.size >= 2) " (ilk→son ${signed(l.last().second - l.first().second)} cm)" else ""
        }
        series("Bel", { it.waistCm }); series("Boyun", { it.neckCm }); series("Kalça", { it.hipCm })

        // Tahminler: aralik sonuna kadarki en son tarti/olcu ile; eksik veri acikca yazilir.
        val p = d.profile
        val weight = NutritionLogic.effectiveWeightKg(d.weights, d.goals.bodyWeightKg, e)
        val bmi = BodyLogic.bmi(weight, p.heightCm)
        val m = d.measurements.filter { it.epochDay <= e }.maxByOrNull { it.epochDay }
        val navy = m?.let { BodyLogic.navyBodyFat(p.sex, p.heightCm, it.waistCm, it.neckCm, it.hipCm) }
        val deur = BodyLogic.deurenbergBodyFat(weight, p.heightCm, p.age, p.sex)
        out += "VKİ: " + (bmi?.let { "${kg(it)} (${bmiLabel(BodyLogic.category(it))})" } ?: "null") +
            (if (bmi == null) " eksik veri: ${missing((weight == null) to "kilo", !BodyLogic.validHeight(p.heightCm) to "boy")}" else "")
        out += "Yağ oranı (Donanma yöntemi): " + (navy?.let { "%${kg(it)}" } ?: "null") +
            (if (navy == null) " eksik veri: ${missing((p.sex == null) to "cinsiyet", !BodyLogic.validHeight(p.heightCm) to "boy", (m?.waistCm == null) to "bel ölçüsü", (m?.neckCm == null) to "boyun ölçüsü", (p.sex == com.emir.gym.data.Sex.FEMALE && m?.hipCm == null) to "kalça ölçüsü")}" else "")
        out += "Yağ oranı (Deurenberg): " + (deur?.let { "%${kg(it)}" } ?: "null") +
            (if (deur == null) " eksik veri: ${missing((weight == null) to "kilo", !BodyLogic.validHeight(p.heightCm) to "boy", !BodyLogic.validAge(p.age) to "yaş", (p.sex == null) to "cinsiyet")}" else "")
        out += "(Tahminler yaklaşıktır; tıbbi ölçüm değildir.)"
        if (ws.isEmpty() && ms.isEmpty() && bmi == null && navy == null && deur == null) {
            return ReadToolsCore.withNotes("$head: ${ReadToolsCore.EMPTY}.", r.notes)
        }
        return ReadToolsCore.withNotes("$head:\n" + out.joinToString("\n"), r.notes)
    }

    private fun missing(vararg checks: Pair<Boolean, String>): String =
        checks.filter { it.first }.joinToString(", ") { it.second }.ifEmpty { "hesaplanamadı" }

    private fun signed(v: Double) = (if (v > 0) "+" else "") + kg(v)

    // ---- 6) get_weekly_report ----

    fun weekly(d: AssistantData, day: LocalDate, today: LocalDate, notes: List<String>): String {
        val ws = WeeklyStats.weekStart(day)
        val rep = WeeklyReportLogic.compute(ws, today, d.entries, d.planDays, d.activities, d.meals, d.water, d.weights, d.goals, d.creatine)
        if (!rep.hasData) return ReadToolsCore.withNotes("Haftalık rapor ${rep.weekStart} – ${rep.weekStart.plusDays(6)}: ${ReadToolsCore.EMPTY}.", notes)
        val tips = if (rep.tips.isEmpty()) "Öneri: yok." else "Öneriler (kural tabanlı):\n" + rep.tips.joinToString("\n") { "- $it" }
        return ReadToolsCore.withNotes(WeeklyReportLogic.summaryText(rep) + "\n" + tips, notes)
    }

    // ---- get_calorie_needs ----

    /** Mifflin-St Jeor tahmini; kayit YAZMAZ. Eksikse hangi bilginin eksik oldugu yazilir; ham boy/yas/cinsiyet donmez. */
    fun calorieNeeds(d: AssistantData): String {
        val kg = NutritionLogic.effectiveWeightKg(d.weights, d.goals.bodyWeightKg)
        return when (val r = com.emir.gym.data.CalorieNeedsLogic.compute(kg, d.profile, d.calorieChoice)) {
            is com.emir.gym.data.CalorieResult.Missing ->
                "Günlük kalori ihtiyacı hesaplanamadı. ${com.emir.gym.data.CalorieNeedsLogic.missingText(r.fields)}. Kullanıcı Ayarlar > Profil'den boy, yaş, cinsiyet ve kilo eklemeli; sayı uydurma."
            is com.emir.gym.data.CalorieResult.Ok -> {
                val n = r.needs
                val c = d.calorieChoice
                "Günlük kalori ihtiyacı (Mifflin-St Jeor tahmini): BMR ${n.bmr} kcal; bakım ~${n.maintenance} kcal (aktivite: ${c.activity.label} ×${c.activity.factor}); " +
                    "hedef ~${n.target} kcal (${c.goal.label}${if (c.goal.delta != 0) " ${if (c.goal.delta > 0) "+" else ""}${c.goal.delta}" else ""}). " +
                    "Kayıtlı kalori hedefi: ${d.goals.calories?.let { "$it kcal" } ?: "yok"}.\n" +
                    "Not: tahmindir; tıbbi tavsiye değildir; kilo 2-3 haftada izlenip ayarlanmalı. Bu araç hiçbir şey kaydetmez; hedef olarak kaydetmek için kullanıcı Beslenme sekmesindeki karttan seçer."
            }
        }
    }

    // ---- 9) get_remaining_targets ----

    fun remaining(d: AssistantData, date: LocalDate, notes: List<String>): String {
        val e = date.toEpochDay()
        val n = NutritionLogic.daily(date, d.meals, d.water, d.goals, d.weights)
        val goalMl = WaterTarget.forDay(d.goals.waterMl, d.creatine, e, d.activities).totalMl
        val sb = StringBuilder("Kalan hedefler $date ${AssistantContext.dayName(date)}:\n")
        val range = n.proteinRange
        sb.appendLine(
            "Protein: alınan ${g(n.proteinG)} g; " + if (range == null) "hedef yok (kilo bilinmiyor)."
            else "hedef ${g(range.start)}-${g(range.endInclusive)} g; kalan ${g(maxOf(0.0, range.start - n.proteinG))}-${g(maxOf(0.0, range.endInclusive - n.proteinG))} g" +
                if (n.proteinG >= range.start) " (alt hedefe ulaşıldı)." else "."
        )
        val kc = d.goals.calories
        sb.appendLine("Kalori: alınan ${n.calories} kcal; " + if (kc == null) "hedef yok." else "hedef $kc kcal; kalan ${maxOf(0, kc - n.calories)} kcal.")
        sb.appendLine("Su: ${n.waterMl} / $goalMl ml; kalan ${maxOf(0, goalMl - n.waterMl)} ml.")
        val plan = PlanLogic.planFor(date, d.planDays, d.planExercises)
        if (plan == null) sb.append("Antrenman: planda gün yok.")
        else if (plan.exercises.isEmpty()) sb.append("Antrenman: ${plan.day.title}; planlı hareket yok.")
        else {
            sb.append("Antrenman: ${plan.day.title}; ")
            sb.append(plan.exercises.joinToString("; ") {
                val p = PlanLogic.exerciseProgress(it, date, d.entries)
                "${ExerciseCatalog.displayName(it.name)} ${it.sets}×${it.targetReps} (yapılan set ${p.doneSets}/${p.plannedSets})"
            })
        }
        sb.append("\nNot: Yemek önerisi için yalnızca bu sayılar; öneri genel bilgidir, tıbbi tavsiye değildir.")
        return ReadToolsCore.withNotes(sb.toString(), notes)
    }
}
