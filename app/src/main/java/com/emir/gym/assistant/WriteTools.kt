package com.emir.gym.assistant

import com.emir.gym.data.BodyLogic
import com.emir.gym.data.BodyProfile
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanLogic
import com.emir.gym.data.ReminderRules
import com.emir.gym.data.ReminderSettings
import com.emir.gym.data.Sex
import com.emir.gym.ui.components.UiFormat
import com.fasterxml.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.Locale

/** Plan duzenleme islemi. */
enum class PlanOp(val key: String) { ADD("add"), REMOVE("remove"), UPDATE("update") }

/** Plan alanlarinin sinirlari (Plan duzenleyicideki formla ayni). */
object PlanLimits {
    const val SETS_MAX = 20
    const val REPS_MAX = 100
    const val REST_MIN = 10
    const val REST_MAX = 3600
    const val DEFAULT_REST = 90
}

/** Hafta gunu adlari ve cevirisi (1 = Pazartesi ... 7 = Pazar). */
object Weekdays {
    val NAMES = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")
    private val EN = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    private val TR = listOf("pazartesi", "sali", "carsamba", "persembe", "cuma", "cumartesi", "pazar")

    fun name(weekday: Int): String = NAMES.getOrElse(weekday - 1) { "?" }

    fun fold(s: String): String = s.trim().lowercase(Locale.ROOT).replace("i̇", "i")
        .replace('ı', 'i').replace('ş', 's').replace('ç', 'c').replace('ğ', 'g').replace('ö', 'o').replace('ü', 'u')

    fun parseText(raw: String): Int? {
        val f = fold(raw)
        f.toDoubleOrNull()?.let { d -> return if (d == Math.floor(d) && d >= 1 && d <= 7) d.toInt() else null }
        val i = EN.indexOf(f).takeIf { it >= 0 } ?: TR.indexOf(f).takeIf { it >= 0 } ?: return null
        return i + 1
    }

    fun parse(n: JsonNode?): Int? = when {
        n == null || n.isNull -> null
        n.isNumber -> n.asDouble().let { d -> if (d == Math.floor(d) && d >= 1 && d <= 7) d.toInt() else null }
        n.isTextual -> parseText(n.asText())
        else -> null
    }
}

/** Asistanin degistirebilecegi ayarlar: SABIT BEYAZ LISTE. Listede olmayan anahtar asla yazilmaz. */
enum class SettingKind { BOOL, TIME, INT, CALORIE, WEEKDAY }

enum class SettingKey(
    val key: String, val label: String, val kind: SettingKind,
    val min: Int = 0, val max: Int = 0, val unit: String = "", val notifRelated: Boolean = false,
) {
    WATER_ON("water_reminder_enabled", "Su hatırlatması", SettingKind.BOOL, notifRelated = true),
    WATER_START("water_reminder_start", "Su hatırlatması başlangıcı", SettingKind.TIME, notifRelated = true),
    WATER_END("water_reminder_end", "Su hatırlatması bitişi", SettingKind.TIME, notifRelated = true),
    WATER_INTERVAL("water_reminder_interval_min", "Su hatırlatma aralığı", SettingKind.INT, ReminderRules.INTERVAL_MIN, ReminderRules.INTERVAL_MAX, "dk", true),
    WATER_AMOUNT("water_reminder_amount_ml", "Su hatırlatma miktarı", SettingKind.INT, ReminderRules.AMOUNT_MIN, ReminderRules.AMOUNT_MAX, "ml", true),
    WATER_AUTO("water_auto_amount", "Otomatik su miktarı", SettingKind.BOOL, notifRelated = true),
    CREATINE("creatine", "Kreatin", SettingKind.BOOL),
    WATER_BASE("water_base_goal_ml", "Günlük su hedefi (temel)", SettingKind.INT, 1500, 6000, "ml"),
    CALORIE("calorie_goal", "Kalori hedefi", SettingKind.CALORIE, 1000, 6000, "kcal"),
    WEEK_ON("weekly_report_enabled", "Haftalık özet bildirimi", SettingKind.BOOL, notifRelated = true),
    WEEK_DAY("weekly_report_day", "Haftalık özet günü", SettingKind.WEEKDAY, 1, 7, notifRelated = true),
    WEEK_TIME("weekly_report_time", "Haftalık özet saati", SettingKind.TIME, notifRelated = true),
    SLEEP_ON("sleep_reminder_enabled", "Uyku hatırlatması", SettingKind.BOOL, notifRelated = true),
    SLEEP_TIME("sleep_reminder_time", "Uyku hatırlatma saati", SettingKind.TIME, notifRelated = true),
    TRACKER("persistent_water_tracker", "Kalıcı su takibi bildirimi", SettingKind.BOOL, notifRelated = true);

    companion object {
        /** Tam eslesme (yalniz bosluk ve buyuk/kucuk harf yok sayilir); yoksa null = YASAK. */
        fun of(raw: String?): SettingKey? {
            val k = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.key == k }
        }

        val KEYS: List<String> get() = entries.map { it.key }
    }
}

