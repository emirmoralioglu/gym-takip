package com.emir.gym.assistant

import com.emir.gym.data.ActivityType
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.MealType
import com.emir.gym.ui.MealForm
import com.emir.gym.ui.NutritionUi
import com.fasterxml.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Asistan araclari: tarafsiz sema tanimlari. */
object ToolDefs {
    const val ADD_MEAL = "add_meal"
    const val ADD_WATER = "add_water"
    const val LOG_BODY_WEIGHT = "log_body_weight"
    const val LOG_ACTIVITY = "log_activity"
    const val LOG_WORKOUT = "log_workout"
    const val LOG_BODY_MEASUREMENT = "log_body_measurement"
    const val UPDATE_PROFILE = "update_profile"
    const val EDIT_PLAN = "edit_plan"
    const val UPDATE_SETTINGS = "update_settings"
    const val GET_DAY_SUMMARY = "get_day_summary"
    const val GET_TODAY_PLAN = "get_today_plan"
    const val PROPOSE_EDIT_RECORD = "propose_edit_record"
    const val PROPOSE_DELETE_RECORD = "propose_delete_record"

    /** KAYIT araclari: yalnizca bunlar 'otomatik ekle' ayarindan etkilenir. */
    val RECORD_TOOLS = setOf(ADD_MEAL, ADD_WATER, LOG_BODY_WEIGHT, LOG_ACTIVITY, LOG_WORKOUT, LOG_BODY_MEASUREMENT)

    /** Profil, plan ve ayar araclari: 'otomatik ekle' acik olsa bile HER ZAMAN onay karti ister. */
    val CONTROL_TOOLS = setOf(UPDATE_PROFILE, EDIT_PLAN, UPDATE_SETTINGS)

    /** Kayit DUZELTME ve SILME onerileri: 'otomatik ekle' acik olsa bile ASLA onaysiz uygulanmaz. */
    val CHANGE_TOOLS = setOf(PROPOSE_EDIT_RECORD, PROPOSE_DELETE_RECORD)

    val WRITE_TOOLS = RECORD_TOOLS + CONTROL_TOOLS + CHANGE_TOOLS

    /** 'Otomatik ekle' bu araci onaysiz uygulayabilir mi (yalniz kayit araclari). */
    fun autoApplies(name: String): Boolean = name in RECORD_TOOLS

    /** Dogrulama icin uygulama verisi (mevcut olcu/profil/plan/ayar) gereken araclar. */
    val NEEDS_CONTEXT = setOf(LOG_BODY_MEASUREMENT) + CONTROL_TOOLS + CHANGE_TOOLS

    /** Okuma araclari (PendingAction uretmez): get_day_summary, get_today_plan ve [ReadTools.NAMES]. */
    val READ_TOOLS: Set<String> get() = setOf(GET_DAY_SUMMARY, GET_TODAY_PLAN) + ReadTools.NAMES

    private const val DATE = """{"type":"string","description":"Tarih, YYYY-MM-DD. Verilmezse bugün. Gelecek tarih kabul edilmez."}"""

    private const val RANGE_FROM = """{"type":"string","description":"Başlangıç tarihi, YYYY-MM-DD (yerel). Verilmezse varsayılan aralık."}"""
    private const val RANGE_TO = """{"type":"string","description":"Bitiş tarihi, YYYY-MM-DD (yerel). Verilmezse bugün; gelecek tarih bugüne kırpılır."}"""

