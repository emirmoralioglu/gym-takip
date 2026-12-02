package com.emir.gym.assistant

import com.emir.gym.data.BodyLogic
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.ui.MealForm
import com.emir.gym.ui.NutritionUi
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.time.LocalDate

/**
 * Kayit DUZELTME onerisi. [before]: oneri anindaki kaydin tam goruntusu (tarih dahil), [signature]: o goruntunun imzasi,
 * [changes]: yalniz degisen alanlar (kanonik metin). Onayda kayit yeniden okunur; imza uymazsa HICBIR sey yazilmaz.
 */
data class EditRecord(
    override val epochDay: Long, val kind: RecordKind, val recordId: Long,
    val before: Map<String, String>, val changes: Map<String, String>, val signature: String,
) : ActionPayload {
    override val type get() = ToolDefs.PROPOSE_EDIT_RECORD
    val snap: RecSnap get() = RecSnap(kind, recordId, before)
}

/** TEK kaydi silme onerisi (toplu silme yok). Geri alinamaz. */
data class DeleteRecord(
    override val epochDay: Long, val kind: RecordKind, val recordId: Long, val before: Map<String, String>, val signature: String,
) : ActionPayload {
    override val type get() = ToolDefs.PROPOSE_DELETE_RECORD
    val snap: RecSnap get() = RecSnap(kind, recordId, before)
}

/** Kalicilik: pending_actions.payloadJson. */
internal object RecordCodec {
    private fun putMap(o: ObjectNode, name: String, m: Map<String, String>) {
        val n = o.putObject(name)
        m.forEach { (k, v) -> n.put(k, v) }
    }

    private fun readMap(n: JsonNode?): Map<String, String>? {
        if (n == null || !n.isObject) return null
        val out = LinkedHashMap<String, String>()
        n.fields().forEach { (k, v) -> if (!v.isTextual) return null else out[k] = v.asText() }
        return out
    }

    fun encode(p: ActionPayload, o: ObjectNode) {
        when (p) {
            is EditRecord -> { o.put("kind", p.kind.key).put("id", p.recordId).put("sig", p.signature); putMap(o, "before", p.before); putMap(o, "changes", p.changes) }
            is DeleteRecord -> { o.put("kind", p.kind.key).put("id", p.recordId).put("sig", p.signature); putMap(o, "before", p.before) }
            else -> {}
        }
    }

    /** Bozuk, kurcalanmis (imza uymayan) ya da bilinmeyen veri null doner. */
    fun decode(type: String, d: Long, o: JsonNode): ActionPayload? {
        val kind = RecordKind.of(o.get("kind")?.asText()) ?: return null
        val id = o.get("id")?.takeIf { it.isNumber }?.asLong() ?: return null
        val sig = o.get("sig")?.takeIf { it.isTextual }?.asText() ?: return null
        val before = readMap(o.get("before")) ?: return null
        if (before["date"] == null || RecSnap(kind, id, before).signature != sig) return null
        return when (type) {
            ToolDefs.PROPOSE_EDIT_RECORD -> {
                val changes = readMap(o.get("changes"))?.takeIf { it.isNotEmpty() } ?: return null
                EditRecord(d, kind, id, before, changes, sig)
            }
            ToolDefs.PROPOSE_DELETE_RECORD -> DeleteRecord(d, kind, id, before, sig)
            else -> null
        }
    }
}

/** find_records: okuma araci (veriye yazmaz). Her kaydin SABIT id'si ile birlikte listeler. */
object FindRecords {
    private fun err(m: String) = ReadResult("Hata: $m.", true)