/** Ayar degerlerinin ayristirilmasi, mevcut deger okuma ve gosterim (saf). */
object SettingRules {
    sealed interface Parsed {
        data class Ok(val canonical: String) : Parsed
        data class Bad(val msg: String) : Parsed
    }

    private val TRUE = setOf("true", "on", "acik", "evet", "yes")
    private val FALSE = setOf("false", "off", "kapali", "hayir", "no")
    private val OFF = setOf("off", "kapali", "kapat", "yok", "none", "false")

    fun minuteOf(hhmm: String): Int = hhmm.substringBefore(':').toInt() * 60 + hhmm.substringAfter(':').toInt()
    fun hhmm(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

    fun parse(k: SettingKey, node: JsonNode?): Parsed = when {
        node == null || node.isNull -> Parsed.Bad("value verilmedi")
        node.isBoolean -> parseText(k, node.asBoolean().toString())
        node.isNumber -> parseText(k, node.asText())
        node.isTextual -> parseText(k, node.asText())
        else -> Parsed.Bad("value metin, sayı ya da true/false olmalı")
    }

    fun parseText(k: SettingKey, raw: String): Parsed {
        val f = Weekdays.fold(raw)
        return when (k.kind) {
            SettingKind.BOOL -> when (f) {
                in TRUE -> Parsed.Ok("true")
                in FALSE -> Parsed.Ok("false")
                else -> Parsed.Bad("${k.key} için value true ya da false olmalı")
            }
            SettingKind.TIME -> {
                val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(f)
                val h = m?.groupValues?.get(1)?.toInt()
                val mi = m?.groupValues?.get(2)?.toInt()
                if (h == null || mi == null || h !in 0..23 || mi !in 0..59) Parsed.Bad("${k.key} için value HH:mm biçiminde olmalı (ör. 09:00)")
                else Parsed.Ok(hhmm(h * 60 + mi))
            }
            SettingKind.INT -> wholeIn(k, f)
            SettingKind.CALORIE -> if (f in OFF) Parsed.Ok("off") else wholeIn(k, f)
            SettingKind.WEEKDAY -> Weekdays.parseText(raw)?.let { Parsed.Ok(it.toString()) }
                ?: Parsed.Bad("${k.key} için value 1 (Pazartesi) ile 7 (Pazar) arasında olmalı")
        }
    }

    private fun wholeIn(k: SettingKey, f: String): Parsed {
        val d = f.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it == Math.floor(it) }
            ?: return Parsed.Bad("${k.key} için value tam sayı olmalı")
        val n = d.toLong()
        if (n < k.min || n > k.max) return Parsed.Bad("${k.key} ${k.min} ile ${k.max} ${k.unit} arasında olmalı" + (if (k.kind == SettingKind.CALORIE) " (ya da kapat)" else ""))
        return Parsed.Ok(n.toString())
    }

    /** Mevcut deger (kanonik metin). */
    fun current(k: SettingKey, r: ReminderSettings, goals: NutritionGoals, tracker: Boolean): String = when (k) {
        SettingKey.WATER_ON -> r.waterEnabled.toString()
        SettingKey.WATER_START -> hhmm(r.waterStartMin)
        SettingKey.WATER_END -> hhmm(r.waterEndMin)
        SettingKey.WATER_INTERVAL -> r.waterIntervalMin.toString()
        SettingKey.WATER_AMOUNT -> r.waterAmountMl.toString()
        SettingKey.WATER_AUTO -> r.waterAuto.toString()
        SettingKey.CREATINE -> r.creatine.toString()
        SettingKey.WATER_BASE -> goals.waterMl.toString()
        SettingKey.CALORIE -> goals.calories?.toString() ?: "off"
        SettingKey.WEEK_ON -> r.weeklyEnabled.toString()
        SettingKey.WEEK_DAY -> r.weeklyDay.toString()
        SettingKey.WEEK_TIME -> hhmm(r.weeklyMin)
        SettingKey.SLEEP_ON -> r.sleepEnabled.toString()
        SettingKey.SLEEP_TIME -> hhmm(r.sleepMin)
        SettingKey.TRACKER -> tracker.toString()
    }