    val all: List<ToolSpec> = (listOf(
        ToolSpec(
            ADD_MEAL,
            "Kullanıcının günlüğüne öğün ekleme ÖNERİSİ oluşturur (kullanıcı onaylayınca kaydedilir). Yalnızca kullanıcı öğünü kaydetmek istediğinde ve değerleri özetleyip sorduktan sonra çağır.",
            """{"type":"object","properties":{
              "date":$DATE,
              "meal_type":{"type":"string","enum":["kahvalti","ogle","aksam","ara"],"description":"Öğün türü."},
              "description":{"type":"string","description":"Kısa açıklama, en fazla ${MealForm.MAX_DESC} karakter."},
              "protein_g":{"type":"number","minimum":0,"maximum":${MealForm.MAX_PROTEIN.toInt()},"description":"Tahmini protein (g)."},
              "calories_kcal":{"type":"integer","minimum":0,"maximum":${MealForm.MAX_KCAL},"description":"Tahmini kalori (kcal), tam sayı."},
              "carbs_g":{"type":"number","minimum":0,"maximum":${MealForm.MAX_CARBS.toInt()},"description":"Tahmini karbonhidrat (g), isteğe bağlı."},
              "fat_g":{"type":"number","minimum":0,"maximum":${MealForm.MAX_FAT.toInt()},"description":"Tahmini yağ (g), isteğe bağlı."}
            },"required":["meal_type","description","protein_g","calories_kcal"]}""",
        ),
        ToolSpec(
            ADD_WATER, "Su kaydı ekleme önerisi oluşturur.",
            """{"type":"object","properties":{"date":$DATE,"ml":{"type":"integer","minimum":1,"maximum":${NutritionUi.MAX_WATER_ML},"description":"Miktar (ml)."}},"required":["ml"]}""",
        ),
        ToolSpec(
            LOG_BODY_WEIGHT, "Vücut kilosu kaydı önerisi oluşturur (günde tek tartı; aynı güne yazmak eskisini değiştirir).",
            """{"type":"object","properties":{"date":$DATE,"kg":{"type":"number","minimum":1,"maximum":$MAX_KG,"description":"Kilo (kg)."}},"required":["kg"]}""",
        ),
        ToolSpec(
            LOG_ACTIVITY, "Yüzme, sauna ya da buhar kaydı ekleme önerisi oluşturur.",
            """{"type":"object","properties":{
              "date":$DATE,
              "type":{"type":"string","enum":["YUZME","SAUNA","BUHAR"],"description":"Aktivite türü."},
              "minutes":{"type":"integer","minimum":1,"maximum":$MAX_MINUTES,"description":"Süre (dakika)."},
              "distance_m":{"type":"integer","minimum":1,"maximum":$MAX_DISTANCE_M,"description":"Mesafe (metre), yalnızca yüzme için, isteğe bağlı."},
              "note":{"type":"string","description":"Kısa not, en fazla $MAX_NOTE karakter."}
            },"required":["type","minutes"]}""",
        ),
        ToolSpec(
            LOG_WORKOUT,
            "Antrenman seti ekleme önerisi oluşturur (kullanıcı onaylayınca her set ayrı satır olarak kaydedilir). Her hareket için ayrı çağır. Planın ve kataloğun İngilizce hareket adlarını tercih et; emin değilsen kullanıcıya sor. Ağırlık söylenmediyse uydurma, sor.",
            """{"type":"object","properties":{
              "date":$DATE,
              "exercise":{"type":"string","description":"Hareket adı; planın ya da kataloğun İngilizce adı (ör. Chest press machine, Shoulder press machine, Bench press). En fazla ${ExerciseCatalog.MAX_NAME_LENGTH} karakter."},
              "sets":{"type":"integer","minimum":1,"maximum":$MAX_SETS,"description":"Set sayısı."},
              "reps":{"type":"integer","minimum":1,"maximum":$MAX_REPS,"description":"Set başına tekrar."},
              "weight_kg":{"type":"number","minimum":0,"maximum":$MAX_KG,"description":"Ağırlık (kg). Kullanıcı söylemediyse çağırma, sor. 0 yalnızca bodyweight=true ile."},
              "bodyweight":{"type":"boolean","description":"Yalnızca vücut ağırlığıyla yapılan hareketse true (o zaman weight_kg 0 verilir)."},
              "note":{"type":"string","description":"Kısa not, en fazla $MAX_NOTE karakter."}
            },"required":["exercise","sets","reps","weight_kg"]}""",
        ),
        ToolSpec(
            GET_DAY_SUMMARY, "Bir günün beslenme, su, kilo ve aktivite özetini okur. Veritabanına yazmaz.",
            """{"type":"object","properties":{"date":$DATE}}""",
        ),
        ToolSpec(
            GET_TODAY_PLAN, "Bugünün antrenman planını ve bu haftanın ilerlemesini okur. Veritabanına yazmaz.",
            """{"type":"object","properties":{}}""",
        ),
        // ---- Okuma/analiz araclari: veriye yazmaz, onay karti uretmez; sonuc dogrudan modele doner. ----
        ToolSpec(
            ReadTools.GET_WORKOUT_HISTORY,
            "Antrenman geçmişini okur: günlere göre hareket, set×tekrar @ kg satırları, toplam set ve tonaj. Veritabanına yazmaz. Geçmiş sorularında önce bunu çağır.",
            """{"type":"object","properties":{
              "from":$RANGE_FROM,"to":$RANGE_TO,
              "exercise":{"type":"string","description":"İsteğe bağlı hareket adı (ör. Bench press); Türkçe takma adlar da kabul edilir."},
              "limit":{"type":"integer","minimum":1,"maximum":${ReadTools.HISTORY_MAX_LINES},"description":"En çok satır sayısı (varsayılan ve üst sınır ${ReadTools.HISTORY_MAX_LINES})."}
            }}""",
        ),
        ToolSpec(
            ReadTools.GET_EXERCISE_PROGRESS,
            "Bir hareketin hafta hafta ilerlemesi: en ağır kg, tahmini 1RM (yalnız 1-12 tekrar), set ve hacim; trend (artıyor/sabit/düşüyor) kodda hesaplanır. Veritabanına yazmaz.",
            """{"type":"object","properties":{
              "exercise":{"type":"string","description":"Hareket adı (ör. Chest press machine)."},
              "weeks":{"type":"integer","minimum":1,"maximum":${ReadTools.PROGRESS_MAX_WEEKS},"description":"Son kaç hafta (varsayılan ${ReadTools.PROGRESS_DEFAULT_WEEKS})."}
            },"required":["exercise"]}""",
        ),
        ToolSpec(
            ReadTools.GET_RECORDS,
            "En ağır kg ve tahmini 1RM rekorlarını tarihleriyle okur. Hareket verilmezse tüm hareketler. Veritabanına yazmaz.",
            """{"type":"object","properties":{"exercise":{"type":"string","description":"İsteğe bağlı hareket adı."}}}""",
        ),
        ToolSpec(
            ReadTools.GET_NUTRITION_RANGE,
            "Bir tarih aralığında günlük protein, kalori ve su ile hedef karşılaştırması ve kaydı olan günlerin ortalamalarını okur. Veritabanına yazmaz.",
            """{"type":"object","properties":{"from":$RANGE_FROM,"to":$RANGE_TO}}""",
        ),
        ToolSpec(
            ReadTools.GET_BODY_TREND,
            "Kilo serisi, bel/boyun/kalça ölçüleri, VKİ ve yağ oranı tahminlerini okur (eksik veri varsa null ve nedeni). Yalnızca kullanıcı vücut/kilo sorarsa çağır. Veritabanına yazmaz.",
            """{"type":"object","properties":{"from":$RANGE_FROM,"to":$RANGE_TO}}""",
        ),
        ToolSpec(
            ReadTools.GET_WEEKLY_REPORT,
            "Bir haftanın (Pzt-Paz) özet raporunu okur: antrenman, tonaj, rekorlar, beslenme, su, kilo ve kural tabanlı öneriler. Veritabanına yazmaz.",
            """{"type":"object","properties":{"week_start":{"type":"string","description":"Haftanın herhangi bir günü, YYYY-MM-DD. Verilmezse bu hafta."}}}""",
        ),
        ToolSpec(
            ReadTools.GET_MUSCLE_DISTRIBUTION,
            "Son N haftada kas grubuna göre set sayıları, haftalık karşılaştırma ve planlanan/yapılan oranı. Veritabanına yazmaz.",
            """{"type":"object","properties":{"weeks":{"type":"integer","minimum":1,"maximum":${ReadTools.MUSCLE_MAX_WEEKS},"description":"Son kaç hafta (varsayılan ${ReadTools.MUSCLE_DEFAULT_WEEKS})."}}}""",
        ),
        ToolSpec(
            ReadTools.SUGGEST_WEIGHT,
            "Bir hareket için sonraki ağırlık ÖNERİSİ: son 3 seansa bakan sabit kuralla (artır/aynı/deload/yetersiz veri) kodda hesaplanır; sen sayı uydurma. Sonucu 'öneri' olarak sun. Veritabanına yazmaz.",
            """{"type":"object","properties":{"exercise":{"type":"string","description":"Hareket adı."}},"required":["exercise"]}""",
        ),
        ToolSpec(
            ReadTools.GET_REMAINING_TARGETS,
            "Bir günün kalan protein aralığı, kalori, su hedefi ve o gün planlanan antrenman (yemek önerisi için sayılar). Veritabanına yazmaz.",
            """{"type":"object","properties":{"date":$DATE}}""",
        ),
        ToolSpec(
            ReadTools.GET_CALORIE_NEEDS,
            "Günlük kalori ihtiyacı tahmini (BMR, bakım, hedef; Mifflin-St Jeor; kullanıcının kayıtlı aktivite ve hedef seçimiyle). Boy/yaş/cinsiyet/kilo eksikse hangisinin eksik olduğunu söyler. Veritabanına yazmaz.",
            """{"type":"object","properties":{}}""",
        ),
    ) + WriteToolSpecs.specs + RecordToolSpecs.specs).map { it.copy(parametersJson = it.parametersJson.replace(Regex("\\s*\\n\\s*"), "")) }

