package com.emir.gym.assistant

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import com.emir.gym.data.BodyLogic
import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.Meal
import com.emir.gym.data.MealType
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.ui.MealForm
import com.emir.gym.ui.NutritionUi
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Faz 20: asistanin duzeltebilecegi / silebilecegi kayit turleri. */
enum class RecordKind(val key: String, val label: String) {
    WORKOUT("workout", "Antrenman seti"),
    MEAL("meal", "Öğün"),
    WATER("water", "Su"),
    ACTIVITY("activity", "Aktivite"),
    WEIGHT("weight", "Kilo"),
    MEASUREMENT("measurement", "Ölçü");

    companion object {
        val KEYS: List<String> get() = entries.map { it.key }
        fun of(raw: String?): RecordKind? {
            val k = raw?.trim()?.lowercase(java.util.Locale.ROOT) ?: return null
            return entries.firstOrNull { it.key == k }
        }
    }
}

object RecordLimits {
    /** Bir kullanici mesajinda uretilebilecek en cok duzeltme/silme karti. */
    const val MAX_CARDS_PER_TURN = 5
    const val FIND_DEFAULT = 10
    const val FIND_MAX = 20
    /** find_records varsayilan penceresi: tum gecmis (uygulamanin kabul ettigi en eski tarih). */
    const val FIND_DAYS = 365 * 5
}

data class FieldDef(val name: String, val label: String, val unit: String = "")

/** Her turun alanlari (tarih haric, goruntu sirasi) ve duzeltilebilir olanlar. */
object RecordFields {
    const val DATE = "date"

    fun fields(kind: RecordKind): List<FieldDef> = when (kind) {
        RecordKind.WORKOUT -> listOf(
            FieldDef("exercise", "Hareket"), FieldDef("sets", "Set"), FieldDef("reps", "Tekrar"),
            FieldDef("weight_kg", "Ağırlık", "kg"), FieldDef("note", "Not"),
        )
        RecordKind.MEAL -> listOf(
            FieldDef("meal_type", "Öğün"), FieldDef("description", "Açıklama"), FieldDef("protein_g", "Protein", "g"),
            FieldDef("calories_kcal", "Kalori", "kcal"), FieldDef("carbs_g", "Karbonhidrat", "g"), FieldDef("fat_g", "Yağ", "g"),
        )
        RecordKind.WATER -> listOf(FieldDef("ml", "Su", "ml"))
        RecordKind.ACTIVITY -> listOf(
            FieldDef("type", "Tür"), FieldDef("minutes", "Süre", "dk"), FieldDef("distance_m", "Mesafe", "m"), FieldDef("note", "Not"),
        )
        RecordKind.WEIGHT -> listOf(FieldDef("kg", "Kilo", "kg"))
        RecordKind.MEASUREMENT -> listOf(
            FieldDef("waist_cm", "Bel", "cm"), FieldDef("neck_cm", "Boyun", "cm"), FieldDef("hip_cm", "Kalça", "cm"),
        )
    }

    /** Duzeltilebilir alan adlari. Etkinlik turu degismez; antrenman 'sets' yalniz tek setlik kayitta. */
    fun editable(kind: RecordKind): List<String> =
        fields(kind).map { it.name }.filter { !(kind == RecordKind.ACTIVITY && it == "type") } + DATE

    fun def(kind: RecordKind, name: String): FieldDef? =
        if (name == DATE) FieldDef(DATE, "Tarih") else fields(kind).firstOrNull { it.name == name }
}

/**
 * Bir kaydin anlik goruntusu: alanlar kanonik METIN (tarih dahil, ISO). [signature] onay aninda kaydin
 * degisip degismedigini anlamak icindir. Hafta/olcu kayitlarinda [id] = tarihin gun numarasi (kaydin ozgun kimligi).
 */
data class RecSnap(val kind: RecordKind, val id: Long, val fields: Map<String, String>) {
    val epochDay: Long get() = LocalDate.parse(fields.getValue(RecordFields.DATE)).toEpochDay()

    val signature: String
        get() {
            val body = kind.key + "|" + id + "|" + fields.toSortedMap().entries.joinToString("\u001f") { it.key + "=" + it.value }
            val h = MessageDigest.getInstance("SHA-256").digest(body.toByteArray(Charsets.UTF_8))
            return h.take(8).joinToString("") { "%02x".format(it) }
        }
}

