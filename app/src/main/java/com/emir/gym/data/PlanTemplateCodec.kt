package com.emir.gym.data

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper

data class TemplateExercise(
    val name: String,
    val muscleGroup: String,
    val sets: Int,
    val reps: Int,
    val restSec: Int,
    val note: String = "",
    val posture: Boolean = false,
)

data class TemplateDay(
    val weekday: Int,
    val type: PlanDayType,
    val title: String,
    val note: String,
    val exercises: List<TemplateExercise>,
)

/** lenient = true: otomatik "Onceki plan" yedegi; metin sinirlari gevsek (tam metin), sayi araliklari ayni. */
data class TemplateData(val days: List<TemplateDay>, val lenient: Boolean = false) {
    val weightDays: Int get() = days.count { it.type == PlanDayType.AGIRLIK }
    val swimDays: Int get() = days.count { it.type == PlanDayType.YUZME }
    val exerciseCount: Int get() = days.sumOf { it.exercises.size }
}

sealed interface DecodeResult {
    data class Ok(val data: TemplateData) : DecodeResult
    data class Err(val message: String) : DecodeResult
}

/**
 * Sablon JSON'u (surumlu): {v:1, days:[{weekday, type, title, note, exercises:[{name, muscleGroup, sets, reps,
 * restSec, note, posture}]}]}. Saf; Android'e bagli degil (Jackson, Anthropic SDK ile gelir).
 */
object PlanTemplateCodec {
    const val VERSION = 1
    const val MAX_TEXT = 60
    const val MAX_NOTE = 200
    const val MAX_SETS = 20
    const val MAX_REPS = 100
    const val MIN_REST = 10
    const val MAX_REST = 3600
    /** Yedek sablonlar icin yalniz guvenlik siniri. */
    const val MAX_LENIENT_TEXT = 5000

    private val mapper = ObjectMapper()

    fun encode(data: TemplateData): String {
        val root = mapper.createObjectNode()
        root.put("v", VERSION)
        if (data.lenient) root.put("backup", true)
        val days = root.putArray("days")
        data.days.forEach { d ->
            val o = days.addObject()
            o.put("weekday", d.weekday).put("type", d.type.name).put("title", d.title).put("note", d.note)
            val exs = o.putArray("exercises")
            d.exercises.forEach { e ->
                exs.addObject()
                    .put("name", e.name).put("muscleGroup", e.muscleGroup).put("sets", e.sets)
                    .put("reps", e.reps).put("restSec", e.restSec).put("note", e.note).put("posture", e.posture)
            }
        }
        return mapper.writeValueAsString(root)
    }

    fun decode(json: String): DecodeResult {
        val root = try { mapper.readTree(json) } catch (e: Exception) { null }
        if (root == null || !root.isObject) return DecodeResult.Err("Sablon okunamadi")
        val v = root.get("v")
        if (v == null || !v.isIntegralNumber) return DecodeResult.Err("Surum yok")
        if (v.asInt() != VERSION) return DecodeResult.Err("Bilinmeyen surum: ${v.asInt()}")
        val daysNode = root.get("days")
        if (daysNode == null || !daysNode.isArray) return DecodeResult.Err("Gunler yok")
        val days = ArrayList<TemplateDay>()
        for (dn in daysNode) {
            if (!dn.isObject) return DecodeResult.Err("Gun bicimi hatali")
            val weekday = int(dn, "weekday") ?: return DecodeResult.Err("Hafta gunu hatali")
            val type = text(dn, "type")?.let { t -> PlanDayType.entries.firstOrNull { it.name == t } }
                ?: return DecodeResult.Err("Gun turu hatali")
            val title = text(dn, "title") ?: return DecodeResult.Err("Gun basligi yok")
            val note = optText(dn, "note") ?: return DecodeResult.Err("Gun notu hatali")
            val exNode = dn.get("exercises")
            if (exNode == null || !exNode.isArray) return DecodeResult.Err("Hareket listesi yok")
            val exs = ArrayList<TemplateExercise>()
            for (en in exNode) {
                if (!en.isObject) return DecodeResult.Err("Hareket bicimi hatali")
                val posture = en.get("posture")
                if (posture != null && !posture.isBoolean) return DecodeResult.Err("Durus alani hatali")
                exs += TemplateExercise(
                    name = text(en, "name") ?: return DecodeResult.Err("Hareket adi yok"),
                    muscleGroup = optText(en, "muscleGroup") ?: return DecodeResult.Err("Kas grubu hatali"),
                    sets = int(en, "sets") ?: return DecodeResult.Err("Set sayisi hatali"),
                    reps = int(en, "reps") ?: return DecodeResult.Err("Tekrar hatali"),
                    restSec = int(en, "restSec") ?: return DecodeResult.Err("Dinlenme hatali"),
                    note = optText(en, "note") ?: return DecodeResult.Err("Hareket notu hatali"),
                    posture = posture?.asBoolean() ?: false,
                )
            }
            days += TemplateDay(weekday, type, title, note, exs)
        }
        val flag = root.get("backup")
        if (flag != null && !flag.isBoolean) return DecodeResult.Err("Yedek alani hatali")
        val data = TemplateData(days, lenient = flag?.asBoolean() ?: false)
        validate(data)?.let { return DecodeResult.Err(it) }
        return DecodeResult.Ok(data)
    }

    /** Null = gecerli. 7 gun, her hafta gunu bir kez, sinirlar. Hareket adi katalogda ya da ozel olarak kabul edilir (bos olamaz). */
    fun validate(data: TemplateData): String? {
        val maxText = if (data.lenient) MAX_LENIENT_TEXT else MAX_TEXT
        val maxNote = if (data.lenient) MAX_LENIENT_TEXT else MAX_NOTE
        if (data.days.size != 7) return "Sablon 7 gun icermeli"
        val weekdays = data.days.map { it.weekday }
        if (weekdays.any { it !in 1..7 }) return "Hafta gunu 1..7 olmali"
        if (weekdays.toSet().size != 7) return "Her hafta gunu bir kez olmali"
        for (d in data.days) {
            if (d.title.trim().isEmpty() || d.title.length > maxText) return "Gun basligi 1..$maxText karakter olmali"
            if (d.note.length > maxNote) return "Gun notu en fazla $maxNote karakter olabilir"
            for (e in d.exercises) {
                if (e.name.trim().isEmpty() || e.name.length > maxText) return "Hareket adi 1..$maxText karakter olmali"
                if (e.muscleGroup.isNotEmpty() && MuscleGroup.fromKey(e.muscleGroup) == null) return "Kas grubu gecersiz: ${e.muscleGroup}"
                if (e.sets !in 1..MAX_SETS) return "Set sayisi 1..$MAX_SETS olmali"
                if (e.reps !in 1..MAX_REPS) return "Tekrar 1..$MAX_REPS olmali"
                if (e.restSec !in MIN_REST..MAX_REST) return "Dinlenme $MIN_REST..$MAX_REST sn olmali"
                if (e.note.length > maxNote) return "Hareket notu en fazla $maxNote karakter olabilir"
            }
        }
        return null
    }

    private fun int(n: JsonNode, f: String): Int? = n.get(f)?.takeIf { it.isIntegralNumber && it.canConvertToInt() }?.asInt()
    private fun text(n: JsonNode, f: String): String? = n.get(f)?.takeIf { it.isTextual }?.asText()

    /** Alan yoksa "", metinse kendisi, baska turdeyse null. */
    private fun optText(n: JsonNode, f: String): String? {
        val x = n.get(f) ?: return ""
        return if (x.isTextual) x.asText() else null
    }
}
