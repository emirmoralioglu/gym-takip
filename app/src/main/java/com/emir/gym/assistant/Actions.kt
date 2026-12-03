package com.emir.gym.assistant

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.Meal
import com.emir.gym.data.WaterLog
import com.emir.gym.ui.NutritionUi
import java.time.LocalDate

sealed interface ConfirmResult {
    data class Confirmed(val actionId: Long, val summary: String, val ref: String, val record: String? = null) : ConfirmResult
    /** Daha once onaylanmis (cift dokunus / tekrar): yeni kayit yazilmadi. */
    data class AlreadyConfirmed(val actionId: Long) : ConfirmResult
    data class AlreadyRejected(val actionId: Long) : ConfirmResult
    object NotFound : ConfirmResult
    data class Failed(val message: String) : ConfirmResult
}

/** Onay bekleyen onerilerin deposu. confirm: durum gecisi ve kayit yazimi tek atomik islemdir. */
interface ActionStore {
    suspend fun insert(payload: ActionPayload, now: Long): Long
    /** [apply] yalnizca PENDING -> CONFIRMED gecisini kazanan cagrida, ayni islem icinde calisir; hata atarsa gecis geri alinir. */
    suspend fun confirm(id: Long, apply: suspend (ActionPayload) -> String): ConfirmResult
    suspend fun reject(id: Long): Boolean
}

/** Dogrulanmis oneriyi mevcut tablolara yazar; kaydin referansini doner. */
fun interface RecordWriter {
    suspend fun write(p: ActionPayload): String

    /** Yazmadan ONCE cagrilir (ayni islemde); rekor kirilacaksa kisa bilgi metni, yoksa null. */
    suspend fun recordNote(p: ActionPayload): String? = null

    /** Onay islemi COMMIT EDILDIKTEN sonra cagrilir (yan etkiler: widget yenileme). Hata onayi etkilemez. */
    suspend fun afterCommit(p: ActionPayload) {}
}

/** Onay: durum gecisi + yazim tek atomik islemde; [edited] verilirse yazilan kayit odur (ActionRef'e islenir). */
suspend fun ActionStore.confirmRecording(id: Long, writer: RecordWriter, edited: ActionPayload? = null): ConfirmResult {
    var note: String? = null
    var applied: ActionPayload? = null
    val r = confirm(id) { orig ->
        val p = if (edited != null) { require(orig.type == edited.type) { "tur degisemez" }; edited } else orig
        applied = p
        note = writer.recordNote(p)
        val ref = writer.write(p)
        if (edited != null) ActionRef.withEdit(ref, p) else ref
    }
    if (r is ConfirmResult.Confirmed) applied?.let { p ->
        try { writer.afterCommit(p) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* yan etki en iyi cabadir */ }
    }
    return if (r is ConfirmResult.Confirmed) r.copy(summary = edited?.let { ToolValidator.describe(it) } ?: r.summary, record = note) else r
}