/** Kayit nesnelerinden anlik goruntu. */
object RecSnaps {
    private fun n(v: Double) = ReadToolsCore.num(v)
    private fun iso(epochDay: Long) = LocalDate.ofEpochDay(epochDay).toString()

    fun mealKey(t: MealType) = t.name.lowercase(java.util.Locale.ROOT)

    fun of(e: WorkoutEntry) = RecSnap(
        RecordKind.WORKOUT, e.id,
        linkedMapOf(
            "date" to iso(e.epochDay), "exercise" to e.exercise, "sets" to e.sets.toString(), "reps" to e.reps.toString(),
            "weight_kg" to n(e.weightKg), "note" to e.note,
        ),
    )

    fun of(m: Meal) = RecSnap(
        RecordKind.MEAL, m.id,
        linkedMapOf(
            "date" to iso(m.epochDay), "meal_type" to mealKey(m.mealType), "description" to m.description, "protein_g" to n(m.proteinG),
            "calories_kcal" to m.calories.toString(), "carbs_g" to (m.carbsG?.let(::n) ?: ""), "fat_g" to (m.fatG?.let(::n) ?: ""),
        ),
    )

    fun of(w: WaterLog) = RecSnap(RecordKind.WATER, w.id, linkedMapOf("date" to iso(w.epochDay), "ml" to w.ml.toString()))

    fun of(a: ActivityLog) = RecSnap(
        RecordKind.ACTIVITY, a.id,
        linkedMapOf(
            "date" to iso(a.epochDay), "type" to a.type.name, "minutes" to a.minutes.toString(),
            "distance_m" to (a.distanceM?.toString() ?: ""), "note" to a.note,
        ),
    )

    fun of(w: BodyWeight) = RecSnap(RecordKind.WEIGHT, w.epochDay, linkedMapOf("date" to iso(w.epochDay), "kg" to n(w.kg)))

    fun of(m: BodyMeasurement) = RecSnap(
        RecordKind.MEASUREMENT, m.epochDay,
        linkedMapOf(
            "date" to iso(m.epochDay), "waist_cm" to (m.waistCm?.let(::n) ?: ""), "neck_cm" to (m.neckCm?.let(::n) ?: ""),
            "hip_cm" to (m.hipCm?.let(::n) ?: ""),
        ),
    )

    /** Uygulama verisindeki tum kayitlar, EN YENI ONCE (tarih, sonra id). */
    fun all(kind: RecordKind, d: AssistantData): List<RecSnap> = when (kind) {
        RecordKind.WORKOUT -> d.entries.map(::of)
        RecordKind.MEAL -> d.meals.map(::of)
        RecordKind.WATER -> d.water.map(::of)
        RecordKind.ACTIVITY -> d.activities.map(::of)
        RecordKind.WEIGHT -> d.weights.map(::of)
        RecordKind.MEASUREMENT -> d.measurements.map(::of)
    }.sortedWith(compareByDescending<RecSnap> { it.epochDay }.thenByDescending { it.id })

    fun find(kind: RecordKind, id: Long, d: AssistantData): RecSnap? = all(kind, d).firstOrNull { it.id == id }
}

/** Alan degeri dogrulamasi ve duzeltme kurallari (saf). Hem oneri aninda hem onay aninda calisir. */
object RecordRules {
    sealed interface Canon {
        data class Ok(val v: String) : Canon
        data class Bad(val msg: String) : Canon
    }

    sealed interface Check {
        /** [changes]: yalniz gercekten degisen alanlar (kanonik); [merged]: yeni goruntu. */
        data class Ok(val changes: Map<String, String>, val merged: RecSnap) : Check
        data class Bad(val msg: String) : Check
    }

    private fun num(raw: String): Double? = raw.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
    private fun whole(raw: String): Int? = num(raw)?.takeIf { it == Math.floor(it) && Math.abs(it) < 1e9 }?.toInt()
    private fun r1(v: Double) = Math.round(v * 10) / 10.0
    private fun r2(v: Double) = Math.round(v * 100) / 100.0
    private fun ok(v: String) = Canon.Ok(v)
    private fun bad(m: String) = Canon.Bad(m)

    private fun ranged(raw: String, label: String, lo: Double, hi: Double, unit: String, round: (Double) -> Double): Canon {
        val v = num(raw) ?: return bad("$label sayı olmalı")
        if (v < lo || v > hi) return bad("$label ${ReadToolsCore.num(lo)} ile ${ReadToolsCore.num(hi)} $unit arasında olmalı".replace("  ", " ").trim())
        return ok(ReadToolsCore.num(round(v)))
    }