    // Arayuzdeki formlarla ayni sinirlar (ActivitySections ozel sabitleri ve SettingsStore kilo siniri).
    const val MAX_KG = 500
    const val MAX_MINUTES = 1000
    const val MAX_DISTANCE_M = 100_000
    const val MAX_NOTE = 80
    const val MAX_SETS = 10
    const val MAX_REPS = 100
}

/** Dogrulanmis, veritabanina yazilmaya hazir onerinin verisi. */
sealed interface ActionPayload {
    val type: String
    val epochDay: Long

    data class AddMeal(
        override val epochDay: Long, val mealType: MealType, val description: String,
        val proteinG: Double, val calories: Int, val carbsG: Double?, val fatG: Double?,
    ) : ActionPayload { override val type get() = ToolDefs.ADD_MEAL }

    data class AddWater(override val epochDay: Long, val ml: Int) : ActionPayload { override val type get() = ToolDefs.ADD_WATER }
    data class LogWeight(override val epochDay: Long, val kg: Double) : ActionPayload { override val type get() = ToolDefs.LOG_BODY_WEIGHT }
    data class LogActivity(
        override val epochDay: Long, val activity: ActivityType, val minutes: Int, val distanceM: Int?, val note: String,
    ) : ActionPayload { override val type get() = ToolDefs.LOG_ACTIVITY }

