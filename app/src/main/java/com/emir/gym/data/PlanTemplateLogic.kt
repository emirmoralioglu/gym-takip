package com.emir.gym.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class TemplateNameError { EMPTY, TOO_LONG, RESERVED, TAKEN }

/** Saf kurallar: plan <-> sablon donusumu, ad dogrulama, yedek siniri. */
object PlanTemplateLogic {
    const val MAX_USER_TEMPLATES = 20
    const val MAX_BACKUPS = 5
    const val MAX_NAME = 60
    const val BACKUP_PREFIX = "Önceki plan ("

    private val backupFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

    fun backupName(nowMs: Long, zone: ZoneId): String =
        BACKUP_PREFIX + backupFmt.format(Instant.ofEpochMilli(nowMs).atZone(zone)) + ")"

    fun isBackup(name: String): Boolean = name.startsWith(BACKUP_PREFIX, ignoreCase = true)

    /**
     * Mevcut plani sablona cevirir. lenient = true (otomatik yedek): metin KIRPILMAZ (yalniz guvenlik siniri),
     * sablon "backup" bayragi tasir ve gevsek kuralla dogrulanir. lenient = false (elle kayit): sinirlara KIRPILIR.
     * Sayilar her durumda araliga alinir.
     * Gun satiri olmayan hafta gunu bos "Dinlenme" olur; gunu olmayan hareketler (arayuzde gorunmez) alinmaz.
     */
    fun fromPlan(days: List<PlanDay>, exercises: List<PlanExercise>, lenient: Boolean = false): TemplateData {
        val maxText = if (lenient) PlanTemplateCodec.MAX_LENIENT_TEXT else PlanTemplateCodec.MAX_TEXT
        val maxNote = if (lenient) PlanTemplateCodec.MAX_LENIENT_TEXT else PlanTemplateCodec.MAX_NOTE
        return TemplateData((1..7).map { wd ->
            val d = days.firstOrNull { it.weekday == wd }
                ?: return@map TemplateDay(wd, PlanDayType.DINLENME, "Dinlenme", "", emptyList())
            TemplateDay(
                weekday = wd,
                type = d.type,
                title = d.title.trim().take(maxText).ifBlank { "Gün" },
                note = d.note.take(maxNote),
                exercises = exercises.filter { it.weekday == wd }
                    .sortedWith(compareBy({ it.position }, { it.id }))
                    .filter { it.name.isNotBlank() }
                    .map {
                        TemplateExercise(
                            name = it.name.trim().take(maxText),
                            muscleGroup = if (MuscleGroup.fromKey(it.muscleGroup) != null) it.muscleGroup else "",
                            sets = it.sets.coerceIn(1, PlanTemplateCodec.MAX_SETS),
                            reps = it.targetReps.coerceIn(1, PlanTemplateCodec.MAX_REPS),
                            restSec = it.restSeconds.coerceIn(PlanTemplateCodec.MIN_REST, PlanTemplateCodec.MAX_REST),
                            note = it.note.take(maxNote),
                            posture = it.posture,
                        )
                    },
            )
        }, lenient)
    }

    /** Sablondan plan satirlari; sira 0..n-1 (gun icinde sikisik). */
    fun toPlan(data: TemplateData): Pair<List<PlanDay>, List<PlanExercise>> {
        val days = data.days.sortedBy { it.weekday }
        return days.map { PlanDay(it.weekday, it.title, it.type, it.note) } to
            days.flatMap { d ->
                d.exercises.mapIndexed { i, e ->
                    PlanExercise(
                        weekday = d.weekday, position = i, name = e.name, muscleGroup = e.muscleGroup,
                        sets = e.sets, targetReps = e.reps, restSeconds = e.restSec, note = e.note, posture = e.posture,
                    )
                }
            }
    }

    /** Harf katlamali karsilastirma (I/i/İ/ı ayni harf sayilir). */
    private fun fold(s: String) = ExerciseCatalog.key(s)

    /** Yeni ad ya da yeniden adlandirma icin; selfId verilirse o kayit karsilastirmadan cikarilir. */
    fun checkName(raw: String, existing: List<PlanTemplate>, selfId: Long? = null): TemplateNameError? {
        val n = raw.trim()
        if (n.isEmpty()) return TemplateNameError.EMPTY
        if (n.length > MAX_NAME) return TemplateNameError.TOO_LONG
        if (isBackup(n)) return TemplateNameError.RESERVED
        if (existing.any { it.id != selfId && fold(it.name) == fold(n) }) return TemplateNameError.TAKEN
        return null
    }

    /** Yeni bir yedek eklenecekse silinecek eski yedekler: en yeni (MAX_BACKUPS - 1) kalir. */
    fun backupIdsToDelete(existing: List<PlanTemplate>): List<Long> =
        existing.filter { isBackup(it.name) }
            .sortedWith(compareByDescending<PlanTemplate> { it.createdAt }.thenByDescending { it.id })
            .drop(MAX_BACKUPS - 1)
            .map { it.id }
}

