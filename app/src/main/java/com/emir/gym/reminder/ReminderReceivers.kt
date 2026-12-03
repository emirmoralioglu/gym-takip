package com.emir.gym.reminder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.emir.gym.data.ActionDedup
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.ReminderKind
import com.emir.gym.data.ReminderLogic
import com.emir.gym.data.SettingsStore
import com.emir.gym.data.TokenStore
import com.emir.gym.data.WaterDecision
import com.emir.gym.data.WaterLog
import com.emir.gym.ui.UndoToken
import com.emir.gym.widget.WidgetUpdater
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "ReminderReceivers"

/** Arka planda calisir ve receiver'i bitirir (goAsync; dogrudan cagrida null olabilir). */
private fun BroadcastReceiver.async(block: suspend () -> Unit) {
    val pr = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
        try { block() } catch (e: Exception) { Log.w(TAG, "hatirlatma islenemedi", e) } finally { pr?.finish() }
    }
}

/** Alarm gelince: once bir sonrakini kurar (zincir kopmasin), sonra bildirimi gosterir. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderScheduler.ACTION) return
        val kind = ReminderKind.entries.firstOrNull { it.name == intent.getStringExtra(ReminderScheduler.EXTRA_KIND) } ?: return
        val app = context.applicationContext
        async {
            ReminderScheduler.reschedule(app, kind)
            deliver(app, kind, LocalDateTime.now())
        }
    }

    companion object {
        /** Bildirimi (gerekirse akilli atlamayla) gosterir. Doner: gosterildi mi. */
        suspend fun deliver(ctx: Context, kind: ReminderKind, now: LocalDateTime): Boolean {
            val s = SettingsStore(ctx).reminders.value
            return when (kind) {
                ReminderKind.WATER -> {
                    if (!s.waterEnabled) return false
                    val st = WaterState.load(ctx, now.toLocalDate())
                    val d = ReminderLogic.waterDecision(now.hour * 60 + now.minute, s, st.loggedMl, st.goalMl)
                    if (d != WaterDecision.SHOW) false
                    else {
                        // Otomatik: kalan ihtiyac 0 ise gosterilmez; hedef gun icinde artarsa sonraki hatirlatmalar uyum saglar.
                        val amount = if (s.waterAuto) ReminderLogic.suggestedAmount(now.hour * 60 + now.minute, s, st.loggedMl, st.goalMl) else s.waterAmountMl
                        amount != null && ReminderNotifier.postWater(ctx, st.loggedMl, st.goalMl, amount, System.currentTimeMillis(), suggested = s.waterAuto)
                    }
                }
                ReminderKind.WEEKLY -> s.weeklyEnabled && ReminderNotifier.postWeekly(ctx)
                ReminderKind.SLEEP -> s.sleepEnabled && ReminderNotifier.postSleep(ctx)
                ReminderKind.MORNING_BRIEF -> s.briefEnabled && MorningBriefDelivery.deliver(ctx, now.toLocalDate())
            }
        }
    }
}

/** Acilistan sonra alarmlari yeniden kurar. */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        ReminderScheduler.rescheduleAll(context.applicationContext)
        // Yeniden acilista kalici bildirimler silinir; su takibi (aciksa) yeniden gosterilir.
        WaterTracker.refreshAsync(context.applicationContext)
    }
}

/** Bugunun kayitli suyu ve hedefi (Room'dan tek okuma). */
data class WaterState(val loggedMl: Int, val goalMl: Int) {
    companion object {
        suspend fun load(ctx: Context, today: LocalDate): WaterState {
            val dao = AppDatabase.get(ctx).trackingDao()
            val day = today.toEpochDay()
            val logged = dao.observeWater().first().filter { it.epochDay == day }.sumOf { it.ml }
            val acts = dao.observeActivities().first()
            val settings = SettingsStore(ctx)
            val goal = WaterTrackerLogic.goalFor(settings.goals.value.waterMl, settings.reminders.value.creatine, day, acts)
            return WaterState(logged, goal)
        }
    }
}

class PrefsTokenStore(ctx: Context) : TokenStore {
    private val p = ctx.getSharedPreferences("water_actions", Context.MODE_PRIVATE)
    override fun last(): Long? = if (p.contains("last")) p.getLong("last", 0L) else null
    override fun put(token: Long) { p.edit().putLong("last", token).commit() }
    override fun clear() { p.edit().remove("last").commit() }
}

/** Bildirimdeki '+N ml' dugmesi: water_logs'a tek kayit ekler (ayni bildirimin eylemi iki kez islenmez). */
class WaterActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ADD) return
        val ml = intent.getIntExtra(EXTRA_ML, 0)
        val token = intent.getLongExtra(EXTRA_TOKEN, 0L)
        val app = context.applicationContext
        async { handle(app, ml, token) }
    }

    companion object {
        const val ACTION_ADD = "com.emir.gym.WATER_ADD"
        const val EXTRA_ML = "ml"
        const val EXTRA_TOKEN = "token"
        const val MAX_ML = 2000

        fun pending(ctx: Context, code: Int, ml: Int, token: Long): PendingIntent {
            val i = Intent(ctx, WaterActionReceiver::class.java).setAction(ACTION_ADD).putExtra(EXTRA_ML, ml).putExtra(EXTRA_TOKEN, token)
            return PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /**
         * Kaydi ekler ve bildirimi gunceller. Doner: eklendi mi (false: gecersiz miktar, tekrar ya da yazma hatasi).
         * Basarida widget da yenilenir. Yazma hatasinda belirtec birakilir (yeniden denenebilir) ve bildirim 'Eklendi' DEMEZ.
         */
        suspend fun handle(ctx: Context, ml: Int, token: Long, today: LocalDate = LocalDate.now(), notify: Boolean = true): Boolean {
            if (ml !in 1..MAX_ML || token == 0L) return false
            val store = PrefsTokenStore(ctx)
            if (!ActionDedup.claim(store, token)) return false
            try {
                val id = AppDatabase.get(ctx).trackingDao().upsertWater(WaterLog(epochDay = today.toEpochDay(), ml = ml))
                // Bildirimden eklenen kaydin id'si, 'Geri al' icin belirtecle saklanir.
                if (notify) PrefsUndoStore(ctx).set(UndoToken(token, id))
            } catch (e: Exception) {
                ActionDedup.release(store, token)
                Log.w(TAG, "su kaydi yazilamadi", e)
                return false
            }
            val st = WaterState.load(ctx, today)
            if (notify) ReminderNotifier.postWaterAdded(ctx, st.loggedMl, st.goalMl, undoToken = token)
            WidgetUpdater.requestUpdate(ctx)
            return true
        }
    }
}