    /** Antrenman seti: [sets] adet tek setlik satir olarak yazilir. Ad katalogdaysa kanonik Ingilizce ad. */
    data class LogWorkout(
        override val epochDay: Long, val exercise: String, val sets: Int, val reps: Int, val weightKg: Double, val note: String,
    ) : ActionPayload {
        override val type get() = ToolDefs.LOG_WORKOUT
        val inCatalog: Boolean get() = ExerciseCatalog.groupOfName(exercise, emptyList()) != null
    }

    /** Olcu: gunde tek kayit; [replaces] = oneri anindaki o gune kayitli olcu vardi (uzerine yazilir). */
    data class LogMeasurement(
        override val epochDay: Long, val waistCm: Double, val neckCm: Double, val hipCm: Double?, val replaces: Boolean = false,
    ) : ActionPayload { override val type get() = ToolDefs.LOG_BODY_MEASUREMENT }

    /** Profil kismi guncelleme: yalniz degisen alanlar dolu; eski degerler karttaki 'eski -> yeni' icin. [epochDay] = oneri gunu. */
    data class UpdateProfile(
        override val epochDay: Long, val heightCm: Double?, val age: Int?, val sex: com.emir.gym.data.Sex?,
        val oldHeightCm: Double?, val oldAge: Int?, val oldSex: com.emir.gym.data.Sex?,
    ) : ActionPayload { override val type get() = ToolDefs.UPDATE_PROFILE }