/** Depo soyutlamasi: Room'a baglanmayan birim testler sahte uygulama kullanir. */
interface PlanTemplateStore {
    /** Blok hata verirse yapilan tum yazimlar geri alinir. */
    suspend fun <T> inTransaction(block: suspend () -> T): T
    suspend fun readPlan(): Pair<List<PlanDay>, List<PlanExercise>>
    suspend fun templates(): List<PlanTemplate>
    suspend fun insert(t: PlanTemplate): Long
    suspend fun delete(id: Long): Boolean
    suspend fun rename(id: Long, name: String): Boolean
    suspend fun replacePlan(days: List<PlanDay>, exercises: List<PlanExercise>)
}

sealed interface ApplyOutcome {
    data class Applied(val backupName: String) : ApplyOutcome
    data object SessionActive : ApplyOutcome
    data object Busy : ApplyOutcome
    data object LimitReached : ApplyOutcome
    data class Invalid(val reason: String) : ApplyOutcome
    data class Failed(val reason: String) : ApplyOutcome
}

sealed interface SaveOutcome {
    data class Saved(val id: Long) : SaveOutcome
    data class NameInvalid(val error: TemplateNameError) : SaveOutcome
    data object LimitReached : SaveOutcome
    data object Busy : SaveOutcome
    data class Failed(val reason: String) : SaveOutcome
}

sealed interface EditOutcome {
    data object Done : EditOutcome
    data class NameInvalid(val error: TemplateNameError) : EditOutcome
    data object NotFound : EditOutcome
    data object Busy : EditOutcome
    data class Failed(val reason: String) : EditOutcome
}

/**
 * Sablon islemleri. Hepsi tek bir "mesgul" bayragiyla siralanir (cift dokunusa karsi); planin
 * degismesi tek transaction'dadir. workout_entries'e hicbir yolla dokunmaz.
 */
class PlanTemplateService(
    private val store: PlanTemplateStore,
    private val sessionActive: () -> Boolean,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> get() = _busy

    private suspend fun <T> exclusive(whenBusy: T, block: suspend () -> T): T {
        if (!_busy.compareAndSet(false, true)) return whenBusy
        try { return block() } finally { _busy.value = false }
    }

    /** Sablonu uygular: once mevcut plan "Onceki plan" yedegi olur, sonra plan degisir; hepsi ya da hicbiri. */
    suspend fun apply(data: TemplateData): ApplyOutcome {
        PlanTemplateCodec.validate(data)?.let { return ApplyOutcome.Invalid(it) }
        if (sessionActive()) return ApplyOutcome.SessionActive
        return exclusive(ApplyOutcome.Busy) {
            if (sessionActive()) return@exclusive ApplyOutcome.SessionActive
            try {
                store.inTransaction<ApplyOutcome> {
                    val (days, exs) = store.readPlan()
                    val all = store.templates()
                    val drop = PlanTemplateLogic.backupIdsToDelete(all)
                    if (all.size - drop.size + 1 > PlanTemplateLogic.MAX_USER_TEMPLATES) return@inTransaction ApplyOutcome.LimitReached
                    val now = nowMs()
                    val name = PlanTemplateLogic.backupName(now, zone)
                    store.insert(PlanTemplate(name = name, createdAt = now, json = PlanTemplateCodec.encode(PlanTemplateLogic.fromPlan(days, exs, lenient = true))))
                    drop.forEach { store.delete(it) }
                    val (newDays, newExs) = PlanTemplateLogic.toPlan(data)
                    store.replacePlan(newDays, newExs)
                    ApplyOutcome.Applied(name)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ApplyOutcome.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Mevcut plani kullanici sablonu olarak kaydeder. */
    suspend fun saveCurrent(rawName: String): SaveOutcome = exclusive(SaveOutcome.Busy) {
        try {
            store.inTransaction<SaveOutcome> {
                val all = store.templates()
                PlanTemplateLogic.checkName(rawName, all)?.let { return@inTransaction SaveOutcome.NameInvalid(it) }
                if (all.size >= PlanTemplateLogic.MAX_USER_TEMPLATES) return@inTransaction SaveOutcome.LimitReached
                val (days, exs) = store.readPlan()
                val json = PlanTemplateCodec.encode(PlanTemplateLogic.fromPlan(days, exs))
                SaveOutcome.Saved(store.insert(PlanTemplate(name = rawName.trim(), createdAt = nowMs(), json = json)))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SaveOutcome.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    suspend fun rename(id: Long, rawName: String): EditOutcome = exclusive(EditOutcome.Busy) {
        try {
            store.inTransaction<EditOutcome> {
                val all = store.templates()
                if (all.none { it.id == id }) return@inTransaction EditOutcome.NotFound
                PlanTemplateLogic.checkName(rawName, all, selfId = id)?.let { return@inTransaction EditOutcome.NameInvalid(it) }
                if (store.rename(id, rawName.trim())) EditOutcome.Done else EditOutcome.NotFound
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EditOutcome.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    suspend fun delete(id: Long): EditOutcome = exclusive(EditOutcome.Busy) {
        try {
            if (store.delete(id)) EditOutcome.Done else EditOutcome.NotFound
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EditOutcome.Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}
