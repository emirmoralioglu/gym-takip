package com.emir.gym.assistant

import com.emir.gym.data.CustomExercise
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.WorkoutEntry
import com.fasterxml.jackson.databind.JsonNode
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

/** Okuma/analiz araclarinin ortak, Android'siz yardimcilari: cikti kirpma, tarih araligi, hareket adi eslemesi. */
object ReadToolsCore {
    /** Her arac ciktisinin en cok karakter sayisi. */
    const val MAX_CHARS = 3000
    const val EMPTY = "kayıt yok"

    fun clip(text: String, max: Int = MAX_CHARS): String {
        if (text.length <= max) return text
        val note = "\n…(kırpıldı: çıktı $max karakter sınırını aştı)"
        val room = max - note.length
        val cut = text.substring(0, room)
        val nl = cut.lastIndexOf('\n')
        return (if (nl > room / 2) cut.substring(0, nl) else cut) + note
    }

    /** Sayi: en cok 2 ondalik, sondaki sifirlar atilir, nokta ayirac. */
    fun num(v: Double): String =
        BigDecimal(v).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    // ---- Tarih araligi ----

    sealed interface Range {
        data class Ok(val from: LocalDate, val to: LocalDate, val notes: List<String>) : Range {
            val days: Int get() = (to.toEpochDay() - from.toEpochDay() + 1).toInt()
        }
        data class Bad(val message: String) : Range
    }

    private fun parseDate(s: String): LocalDate? = try { LocalDate.parse(s.trim()) } catch (e: DateTimeParseException) { null }

    /**
     * from/to yerel tarih (YYYY-MM-DD). Bos: to = bugun, from = to - (defaultDays-1). Gelecek bugune kirpilir;
     * from > to ise yer degistirilir; aralik [maxDays] gunu asarsa to'dan geriye kirpilir. Her duzeltme nota yazilir.
     */
    fun resolveRange(fromArg: String?, toArg: String?, today: LocalDate, defaultDays: Int, maxDays: Int): Range {
        val notes = ArrayList<String>()
        var to = if (toArg.isNullOrBlank()) today else parseDate(toArg) ?: return Range.Bad("Hata: to tarihi YYYY-MM-DD biçiminde olmalı.")
        val fromParsed = if (fromArg.isNullOrBlank()) null else parseDate(fromArg) ?: return Range.Bad("Hata: from tarihi YYYY-MM-DD biçiminde olmalı.")
        var from = fromParsed
        if (to.isAfter(today)) { to = today; notes += "to bugüne kırpıldı (gelecek tarih sorgulanamaz)" }
        if (from != null && from.isAfter(today)) { from = today; notes += "from bugüne kırpıldı (gelecek tarih sorgulanamaz)" }
        var f = from ?: to.minusDays(defaultDays - 1L)
        if (f.isAfter(to)) { val t = f; f = to; to = t; notes += "from > to olduğu için tarihler yer değiştirdi" }
        if (to.toEpochDay() - f.toEpochDay() + 1 > maxDays) {
            f = to.minusDays(maxDays - 1L)
            notes += "aralık en çok $maxDays gün olabilir; $f – $to gösteriliyor"
        }
        return Range.Ok(f, to, notes)
    }

    /** Tek tarih (date): bos = bugun; gelecek bugune kirpilir. */
    fun resolveDay(arg: String?, today: LocalDate): Pair<LocalDate, List<String>>? {
        if (arg.isNullOrBlank()) return today to emptyList()
        val d = parseDate(arg) ?: return null
        return if (d.isAfter(today)) today to listOf("tarih bugüne kırpıldı (gelecek tarih sorgulanamaz)") else d to emptyList()
    }

    /** Bugun dahil son [weeks] haftanin Pazartesileri, eskiden yeniye. */
    fun weekStarts(today: LocalDate, weeks: Int): List<LocalDate> {
        val cur = com.emir.gym.data.WeeklyStats.weekStart(today)
        return (weeks - 1 downTo 0).map { cur.minusWeeks(it.toLong()) }
    }

    // ---- Hareket adi eslemesi ----

