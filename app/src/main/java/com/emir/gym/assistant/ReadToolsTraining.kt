package com.emir.gym.assistant

import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.MuscleGroup
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanLogic
import com.emir.gym.data.Records
import com.emir.gym.data.WeeklyStats
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate

/** Antrenman okuma/analiz araclarinin saf mantigi (Android'siz). Yalnizca sayilar ve hareket adlari doner; not metni donmez. */
object ReadToolsTraining {
    private const val X = "×"
    const val TREND_MIN_WEEKS = 3
    const val TREND_PCT = 2.5
    const val UPPER_STEP_KG = 2.5
    const val LOWER_STEP_KG = 5.0
    const val DELOAD_PCT = 10.0
    const val SESSIONS_USED = 3
    const val RECORD_LIST_MAX = 25

    private fun day(e: Long) = LocalDate.ofEpochDay(e).toString()
    private fun kg(v: Double) = ReadToolsCore.num(v)

    private fun resolve(d: AssistantData, query: String): ReadToolsCore.Match =
        ReadToolsCore.matchExercise(query, d.entries, d.custom)

    // ---- 1) get_workout_history ----

    fun history(d: AssistantData, r: ReadToolsCore.Range.Ok, exercise: String?, limit: Int): String {
        var found: ReadToolsCore.Found? = null
        if (exercise != null) {
            when (val m = resolve(d, exercise)) {
                is ReadToolsCore.Match.NotFound -> return ReadToolsCore.notFoundText(exercise, m)
                is ReadToolsCore.Match.Ok -> found = m.found
            }
        }
        val from = r.from.toEpochDay()
        val to = r.to.toEpochDay()
        val list = d.entries.filter { it.epochDay in from..to && (found == null || ReadToolsCore.matches(it, found)) }
        val head = "Antrenman geçmişi ${r.from} – ${r.to}" + (found?.let { " (${it.name})" } ?: "")
        if (list.isEmpty()) return ReadToolsCore.withNotes("$head: ${ReadToolsCore.EMPTY}.", r.notes)
        val lines = ArrayList<String>()
        list.groupBy { it.epochDay }.toSortedMap(compareByDescending { it }).forEach { (dayNo, rows) ->
            rows.sortedBy { it.id }
                .groupBy { Triple(ReadToolsCore.norm(it.exercise), it.reps, it.weightKg) }
                .values.forEach { g ->
                    val first = g.first()
                    val w = if (first.weightKg > 0) "@ ${kg(first.weightKg)}" else "(vücut ağırlığı)"
                    lines += "${day(dayNo)} · ${ExerciseCatalog.displayName(first.exercise)} ${g.sumOf { it.sets }}$X${first.reps} $w"
                }
        }
        val sets = list.sumOf { it.sets }
        val tonnage = list.sumOf { WeeklyStats.volume(it) }
        val days = list.map { it.epochDay }.distinct().size
        val shown = lines.take(limit)
        return buildString {
            appendLine("$head: $days gün, toplam $sets set, tonaj ${kg(Math.round(tonnage).toDouble())} kg.")
            shown.forEach { appendLine(it) }
            if (lines.size > shown.size) appendLine("…(kırpıldı: ${lines.size - shown.size} satır daha var; en yeni ${shown.size} satır gösterildi)")
            r.notes.takeIf { it.isNotEmpty() }?.let { append("Not: ${it.joinToString("; ")}.") }
        }.trim()
    }

    // ---- 2) get_exercise_progress ----

    enum class Trend(val label: String) { UP("artıyor"), FLAT("sabit"), DOWN("düşüyor") }

    /** Haftalik en agir kg serisi (eskiden yeniye). < [TREND_MIN_WEEKS] hafta: null (yetersiz veri). Yari-yari ortalama kiyasi. */
    fun trend(weeklyMax: List<Double>): Trend? {
        if (weeklyMax.size < TREND_MIN_WEEKS) return null
        val half = weeklyMax.size / 2
        val earlier = weeklyMax.take(half).average()
        val later = weeklyMax.takeLast(half).average()
        if (earlier <= 0.0) return null
        val pct = (later - earlier) / earlier * 100.0
        return when {
            pct >= TREND_PCT -> Trend.UP
            pct <= -TREND_PCT -> Trend.DOWN
            else -> Trend.FLAT
        }
    }