    /** Hatirlatma ayari anahtarlari: yeni [ReminderSettings]; hatirlatma anahtari degilse null. */
    fun withValue(k: SettingKey, canonical: String, r: ReminderSettings): ReminderSettings? = when (k) {
        SettingKey.WATER_ON -> r.copy(waterEnabled = canonical.toBoolean())
        SettingKey.WATER_START -> r.copy(waterStartMin = minuteOf(canonical))
        SettingKey.WATER_END -> r.copy(waterEndMin = minuteOf(canonical))
        SettingKey.WATER_INTERVAL -> r.copy(waterIntervalMin = canonical.toInt())
        SettingKey.WATER_AMOUNT -> r.copy(waterAmountMl = canonical.toInt())
        SettingKey.WATER_AUTO -> r.copy(waterAuto = canonical.toBoolean())
        SettingKey.CREATINE -> r.copy(creatine = canonical.toBoolean())
        SettingKey.WEEK_ON -> r.copy(weeklyEnabled = canonical.toBoolean())
        SettingKey.WEEK_DAY -> r.copy(weeklyDay = canonical.toInt())
        SettingKey.WEEK_TIME -> r.copy(weeklyMin = minuteOf(canonical))
        SettingKey.SLEEP_ON -> r.copy(sleepEnabled = canonical.toBoolean())
        SettingKey.SLEEP_TIME -> r.copy(sleepMin = minuteOf(canonical))
        SettingKey.WATER_BASE, SettingKey.CALORIE, SettingKey.TRACKER -> null
    }

    fun display(k: SettingKey, canonical: String): String = when (k.kind) {
        SettingKind.BOOL -> if (canonical == "true") "açık" else "kapalı"
        SettingKind.TIME -> canonical
        SettingKind.INT -> "$canonical ${k.unit}"
        SettingKind.CALORIE -> if (canonical == "off") "kapalı" else "$canonical ${k.unit}"
        SettingKind.WEEKDAY -> Weekdays.name(canonical.toIntOrNull() ?: 0)
    }
}