    private val FOLD = mapOf('ö' to 'o', 'ü' to 'u', 'ş' to 's', 'ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'â' to 'a')

    /** Karsilastirma anahtari: katalog anahtari + Turkce harf katlama + noktalama/bosluk sadelestirme. */
    fun norm(name: String): String {
        val k = ExerciseCatalog.key(name)
        val sb = StringBuilder()
        for (ch in k) {
            val c = FOLD[ch] ?: ch
            sb.append(if (c.isLetterOrDigit()) c else ' ')
        }
        return sb.toString().trim().replace(Regex("\\s+"), " ")
    }

    /** Takma ad (norm) -> kanonik katalog adi. */
    private val ALIASES: Map<String, String> = mapOf(
        "gogus presi" to "Chest press machine", "gogus press" to "Chest press machine",
        "omuz presi" to "Shoulder press machine", "bacak presi" to "Leg press",
        "bench" to "Bench press", "bench pres" to "Bench press", "benc press" to "Bench press",
        "barfiks" to "Pull-up", "pullup" to "Pull-up", "sinav" to "Push-up", "mekik" to "Crunch",
        "olu kaldiris" to "Deadlift", "lat pull down" to "Lat pulldown", "lat cekis" to "Lat pulldown",
        "kurek" to "Barbell row", "biceps curl" to "Dumbbell curl", "dips" to "Parallel bar dips",
        "incline press" to "Incline bench press", "rdl" to "Romanian deadlift", "ohp" to "Overhead press",
        "kalca itme" to "Hip thrust", "yan omuz" to "Lateral raise", "arka omuz" to "Rear delt fly",
        "kosu bandi" to "Treadmill", "bisiklet" to "Cycling", "triceps" to "Triceps pushdown",
        "pushdown" to "Triceps pushdown", "leg pres" to "Leg press",
    )

    data class Found(val norm: String, val name: String)

    sealed interface Match {
        data class Ok(val found: Found) : Match
        data class NotFound(val suggestions: List<String>) : Match
    }

    /** Katalog + ozel hareketler + kayitlardaki adlar (norm'a gore tekil). */
    fun knownNames(entries: List<WorkoutEntry>, custom: List<CustomExercise>): List<Found> {
        val out = LinkedHashMap<String, Found>()
        fun add(n: String) { val d = ExerciseCatalog.displayName(n); out.putIfAbsent(norm(d), Found(norm(d), d)) }
        ExerciseCatalog.all.forEach { add(it.name) }
        custom.forEach { add(it.name) }
        entries.forEach { add(it.exercise) }
        return out.values.toList()
    }

    fun matchExercise(query: String, entries: List<WorkoutEntry>, custom: List<CustomExercise>): Match {
        val known = knownNames(entries, custom)
        var q = norm(query)
        if (q.isEmpty()) return Match.NotFound(emptyList())
        ALIASES[q]?.let { q = norm(it) }
        known.firstOrNull { it.norm == q }?.let { return Match.Ok(it) }
        if (q.length >= 3) {
            val part = known.filter { it.norm.contains(q) }
            if (part.size == 1) return Match.Ok(part[0])
            if (part.size > 1) return Match.NotFound(part.sortedBy { it.norm.length }.take(3).map { it.name })
        }
        val near = known.sortedWith(compareBy({ distance(it.norm, q) }, { it.name })).take(3).map { it.name }
        return Match.NotFound(near)
    }

    fun notFoundText(query: String, m: Match.NotFound): String =
        "Bu adla kayıt bulunamadı: \"${query.take(60)}\"" + if (m.suggestions.isEmpty()) "." else "; benzer adlar: ${m.suggestions.joinToString(", ")}"

    fun matches(e: WorkoutEntry, f: Found) = norm(e.exercise) == f.norm

    private fun distance(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return prev[b.length]
    }

    fun withNotes(body: String, notes: List<String>): String =
        if (notes.isEmpty()) body else body + "\nNot: " + notes.joinToString("; ") + "."
}

data class ReadResult(val text: String, val isError: Boolean = false)

/** Okuma araclari girisi: arguman ayristirma + yonlendirme. Veriye YAZMAZ. */
object ReadTools {
    const val GET_WORKOUT_HISTORY = "get_workout_history"
    const val GET_EXERCISE_PROGRESS = "get_exercise_progress"
    const val GET_RECORDS = "get_records"
    const val GET_NUTRITION_RANGE = "get_nutrition_range"
    const val GET_BODY_TREND = "get_body_trend"
    const val GET_WEEKLY_REPORT = "get_weekly_report"
    const val GET_MUSCLE_DISTRIBUTION = "get_muscle_distribution"
    const val SUGGEST_WEIGHT = "suggest_weight"
    const val GET_REMAINING_TARGETS = "get_remaining_targets"
    const val FIND_RECORDS = "find_records"
    const val GET_CALORIE_NEEDS = "get_calorie_needs"