    private fun wholeIn(raw: String, label: String, lo: Int, hi: Int, unit: String): Canon {
        val v = whole(raw) ?: return bad("$label tam sayı olmalı")
        if (v < lo || v > hi) return bad("$label $lo ile $hi $unit arasında olmalı".replace("  ", " ").trim())
        return ok(v.toString())
    }

    private fun note(raw: String): Canon {
        val c = TextClean.clean(raw)
        return if (c.length > ToolDefs.MAX_NOTE) bad("not en fazla ${ToolDefs.MAX_NOTE} karakter olabilir") else ok(c)
    }

    /** Tek alanin kanonik degeri (sinirlar mevcut yazma araclariyla AYNI). */
    fun canon(kind: RecordKind, field: String, raw: String, today: LocalDate): Canon {
        if (field == RecordFields.DATE) {
            val d = try { LocalDate.parse(raw.trim()) } catch (e: DateTimeParseException) { return bad("tarih YYYY-MM-DD biçiminde olmalı") }
            if (d.isAfter(today)) return bad("gelecek tarihe kayıt yazılamaz")
            if (d.isBefore(today.minusYears(5))) return bad("tarih çok eski")
            return ok(d.toString())
        }
        return when (kind) {
            RecordKind.WORKOUT -> when (field) {
                "exercise" -> {
                    val c = TextClean.clean(raw)
                    when {
                        c.isEmpty() -> bad("hareket adı boş olamaz")
                        c.length > ExerciseCatalog.MAX_NAME_LENGTH -> bad("hareket adı en fazla ${ExerciseCatalog.MAX_NAME_LENGTH} karakter olabilir")
                        else -> ok(ExerciseCatalog.displayName(c))
                    }
                }
                "sets" -> wholeIn(raw, "set sayısı", 1, ToolDefs.MAX_SETS, "")
                "reps" -> wholeIn(raw, "tekrar", 1, ToolDefs.MAX_REPS, "")
                "weight_kg" -> ranged(raw, "ağırlık", 0.0, ToolDefs.MAX_KG.toDouble(), "kg", ::r2)
                "note" -> note(raw)
                else -> bad("bilinmeyen alan")
            }
            RecordKind.MEAL -> when (field) {
                "meal_type" -> {
                    val k = raw.trim().lowercase(java.util.Locale.ROOT)
                    if (MealType.entries.any { RecSnaps.mealKey(it) == k }) ok(k) else bad("meal_type kahvalti, ogle, aksam ya da ara olmalı")
                }
                "description" -> {
                    val c = TextClean.clean(raw)
                    when {
                        c.isEmpty() -> bad("açıklama boş olamaz")
                        c.length > MealForm.MAX_DESC -> bad("açıklama en fazla ${MealForm.MAX_DESC} karakter olabilir")
                        else -> ok(c)
                    }
                }
                "protein_g" -> ranged(raw, "protein", 0.0, MealForm.MAX_PROTEIN, "g", ::r1)
                "calories_kcal" -> wholeIn(raw, "kalori", 0, MealForm.MAX_KCAL, "")
                "carbs_g" -> ranged(raw, "karbonhidrat", 0.0, MealForm.MAX_CARBS, "g", ::r1)
                "fat_g" -> ranged(raw, "yağ", 0.0, MealForm.MAX_FAT, "g", ::r1)
                else -> bad("bilinmeyen alan")
            }
            RecordKind.WATER -> if (field == "ml") wholeIn(raw, "su", 1, NutritionUi.MAX_WATER_ML, "ml") else bad("bilinmeyen alan")
            RecordKind.ACTIVITY -> when (field) {
                "minutes" -> wholeIn(raw, "süre", 1, ToolDefs.MAX_MINUTES, "dakika")
                "distance_m" -> wholeIn(raw, "mesafe", 1, ToolDefs.MAX_DISTANCE_M, "m")
                "note" -> note(raw)
                else -> bad("bilinmeyen alan")
            }
            RecordKind.WEIGHT -> if (field == "kg") {
                val v = num(raw) ?: return bad("kg sayı olmalı")
                if (v <= 0.0 || v > ToolDefs.MAX_KG) bad("kg 0 ile ${ToolDefs.MAX_KG} arasında olmalı") else ok(ReadToolsCore.num(r2(v)))
            } else bad("bilinmeyen alan")
            RecordKind.MEASUREMENT -> when (field) {
                "waist_cm" -> ranged(raw, "bel", BodyLogic.WAIST.start, BodyLogic.WAIST.endInclusive, "cm", BodyLogic::round1)
                "neck_cm" -> ranged(raw, "boyun", BodyLogic.NECK.start, BodyLogic.NECK.endInclusive, "cm", BodyLogic::round1)
                "hip_cm" -> ranged(raw, "kalça", BodyLogic.HIP.start, BodyLogic.HIP.endInclusive, "cm", BodyLogic::round1)
                else -> bad("bilinmeyen alan")
            }
        }
    }

