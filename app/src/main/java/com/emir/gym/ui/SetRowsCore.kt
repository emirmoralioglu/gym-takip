package com.emir.gym.ui

import com.emir.gym.data.FormResult
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Cekirdegin disariya ihtiyaci: kayit okuma/yazma/silme ve kullaniciya mesaj (Android'siz test icin arayuz). */
interface SetGateway {
    fun entries(): List<WorkoutEntry>?
    suspend fun deleteEntry(e: WorkoutEntry)

    /** Duzenlenmis kaydi yazar (ve rekor bildirimini yapar). */
    suspend fun writeEdited(e: WorkoutEntry, id: Long)
    fun error(msg: String)
    fun notice(n: SetNotice)
}

enum class SetNotice { BUSY, NOT_LOADED, NOT_SINGLE }

/**
 * Gun klasorunun set satirlari: satir durumu, bekleyen duzenleme isleri, silinen kayit id'leri ve
 * ekstra satir silme. Android'e bagimli degildir; GymViewModel kullanir, birim testleri sahte [SetGateway] ile surer.
 */
class SetRowsCore(
    private val scope: CoroutineScope,
    private val gw: SetGateway,
    private val debounceMs: Long = 700L,
) {
    val rows = MutableStateFlow<Map<RowKey, RowState>>(emptyMap())
    internal val pendingRows = mutableSetOf<RowKey>()
    internal val editJobs = mutableMapOf<RowKey, Job>()

    /** Silinen kayit id'leri: akis henuz guncellenmediyse bile yeniden bir satira baglanmaz. */
    internal val deletedIds = mutableSetOf<Long>()

    /** Silme/yeniden numaralandirma suren (planId, epochDay) kapsamlari: bu sirada isaretleme yapilmaz. */
    internal val busyScopes = mutableSetOf<Pair<Long, Long>>()
    internal var lastSync: Pair<LocalDate, List<PlanExercise>>? = null

    /** Klasor acilinca / plan degisince: o tarihin mevcut kayitlarindan satirlari yeniden kurar. */
    fun syncRows(date: LocalDate, plan: List<PlanExercise>) {
        lastSync = date to plan
        // Yazma surerken liste henuz guncel olmayabilir; bitince yeniden kurulur.
        if (pendingRows.isNotEmpty()) return
        val all = gw.entries() ?: return
        rows.update { FolderLogic.reconcile(it, plan, date.toEpochDay(), all, deletedIds) }
    }

    fun addExtraSet(plan: PlanExercise, epochDay: Long) {
        rows.update { m ->
            val next = (m.keys.filter { it.planId == plan.id && it.epochDay == epochDay }.maxOfOrNull { it.index } ?: -1) + 1
            m + (RowKey(plan.id, epochDay, next) to RowState("", plan.targetReps.toString()))
        }
    }

    /**
     * Plan set sayisinin otesindeki (ekstra) satiri siler; kalan satirlar yeniden numaralanir.
     * [expectedEntryId]: dokunma anindaki satirin kayit kimligi; satir arada degistiyse (eski kompozisyondan
     * kalan tik, sira kaymasi) silme yapilmaz. Isaretli satirda bagli tek setlik kayit toggleSet(done=false)
     * ile ayni guvenlik kaliniyla silinir; toplu kayit asla silinmez. Plan satirlari silinmez.
     */
    fun removeExtraSet(key: RowKey, plan: PlanExercise, expectedEntryId: Long?) {
        val scopeKey = key.planId to key.epochDay
        val all = gw.entries()
        val bulk = all?.let { FolderLogic.bulkSets(it, plan.name, key.epochDay) } ?: 0
        if (!FolderLogic.isExtraRow(key.index, plan.sets, bulk)) return
        val row = rows.value[key]
        if (row?.entryId != expectedEntryId) return
        if (scopeKey in busyScopes || pendingRows.any { it.planId == key.planId && it.epochDay == key.epochDay }) {
            gw.notice(SetNotice.BUSY)
            return
        }
        when (val d = FolderLogic.removeDecision(row, all, key.epochDay, plan)) {
            FolderLogic.RemoveDecision.Missing -> Unit
            FolderLogic.RemoveDecision.NotLoaded -> gw.notice(SetNotice.NOT_LOADED)
            // Toplu kayit asla silinmez; satirin baglantisi da elle koparilmaz.
            FolderLogic.RemoveDecision.NotSingle -> gw.notice(SetNotice.NOT_SINGLE)
            FolderLogic.RemoveDecision.RowOnly -> dropRow(key)
            is FolderLogic.RemoveDecision.DeleteEntryAndRow -> {
                val id = d.entry.id
                val pendingEdit = editJobs.remove(key)
                deletedIds += id
                pendingRows += key
                busyScopes += scopeKey
                scope.launch {
                    try {
                        pendingEdit?.cancelAndJoin()
                        gw.deleteEntry(d.entry)
                        dropRow(key)
                    } catch (e: CancellationException) {
                        deletedIds -= id
                        throw e
                    } catch (e: Exception) {
                        deletedIds -= id
                        gw.error("Silinemedi: ${e.message ?: "bilinmeyen hata"}")
                    } finally {
                        pendingRows -= key
                        busyScopes -= scopeKey
                        lastSync?.let { (dt, p) -> syncRows(dt, p) }
                    }
                }
            }
        }
    }

    /** Satiri kaldirir, sonraki satirlari kaydirir; bekleyen duzenleme anahtarlari da ayni kaydirmayi alir. */
    internal fun dropRow(key: RowKey) {
        val shifted = editJobs.entries.mapNotNull { (k, j) -> FolderLogic.shiftedKey(k, key)?.let { it to j } }
        editJobs.clear()
        editJobs.putAll(shifted)
        rows.update { FolderLogic.removeRow(it, key) }
    }

    /** Set satirinin metnini degistirir; set tamamsa kisa bir bekleyisten sonra kaydi gunceller. */
    fun editRow(key: RowKey, plan: PlanExercise, kg: String, reps: String) {
        val row = rows.value[key] ?: return
        val next = row.copy(kg = kg, reps = reps)
        rows.update { it + (key to next) }
        val id = row.entryId ?: return
        editJobs[key]?.cancel()
        editJobs[key] = scope.launch {
            delay(debounceMs)
            try {
                // Bekleme sirasinda geri alindi/silindiyse ya da satirin baglantisi degistiyse hicbir sey yazilmaz.
                // Baska bir satir silinip siralar kaydiysa satir kayit kimliginden yeniden bulunur.
                val rowKey = rows.value.entries.firstOrNull { it.value.entryId == id && it.key.planId == key.planId && it.key.epochDay == key.epochDay }?.key
                    ?: return@launch
                if (id in deletedIds) return@launch
                val old = gw.entries()?.firstOrNull { it.id == id }
                when (val r = FolderLogic.editedEntry(old, rowKey.epochDay, plan, next)) {
                    is FormResult.Error -> {
                        gw.error(r.message)
                        // Gecersiz metin satirda kalmasin: kayittaki degere geri don.
                        if (old != null && FolderLogic.isBoundTo(old, rowKey.epochDay, plan)) {
                            rows.update { m ->
                                if (m[rowKey]?.entryId == id) m + (rowKey to RowState(FolderLogic.kgText(old.weightKg), old.reps.toString(), id)) else m
                            }
                        }
                    }
                    is FormResult.Ok -> gw.writeEdited(r.entry, id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gw.error("Kaydedilemedi: ${e.message ?: "bilinmeyen hata"}")
            }
        }
    }
}
