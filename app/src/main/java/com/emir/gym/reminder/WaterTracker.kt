package com.emir.gym.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.emir.gym.MainActivity
import com.emir.gym.R
import com.emir.gym.rest.PrefsEndStore
import com.emir.gym.widget.WidgetClicks
import com.emir.gym.widget.WidgetUpdater
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Kalici su takibi bildirimi (isteğe bagli, varsayilan kapali). Ayar SharedPreferences'ta (sema degismez).
 * Yenileme tek noktadan: [WidgetUpdater.updateNow] her su degisiminde/gece yarisinda/uygulama acilisinda bunu cagirir.
 * Eylemler mevcut su yollarini kullanir (ActionDedup, WaterUndo); kilidi actirmaz.
 */
object WaterTracker {
    const val CHANNEL_ID = "water_tracker"
    const val NOTIF_ID = 4310
    private const val TAG = "WaterTracker"
    private const val PREFS = "water_tracker"
    private const val K_ENABLED = "enabled"
    private val scope = CoroutineScope(Dispatchers.IO)

    fun isEnabled(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_ENABLED, false)

    /** Anahtar: kapatilinca bildirim kalkar, acilinca gosterilir. */
    fun setEnabled(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_ENABLED, on).commit()
        if (!on) cancel(app)
        refreshAsync(app)
    }

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, ctx.getString(R.string.wt_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.wt_channel_desc)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableVibration(false)
                setSound(null, null)
                setShowBadge(false)
            }
        )
    }

    fun cancel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    private fun canNotify(ctx: Context): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val ch = nm.getNotificationChannel(CHANNEL_ID)
        return ch == null || ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun build(ctx: Context, loggedMl: Int, goalMl: Int): Notification {
        val d = WaterTrackerLogic.display(loggedMl, goalMl)
        val open = PendingIntent.getActivity(
            ctx, 6320,
            Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(ReminderNotifier.EXTRA_NAV, ReminderNotifier.NAV_NUTRITION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rest)
            .setContentTitle(ctx.getString(R.string.wt_title, d.loggedMl, d.goalMl))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC) // yalniz su sayilari
            .setContentIntent(open)
        if (d.progressMax > 0) b.setProgress(d.progressMax, d.progress, false)
        WaterTrackerLogic.AMOUNTS.sorted().forEachIndexed { i, ml ->
            b.addAction(0, ctx.getString(R.string.wt_add, ml), WaterTrackerReceiver.pending(ctx, 6321 + i, WaterTrackerReceiver.ACTION_ADD, ml))
        }
        b.addAction(0, ctx.getString(R.string.wt_undo), WaterTrackerReceiver.pending(ctx, 6323, WaterTrackerReceiver.ACTION_UNDO, 0))
        return b.build()
    }

    /** Ayar aciksa guncel su ile gosterir (kapaliysa kaldirir). Hata yutulmaz: gunluge yazilir. */
    suspend fun refresh(ctx: Context, today: LocalDate = LocalDate.now()) {
        val app = ctx.applicationContext
        if (!isEnabled(app)) { cancel(app); return }
        try {
            ensureChannel(app)
            if (!canNotify(app)) return
            val st = WaterState.load(app, today)
            app.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(app, st.loggedMl, st.goalMl))
            // Gece yarisi gun degisimi: widget olmasa da mevcut tek alarm kurulur.
            WidgetUpdater.scheduleNext(app, PrefsEndStore(app).get())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "su takibi bildirimi gosterilemedi", e)
        }
    }

    fun refreshAsync(ctx: Context, pending: BroadcastReceiver.PendingResult? = null) {
        val app = ctx.applicationContext
        scope.launch { try { refresh(app) } finally { pending?.finish() } }
    }
}

/** Kalici su takibi bildirimindeki +250 / +500 / Geri al dugmeleri (exported=false). */
class WaterTrackerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val act = intent.action ?: return
        if (act != ACTION_ADD && act != ACTION_UNDO) return
        val ml = intent.getIntExtra(EXTRA_ML, 0)
        val app = context.applicationContext
        val pr = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                if (act == ACTION_ADD) {
                    // Cift dokunus korumasi + ActionDedup (belirtec = dokunus zamani) widget ile ayni yoldan.
                    if (WaterTrackerLogic.amountAllowed(ml) && WidgetClicks.accept(app, now, KEY_ADD)) {
                        WaterActionReceiver.handle(app, ml, now, notify = false)
                    }
                } else if (WidgetClicks.accept(app, now, KEY_UNDO)) {
                    WaterUndo.undoLastOfDay(app)
                }
                WaterTracker.refresh(app)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("WaterTracker", "su takibi eylemi islenemedi", e)
            } finally { pr?.finish() }
        }
    }

    companion object {
        const val ACTION_ADD = "com.emir.gym.WATER_TRACKER_ADD"
        const val ACTION_UNDO = "com.emir.gym.WATER_TRACKER_UNDO"
        const val EXTRA_ML = "ml"
        private const val KEY_ADD = "tracker_add"
        private const val KEY_UNDO = "tracker_undo"

        fun pending(ctx: Context, code: Int, action: String, ml: Int): PendingIntent = PendingIntent.getBroadcast(
            ctx, code,
            Intent(ctx, WaterTrackerReceiver::class.java).setAction(action).putExtra(EXTRA_ML, ml),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