class TrackingRecordWriter(
    private val dao: com.emir.gym.data.TrackingDao,
    private val workout: com.emir.gym.data.WorkoutDao? = null,
) : RecordWriter {
    private fun rows(p: ActionPayload.LogWorkout, custom: List<com.emir.gym.data.CustomExercise>): List<com.emir.gym.data.WorkoutEntry> {
        val group = com.emir.gym.data.ExerciseCatalog.groupOfName(p.exercise, custom)?.name.orEmpty()
        // Her set ayri, tek setlik satir: gun klasoru plan satirlariyla ayni modelde eslestirir.
        return List(p.sets) { com.emir.gym.data.WorkoutEntry(0, p.epochDay, p.exercise, 1, p.reps, p.weightKg, p.note, group) }
    }

    override suspend fun recordNote(p: ActionPayload): String? {
        if (p !is ActionPayload.LogWorkout || workout == null) return null
        val first = rows(p, emptyList()).first()
        val r = com.emir.gym.data.Records.check(workout.getAll(), first) ?: return null
        return buildString {
            append("Yeni rekor: ${r.exercise}")
            if (r.weightBroken) append(", en ağır ${NutritionUi.grams(r.weightKg)} kg")
            if (r.oneRmBroken) append(", tahmini 1RM ${NutritionUi.grams(r.oneRm)} kg")
        }
    }

    override suspend fun write(p: ActionPayload): String = when (p) {
        is ActionPayload.LogWorkout -> {
            val w = checkNotNull(workout) { "antrenman yazici yok" }
            "workout:" + w.insertAllReturningIds(rows(p, w.getCustom())).joinToString(",")
        }
        is ActionPayload.AddMeal -> "meal:" + dao.upsertMeal(
            Meal(0, p.epochDay, p.mealType, p.description, p.proteinG, p.calories, p.carbsG, p.fatG)
        )
        is ActionPayload.AddWater -> "water:" + dao.upsertWater(WaterLog(0, p.epochDay, p.ml))
        is ActionPayload.LogWeight -> { dao.upsertBodyWeight(BodyWeight(p.epochDay, p.kg)); "weight:${p.epochDay}" }
        is ActionPayload.LogActivity -> "activity:" + dao.upsertActivity(
            ActivityLog(0, p.epochDay, p.activity, p.minutes, p.distanceM, p.note)
        )
        // Olcu, profil, plan ve ayar yazimi WriteToolsWriter'dadir; bu yazici onlari bilmez (sessizce basari gostermez).
        is ActionPayload.LogMeasurement, is ActionPayload.UpdateProfile, is ActionPayload.EditPlan, is ActionPayload.UpdateSetting,
        is EditRecord, is DeleteRecord ->
            throw IllegalStateException("bu tur icin yazici yok: ${p.type}")
    }
}

/**
 * Guvenli onay: kayit hatalari ConfirmResult.Failed olur (oneri PENDING'e doner, islem geri alinir). Duzeltme/silme onerisinde
 * kayit arada degismis ya da silinmisse ([RecordStale]) islem geri alindiktan sonra oneri REDDEDILIR (artik gecersizdir).
 */
suspend fun ActionStore.confirmSafely(id: Long, writer: RecordWriter): ConfirmResult = try {
    confirmRecording(id, writer)
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: RecordStale) {
    try { reject(id) } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { /* oneri PENDING kalir; yine de hicbir sey yazilmadi */ }
    ConfirmResult.Failed(e.message ?: RecordText.STALE)
} catch (e: WriteRejected) {
    ConfirmResult.Failed(e.message ?: "Uygulanamadı.")
} catch (e: Exception) {
    ConfirmResult.Failed("Kaydedilemedi.")
}

data class ToolOutcome(val text: String, val isError: Boolean, val actionId: Long? = null, val written: Boolean = false)

/**
 * Arac yurutucu. Yazma araclari varsayilan olarak ONERI uretir (veritabanina yazilmaz);
 * 'otomatik ekle' aciksa ayni onay yolundan hemen yazilir. Okuma araclari mevcut mantiktan beslenir.
 */