    fun progress(d: AssistantData, exercise: String, weeks: Int, today: LocalDate, notes: List<String>): String {
        val found = when (val m = resolve(d, exercise)) {
            is ReadToolsCore.Match.NotFound -> return ReadToolsCore.notFoundText(exercise, m)
            is ReadToolsCore.Match.Ok -> m.found
        }
        val starts = ReadToolsCore.weekStarts(today, weeks)
        val first = starts.first().toEpochDay()
        val last = today.toEpochDay()
        val rows = d.entries.filter { it.epochDay in first..last && ReadToolsCore.matches(it, found) }
        val head = "${found.name}: son $weeks hafta"
        if (rows.isEmpty()) return ReadToolsCore.withNotes("$head: ${ReadToolsCore.EMPTY}.", notes)
        val out = ArrayList<String>()
        val maxes = ArrayList<Double>()
        starts.forEach { ws ->
            val s = ws.toEpochDay()
            val w = rows.filter { it.epochDay in s..(s + 6) }
            if (w.isEmpty()) return@forEach
            val weighted = w.filter { it.weightKg > 0 }
            val sets = w.sumOf { it.sets }
            val vol = w.sumOf { WeeklyStats.volume(it) }
            if (weighted.isEmpty()) { out += "$ws haftası: $sets set (vücut ağırlığı)"; return@forEach }
            val mx = weighted.maxOf { it.weightKg }
            maxes += mx
            val rm = weighted.mapNotNull { Records.oneRm(it) }.maxOrNull()
            out += "$ws haftası: en ağır ${kg(mx)} kg, tahmini 1RM ${rm?.let { kg(it) + " kg" } ?: "yok (1-${Records.MAX_1RM_REPS} tekrar yok)"}, $sets set, hacim ${kg(Math.round(vol).toDouble())} kg"
        }
        val t = trend(maxes)
        val trendLine = if (t == null) "Trend: yeterli veri yok (en az $TREND_MIN_WEEKS haftalık ağırlıklı kayıt gerekir; var: ${maxes.size})."
        else "Trend: ${t.label} (haftalık en ağır kg: ${maxes.joinToString(" → ") { kg(it) }})."
        return ReadToolsCore.withNotes("$head, ${out.size} haftada kayıt var:\n" + out.joinToString("\n") + "\n" + trendLine, notes)
    }

    // ---- 3) get_records ----

    fun records(d: AssistantData, exercise: String?): String {
        var found: ReadToolsCore.Found? = null
        if (exercise != null) {
            when (val m = resolve(d, exercise)) {
                is ReadToolsCore.Match.NotFound -> return ReadToolsCore.notFoundText(exercise, m)
                is ReadToolsCore.Match.Ok -> found = m.found
            }
        }
        val all = Records.compute(d.entries).filter { found == null || ReadToolsCore.norm(it.exercise) == found.norm }
        if (all.isEmpty()) return "Rekorlar${found?.let { " (${it.name})" } ?: ""}: ${ReadToolsCore.EMPTY} (ağırlıklı kayıt yok)."
        val shown = all.take(RECORD_LIST_MAX)
        return buildString {
            appendLine("Rekorlar${found?.let { " (${it.name})" } ?: ""}:")
            shown.forEach {
                appendLine(
                    "${it.exercise}: en ağır ${kg(it.maxWeightKg)} kg (${day(it.maxWeightDay)}); tahmini 1RM " +
                        (it.best1Rm?.let { rm -> "${kg(rm)} kg (${day(it.best1RmDay!!)})" } ?: "yok (1-${Records.MAX_1RM_REPS} tekrarlık kayıt yok)")
                )
            }
            if (all.size > shown.size) append("…(${all.size - shown.size} hareket daha var; hareket adıyla sor)")
        }.trim()
    }

    // ---- 7) get_muscle_distribution ----

    private const val OTHER = "Diğer"

    private fun groupLabel(e: WorkoutEntry, d: AssistantData): String = ExerciseCatalog.groupOf(e, d.custom)?.label ?: OTHER