    /** Plan duzenleme (tek islem). Bos (null) sets/reps/restSec/note: degismeyecek (update) ya da kullanilmaz (remove). */
    data class EditPlan(
        override val epochDay: Long, val op: PlanOp, val weekday: Int, val exercise: String,
        val sets: Int?, val reps: Int?, val restSec: Int?, val note: String?,
        val oldSets: Int?, val oldReps: Int?, val oldRestSec: Int?, val inCatalog: Boolean = true,
    ) : ActionPayload { override val type get() = ToolDefs.EDIT_PLAN }

    /** Beyaz listedeki tek ayar: [value]/[oldValue] kanonik metin (bkz. [SettingRules]). */
    data class UpdateSetting(override val epochDay: Long, val key: String, val value: String, val oldValue: String) : ActionPayload {
        override val type get() = ToolDefs.UPDATE_SETTINGS
    }
}

sealed interface Validation {
    data class Ok(val payload: ActionPayload) : Validation
    data class Invalid(val message: String) : Validation
}

/** Saf arac arguman dogrulamasi. Hata mesajlari modele doner (Turkce, kisa). */
object ToolValidator {
    internal fun num(n: JsonNode?): Double? = when {
        n == null || n.isNull -> null
        n.isNumber -> n.asDouble()
        n.isTextual -> n.asText().trim().replace(',', '.').toDoubleOrNull()
        else -> null
    }?.takeIf { it.isFinite() }

    /** Tam sayi bekleyen alan: 25.0 kabul, 25.5 degil. */
    internal fun int(n: JsonNode?): Int? = num(n)?.takeIf { it == Math.floor(it) && Math.abs(it) < 1e9 }?.toInt()

    private sealed interface D { data class Day(val epochDay: Long) : D; data class Bad(val msg: String) : D }

    private fun day(args: JsonNode, today: LocalDate): D {
        val n = args.get("date")
        if (n == null || n.isNull || (n.isTextual && n.asText().isBlank())) return D.Day(today.toEpochDay())
        if (!n.isTextual) return D.Bad("Hata: tarih YYYY-MM-DD biçiminde olmalı.")
        val d = try { LocalDate.parse(n.asText().trim()) } catch (e: DateTimeParseException) { return D.Bad("Hata: tarih YYYY-MM-DD biçiminde olmalı.") }
        if (d.isAfter(today)) return D.Bad("Hata: gelecek tarihe kayıt eklenemez.")
        if (d.isBefore(today.minusYears(5))) return D.Bad("Hata: tarih çok eski.")
        return D.Day(d.toEpochDay())
    }

    fun parseArgs(argsJson: String): JsonNode? =
        (if (argsJson.isBlank()) Js.obj() else Js.parse(argsJson))?.takeIf { it.isObject }

    fun validate(name: String, args: JsonNode, today: LocalDate, data: AssistantData? = null): Validation {
        when (name) {
            ToolDefs.UPDATE_PROFILE -> return WriteValidator.profile(args, today, data)
            ToolDefs.EDIT_PLAN -> return WriteValidator.plan(args, today, data)
            ToolDefs.UPDATE_SETTINGS -> return WriteValidator.setting(args, today, data)
            ToolDefs.PROPOSE_EDIT_RECORD -> return RecordToolValidator.edit(args, today, data)
            ToolDefs.PROPOSE_DELETE_RECORD -> return RecordToolValidator.delete(args, data)
        }
        val d = when (val r = day(args, today)) { is D.Bad -> return Validation.Invalid(r.msg); is D.Day -> r.epochDay }
        return when (name) {
            ToolDefs.ADD_MEAL -> meal(args, d)
            ToolDefs.ADD_WATER -> {
                val ml = int(args.get("ml")) ?: return bad("ml tam sayı olmalı")
                if (ml < 1 || ml > NutritionUi.MAX_WATER_ML) return bad("ml 1 ile ${NutritionUi.MAX_WATER_ML} arasında olmalı")
                Validation.Ok(ActionPayload.AddWater(d, ml))
            }
            ToolDefs.LOG_BODY_WEIGHT -> {
                val kg = num(args.get("kg")) ?: return bad("kg sayı olmalı")
                if (kg <= 0.0 || kg > ToolDefs.MAX_KG) return bad("kg 0 ile ${ToolDefs.MAX_KG} arasında olmalı")
                Validation.Ok(ActionPayload.LogWeight(d, Math.round(kg * 100) / 100.0))
            }
            ToolDefs.LOG_ACTIVITY -> activity(args, d)
            ToolDefs.LOG_WORKOUT -> workout(args, d)
            ToolDefs.LOG_BODY_MEASUREMENT -> WriteValidator.measurement(args, d, data)
            else -> Validation.Invalid("Hata: bilinmeyen araç.")
        }
    }