    val NAMES = setOf(
        GET_WORKOUT_HISTORY, GET_EXERCISE_PROGRESS, GET_RECORDS, GET_NUTRITION_RANGE, GET_BODY_TREND,
        GET_WEEKLY_REPORT, GET_MUSCLE_DISTRIBUTION, SUGGEST_WEIGHT, GET_REMAINING_TARGETS, FIND_RECORDS,
        GET_CALORIE_NEEDS,
    )

    const val HISTORY_DEFAULT_DAYS = 14
    const val HISTORY_MAX_DAYS = 120
    const val HISTORY_MAX_LINES = 60
    const val PROGRESS_DEFAULT_WEEKS = 8
    const val PROGRESS_MAX_WEEKS = 26
    const val NUTRITION_DEFAULT_DAYS = 7
    const val NUTRITION_MAX_DAYS = 31
    const val BODY_DEFAULT_DAYS = 90
    const val BODY_MAX_DAYS = 365
    const val MUSCLE_DEFAULT_WEEKS = 4
    const val MUSCLE_MAX_WEEKS = 12

    private fun intArg(n: JsonNode?): Result<Int?> {
        if (n == null || n.isNull) return Result.success(null)
        val d = when {
            n.isNumber -> n.asDouble()
            n.isTextual -> n.asText().trim().toDoubleOrNull()
            else -> null
        }
        if (d == null || !d.isFinite() || d != Math.floor(d) || Math.abs(d) > 1e6) return Result.failure(IllegalArgumentException())
        return Result.success(d.toInt())
    }

    private fun text(a: JsonNode, f: String): String? = Js.text(a, f)?.let { TextClean.clean(it) }?.takeIf { it.isNotEmpty() }

    private fun err(msg: String) = ReadResult("Hata: $msg.", true)

    /** [name] okuma araci degilse null. Cikti en cok [ReadToolsCore.MAX_CHARS] karakter. */
    fun run(name: String, a: JsonNode, today: LocalDate, data: AssistantData): ReadResult? {
        if (name !in NAMES) return null
        val r = try { dispatch(name, a, today, data) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            ReadResult("Hata: okuma sırasında beklenmeyen bir sorun oluştu.", true)
        }
        return r.copy(text = ReadToolsCore.clip(r.text))
    }

    private fun weeksArg(a: JsonNode, def: Int, max: Int): Pair<Int, List<String>>? {
        val v = intArg(a.get("weeks")).getOrElse { return null } ?: return def to emptyList()
        return when {
            v < 1 -> 1 to listOf("weeks en az 1 olmalı; 1 kullanıldı")
            v > max -> max to listOf("weeks en çok $max olabilir; $max kullanıldı")
            else -> v to emptyList()
        }
    }

    private fun exerciseArg(a: JsonNode, required: Boolean): Pair<String?, ReadResult?> {
        val n = a.get("exercise")
        if (n != null && !n.isNull && !n.isTextual) return null to err("exercise metin olmalı")
        val s = text(a, "exercise")
        if (s == null && required) return null to err("exercise gerekli (hareket adı, ör. Bench press)")
        if (s != null && s.length > ExerciseCatalog.MAX_NAME_LENGTH) return null to err("hareket adı en fazla ${ExerciseCatalog.MAX_NAME_LENGTH} karakter olabilir")
        return s to null
    }