    fun run(a: JsonNode, today: LocalDate, d: AssistantData): ReadResult {
        val kind = RecordKind.of(Js.text(a, "kind"))
            ?: return err("kind ${RecordKind.KEYS.joinToString(", ")} olmalı")
        for (f in listOf("from", "to")) a.get(f)?.let { if (!it.isNull && !it.isTextual) return err("$f tarihi YYYY-MM-DD biçiminde olmalı") }
        val range = when (val r = ReadToolsCore.resolveRange(Js.text(a, "from"), Js.text(a, "to"), today, RecordLimits.FIND_DAYS, RecordLimits.FIND_DAYS)) {
            is ReadToolsCore.Range.Bad -> return ReadResult(r.message, true)
            is ReadToolsCore.Range.Ok -> r
        }
        val limitNode = a.get("limit")
        val limit = if (limitNode == null || limitNode.isNull) RecordLimits.FIND_DEFAULT else {
            val v = ToolValidator.int(limitNode) ?: return err("limit tam sayı olmalı")
            v.coerceIn(1, RecordLimits.FIND_MAX)
        }
        val qNode = a.get("query")
        if (qNode != null && !qNode.isNull && !qNode.isTextual) return err("query metin olmalı")
        val query = Js.text(a, "query")?.let { TextClean.clean(it) }?.takeIf { it.isNotEmpty() }

        val from = range.from.toEpochDay()
        val to = range.to.toEpochDay()
        val inRange = RecSnaps.all(kind, d).filter { it.epochDay in from..to }
        val matched = if (query == null) inRange else inRange.filter { matches(it, query, d) }
        val head = "Kayıtlar (${kind.key}, en yeni önce, ${range.from} – ${range.to}" + (query?.let { ", arama: \"${it.take(40)}\"" } ?: "") + "):"
        if (matched.isEmpty()) return ReadResult(ReadToolsCore.withNotes("$head ${ReadToolsCore.EMPTY}", range.notes))
        val shown = matched.take(limit)
        val sb = StringBuilder(head).append(" ${matched.size} kayıt")
        if (matched.size > shown.size) sb.append(", ilk ${shown.size} gösteriliyor")
        sb.append('\n')
        shown.forEach { sb.append(RecordText.line(it)).append('\n') }
        sb.append("Düzeltme/silme için id'yi AYNEN kullan.")
        if (kind == RecordKind.WEIGHT || kind == RecordKind.MEASUREMENT) sb.append(" (Bu türde id = tarihin gün numarası.)")
        return ReadResult(ReadToolsCore.withNotes(sb.toString(), range.notes))
    }

    private fun matches(s: RecSnap, q: String, d: AssistantData): Boolean {
        val nq = ReadToolsCore.norm(q)
        if (nq.isEmpty()) return true
        val hay = when (s.kind) {
            RecordKind.WORKOUT -> listOf(s.fields["exercise"].orEmpty(), s.fields["note"].orEmpty())
            RecordKind.MEAL -> listOf(s.fields["description"].orEmpty(), RecordText.value(s.kind, "meal_type", s.fields["meal_type"].orEmpty()))
            RecordKind.ACTIVITY -> listOf(RecordText.value(s.kind, "type", s.fields["type"].orEmpty()), s.fields["note"].orEmpty())
            else -> return true // su, kilo, olcu: metin alani yok; arama yok sayilir
        }
        if (hay.any { ReadToolsCore.norm(it).contains(nq) }) return true
        if (s.kind == RecordKind.WORKOUT) {
            val m = ReadToolsCore.matchExercise(q, d.entries, d.custom)
            if (m is ReadToolsCore.Match.Ok && ReadToolsCore.norm(s.fields["exercise"].orEmpty()) == m.found.norm) return true
        }
        return false
    }
}

/** propose_edit_record / propose_delete_record arguman dogrulamasi. Kayit O ANKI veriden (DB) okunur. */
internal object RecordToolValidator {
    private fun bad(msg: String) = Validation.Invalid("Hata: $msg.")

    private fun idArg(n: JsonNode?): Long? {
        if (n == null || n.isNull || !(n.isNumber || n.isTextual)) return null
        val v = ToolValidator.num(n) ?: return null
        return v.takeIf { it == Math.floor(it) && it >= 1 && it < 1e12 }?.toLong()
    }

    private fun target(a: JsonNode, d: AssistantData?): Any {
        val kind = RecordKind.of(Js.text(a, "kind")) ?: return bad("kind ${RecordKind.KEYS.joinToString(", ")} olmalı")
        val id = idArg(a.get("id")) ?: return bad("id tek bir pozitif tam sayı olmalı (find_records çıktısındaki id); toplu işlem yok")
        val data = d ?: return bad("kayıtlar okunamadı")
        return RecSnaps.find(kind, id, data)
            ?: return bad("${kind.key} türünde id $id bulunamadı; önce find_records ile kaydı bul, id uydurma")
    }