    fun muscles(d: AssistantData, weeks: Int, today: LocalDate, notes: List<String>): String {
        val starts = ReadToolsCore.weekStarts(today, weeks)
        val first = starts.first().toEpochDay()
        val rows = d.entries.filter { it.epochDay in first..today.toEpochDay() }
        val head = "Kas grubu dağılımı (set sayısı), son $weeks hafta"
        if (rows.isEmpty()) return ReadToolsCore.withNotes("$head: ${ReadToolsCore.EMPTY}.", notes)
        val order = MuscleGroup.entries.map { it.label } + OTHER
        // Haftalik planlanan set (agirlik gunleri), kas grubuna gore.
        val weightDays = d.planDays.filter { it.type == PlanDayType.AGIRLIK }.map { it.weekday }.toSet()
        val planned = HashMap<String, Int>()
        d.planExercises.filter { it.weekday in weightDays }.forEach {
            val g = MuscleGroup.fromKey(it.muscleGroup)?.label ?: ExerciseCatalog.groupOfName(it.name, d.custom)?.label ?: OTHER
            planned.merge(g, it.sets, Int::plus)
        }
        val curStart = WeeklyStats.weekStart(today)
        val perWeek = starts.map { ws ->
            val s = ws.toEpochDay()
            ws to rows.filter { it.epochDay in s..(s + 6) }.groupBy { groupLabel(it, d) }.mapValues { (_, l) -> l.sumOf { it.sets } }
        }
        val out = ArrayList<String>()
        perWeek.forEach { (ws, m) ->
            val total = m.values.sum()
            val tag = if (ws == curStart) " (devam ediyor)" else ""
            out += if (total == 0) "$ws haftası$tag: kayıt yok"
            else "$ws haftası$tag: " + order.filter { (m[it] ?: 0) > 0 }.joinToString(", ") { "$it ${m[it]}" } + " (toplam $total)"
        }
        val totals = order.associateWith { g -> perWeek.sumOf { it.second[g] ?: 0 } }.filterValues { it > 0 }
        out += "Toplam: " + totals.entries.joinToString(", ") { "${it.key} ${it.value}" } + " (toplam ${totals.values.sum()} set)"
        // Plan orani yalniz tamamlanmis haftalarda (devam eden hafta eksik sayilirdi); tek hafta istenmisse o hafta.
        val done = perWeek.filter { it.first != curStart }.ifEmpty { perWeek }
        val partial = done.any { it.first == curStart }
        if (planned.isEmpty()) out += "Planlanan/yapılan: planda ağırlık günü ya da hareket yok."
        else {
            val rowsTxt = order.filter { (planned[it] ?: 0) > 0 }.map { g ->
                val p = planned.getValue(g) * done.size
                val y = done.sumOf { it.second[g] ?: 0 }
                "$g $y/$p (%${Math.round(y * 100.0 / p)})"
            }
            out += "Planlanan/yapılan set (${done.size} hafta${if (partial) ", devam eden hafta dahil" else ", tamamlanan haftalar"}): " + rowsTxt.joinToString(", ")
            val unplanned = totals.keys.filter { (planned[it] ?: 0) == 0 }
            if (unplanned.isNotEmpty()) out += "Planda olmayan ama yapılan: ${unplanned.joinToString(", ")}"
        }
        return ReadToolsCore.withNotes("$head:\n" + out.joinToString("\n"), notes)
    }

    // ---- 8) suggest_weight ----

    data class Session(val epochDay: Long, val topKg: Double, val sets: Int, val reps: List<Int>, val hit: Boolean)

    enum class Verdict { INCREASE, SAME, DELOAD, INSUFFICIENT }

    data class Suggestion(val verdict: Verdict, val kg: Double?, val reason: String, val sessions: List<Session>)