    private fun bad(msg: String) = Validation.Invalid("Hata: $msg.")

    private fun meal(a: JsonNode, d: Long): Validation {
        val type = when (Js.text(a, "meal_type")?.trim()?.lowercase()) {
            "kahvalti" -> MealType.KAHVALTI
            "ogle" -> MealType.OGLE
            "aksam" -> MealType.AKSAM
            "ara" -> MealType.ARA
            else -> return bad("meal_type kahvalti, ogle, aksam ya da ara olmalı")
        }
        val desc = TextClean.clean(Js.text(a, "description").orEmpty())
        if (desc.isEmpty()) return bad("açıklama boş olamaz")
        if (desc.length > MealForm.MAX_DESC) return bad("açıklama en fazla ${MealForm.MAX_DESC} karakter olabilir")
        val protein = num(a.get("protein_g")) ?: return bad("protein_g sayı olmalı")
        if (protein < 0 || protein > MealForm.MAX_PROTEIN) return bad("protein 0 ile ${MealForm.MAX_PROTEIN.toInt()} g arasında olmalı")
        val kcal = int(a.get("calories_kcal")) ?: return bad("calories_kcal tam sayı olmalı")
        if (kcal < 0 || kcal > MealForm.MAX_KCAL) return bad("kalori 0 ile ${MealForm.MAX_KCAL} arasında olmalı")
        fun opt(field: String, max: Double): Pair<Double?, Boolean> {
            val n = a.get(field)
            if (n == null || n.isNull) return null to true
            val v = num(n) ?: return null to false
            return if (v < 0 || v > max) null to false else v to true
        }
        val (carbs, okC) = opt("carbs_g", MealForm.MAX_CARBS)
        if (!okC) return bad("karbonhidrat 0 ile ${MealForm.MAX_CARBS.toInt()} g arasında olmalı")
        val (fat, okF) = opt("fat_g", MealForm.MAX_FAT)
        if (!okF) return bad("yağ 0 ile ${MealForm.MAX_FAT.toInt()} g arasında olmalı")
        return Validation.Ok(ActionPayload.AddMeal(d, type, desc, round1(protein), kcal, carbs?.let(::round1), fat?.let(::round1)))
    }

    private fun round1(v: Double) = Math.round(v * 10) / 10.0

    private fun activity(a: JsonNode, d: Long): Validation {
        val type = try { ActivityType.valueOf(Js.text(a, "type")?.trim()?.uppercase().orEmpty()) } catch (e: IllegalArgumentException) {
            return bad("type YUZME, SAUNA ya da BUHAR olmalı")
        }
        val minutes = int(a.get("minutes")) ?: return bad("minutes tam sayı olmalı")
        if (minutes < 1 || minutes > ToolDefs.MAX_MINUTES) return bad("süre 1 ile ${ToolDefs.MAX_MINUTES} dakika arasında olmalı")
        var dist: Int? = null
        val dn = a.get("distance_m")
        if (dn != null && !dn.isNull) {
            dist = int(dn) ?: return bad("distance_m tam sayı olmalı")
            if (dist < 1 || dist > ToolDefs.MAX_DISTANCE_M) return bad("mesafe 1 ile ${ToolDefs.MAX_DISTANCE_M} m arasında olmalı")
            if (type != ActivityType.YUZME) return bad("mesafe yalnızca yüzme için girilebilir")
        }
        val note = TextClean.clean(Js.text(a, "note").orEmpty())
        if (note.length > ToolDefs.MAX_NOTE) return bad("not en fazla ${ToolDefs.MAX_NOTE} karakter olabilir")
        return Validation.Ok(ActionPayload.LogActivity(d, type, minutes, dist, note))
    }