/** Yazma araclarinin tarafsiz semalari (ToolDefs.all'a eklenir). */
internal object WriteToolSpecs {
    private const val DATE = """{"type":"string","description":"Tarih, YYYY-MM-DD. Verilmezse bugün. Gelecek tarih kabul edilmez."}"""

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            ToolDefs.LOG_BODY_MEASUREMENT,
            "Bel/boyun(/kalça) ölçüsü ekleme ÖNERİSİ oluşturur (kullanıcı onaylayınca kaydedilir). Günde tek ölçü: aynı güne yazmak o günün ölçüsünün üzerine yazar. Ölçü değeri söylenmediyse uydurma, sor.",
            """{"type":"object","properties":{
              "date":$DATE,
              "waist_cm":{"type":"number","minimum":${BodyLogic.WAIST.start.toInt()},"maximum":${BodyLogic.WAIST.endInclusive.toInt()},"description":"Bel çevresi (cm), tek ondalık."},
              "neck_cm":{"type":"number","minimum":${BodyLogic.NECK.start.toInt()},"maximum":${BodyLogic.NECK.endInclusive.toInt()},"description":"Boyun çevresi (cm), tek ondalık."},
              "hip_cm":{"type":"number","minimum":${BodyLogic.HIP.start.toInt()},"maximum":${BodyLogic.HIP.endInclusive.toInt()},"description":"Kalça çevresi (cm), isteğe bağlı (yağ oranı tahmini kadınlarda kalça ister)."}
            },"required":["waist_cm","neck_cm"]}""",
        ),
        ToolSpec(
            ToolDefs.UPDATE_PROFILE,
            "Profil (boy, yaş, cinsiyet) değiştirme ÖNERİSİ oluşturur; kullanıcı onaylayınca uygulanır. Yalnızca verilen alanlar değişir; en az biri gerekir. Değer söylenmediyse uydurma, sor.",
            """{"type":"object","properties":{
              "height_cm":{"type":"number","minimum":${BodyLogic.HEIGHT_MIN.toInt()},"maximum":${BodyLogic.HEIGHT_MAX.toInt()},"description":"Boy (cm)."},
              "age":{"type":"integer","minimum":${BodyLogic.AGE_MIN},"maximum":${BodyLogic.AGE_MAX},"description":"Yaş."},
              "sex":{"type":"string","enum":["male","female"],"description":"Cinsiyet: male (erkek) ya da female (kadın)."}
            }}""",
        ),
        ToolSpec(
            ToolDefs.EDIT_PLAN,
            "Antrenman planında TEK işlem ÖNERİSİ oluşturur (kullanıcı onaylayınca uygulanır): add (güne hareket ekle), remove (günden çıkar; geçmiş kayıtlar silinmez), update (verilen alanları değiştir). Yalnızca ağırlık günlerine hareket eklenir. Birden çok işlem için her biri için ayrı çağır. Hareket adı için planın ve kataloğun İngilizce adını kullan.",
            """{"type":"object","properties":{
              "operation":{"type":"string","enum":["add","remove","update"],"description":"İşlem."},
              "weekday":{"type":"integer","minimum":1,"maximum":7,"description":"Hafta günü: 1 Pazartesi, 2 Salı, 3 Çarşamba, 4 Perşembe, 5 Cuma, 6 Cumartesi, 7 Pazar."},
              "exercise":{"type":"string","description":"Hareket adı (ör. Face pull, Leg press). En fazla ${ExerciseCatalog.MAX_NAME_LENGTH} karakter."},
              "sets":{"type":"integer","minimum":1,"maximum":${PlanLimits.SETS_MAX},"description":"Set sayısı (add için varsayılan ${PlanLogic.DEFAULT_SETS})."},
              "reps":{"type":"integer","minimum":1,"maximum":${PlanLimits.REPS_MAX},"description":"Hedef tekrar (add için varsayılan ${PlanLogic.DEFAULT_REPS})."},
              "rest_sec":{"type":"integer","minimum":${PlanLimits.REST_MIN},"maximum":${PlanLimits.REST_MAX},"description":"Dinlenme (sn) (add için varsayılan ${PlanLimits.DEFAULT_REST})."},
              "note":{"type":"string","description":"Kısa not, en fazla ${ToolDefs.MAX_NOTE} karakter."}
            },"required":["operation","weekday","exercise"]}""",
        ),
        ToolSpec(
            ToolDefs.UPDATE_SETTINGS,
            "Bir uygulama ayarını değiştirme ÖNERİSİ oluşturur (kullanıcı onaylayınca uygulanır). YALNIZCA şu anahtarlar: ${SettingKey.KEYS.joinToString(", ")}. " +
                "Başka hiçbir ayar (API anahtarı, sağlayıcı, otomatik ekle, gizlilik, tema vb.) değiştirilemez. value: true/false, 'HH:mm' saat, sayı ya da calorie_goal için 'off'. Her çağrıda tek ayar.",
            """{"type":"object","properties":{
              "setting":{"type":"string","enum":[${SettingKey.KEYS.joinToString(",") { "\"$it\"" }}],"description":"Değiştirilecek ayarın adı."},
              "value":{"type":"string","description":"Yeni değer: true/false, HH:mm, sayı (dk, ml, kcal; weekly_report_day için 1-7) ya da calorie_goal'u kapatmak için off."}
            },"required":["setting","value"]}""",
        ),
    )
}

/** Yazma araclarinin (olcu, profil, plan, ayar) saf dogrulamasi. Hata mesajlari modele doner. */
internal object WriteValidator {
    private fun bad(msg: String) = Validation.Invalid("Hata: $msg.")

    private fun optNum(a: JsonNode, field: String): Pair<Double?, Boolean> {
        val n = a.get(field)
        if (n == null || n.isNull) return null to true
        val v = ToolValidator.num(n) ?: return null to false
        return v to true
    }