    /**
     * Duzeltme kontrolu: izinli alanlar, deger sinirlari, tarih, tur ici kurallar. Mevcut degerle ayni olanlar
     * degisiklik sayilmaz; hic degisiklik kalmazsa hata. [cur] kaydin O ANKI goruntusudur.
     */
    fun check(cur: RecSnap, rawChanges: Map<String, String>, today: LocalDate): Check {
        val kind = cur.kind
        if (rawChanges.isEmpty()) return Check.Bad("changes boş; değişecek en az bir alan ver (izinli alanlar: ${RecordFields.editable(kind).joinToString(", ")})")
        val allowed = RecordFields.editable(kind).toSet()
        val out = LinkedHashMap<String, String>()
        for ((field, raw) in rawChanges) {
            if (field == "sets" && kind == RecordKind.WORKOUT) {
                // Toplu kayitlarin set sayisi degistirilmez (satir eslemesi ve tonaj bozulmasin).
                if ((cur.fields["sets"]?.toIntOrNull() ?: 1) > 1) {
                    return Check.Bad("sets bu kayıtta değiştirilemez: toplu kayıt (${cur.fields["sets"]} set). Set sayısı yalnızca tek setlik kayıtta değişir")
                }
            } else if (field !in allowed) {
                return Check.Bad("'${field.take(40)}' alanı ${kind.key} kaydında değiştirilemez; izinli alanlar: ${allowed.joinToString(", ")}")
            }
            val c = when (val x = canon(kind, field, raw, today)) {
                is Canon.Bad -> return Check.Bad(x.msg)
                is Canon.Ok -> x.v
            }
            if (c != cur.fields[field]) out[field] = c
        }
        if (out.isEmpty()) return Check.Bad("kayıt zaten bu değerlerde, değişiklik yok")
        val merged = RecSnap(kind, cur.id, LinkedHashMap(cur.fields).also { it.putAll(out) })
        cross(cur, merged)?.let { return Check.Bad(it) }
        return Check.Ok(out, merged)
    }

    private fun cross(cur: RecSnap, m: RecSnap): String? {
        when (m.kind) {
            RecordKind.WORKOUT -> {
                val wasZero = (cur.fields["weight_kg"]?.toDoubleOrNull() ?: 0.0) == 0.0
                if (!wasZero && (m.fields["weight_kg"]?.toDoubleOrNull() ?: 0.0) == 0.0) {
                    return "0 kg yalnızca vücut ağırlığı hareketinde olur; kullanıcıya ağırlığı sor"
                }
            }
            RecordKind.ACTIVITY ->
                if (m.fields["distance_m"].orEmpty().isNotEmpty() && m.fields["type"] != ActivityType.YUZME.name) {
                    return "mesafe yalnızca yüzme için girilebilir"
                }
            else -> {}
        }
        return null
    }

    /** Tarih degisimi baska bir kaydin ustune yazabilir mi (kilo/olcu: gunde tek kayit)? */
    fun dateCollides(kind: RecordKind): Boolean = kind == RecordKind.WEIGHT || kind == RecordKind.MEASUREMENT
}

/** Kart, arac sonucu ve find_records metinleri (saf, Turkce). */
object RecordText {
    private fun show(v: String) = v.ifEmpty { "—" }

    fun dateText(iso: String): String = try { WriteText.dayMonth(LocalDate.parse(iso).toEpochDay()) } catch (e: Exception) { iso }

    private fun unitOf(kind: RecordKind, field: String) = RecordFields.def(kind, field)?.unit.orEmpty()