class ToolExecutor(
    private val store: ActionStore,
    private val writer: RecordWriter,
    private val readData: suspend () -> AssistantData,
    private val autoAdd: () -> Boolean,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Bu kullanici mesajinda uretilen duzeltme/silme onerileri ('tur:id'); mesaj basina en cok [RecordLimits.MAX_CARDS_PER_TURN]. */
    private val turnChanges = LinkedHashSet<String>()

    /** Yeni kullanici mesaji basladi (motor cagirir): duzeltme/silme kart sayaci sifirlanir. */
    fun beginTurn() { turnChanges.clear() }

    suspend fun run(call: ToolCall): ToolOutcome {
        val args = ToolValidator.parseArgs(call.argsJson) ?: return ToolOutcome("Hata: araç argümanları geçerli bir JSON nesnesi değil.", true)
        val t = today()
        return when (call.name) {
            ToolDefs.GET_TODAY_PLAN -> ToolOutcome(AssistantContext.todayPlan(t, readData()), false)
            ToolDefs.GET_DAY_SUMMARY -> {
                val n = args.get("date")
                val day = if (n == null || n.isNull || (n.isTextual && n.asText().isBlank())) t else try {
                    LocalDate.parse(n.asText().trim())
                } catch (e: Exception) { return ToolOutcome("Hata: tarih YYYY-MM-DD biçiminde olmalı.", true) }
                if (day.isAfter(t)) ToolOutcome("Hata: gelecek tarih için özet yok.", true)
                else ToolOutcome(AssistantContext.daySummary(day, readData()), false)
            }
            in ReadTools.NAMES -> {
                val r = ReadTools.run(call.name, args, t, readData()) ?: return ToolOutcome("Hata: bilinmeyen araç.", true)
                ToolOutcome(r.text, r.isError)
            }
            in ToolDefs.WRITE_TOOLS -> write(call.name, args, t)
            else -> ToolOutcome("Hata: bilinmeyen araç.", true)
        }
    }

    private suspend fun write(name: String, args: com.fasterxml.jackson.databind.JsonNode, today: LocalDate): ToolOutcome {
        val data = if (name in ToolDefs.NEEDS_CONTEXT) {
            try { readData() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                return ToolOutcome("Hata: uygulama verisi okunamadı.", true)
            }
        } else null
        val payload = when (val v = ToolValidator.validate(name, args, today, data)) {
            is Validation.Invalid -> return ToolOutcome(v.message, true)
            is Validation.Ok -> v.payload
        }
        val summary = ToolValidator.describe(payload)
        val changeKey = when (payload) {
            is EditRecord -> "${payload.kind.key}:${payload.recordId}"
            is DeleteRecord -> "${payload.kind.key}:${payload.recordId}"
            else -> null
        }
        if (changeKey != null) {
            if (changeKey in turnChanges) return ToolOutcome("Hata: bu kayıt için bu mesajda zaten bir öneri hazırlandı.", true)
            if (turnChanges.size >= RecordLimits.MAX_CARDS_PER_TURN) {
                return ToolOutcome(
                    "Hata: bir mesajda en çok ${RecordLimits.MAX_CARDS_PER_TURN} düzeltme/silme önerisi hazırlanır. Kalanlar için kullanıcıdan ayrı bir mesaj iste; çok sayıda kayıt için uygulamadaki Geçmiş ekranını öner.",
                    true,
                )
            }
        }
        val id = try { store.insert(payload, now()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            return ToolOutcome("Hata: öneri oluşturulamadı.", true)
        }
        if (changeKey != null) turnChanges += changeKey
        // Profil, plan, ayar ve kayit duzeltme/silme 'otomatik ekle' ACIK olsa bile her zaman onay karti ister.
        if (!ToolDefs.autoApplies(name)) {
            return ToolOutcome("Öneri kullanıcı onayına sunuldu (henüz uygulanmadı; kullanıcı onaylamalı): $summary", false, id)
        }
        if (!autoAdd()) {
            return ToolOutcome("Öneri kullanıcı onayına sunuldu (henüz kaydedilmedi): $summary", false, id)
        }
        return when (val r = confirm(id)) {
            is ConfirmResult.Confirmed -> ToolOutcome("Eklendi: $summary" + (r.record?.let { " ($it)" } ?: ""), false, id, written = true)
            is ConfirmResult.AlreadyConfirmed -> ToolOutcome("Eklendi: $summary", false, id, written = true)
            else -> ToolOutcome("Otomatik eklenemedi; öneri kullanıcı onayına sunuldu (henüz kaydedilmedi): $summary", false, id)
        }
    }

    suspend fun confirm(id: Long): ConfirmResult = store.confirmSafely(id, writer)
}
