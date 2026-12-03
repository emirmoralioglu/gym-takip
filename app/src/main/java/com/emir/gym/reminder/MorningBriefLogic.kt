package com.emir.gym.reminder

import com.emir.gym.assistant.AssistantContext
import com.emir.gym.data.ActivityLog
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.DayStatus
import com.emir.gym.data.Meal
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.NutritionLogic
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.PlanLogic
import com.emir.gym.data.TokenStore
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WaterTarget
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.ui.FolderLogic
import java.time.LocalDate

/** Sabah brifingi girdisi: DB/ayarlardan alinmis tek anlik goruntu. */
data class BriefInput(
    val today: LocalDate,
    val planDays: List<PlanDay>,
    val planExercises: List<PlanExercise>,
    val entries: List<WorkoutEntry>,
    val activities: List<ActivityLog>,
    val meals: List<Meal>,
    val water: List<WaterLog>,
    val weights: List<BodyWeight>,
    val goals: NutritionGoals,
    val creatine: Boolean,
)

/** [title] kisa baslik; [lines] BigText satirlari. */
data class BriefContent(val title: String, val lines: List<String>) {
    val publicTitle: String get() = MorningBriefLogic.PUBLIC_TITLE
    val body: String get() = lines.joinToString("\n")
}

/** Kural tabanli sabah brifingi (saf, Android'siz, ag/yapay zeka yok). Eksik veri uydurulmaz. */
object MorningBriefLogic {
    const val PUBLIC_TITLE = "Günaydın · bugünün özeti hazır"
    /** Dunku su, hedefin bu oraninin altindaysa belirtilir. */
    const val WATER_FLOOR = 0.70

    fun compose(i: BriefInput): BriefContent {
        val plan = PlanLogic.planFor(i.today, i.planDays, i.planExercises)
        val dayName = AssistantContext.dayName(i.today)
        val title = when (plan?.day?.type) {
            PlanDayType.AGIRLIK -> "Günaydın · Bugün ${plan.day.title}"
            PlanDayType.YUZME -> "Günaydın · Bugün yüzme günü"
            else -> "Günaydın · Bugün dinlenme günü"
        }
        val lines = ArrayList<String>()

        // (a) bugunun plani
        val est = FolderLogic.estimateMinutes(plan?.day, plan?.exercises.orEmpty())
        lines += when (plan?.day?.type) {
            PlanDayType.AGIRLIK -> buildList {
                add(dayName); add(plan.day.title)
                if (plan.exercises.isNotEmpty()) add("${plan.exercises.size} hareket")
                if (est != null) add("~$est dk")
            }.joinToString(" · ")
            PlanDayType.YUZME -> "Yüzme günü" + (est?.let { " · ~$it dk" } ?: "")
            else -> "Dinlenme günü"
        }

        // (b) hafta ilerlemesi
        val wp = PlanLogic.weekProgress(i.today, i.today, i.planDays, i.entries, i.activities)
        if (wp.plannedWeightDays > 0 || wp.plannedSwimDays > 0) {
            lines += "Bu hafta: " + buildList {
                if (wp.plannedWeightDays > 0) add("${wp.doneWeightDays}/${wp.plannedWeightDays} antrenman")
                if (wp.plannedSwimDays > 0) add("${wp.doneSwimDays}/${wp.plannedSwimDays} yüzme")
            }.joinToString(", ")
        }

        // (c) bugunun hedefleri
        val today = i.today.toEpochDay()
        val goal = WaterTarget.forDay(i.goals.waterMl, i.creatine, today, i.activities)
        lines += "Su hedefi ~${goal.totalMl} ml (sauna/yüzmeyle artar)"
        val range = i.goals.withEffectiveWeight(i.weights, today).proteinRange()
        lines += if (range == null) "Protein hedefi için kilo ekle" else "Protein hedefi ${range.start.toInt()}–${range.endInclusive.toInt()} g"

        // (d) dunun eksikleri
        lines += yesterday(i)
        return BriefContent(title, lines)
    }

    private fun yesterday(i: BriefInput): List<String> {
        val y = i.today.minusDays(1)
        val yd = y.toEpochDay()
        val out = ArrayList<String>()
        val n = NutritionLogic.daily(y, i.meals, i.water, i.goals, i.weights)
        val hasMeals = i.meals.any { it.epochDay == yd }
        val missed = PlanLogic.weekProgress(y, i.today, i.planDays, i.entries, i.activities)
            .days.firstOrNull { it.date == y }?.status == DayStatus.KACIRILDI
        if (missed) out += "Dün planlı antrenman kaydı yok"
        if (!hasMeals) out += "Dün öğün kaydı yok"
        else {
            val r = n.proteinRange
            if (r != null && n.proteinG < r.start) out += "Dün protein ${Math.round(n.proteinG)} g (hedef ≥ ${Math.round(r.start)})"
        }
        val goalMl = WaterTarget.forDay(i.goals.waterMl, i.creatine, yd, i.activities).totalMl
        if ((hasMeals || n.waterMl > 0) && goalMl > 0 && n.waterMl < goalMl * WATER_FLOOR) {
            out += "Dün su ${n.waterMl}/$goalMl ml (hedefin %70'inin altında)"
        }
        if (out.isEmpty()) out += "Dünden eksik görünmüyor"
        return out
    }

    private val lock = Any()

    /**
     * Ayni gune ikinci gosterim korumasi: [epochDay] icin gosterim henuz sahiplenilmediyse sahiplenir (true).
     * Gosterim basarisiz olursa [release] ile birakilir.
     */
    fun claim(store: TokenStore, epochDay: Long): Boolean = synchronized(lock) {
        if (store.last() == epochDay) false else { store.put(epochDay); true }
    }

    fun release(store: TokenStore, epochDay: Long) = synchronized(lock) {
        if (store.last() == epochDay) store.clear()
    }
}