    /** Bir alan degerinin gosterimi ('600 kcal', 'Öğle', '3 Aralık'). */
    fun value(kind: RecordKind, field: String, v: String): String = when {
        field == RecordFields.DATE -> dateText(v)
        v.isEmpty() -> "—"
        kind == RecordKind.MEAL && field == "meal_type" -> MealType.entries.firstOrNull { RecSnaps.mealKey(it) == v }?.label ?: v
        kind == RecordKind.ACTIVITY && field == "type" -> runCatching { ToolValidator.activityLabel(ActivityType.valueOf(v)) }.getOrDefault(v)
        else -> unitOf(kind, field).let { if (it.isEmpty()) v else "$v $it" }
    }

    /** 'id 123 · 2026-12-01 · Chest press machine 1×8 @ 35 kg' (find_records satiri). */
    fun line(s: RecSnap): String = "id ${s.id} · ${s.fields["date"]} · ${content(s)}"

    /** Tarihsiz, kisa icerik ozeti. */
    fun content(s: RecSnap): String {
        val f = s.fields
        fun g(n: String) = f[n].orEmpty()
        return when (s.kind) {
            RecordKind.WORKOUT -> {
                val kg = g("weight_kg").toDoubleOrNull() ?: 0.0
                "${g("exercise")} ${g("sets")}×${g("reps")}" + (if (kg > 0) " @ ${g("weight_kg")} kg" else " (vücut ağırlığı)") +
                    (if (g("note").isNotEmpty()) " · ${g("note")}" else "")
            }
            RecordKind.MEAL -> value(s.kind, "meal_type", g("meal_type")) + ": ${g("description")} · ${g("protein_g")} g protein · ${g("calories_kcal")} kcal" +
                (if (g("carbs_g").isNotEmpty()) " · ${g("carbs_g")} g karbonhidrat" else "") +
                (if (g("fat_g").isNotEmpty()) " · ${g("fat_g")} g yağ" else "")
            RecordKind.WATER -> "Su ${g("ml")} ml"
            RecordKind.ACTIVITY -> value(s.kind, "type", g("type")) + " ${g("minutes")} dk" +
                (if (g("distance_m").isNotEmpty()) " · ${g("distance_m")} m" else "") + (if (g("note").isNotEmpty()) " · ${g("note")}" else "")
            RecordKind.WEIGHT -> "Kilo ${g("kg")} kg"
            RecordKind.MEASUREMENT -> "Ölçü: bel ${show(g("waist_cm"))} cm · boyun ${show(g("neck_cm"))} cm" +
                (if (g("hip_cm").isNotEmpty()) " · kalça ${g("hip_cm")} cm" else "")
        }
    }

    /** Silinecek kaydin tam icerigi: alan alan ('Kalori: 600 kcal'). */
    fun fullLines(s: RecSnap): List<String> =
        listOf("Tarih: " + dateText(s.fields.getValue("date"))) +
            RecordFields.fields(s.kind).filter { s.fields[it.name].orEmpty().isNotEmpty() || it.name != "note" }.map {
                "${it.label}: " + value(s.kind, it.name, s.fields[it.name].orEmpty())
            }

    /** Eski -> yeni satirlari ('Kalori: 600 → 450 kcal'); tarih sonda. */
    fun editLines(kind: RecordKind, before: Map<String, String>, changes: Map<String, String>): List<String> {
        val order = RecordFields.fields(kind).map { it.name } + RecordFields.DATE
        return order.filter { it in changes }.map { f ->
            val label = RecordFields.def(kind, f)?.label ?: f
            val unit = unitOf(kind, f)
            val old = before[f].orEmpty()
            val new = changes.getValue(f)
            if (f == RecordFields.DATE || unit.isEmpty() || kind == RecordKind.MEAL && f == "meal_type") {
                "$label: ${value(kind, f, old)} → ${value(kind, f, new)}"
            } else {
                "$label: ${show(old)} → $new $unit"
            }
        }
    }

    fun edit(p: EditRecord): String =
        "Düzeltme — ${p.kind.label} (${dateText(p.before.getValue("date"))}, id ${p.recordId}): " + editLines(p.kind, p.before, p.changes).joinToString("; ")

    fun delete(p: DeleteRecord): String =
        "Silme — ${p.kind.label} (id ${p.recordId}): ${content(p.snap)} · ${dateText(p.before.getValue("date"))}"

    const val IRREVERSIBLE = "Geri alınamaz."
    const val STALE = "Kayıt arada değişti ya da silinmiş; işlem yapılmadı."
}