    fun edit(a: JsonNode, today: LocalDate, d: AssistantData?): Validation {
        val cur = when (val t = target(a, d)) { is Validation.Invalid -> return t; is RecSnap -> t; else -> return bad("kayıt bulunamadı") }
        val ch = a.get("changes")
        if (ch == null || ch.isNull || !ch.isObject) return bad("changes nesnesi gerekli (ör. {\"calories_kcal\":450}); izinli alanlar: ${RecordFields.editable(cur.kind).joinToString(", ")}")
        val raw = LinkedHashMap<String, String>()
        ch.fields().forEach { (k, v) ->
            if (v == null || v.isNull) return@forEach
            if (!(v.isNumber || v.isTextual)) return bad("'${k.take(40)}' değeri sayı ya da metin olmalı")
            raw[k] = v.asText()
        }
        return when (val c = RecordRules.check(cur, raw, today)) {
            is RecordRules.Check.Bad -> bad(c.msg)
            is RecordRules.Check.Ok -> {
                // Kilo / olcu: gunde tek kayit; baska bir kaydin ustune yazilmasin.
                val newDate = c.changes["date"]
                if (newDate != null && RecordRules.dateCollides(cur.kind) && d != null &&
                    RecSnaps.find(cur.kind, LocalDate.parse(newDate).toEpochDay(), d) != null
                ) return bad("$newDate günü için zaten bir ${cur.kind.label.lowercase()} kaydı var (günde tek kayıt); üzerine yazılmaz")
                Validation.Ok(EditRecord(cur.epochDay, cur.kind, cur.id, cur.fields, c.changes, cur.signature))
            }
        }
    }

    fun delete(a: JsonNode, d: AssistantData?): Validation {
        val extra = a.fieldNames().asSequence().filter { it != "kind" && it != "id" }.toList()
        if (extra.isNotEmpty()) return bad("yalnızca kind ve id verilir; tek kayıt silinir, toplu silme yok (kullanıcıyı Geçmiş ekranına yönlendir)")
        val cur = when (val t = target(a, d)) { is Validation.Invalid -> return t; is RecSnap -> t; else -> return bad("kayıt bulunamadı") }
        return Validation.Ok(DeleteRecord(cur.epochDay, cur.kind, cur.id, cur.fields, cur.signature))
    }
}