    fun measurement(a: JsonNode, d: Long, data: AssistantData?): Validation {
        val waistRaw = a.get("waist_cm")
        val neckRaw = a.get("neck_cm")
        if (waistRaw == null || waistRaw.isNull) return bad("waist_cm verilmedi; kullanıcıya bel ölçüsünü (cm) sor")
        if (neckRaw == null || neckRaw.isNull) return bad("neck_cm verilmedi; kullanıcıya boyun ölçüsünü (cm) sor")
        val waist = ToolValidator.num(waistRaw)?.let(BodyLogic::round1) ?: return bad("waist_cm sayı olmalı")
        val neck = ToolValidator.num(neckRaw)?.let(BodyLogic::round1) ?: return bad("neck_cm sayı olmalı")
        if (waist !in BodyLogic.WAIST) return bad("bel ${BodyLogic.WAIST.start.toInt()} ile ${BodyLogic.WAIST.endInclusive.toInt()} cm arasında olmalı")
        if (neck !in BodyLogic.NECK) return bad("boyun ${BodyLogic.NECK.start.toInt()} ile ${BodyLogic.NECK.endInclusive.toInt()} cm arasında olmalı")
        val (hipRaw, okHip) = optNum(a, "hip_cm")
        if (!okHip) return bad("hip_cm sayı olmalı")
        val hip = hipRaw?.let(BodyLogic::round1)
        if (hip != null && hip !in BodyLogic.HIP) return bad("kalça ${BodyLogic.HIP.start.toInt()} ile ${BodyLogic.HIP.endInclusive.toInt()} cm arasında olmalı")
        val replaces = data?.measurements?.any { it.epochDay == d } == true
        return Validation.Ok(ActionPayload.LogMeasurement(d, waist, neck, hip, replaces))
    }

    fun parseSex(raw: String): Sex? = when (Weekdays.fold(raw)) {
        "male", "m", "erkek" -> Sex.MALE
        "female", "f", "kadin" -> Sex.FEMALE
        else -> null
    }

    fun profile(a: JsonNode, today: LocalDate, data: AssistantData?): Validation {
        val old = data?.profile ?: BodyProfile()
        var height: Double? = null
        var age: Int? = null
        var sex: Sex? = null
        val hn = a.get("height_cm")
        if (hn != null && !hn.isNull) {
            val v = ToolValidator.num(hn)?.let(BodyLogic::round1) ?: return bad("height_cm sayı olmalı")
            if (!BodyLogic.validHeight(v)) return bad("boy ${BodyLogic.HEIGHT_MIN.toInt()} ile ${BodyLogic.HEIGHT_MAX.toInt()} cm arasında olmalı")
            height = v
        }
        val an = a.get("age")
        if (an != null && !an.isNull) {
            val v = ToolValidator.int(an) ?: return bad("age tam sayı olmalı")
            if (!BodyLogic.validAge(v)) return bad("yaş ${BodyLogic.AGE_MIN} ile ${BodyLogic.AGE_MAX} arasında olmalı")
            age = v
        }
        val sn = a.get("sex")
        if (sn != null && !sn.isNull) {
            sex = (if (sn.isTextual) parseSex(sn.asText()) else null) ?: return bad("sex male (erkek) ya da female (kadın) olmalı")
        }
        if (height == null && age == null && sex == null) return bad("en az bir alan ver: height_cm, age ya da sex")
        // Zaten ayni olan alanlar degisiklik sayilmaz.
        if (height == old.heightCm) height = null
        if (age == old.age) age = null
        if (sex == old.sex) sex = null
        if (height == null && age == null && sex == null) return bad("profil zaten bu değerlerde, değişiklik yok")
        return Validation.Ok(ActionPayload.UpdateProfile(today.toEpochDay(), height, age, sex, old.heightCm, old.age, old.sex))
    }

    private fun planInt(a: JsonNode, field: String, min: Int, max: Int, label: String): Pair<Int?, String?> {
        val n = a.get(field)
        if (n == null || n.isNull) return null to null
        val v = ToolValidator.int(n) ?: return null to "$field tam sayı olmalı"
        if (v < min || v > max) return null to "$label $min ile $max arasında olmalı"
        return v to null
    }