    private fun dispatch(name: String, a: JsonNode, today: LocalDate, d: AssistantData): ReadResult {
        fun range(def: Int, max: Int): ReadToolsCore.Range {
            for (f in listOf("from", "to")) a.get(f)?.let { if (!it.isNull && !it.isTextual) return ReadToolsCore.Range.Bad("Hata: $f tarihi YYYY-MM-DD biçiminde olmalı.") }
            return ReadToolsCore.resolveRange(Js.text(a, "from"), Js.text(a, "to"), today, def, max)
        }
        fun badRange(r: ReadToolsCore.Range.Bad) = ReadResult(r.message, true)
        return when (name) {
            GET_WORKOUT_HISTORY -> {
                val r = when (val x = range(HISTORY_DEFAULT_DAYS, HISTORY_MAX_DAYS)) { is ReadToolsCore.Range.Bad -> return badRange(x); is ReadToolsCore.Range.Ok -> x }
                val (ex, e) = exerciseArg(a, false); if (e != null) return e
                val limit = intArg(a.get("limit")).getOrElse { return err("limit tam sayı olmalı") }
                val lim = (limit ?: HISTORY_MAX_LINES).coerceIn(1, HISTORY_MAX_LINES)
                ReadResult(ReadToolsTraining.history(d, r, ex, lim))
            }
            GET_EXERCISE_PROGRESS -> {
                val (ex, e) = exerciseArg(a, true); if (e != null) return e
                val (w, notes) = weeksArg(a, PROGRESS_DEFAULT_WEEKS, PROGRESS_MAX_WEEKS) ?: return err("weeks tam sayı olmalı")
                ReadResult(ReadToolsTraining.progress(d, ex!!, w, today, notes))
            }
            GET_RECORDS -> {
                val (ex, e) = exerciseArg(a, false); if (e != null) return e
                ReadResult(ReadToolsTraining.records(d, ex))
            }
            GET_NUTRITION_RANGE -> {
                val r = when (val x = range(NUTRITION_DEFAULT_DAYS, NUTRITION_MAX_DAYS)) { is ReadToolsCore.Range.Bad -> return badRange(x); is ReadToolsCore.Range.Ok -> x }
                ReadResult(ReadToolsBody.nutrition(d, r))
            }
            GET_BODY_TREND -> {
                val r = when (val x = range(BODY_DEFAULT_DAYS, BODY_MAX_DAYS)) { is ReadToolsCore.Range.Bad -> return badRange(x); is ReadToolsCore.Range.Ok -> x }
                ReadResult(ReadToolsBody.bodyTrend(d, r))
            }
            GET_WEEKLY_REPORT -> {
                val ws = Js.text(a, "week_start")
                val (day, notes) = ReadToolsCore.resolveDay(ws, today) ?: return err("week_start YYYY-MM-DD biçiminde olmalı")
                ReadResult(ReadToolsBody.weekly(d, day, today, notes))
            }
            GET_MUSCLE_DISTRIBUTION -> {
                val (w, notes) = weeksArg(a, MUSCLE_DEFAULT_WEEKS, MUSCLE_MAX_WEEKS) ?: return err("weeks tam sayı olmalı")
                ReadResult(ReadToolsTraining.muscles(d, w, today, notes))
            }
            SUGGEST_WEIGHT -> {
                val (ex, e) = exerciseArg(a, true); if (e != null) return e
                ReadResult(ReadToolsTraining.suggest(d, ex!!))
            }
            GET_REMAINING_TARGETS -> {
                val (day, notes) = ReadToolsCore.resolveDay(Js.text(a, "date"), today) ?: return err("date YYYY-MM-DD biçiminde olmalı")
                ReadResult(ReadToolsBody.remaining(d, day, notes))
            }
            FIND_RECORDS -> FindRecords.run(a, today, d)
            GET_CALORIE_NEEDS -> ReadResult(ReadToolsBody.calorieNeeds(d))
            else -> err("bilinmeyen araç")
        }
    }
}