/** Arac semalari (ToolDefs.all'a eklenir). */
internal object RecordToolSpecs {
    private const val ID = """{"type":"integer","minimum":1,"description":"find_records çıktısındaki kayıt id'si (AYNEN kullan, uydurma)."}"""
    private const val KIND = """"enum":["workout","meal","water","activity","weight","measurement"]"""

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            ReadTools.FIND_RECORDS,
            "Düzeltme/silme öncesi kaydı bulur: türe göre kayıtları SABİT id ile listeler (en yeni önce, en çok ${RecordLimits.FIND_MAX}). Veritabanına yazmaz. Bir kaydı düzeltmeden ya da silmeden ÖNCE bunu çağırıp id'yi al; id uydurma. 'Son girdiğim' için limit=1.",
            """{"type":"object","properties":{
              "kind":{"type":"string",$KIND,"description":"Kayıt türü: workout (antrenman seti), meal (öğün), water (su), activity (yüzme/sauna/buhar), weight (kilo), measurement (bel/boyun/kalça ölçüsü)."},
              "from":{"type":"string","description":"Başlangıç tarihi, YYYY-MM-DD (yerel)."},
              "to":{"type":"string","description":"Bitiş tarihi, YYYY-MM-DD (yerel). Gelecek tarih bugüne kırpılır."},
              "query":{"type":"string","description":"İsteğe bağlı: hareket adı ya da öğün açıklamasında aranacak metin."},
              "limit":{"type":"integer","minimum":1,"maximum":${RecordLimits.FIND_MAX},"description":"En çok kayıt (varsayılan ${RecordLimits.FIND_DEFAULT})."}
            },"required":["kind"]}""",
        ),
        ToolSpec(
            ToolDefs.PROPOSE_EDIT_RECORD,
            "Mevcut TEK kaydı düzeltme ÖNERİSİ oluşturur (kullanıcı onay kartında onaylayınca uygulanır; 'otomatik ekle' açık olsa bile). Önce find_records ile id'yi al. Yalnızca değişecek alanları changes içinde ver. Antrenman set sayısı (sets) yalnızca tek setlik kayıtta değişir; etkinlik türü değişmez.",
            """{"type":"object","properties":{
              "kind":{"type":"string",$KIND,"description":"Kayıt türü."},
              "id":$ID,
              "changes":{"type":"object","description":"Yalnızca değişecek alanlar. workout: exercise, reps, weight_kg, date, note, sets. meal: meal_type, description, protein_g, calories_kcal, carbs_g, fat_g, date. water: ml, date. activity: minutes, distance_m, note, date. weight: kg, date. measurement: waist_cm, neck_cm, hip_cm, date.","properties":{
                "date":{"type":"string","description":"Yeni tarih, YYYY-MM-DD (gelecek olamaz)."},
                "exercise":{"type":"string","description":"Hareket adı (en fazla ${ExerciseCatalog.MAX_NAME_LENGTH} karakter)."},
                "sets":{"type":"integer","minimum":1,"maximum":${ToolDefs.MAX_SETS},"description":"Set sayısı (yalnızca tek setlik kayıtta)."},
                "reps":{"type":"integer","minimum":1,"maximum":${ToolDefs.MAX_REPS},"description":"Tekrar."},
                "weight_kg":{"type":"number","minimum":0,"maximum":${ToolDefs.MAX_KG},"description":"Antrenman ağırlığı (kg)."},
                "note":{"type":"string","description":"Not, en fazla ${ToolDefs.MAX_NOTE} karakter (boş metin notu siler)."},
                "meal_type":{"type":"string","enum":["kahvalti","ogle","aksam","ara"],"description":"Öğün türü."},
                "description":{"type":"string","description":"Öğün açıklaması, en fazla ${MealForm.MAX_DESC} karakter."},
                "protein_g":{"type":"number","minimum":0,"maximum":${MealForm.MAX_PROTEIN.toInt()},"description":"Protein (g)."},
                "calories_kcal":{"type":"integer","minimum":0,"maximum":${MealForm.MAX_KCAL},"description":"Kalori (kcal), tam sayı."},
                "carbs_g":{"type":"number","minimum":0,"maximum":${MealForm.MAX_CARBS.toInt()},"description":"Karbonhidrat (g)."},
                "fat_g":{"type":"number","minimum":0,"maximum":${MealForm.MAX_FAT.toInt()},"description":"Yağ (g)."},
                "ml":{"type":"integer","minimum":1,"maximum":${NutritionUi.MAX_WATER_ML},"description":"Su miktarı (ml)."},
                "minutes":{"type":"integer","minimum":1,"maximum":${ToolDefs.MAX_MINUTES},"description":"Süre (dakika)."},
                "distance_m":{"type":"integer","minimum":1,"maximum":${ToolDefs.MAX_DISTANCE_M},"description":"Mesafe (metre), yalnızca yüzme."},
                "kg":{"type":"number","minimum":1,"maximum":${ToolDefs.MAX_KG},"description":"Vücut kilosu (kg)."},
                "waist_cm":{"type":"number","minimum":${BodyLogic.WAIST.start.toInt()},"maximum":${BodyLogic.WAIST.endInclusive.toInt()},"description":"Bel (cm)."},
                "neck_cm":{"type":"number","minimum":${BodyLogic.NECK.start.toInt()},"maximum":${BodyLogic.NECK.endInclusive.toInt()},"description":"Boyun (cm)."},
                "hip_cm":{"type":"number","minimum":${BodyLogic.HIP.start.toInt()},"maximum":${BodyLogic.HIP.endInclusive.toInt()},"description":"Kalça (cm)."}
              }}
            },"required":["kind","id","changes"]}""",
        ),
        ToolSpec(
            ToolDefs.PROPOSE_DELETE_RECORD,
            "TEK kaydı silme ÖNERİSİ oluşturur (kullanıcı onay kartında onaylayınca silinir, geri alınamaz; 'otomatik ekle' açık olsa bile). Önce find_records ile id'yi al. Toplu silme yoktur: bir çağrı bir kayıt siler.",
            """{"type":"object","properties":{
              "kind":{"type":"string",$KIND,"description":"Kayıt türü."},
              "id":$ID
            },"required":["kind","id"]}""",
        ),
    )
}