    private fun workout(a: JsonNode, d: Long): Validation {
        val name = TextClean.clean(Js.text(a, "exercise").orEmpty())
        if (name.isEmpty()) return bad("exercise boş olamaz")
        if (name.length > ExerciseCatalog.MAX_NAME_LENGTH) return bad("hareket adı en fazla ${ExerciseCatalog.MAX_NAME_LENGTH} karakter olabilir")
        val sets = int(a.get("sets")) ?: return bad("sets tam sayı olmalı")
        if (sets < 1 || sets > ToolDefs.MAX_SETS) return bad("set sayısı 1 ile ${ToolDefs.MAX_SETS} arasında olmalı")
        val reps = int(a.get("reps")) ?: return bad("reps tam sayı olmalı")
        if (reps < 1 || reps > ToolDefs.MAX_REPS) return bad("tekrar 1 ile ${ToolDefs.MAX_REPS} arasında olmalı")
        val wn = a.get("weight_kg")
        if (wn == null || wn.isNull) {
            return bad("weight_kg verilmedi; kullanıcıya ağırlığı (kg) sor, sessizce 0 yazılmaz (vücut ağırlığı hareketiyse bodyweight=true ve weight_kg=0 ver)")
        }
        val kg = num(wn) ?: return bad("weight_kg sayı olmalı; kullanıcıya ağırlığı sor")
        if (kg < 0.0 || kg > ToolDefs.MAX_KG) return bad("weight_kg 0 ile ${ToolDefs.MAX_KG} arasında olmalı")
        val bw = a.get("bodyweight")?.let { it.isBoolean && it.asBoolean() || it.isTextual && it.asText().trim().equals("true", true) } == true
        if (kg == 0.0 && !bw) return bad("0 kg yalnızca vücut ağırlığı hareketi için kabul edilir (bodyweight=true); aksi halde kullanıcıya ağırlığı sor")
        val note = TextClean.clean(Js.text(a, "note").orEmpty())
        if (note.length > ToolDefs.MAX_NOTE) return bad("not en fazla ${ToolDefs.MAX_NOTE} karakter olabilir")
        return Validation.Ok(ActionPayload.LogWorkout(d, ExerciseCatalog.displayName(name), sets, reps, Math.round(kg * 100) / 100.0, note))
    }

    // ---- Kalicilik (pending_actions.payloadJson) ----

    fun encode(p: ActionPayload): String {
        val o = Js.obj().put("epochDay", p.epochDay)
        when (p) {
            is ActionPayload.AddMeal -> o.put("mealType", p.mealType.name).put("description", p.description).put("proteinG", p.proteinG)
                .put("calories", p.calories).also { n -> p.carbsG?.let { n.put("carbsG", it) }; p.fatG?.let { n.put("fatG", it) } }
            is ActionPayload.AddWater -> o.put("ml", p.ml)
            is ActionPayload.LogWeight -> o.put("kg", p.kg)
            is ActionPayload.LogActivity -> o.put("activity", p.activity.name).put("minutes", p.minutes).put("note", p.note)
                .also { n -> p.distanceM?.let { n.put("distanceM", it) } }
            is ActionPayload.LogWorkout -> o.put("exercise", p.exercise).put("sets", p.sets).put("reps", p.reps)
                .put("weightKg", p.weightKg).put("note", p.note)
            is ActionPayload.LogMeasurement, is ActionPayload.UpdateProfile, is ActionPayload.EditPlan, is ActionPayload.UpdateSetting ->
                WriteCodec.encode(p, o)
            is EditRecord, is DeleteRecord -> RecordCodec.encode(p, o)
        }
        return Js.str(o)
    }

