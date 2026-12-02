package com.emir.gym.widget

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.ActivityType
import com.emir.gym.data.BodyWeight
import com.emir.gym.data.Meal
import com.emir.gym.data.NutritionGoals
import com.emir.gym.data.NutritionLogic
import com.emir.gym.data.PlanDay
import com.emir.gym.data.PlanDayType
import com.emir.gym.data.PlanExercise
import com.emir.gym.data.PlanLogic
import com.emir.gym.data.WaterLog
import com.emir.gym.data.WaterTarget
import com.emir.gym.data.WorkoutEntry
import com.emir.gym.workout.SessionState
import com.emir.gym.workout.WorkoutModeCore
import java.time.LocalDate

/** Widget'in gosterdigi bugunun plani. */
sealed interface WidgetPlan {
    /** Planda bugun yok ya da dinlenme gunu. */
    data object Rest : WidgetPlan

    /** Yuzme gunu; [minutes] o gun kaydedilen toplam yuzme dakikasi (kayit yoksa null). */
    data class Swim(val title: String, val minutes: Int?) : WidgetPlan

    /**
     * Agirlik gunu. [doneSets]/[plannedSets] set ilerlemesi (hareket basina planlananla sinirli);
     * [next] henuz tamamlanmayan ilk hareket (hepsi tamamsa null).
     */
    data class Lift(
        val title: String,
        val exerciseCount: Int,
        val plannedSets: Int,
        val doneSets: Int,
        val next: String?,
    ) : WidgetPlan {
        val allDone: Boolean get() = exerciseCount > 0 && next == null
    }
}

/** Widget'taki antrenman dugmesi: gizli / baslat / acik (set bilgisiyle) + bitir. */
sealed interface WorkoutButton {
    data object Hidden : WorkoutButton
    data object Start : WorkoutButton
    /** [setNumber]/[totalSets] siradaki set; ikisi de null = bilinmiyor; [allDone] hareketler bitti. */
    data class Active(val setNumber: Int?, val totalSets: Int?, val allDone: Boolean) : WorkoutButton
}

data class WidgetState(
    val date: LocalDate,
    val weekday: Int,
    val plan: WidgetPlan,
    val waterMl: Int,
    val waterGoalMl: Int,
    val proteinG: Double,
    /** Protein alt hedefi (g); kilo bilinmiyorsa null. */
    val proteinTargetG: Double?,
    /** Dinlenme sayaci bitis zamani (ms); sayac yoksa ya da bittiyse null. */
    val restEndAtMs: Long?,
    val workout: WorkoutButton = WorkoutButton.Hidden,
) {
    /** Dokununca acilacak gun klasoru (1..7); dinlenme gununde null (ana ekran). */
    val openWeekday: Int? get() = if (plan is WidgetPlan.Rest) null else weekday
}

/** Widget durumu hesabi: Android/Glance'tan bagimsiz, saf. */
object WidgetLogic {
    const val CLICK_WINDOW_MS = 1_000L

    /** Widget su dugmelerinin kabul ettigi miktarlar (ml). */
    val WATER_AMOUNTS = setOf(250, 500)

    fun compute(
        today: LocalDate,
        nowMs: Long,
        planDays: List<PlanDay>,
        planExercises: List<PlanExercise>,
        entries: List<WorkoutEntry>,
        activities: List<ActivityLog>,
        meals: List<Meal>,
        water: List<WaterLog>,
        weights: List<BodyWeight>,
        goals: NutritionGoals,
        creatine: Boolean,
        restEndAtMs: Long?,
        session: SessionState? = null,
    ): WidgetState {
        val epoch = today.toEpochDay()
        val dayPlan = PlanLogic.planFor(today, planDays, planExercises)
        val plan: WidgetPlan = when (dayPlan?.day?.type) {
            null, PlanDayType.DINLENME -> WidgetPlan.Rest
            PlanDayType.YUZME -> {
                val swims = activities.filter { it.epochDay == epoch && it.type == ActivityType.YUZME }
                WidgetPlan.Swim(dayPlan.day.title, swims.takeIf { it.isNotEmpty() }?.sumOf { it.minutes })
            }
            PlanDayType.AGIRLIK -> {
                val progress = dayPlan.exercises.map { it to PlanLogic.exerciseProgress(it, today, entries) }
                WidgetPlan.Lift(
                    title = dayPlan.day.title,
                    exerciseCount = progress.size,
                    plannedSets = progress.sumOf { (_, p) -> p.plannedSets },
                    doneSets = progress.sumOf { (_, p) -> minOf(p.doneSets, p.plannedSets) },
                    next = progress.firstOrNull { (_, p) -> !p.complete }?.first?.name,
                )
            }
        }
        val n = NutritionLogic.daily(today, meals, water, goals, weights)
        return WidgetState(
            date = today,
            weekday = today.dayOfWeek.value,
            plan = plan,
            waterMl = n.waterMl,
            waterGoalMl = WaterTarget.forDay(goals.waterMl, creatine, epoch, activities).totalMl,
            proteinG = n.proteinG,
            proteinTargetG = n.proteinRange?.start,
            restEndAtMs = restEndAtMs?.takeIf { it > nowMs },
            workout = workoutButton(
                plan, session, nowMs, epoch,
                dayPlan?.exercises?.let { WorkoutModeCore.next(it, entries, session?.epochDay ?: epoch, session?.skipped.orEmpty()) },
            ),
        )
    }

    /**
     * Antrenman dugmesi: aktif oturum varsa 'Active' (hangi gun olursa olsun, bitirilebilsin); yoksa yalniz
     * bugun hareketli bir AGIRLIK gunuyse 'Start'; yuzme/dinlenme gununde gizli. Suresi dolan oturum aktif sayilmaz.
     */
    fun workoutButton(plan: WidgetPlan, session: SessionState?, nowMs: Long, today: Long, next: WorkoutModeCore.Next?): WorkoutButton {
        if (session != null && session.active && !WorkoutModeCore.shouldAutoEnd(session, nowMs, today)) {
            return when (next) {
                is WorkoutModeCore.Next.Pending -> WorkoutButton.Active(next.ready.setNumber, next.ready.totalSets, false)
                WorkoutModeCore.Next.AllDone -> WorkoutButton.Active(null, null, true)
                else -> WorkoutButton.Active(null, null, false)
            }
        }
        return if (plan is WidgetPlan.Lift && plan.exerciseCount > 0) WorkoutButton.Start else WorkoutButton.Hidden
    }

    /** 0..1 oran; hedef yoksa ya da gecersizse 0. */
    fun ratio(value: Double, goal: Double?): Float {
        if (goal == null || goal <= 0.0 || value.isNaN()) return 0f
        return (value / goal).coerceIn(0.0, 1.0).toFloat()
    }

    /** Hizli cift dokunusa karsi: onceki kabulden [windowMs] icindeki dokunus reddedilir. */
    fun clickAllowed(lastAcceptedMs: Long?, nowMs: Long, windowMs: Long = CLICK_WINDOW_MS): Boolean =
        lastAcceptedMs == null || nowMs - lastAcceptedMs !in 0 until windowMs
}