    fun plan(a: JsonNode, today: LocalDate, data: AssistantData?): Validation {
        val op = PlanOp.entries.firstOrNull { it.key == Js.text(a, "operation")?.trim()?.lowercase(Locale.ROOT) }
            ?: return bad("operation add, remove ya da update olmalı")
        val wd = Weekdays.parse(a.get("weekday")) ?: return bad("weekday 1 (Pazartesi) ile 7 (Pazar) arasında olmalı; gün adını sayıya çevir")
        val d = data ?: return bad("plan okunamadı")
        val dayName = Weekdays.name(wd)
        val name0 = TextClean.clean(Js.text(a, "exercise").orEmpty())
        if (name0.isEmpty()) return bad("exercise boş olamaz")
        if (name0.length > ExerciseCatalog.MAX_NAME_LENGTH) return bad("hareket adı en fazla ${ExerciseCatalog.MAX_NAME_LENGTH} karakter olabilir")
        val canonical = ExerciseCatalog.displayName(name0)
        val key = ExerciseCatalog.key(canonical)
        val existing = d.planExercises.filter { it.weekday == wd }.firstOrNull { ExerciseCatalog.key(it.name) == key }

        val (sets, e1) = planInt(a, "sets", 1, PlanLimits.SETS_MAX, "set sayısı")
        val (reps, e2) = planInt(a, "reps", 1, PlanLimits.REPS_MAX, "tekrar")
        val (rest, e3) = planInt(a, "rest_sec", PlanLimits.REST_MIN, PlanLimits.REST_MAX, "dinlenme (sn)")
        (e1 ?: e2 ?: e3)?.let { if (op != PlanOp.REMOVE) return bad(it) }
        val noteRaw = a.get("note")?.takeIf { !it.isNull }?.let { TextClean.clean(Js.text(a, "note").orEmpty()) }
        if (noteRaw != null && noteRaw.length > ToolDefs.MAX_NOTE) return bad("not en fazla ${ToolDefs.MAX_NOTE} karakter olabilir")
        val epoch = today.toEpochDay()

        return when (op) {
            PlanOp.ADD -> {
                val day = d.planDays.firstOrNull { it.weekday == wd }
                if (day == null || day.type != PlanDayType.AGIRLIK) {
                    return bad("bu gün ağırlık günü değil ($dayName); yalnızca ağırlık günlerine hareket eklenir")
                }
                if (existing != null) return bad("'${existing.name}' $dayName planında zaten var (çift eklenmez); değiştirmek için operation=update kullan")
                val inCatalog = ExerciseCatalog.groupOfName(canonical, d.custom) != null
                Validation.Ok(
                    ActionPayload.EditPlan(
                        epoch, op, wd, canonical, sets ?: PlanLogic.DEFAULT_SETS, reps ?: PlanLogic.DEFAULT_REPS, rest ?: PlanLimits.DEFAULT_REST,
                        noteRaw?.ifEmpty { null }, null, null, null, inCatalog,
                    )
                )
            }
            PlanOp.REMOVE -> {
                if (existing == null) return bad("'$canonical' $dayName planında yok")
                Validation.Ok(ActionPayload.EditPlan(epoch, op, wd, existing.name, null, null, null, null, existing.sets, existing.targetReps, existing.restSeconds, true))
            }
            PlanOp.UPDATE -> {
                if (existing == null) return bad("'$canonical' $dayName planında yok")
                val ns = sets?.takeIf { it != existing.sets }
                val nr = reps?.takeIf { it != existing.targetReps }
                val nt = rest?.takeIf { it != existing.restSeconds }
                val nn = noteRaw?.takeIf { it != existing.note }
                if (sets == null && reps == null && rest == null && noteRaw == null) return bad("update için sets, reps, rest_sec ya da note ver")
                if (ns == null && nr == null && nt == null && nn == null) return bad("plan zaten bu değerlerde, değişiklik yok")
                Validation.Ok(ActionPayload.EditPlan(epoch, op, wd, existing.name, ns, nr, nt, nn, existing.sets, existing.targetReps, existing.restSeconds, true))
            }
        }
    }

    fun setting(a: JsonNode, today: LocalDate, data: AssistantData?): Validation {
        val raw = Js.text(a, "setting")
        val k = SettingKey.of(raw)
            ?: return bad("'${raw.orEmpty().take(40)}' ayarı asistan tarafından değiştirilemez. Değiştirilebilir ayarlar: ${SettingKey.KEYS.joinToString(", ")}")
        val v = when (val p = SettingRules.parse(k, a.get("value"))) {
            is SettingRules.Parsed.Bad -> return bad(p.msg)
            is SettingRules.Parsed.Ok -> p.canonical
        }
        val d = data ?: return bad("ayarlar okunamadı")
        val old = SettingRules.current(k, d.reminders, d.goals, d.persistentTracker)
        if (old == v) return bad("${k.label} zaten ${SettingRules.display(k, v)}; değişiklik yok")
        SettingRules.withValue(k, v, d.reminders)?.let { next ->
            ReminderRules.validate(next)?.let { return bad(it) }
        }
        return Validation.Ok(ActionPayload.UpdateSetting(today.toEpochDay(), k.key, v, old))
    }
}

