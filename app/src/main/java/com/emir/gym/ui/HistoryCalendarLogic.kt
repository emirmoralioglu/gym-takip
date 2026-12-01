package com.emir.gym.ui

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.WeeklyStats
import com.emir.gym.data.WorkoutEntry
import java.time.LocalDate
import java.time.YearMonth

/** Bir gunun takvim isareti. */
enum class DayMark { NONE, ACTIVITY_ONLY, WORKOUT_LIGHT, WORKOUT_HEAVY }

/** Bir gunun kayit toplamlari. */
data class DayInfo(val entryCount: Int, val activityCount: Int, val tonnage: Double) {
    val total: Int get() = entryCount + activityCount
}

/** Izgarada bir gun hucresi. [clickable] false: gelecek gun. */
data class CalendarCell(val epochDay: Long, val day: Int, val mark: DayMark, val isToday: Boolean, val clickable: Boolean, val info: DayInfo?)

data class MonthSummary(val workoutDays: Int, val tonnage: Double)

/** Gecmis takvimi: ay izgarasi, isaretler, gezinme siniri, ay ozeti. Android'siz; "bugun" disaridan verilir (yerel tarih). */
object HistoryCalendarLogic {
    /** Bu sayida ya da daha cok antrenman kaydi olan gun koyu isaretlenir. */
    const val HEAVY_ENTRY_COUNT = 5

    fun dayInfos(entries: List<WorkoutEntry>, activities: List<ActivityLog>): Map<Long, DayInfo> {
        val e = entries.groupBy { it.epochDay }
        val a = activities.groupBy { it.epochDay }
        return (e.keys + a.keys).associateWith { d ->
            val es = e[d].orEmpty()
            DayInfo(es.size, a[d].orEmpty().size, es.sumOf { WeeklyStats.volume(it) })
        }
    }

    fun markOf(info: DayInfo?): DayMark = when {
        info == null -> DayMark.NONE
        info.entryCount >= HEAVY_ENTRY_COUNT -> DayMark.WORKOUT_HEAVY
        info.entryCount > 0 -> DayMark.WORKOUT_LIGHT
        info.activityCount > 0 -> DayMark.ACTIVITY_ONLY
        else -> DayMark.NONE
    }

    /** Gelecek gunler tiklanamaz; bugun ve oncesi tiklanabilir. */
    fun isClickable(epochDay: Long, todayEpochDay: Long): Boolean = epochDay <= todayEpochDay

    /** Ay izgarasi: her hafta 7 hucre, Pazartesi'den baslar; onceki/sonraki ayin dolgu hucreleri null. */
    fun buildMonth(month: YearMonth, today: LocalDate, infos: Map<Long, DayInfo>): List<List<CalendarCell?>> {
        val lead = month.atDay(1).dayOfWeek.value - 1
        val cells = ArrayList<CalendarCell?>()
        repeat(lead) { cells += null }
        for (d in 1..month.lengthOfMonth()) {
            val date = month.atDay(d)
            val ed = date.toEpochDay()
            val info = infos[ed]
            cells += CalendarCell(ed, d, markOf(info), date == today, isClickable(ed, today.toEpochDay()), info)
        }
        while (cells.size % 7 != 0) cells += null
        return cells.chunked(7)
    }

    /** En eski kayit ayi; kayit yoksa (ya da gelecege yazilmis ise) bu ay. */
    fun earliestMonth(infos: Map<Long, DayInfo>, today: LocalDate): YearMonth {
        val first = infos.keys.minOrNull() ?: return YearMonth.from(today)
        return minOf(YearMonth.from(LocalDate.ofEpochDay(first)), YearMonth.from(today))
    }

    fun canGoNext(shown: YearMonth, today: LocalDate): Boolean = shown < YearMonth.from(today)
    fun canGoPrev(shown: YearMonth, earliest: YearMonth): Boolean = shown > earliest

    /** Gosterilen ayi [earliest, bugunun ayi] araligina sikistirir. */
    fun clampMonth(shown: YearMonth, earliest: YearMonth, today: LocalDate): YearMonth {
        val now = YearMonth.from(today)
        return when {
            shown > now -> now
            shown < earliest -> earliest
            else -> shown
        }
    }

    /** Aydaki antrenman gunu sayisi (yalniz aktivite olan gun sayilmaz) ve toplam tonaj. */
    fun monthSummary(month: YearMonth, infos: Map<Long, DayInfo>): MonthSummary {
        val from = month.atDay(1).toEpochDay()
        val to = month.atEndOfMonth().toEpochDay()
        val inMonth = infos.filterKeys { it in from..to }.values.filter { it.entryCount > 0 }
        return MonthSummary(inMonth.size, inMonth.sumOf { it.tonnage })
    }
}
