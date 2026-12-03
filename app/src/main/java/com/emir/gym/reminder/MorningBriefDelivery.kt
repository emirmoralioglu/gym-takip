package com.emir.gym.reminder

import android.content.Context
import android.util.Log
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.SettingsStore
import com.emir.gym.data.TokenStore
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/** Gunun brifingi hangi gun gosterildi (SharedPreferences; sema degismez). */
class PrefsBriefDayStore(ctx: Context) : TokenStore {
    private val p = ctx.getSharedPreferences("morning_brief", Context.MODE_PRIVATE)
    override fun last(): Long? = if (p.contains("day")) p.getLong("day", 0L) else null
    override fun put(token: Long) { p.edit().putLong("day", token).commit() }
    override fun clear() { p.edit().remove("day").commit() }
}

/** Sabah brifingi: veriyi okur, icerigi saf mantikla uretir, bildirimi (gunde en cok bir kez) gosterir. */
object MorningBriefDelivery {
    private const val TAG = "MorningBriefDelivery"

    /** Bugunun icerigi (bildirim ve 'Onizle' ayni yolu kullanir). */
    suspend fun content(ctx: Context, today: LocalDate): BriefContent {
        val db = AppDatabase.get(ctx)
        val tracking = db.trackingDao()
        val plan = db.planDao()
        val settings = SettingsStore(ctx)
        return MorningBriefLogic.compose(
            BriefInput(
                today = today,
                planDays = plan.observeDays().first(),
                planExercises = plan.observeExercises().first(),
                entries = db.workoutDao().observeAll().first(),
                activities = tracking.observeActivities().first(),
                meals = tracking.observeMeals().first(),
                water = tracking.observeWater().first(),
                weights = tracking.observeBodyWeights().first(),
                goals = settings.goals.value,
                creatine = settings.reminders.value.creatine,
            )
        )
    }

    /**
     * Gosterir. Doner: gosterildi mi. Izin/kanal kapaliysa gosterilmez ve gun sahiplenilmez (izin gelince ayni gun denenebilir);
     * ayni gune ikinci kez gosterilmez; yazma/gosterim hatasinda gun birakilir.
     */
    suspend fun deliver(
        ctx: Context,
        today: LocalDate,
        store: TokenStore = PrefsBriefDayStore(ctx),
        canPost: (Context) -> Boolean = { ReminderNotifier.canNotify(it, ReminderNotifier.CH_BRIEF) },
    ): Boolean {
        ReminderNotifier.ensureChannels(ctx)
        if (!canPost(ctx)) return false
        val day = today.toEpochDay()
        if (!MorningBriefLogic.claim(store, day)) return false
        return try {
            val ok = ReminderNotifier.postBrief(ctx, content(ctx, today))
            if (!ok) MorningBriefLogic.release(store, day)
            ok
        } catch (e: Exception) {
            MorningBriefLogic.release(store, day)
            Log.w(TAG, "brifing hazirlanamadi", e)
            false
        }
    }
}