/** Kart ve arac sonucu metinleri (saf). */
object WriteText {
    private val MONTHS = listOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")

    fun dayMonth(epochDay: Long): String {
        val d = LocalDate.ofEpochDay(epochDay)
        return "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]}" + if (d.year != LocalDate.now().year) " ${d.year}" else ""
    }

    private fun n(v: Double) = UiFormat.number(v, 1)

    fun measurement(p: ActionPayload.LogMeasurement): String =
        "Ölçü: bel ${n(p.waistCm)} cm · boyun ${n(p.neckCm)} cm" + (p.hipCm?.let { " · kalça ${n(it)} cm" } ?: "") + " · ${dayMonth(p.epochDay)}"

    const val OVERWRITE_NOTE = "o güne kayıtlı ölçünün üzerine yazılır"
    const val HIP_KEPT_NOTE = "kalça verilmedi: eski kalça korunur"

    private fun sexLabel(s: Sex?) = when (s) { Sex.MALE -> "erkek"; Sex.FEMALE -> "kadın"; null -> "—" }
    private fun num(v: Double?) = v?.let { n(it) } ?: "—"

    /** Eski → yeni satirlari ('Boy: 178 → 180 cm'); yalnizca degisen alanlar. */
    fun profileLines(p: ActionPayload.UpdateProfile): List<String> = buildList {
        if (p.heightCm != null) add("Boy: ${num(p.oldHeightCm)} → ${n(p.heightCm)} cm")
        if (p.age != null) add("Yaş: ${p.oldAge ?: "—"} → ${p.age}")
        if (p.sex != null) add("Cinsiyet: ${sexLabel(p.oldSex)} → ${sexLabel(p.sex)}")
    }

    fun profile(p: ActionPayload.UpdateProfile): String = "Profil — " + profileLines(p).joinToString("; ")

    const val KEEP_HISTORY_NOTE = "geçmiş kayıtların silinmez"

    fun planHead(p: ActionPayload.EditPlan): String {
        val day = Weekdays.name(p.weekday)
        return when (p.op) {
            PlanOp.ADD -> "$day planına eklenecek"
            PlanOp.REMOVE -> "$day planından çıkarılacak"
            PlanOp.UPDATE -> "$day planında güncellenecek"
        }
    }

    /** 'Face pull 3×8 · 90 sn' / 'Leg press 3×8 → 4×8' / 'Calf raise'. */
    fun planBody(p: ActionPayload.EditPlan): String = when (p.op) {
        PlanOp.ADD -> "${p.exercise} ${p.sets}×${p.reps} · ${p.restSec} sn"
        PlanOp.REMOVE -> p.exercise
        PlanOp.UPDATE -> {
            val oS = p.oldSets ?: 0; val oR = p.oldReps ?: 0
            val nS = p.sets ?: oS; val nR = p.reps ?: oR
            val parts = ArrayList<String>()
            parts += if (p.sets != null || p.reps != null) "$oS×$oR → $nS×$nR" else "$oS×$oR"
            if (p.restSec != null) parts += "${p.oldRestSec ?: "—"} → ${p.restSec} sn"
            if (p.note != null) parts += "not güncellenecek"
            "${p.exercise} " + parts.joinToString(" · ")
        }
    }

    fun planNote(p: ActionPayload.EditPlan): String? = when {
        p.op == PlanOp.REMOVE -> KEEP_HISTORY_NOTE
        p.op == PlanOp.ADD && !p.inCatalog -> "katalogda yok"
        else -> null
    }

    fun plan(p: ActionPayload.EditPlan): String = planHead(p) + ": " + planBody(p) + (planNote(p)?.let { " ($it)" } ?: "")

    fun setting(p: ActionPayload.UpdateSetting): String {
        val k = SettingKey.of(p.key) ?: return "Ayar: ${p.key}"
        return "Ayar: ${k.label} ${SettingRules.display(k, p.oldValue)} → ${SettingRules.display(k, p.value)}"
    }
}