    fun decode(type: String, json: String): ActionPayload? {
        val o = Js.parse(json) ?: return null
        val d = o.get("epochDay")?.takeIf { it.isNumber }?.asLong() ?: return null
        return try {
            when (type) {
                ToolDefs.ADD_MEAL -> ActionPayload.AddMeal(
                    d, MealType.valueOf(o.get("mealType").asText()), o.get("description").asText(), o.get("proteinG").asDouble(),
                    o.get("calories").asInt(), o.get("carbsG")?.takeIf { it.isNumber }?.asDouble(), o.get("fatG")?.takeIf { it.isNumber }?.asDouble(),
                )
                ToolDefs.ADD_WATER -> ActionPayload.AddWater(d, o.get("ml").asInt())
                ToolDefs.LOG_BODY_WEIGHT -> ActionPayload.LogWeight(d, o.get("kg").asDouble())
                ToolDefs.LOG_ACTIVITY -> ActionPayload.LogActivity(
                    d, ActivityType.valueOf(o.get("activity").asText()), o.get("minutes").asInt(),
                    o.get("distanceM")?.takeIf { it.isNumber }?.asInt(), o.get("note")?.asText().orEmpty(),
                )
                ToolDefs.LOG_WORKOUT -> ActionPayload.LogWorkout(
                    d, o.get("exercise").asText(), o.get("sets").asInt(), o.get("reps").asInt(),
                    o.get("weightKg").asDouble(), o.get("note")?.asText().orEmpty(),
                )
                ToolDefs.PROPOSE_EDIT_RECORD, ToolDefs.PROPOSE_DELETE_RECORD -> RecordCodec.decode(type, d, o)
                else -> WriteCodec.decode(type, d, o)
            }
        } catch (e: Exception) { null }
    }

    /** Kart ve arac sonucu icin kisa Turkce ozet. */
    fun describe(p: ActionPayload): String {
        val day = LocalDate.ofEpochDay(p.epochDay)
        fun g(v: Double) = NutritionUi.grams(v)
        return when (p) {
            is ActionPayload.AddMeal -> "${p.mealType.label} ($day): ${p.description}, ${g(p.proteinG)} g protein, ${p.calories} kcal" +
                (p.carbsG?.let { ", ${g(it)} g karbonhidrat" } ?: "") + (p.fatG?.let { ", ${g(it)} g yağ" } ?: "")
            is ActionPayload.AddWater -> "Su ($day): ${p.ml} ml"
            is ActionPayload.LogWeight -> "Kilo ($day): ${g(p.kg)} kg"
            is ActionPayload.LogActivity -> "${activityLabel(p.activity)} ($day): ${p.minutes} dk" +
                (p.distanceM?.let { ", $it m" } ?: "") + (if (p.note.isNotEmpty()) ", ${p.note}" else "")
            is ActionPayload.LogWorkout -> "Antrenman seti ($day): ${p.exercise}, ${p.sets} set × ${p.reps} tekrar" +
                (if (p.weightKg > 0) " @ ${g(p.weightKg)} kg" else " (vücut ağırlığı)") + (if (p.note.isNotEmpty()) ", ${p.note}" else "")
            is ActionPayload.LogMeasurement -> WriteText.measurement(p) + (if (p.replaces) " (${WriteText.OVERWRITE_NOTE}" + (if (p.hipCm == null) "; ${WriteText.HIP_KEPT_NOTE}" else "") + ")" else "")
            is ActionPayload.UpdateProfile -> WriteText.profile(p)
            is ActionPayload.EditPlan -> WriteText.plan(p)
            is ActionPayload.UpdateSetting -> WriteText.setting(p)
            is EditRecord -> RecordText.edit(p)
            is DeleteRecord -> RecordText.delete(p)
        }
    }

    fun activityLabel(t: ActivityType) = when (t) { ActivityType.YUZME -> "Yüzme"; ActivityType.SAUNA -> "Sauna"; ActivityType.BUHAR -> "Buhar" }
}
