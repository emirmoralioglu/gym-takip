package com.emir.gym.reminder

import com.emir.gym.data.ActivityLog
import com.emir.gym.data.WaterTarget

/** Kalici su takibi bildirimi: metin sayilari ve ilerleme (saf, Android'siz). */
object WaterTrackerLogic {
    /** Bildirim dugmelerinin kabul ettigi miktarlar (ml); widget ile ayni. */
    val AMOUNTS = setOf(250, 500)

    fun amountAllowed(ml: Int) = ml in AMOUNTS

    /** [progressMax] 0 ise ilerleme cubugu gosterilmez (hedef yok). */
    data class Display(val loggedMl: Int, val goalMl: Int, val progressMax: Int, val progress: Int)

    fun display(loggedMl: Int, goalMl: Int): Display {
        val logged = loggedMl.coerceAtLeast(0)
        val goal = goalMl.coerceAtLeast(0)
        return if (goal == 0) Display(logged, 0, 0, 0) else Display(logged, goal, goal, minOf(logged, goal))
    }

    /** Gunun su hedefi: temel + kreatin + sauna + yuzme (ust sinirli). */
    fun goalFor(baseMl: Int, creatine: Boolean, epochDay: Long, activities: List<ActivityLog>): Int =
        WaterTarget.forDay(baseMl, creatine, epochDay, activities).totalMl
}