    /** Seanslar: gun basina; zirve agirlikta (o gunun en agir seti) tum satirlar hedef tekrara ulastiysa hit. Son [SESSIONS_USED] seans. */
    fun sessions(rows: List<WorkoutEntry>, targetReps: Int): List<Session> =
        rows.filter { it.weightKg > 0 }.groupBy { it.epochDay }.toSortedMap().map { (dayNo, l) ->
            val top = l.maxOf { it.weightKg }
            val atTop = l.filter { it.weightKg == top }.sortedBy { it.id }
            // Satir birden cok set olabilir: her set o satirin tekrarina sahip sayilir.
            val reps = atTop.flatMap { e -> List(e.sets.coerceAtLeast(1)) { e.reps } }
            Session(dayNo, top, reps.size, reps, reps.all { it >= targetReps })
        }.takeLast(SESSIONS_USED)

    /** Deload: %[DELOAD_PCT] dusur, 2.5 kg'a yuvarla; sonuc her zaman son agirliktan kucuk ve > 0. */
    fun deloadKg(last: Double): Double {
        var v = Math.round(last * (1 - DELOAD_PCT / 100.0) / 2.5) * 2.5
        if (v >= last) v = last - 2.5
        return maxOf(v, 0.0)
    }

    fun decide(sessions: List<Session>, targetReps: Int, step: Double): Suggestion {
        if (sessions.size < 2) {
            return Suggestion(Verdict.INSUFFICIENT, null, "yeterli veri yok (en az 2 ağırlıklı seans gerekir; var: ${sessions.size})", sessions)
        }
        val last = sessions.last()
        val prev = sessions[sessions.size - 2]
        return when {
            last.hit -> Suggestion(
                Verdict.INCREASE, last.topKg + step,
                "son seansta (${day(last.epochDay)}) ${kg(last.topKg)} kg ile tüm setler $targetReps tekrara ulaştı; ağırlığı ${kg(step)} kg artırmak mantıklı", sessions,
            )
            !prev.hit -> {
                val v = deloadKg(last.topKg)
                Suggestion(
                    Verdict.DELOAD, v,
                    "son iki seansta ($targetReps tekrar hedefi) tutturulamadı; deload: ${kg(last.topKg)} kg yerine %${DELOAD_PCT.toInt()} düşük ağırlık", sessions,
                )
            }
            else -> Suggestion(
                Verdict.SAME, last.topKg,
                "son seansta ${kg(last.topKg)} kg ile tüm setler $targetReps tekrara ulaşmadı; aynı ağırlıkla hedef tekrara ulaşmayı dene", sessions,
            )
        }
    }

    fun suggest(d: AssistantData, exercise: String): String {
        val found = when (val m = resolve(d, exercise)) {
            is ReadToolsCore.Match.NotFound -> return ReadToolsCore.notFoundText(exercise, m)
            is ReadToolsCore.Match.Ok -> m.found
        }
        val rows = d.entries.filter { ReadToolsCore.matches(it, found) }
        val plan = d.planExercises.firstOrNull { ReadToolsCore.norm(it.name) == found.norm }
        val target = plan?.targetReps?.takeIf { it > 0 } ?: PlanLogic.DEFAULT_REPS
        val group = rows.firstOrNull()?.let { ExerciseCatalog.groupOf(it, d.custom) }
            ?: ExerciseCatalog.groupOfName(found.name, d.custom)
        val step = if (group == MuscleGroup.BACAK) LOWER_STEP_KG else UPPER_STEP_KG
        val s = decide(sessions(rows, target), target, step)
        return buildString {
            append("${found.name} için ağırlık önerisi: ")
            if (s.kg == null) append("öneri yok; ${s.reason}.")
            else append("${kg(s.kg)} kg (${when (s.verdict) { Verdict.INCREASE -> "artır"; Verdict.SAME -> "aynı"; Verdict.DELOAD -> "deload"; Verdict.INSUFFICIENT -> "" }}). Gerekçe: ${s.reason}.")
            if (s.sessions.isNotEmpty()) {
                append("\nDayanılan seanslar (hedef $target tekrar):")
                s.sessions.forEach { append("\n${day(it.epochDay)}: ${kg(it.topKg)} kg, ${it.sets} set, tekrarlar ${it.reps.joinToString("/")} -> ${if (it.hit) "hedefe ulaştı" else "hedefe ulaşmadı"}") }
            }
            append("\nBu bir ÖNERİDİR; kullanıcı kendi hissine göre ayarlamalı.")
        }
    }
}
