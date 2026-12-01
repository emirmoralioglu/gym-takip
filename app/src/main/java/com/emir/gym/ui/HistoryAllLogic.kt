package com.emir.gym.ui

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.EntryForm
import com.emir.gym.data.ExerciseCatalog
import com.emir.gym.data.FormResult
import com.emir.gym.data.WeeklyStats
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate

/** Tum Gecmis'te bir gun: o tarihin antrenman ve aktivite kayitlari. */
data class HistoryDay(val epochDay: Long, val entries: List<WorkoutEntry>, val activities: List<ActivityLog>) {
    val date: LocalDate get() = LocalDate.ofEpochDay(epochDay)
    /** 1 = Pazartesi ... 7 = Pazar. */
    val weekday: Int get() = date.dayOfWeek.value
    val tonnage: Double get() = entries.sumOf { WeeklyStats.volume(it) }
}

data class HistoryMonth(val year: Int, val month: Int, val days: List<HistoryDay>)

/** "Gunu sil" onayinda gosterilen sayilar. */
data class DaySummary(val entryCount: Int, val activityCount: Int) {
    val isEmpty: Boolean get() = entryCount == 0 && activityCount == 0
}

sealed interface DayDeleteDecision {
    data object Proceed : DayDeleteDecision
    data class Mismatch(val actual: DaySummary) : DayDeleteDecision
}

/** Tum kayitlar ekrani: gruplama, arama, duzenleme dogrulama. Android'siz. */
object HistoryAllLogic {
    /** Hareket adina gore harf katlamali eslesme; bos sorgu hepsini alir. */
    fun matches(exercise: String, query: String): Boolean {
        val q = ExerciseCatalog.key(query)
        return q.isEmpty() || ExerciseCatalog.key(exercise).contains(q)
    }

    /**
     * Tum kayitlari gune ve aya gruplar (en yeni basta). Hafta gunu filtresi yoktur.
     * Arama varsa yalnizca eslesen antrenman kayitlari gosterilir (aktivitelerin hareket adi yoktur).
     */
    fun group(entries: List<WorkoutEntry>, activities: List<ActivityLog>, query: String = ""): List<HistoryMonth> {
        val searching = ExerciseCatalog.key(query).isNotEmpty()
        val e = entries.filter { matches(it.exercise, query) }.groupBy { it.epochDay }
        val a = if (searching) emptyMap() else activities.groupBy { it.epochDay }
        val days = (e.keys + a.keys).sortedDescending().map { d ->
            HistoryDay(d, e[d].orEmpty().sortedBy { it.id }, a[d].orEmpty().sortedBy { it.id })
        }
        return days.groupBy { it.date.year to it.date.monthValue }.map { (ym, list) -> HistoryMonth(ym.first, ym.second, list) }
    }

    /** Bir gunun silinecek satir sayilari (silmeden once gosterilir). */
    fun daySummary(epochDay: Long, entries: List<WorkoutEntry>, activities: List<ActivityLog>): DaySummary =
        DaySummary(entries.count { it.epochDay == epochDay }, activities.count { it.epochDay == epochDay })

    /** Arama aciksa kartta yalniz eslesen kayitlar gorunur; o durumda "Gunu sil" sunulmaz. */
    fun canDeleteDay(query: String): Boolean = ExerciseCatalog.key(query).isEmpty()

    /**
     * Silme aninda karar: onayda gosterilen sayilar ve isaretlenen id'ler gercek (DB) durumla
     * birebir uyusmuyorsa silinmez (arada kayit eklenmis/silinmis).
     */
    fun decideDayDelete(
        expected: DaySummary, markedIds: Set<Long>, actualIds: Set<Long>, actualActivities: Int,
    ): DayDeleteDecision {
        val actual = DaySummary(actualIds.size, actualActivities)
        return if (actualIds == markedIds && actual == expected) DayDeleteDecision.Proceed else DayDeleteDecision.Mismatch(actual)
    }

    /** "Bench press 3×8 @ 60" (kg 0 ise "@" yok). */
    fun entryLabel(e: WorkoutEntry): String {
        val kg = if (e.weightKg > 0.0) " @ ${FolderLogic.kgText(e.weightKg)}" else ""
        return "${ExerciseCatalog.displayName(e.exercise)} ${e.sets}×${e.reps}$kg"
    }

    const val FUTURE_DATE_ERROR = "Gelecek bir tarih seçilemez"

    /**
     * Duzenleme dogrulamasi: EntryForm sinirlari + gelecek tarih reddi.
     * Hareket adi degistiyse (secilmediyse) kas grubu temizlenir; katalogdan okurken bulunur.
     */
    fun validateEdit(
        original: WorkoutEntry, newEpochDay: Long, todayEpochDay: Long,
        exercise: String, sets: String, reps: String, kg: String, note: String,
        pickedGroup: String? = null,
    ): FormResult {
        if (newEpochDay > todayEpochDay) return FormResult.Error(FUTURE_DATE_ERROR)
        val sameName = ExerciseCatalog.key(exercise) == ExerciseCatalog.key(original.exercise)
        val group = pickedGroup ?: if (sameName) original.muscleGroup else ""
        return EntryForm.parse(original.id, newEpochDay, exercise, sets, reps, kg, note, group)
    }
}