/** Yeni yazma yuklerinin kodlama / cozme / duzenleme kontrolu. */
internal object WriteCodec {
    fun encode(p: ActionPayload, o: com.fasterxml.jackson.databind.node.ObjectNode) {
        when (p) {
            is ActionPayload.LogMeasurement -> o.put("waistCm", p.waistCm).put("neckCm", p.neckCm).put("replaces", p.replaces)
                .also { n -> p.hipCm?.let { n.put("hipCm", it) } }
            is ActionPayload.UpdateProfile -> {
                p.heightCm?.let { o.put("heightCm", it) }; p.age?.let { o.put("age", it) }; p.sex?.let { o.put("sex", it.name) }
                p.oldHeightCm?.let { o.put("oldHeightCm", it) }; p.oldAge?.let { o.put("oldAge", it) }; p.oldSex?.let { o.put("oldSex", it.name) }
            }
            is ActionPayload.EditPlan -> {
                o.put("op", p.op.name).put("weekday", p.weekday).put("exercise", p.exercise).put("inCatalog", p.inCatalog)
                p.sets?.let { o.put("sets", it) }; p.reps?.let { o.put("reps", it) }; p.restSec?.let { o.put("restSec", it) }
                p.note?.let { o.put("note", it) }
                p.oldSets?.let { o.put("oldSets", it) }; p.oldReps?.let { o.put("oldReps", it) }; p.oldRestSec?.let { o.put("oldRestSec", it) }
            }
            is ActionPayload.UpdateSetting -> o.put("key", p.key).put("value", p.value).put("oldValue", p.oldValue)
            else -> {}
        }
    }

    private fun JsonNode.optInt(f: String) = get(f)?.takeIf { it.isNumber }?.asInt()
    private fun JsonNode.optDouble(f: String) = get(f)?.takeIf { it.isNumber }?.asDouble()

    /** Bozuk ya da beyaz liste disi veri null doner. */
    fun decode(type: String, d: Long, o: JsonNode): ActionPayload? = when (type) {
        ToolDefs.LOG_BODY_MEASUREMENT -> ActionPayload.LogMeasurement(
            d, o.get("waistCm").asDouble(), o.get("neckCm").asDouble(), o.optDouble("hipCm"), o.get("replaces")?.asBoolean() == true,
        )
        ToolDefs.UPDATE_PROFILE -> ActionPayload.UpdateProfile(
            d, o.optDouble("heightCm"), o.optInt("age"), o.get("sex")?.asText()?.let { Sex.valueOf(it) },
            o.optDouble("oldHeightCm"), o.optInt("oldAge"), o.get("oldSex")?.asText()?.let { Sex.valueOf(it) },
        )
        ToolDefs.EDIT_PLAN -> ActionPayload.EditPlan(
            d, PlanOp.valueOf(o.get("op").asText()), o.get("weekday").asInt(), o.get("exercise").asText(),
            o.optInt("sets"), o.optInt("reps"), o.optInt("restSec"), o.get("note")?.takeIf { it.isTextual }?.asText(),
            o.optInt("oldSets"), o.optInt("oldReps"), o.optInt("oldRestSec"), o.get("inCatalog")?.asBoolean() != false,
        )
        ToolDefs.UPDATE_SETTINGS -> {
            val k = SettingKey.of(o.get("key").asText())
            val v = k?.let { SettingRules.parseText(it, o.get("value").asText()) }
            if (k == null || v !is SettingRules.Parsed.Ok) null
            else ActionPayload.UpdateSetting(d, k.key, v.canonical, o.get("oldValue").asText())
        }
        else -> null
    }

    const val NOT_EDITABLE = "Bu öneri düzenlenemez."

    /** Duzenlenmis olcu icin sinir kontrolu; kontrol (profil/plan/ayar) yukleri duzenlenemez. */
    fun check(p: ActionPayload): String? = when (p) {
        is ActionPayload.LogMeasurement -> when {
            !p.waistCm.isFinite() || p.waistCm !in BodyLogic.WAIST -> "Bel ${BodyLogic.WAIST.start.toInt()} ile ${BodyLogic.WAIST.endInclusive.toInt()} cm arasında olmalı."
            !p.neckCm.isFinite() || p.neckCm !in BodyLogic.NECK -> "Boyun ${BodyLogic.NECK.start.toInt()} ile ${BodyLogic.NECK.endInclusive.toInt()} cm arasında olmalı."
            p.hipCm != null && (!p.hipCm.isFinite() || p.hipCm !in BodyLogic.HIP) -> "Kalça ${BodyLogic.HIP.start.toInt()} ile ${BodyLogic.HIP.endInclusive.toInt()} cm arasında olmalı."
            else -> null
        }
        is ActionPayload.UpdateProfile, is ActionPayload.EditPlan, is ActionPayload.UpdateSetting -> NOT_EDITABLE
        else -> null
    }
}
