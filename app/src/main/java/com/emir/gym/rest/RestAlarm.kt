package com.emir.gym.rest

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.emir.gym.MainActivity
import com.emir.gym.R
import com.emir.gym.data.RestTimer

/** Uygulamanin ekranda gorunup gorunmedigi (MainActivity onStart/onStop). */
object AppForeground {
    @Volatile var visible: Boolean = false
}

/** Dinlenme bitisi icin AlarmManager alarmi: kur / iptal. Karar RestAlarmLogic'te. */
object RestAlarm {
    const val PREFS = "rest_timer"
    const val KEY_END = "end_at"
    const val ACTION = "com.emir.gym.REST_DONE"
    const val EXTRA_END = "end_at"
    private const val TAG = "RestAlarm"

    private fun pending(ctx: Context, end: Long): PendingIntent {
        val i = Intent(ctx, RestAlarmReceiver::class.java).setAction(ACTION).putExtra(EXTRA_END, end)
        return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun canExact(ctx: Context): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    /** Calisan sayacin bitisi ([endAtMs]) ya da null (iptal/duraklat) icin alarmi esitler. */
    fun sync(ctx: Context, endAtMs: Long?) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        try {
            when (val plan = RestAlarmLogic.nextAlarmPlan(endAtMs, System.currentTimeMillis(), canExact(ctx))) {
                is AlarmPlan.Schedule -> {
                    val pi = pending(ctx, plan.triggerAtMs)
                    try {
                        if (plan.exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.triggerAtMs, pi)
                        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.triggerAtMs, pi)
                    } catch (e: SecurityException) {
                        // Tam zamanli alarm izni sonradan alindiysa en iyi cabaya dus.
                        Log.w(TAG, "exact alarm reddedildi, en iyi caba", e)
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.triggerAtMs, pi)
                    }
                }
                AlarmPlan.Cancel -> pending(ctx, endAtMs ?: 0L).let { am.cancel(it); it.cancel() }
            }
        } catch (e: Exception) {
            // Alarm kurulamazsa sayac uygulama acikken yine calisir; hata gunluge yazilir.
            Log.w(TAG, "alarm esitlenemedi", e)
        }
    }

    /** Bitisi sahiplenir (bkz. RestAlarmLogic.claim). */
    fun claim(ctx: Context, endAtMs: Long): Boolean = RestAlarmLogic.claim(PrefsEndStore(ctx), endAtMs)
}

/** Kayitli bitis zamani SharedPreferences'ta. */
class PrefsEndStore(ctx: Context) : EndStore {
    private val p = ctx.getSharedPreferences(RestAlarm.PREFS, Context.MODE_PRIVATE)
    override fun get(): Long? = if (p.contains(RestAlarm.KEY_END)) p.getLong(RestAlarm.KEY_END, 0L) else null
    override fun put(ms: Long) { p.edit().putLong(RestAlarm.KEY_END, ms).apply() }
    override fun clear() { p.edit().remove(RestAlarm.KEY_END).commit() }
}

/** AlarmManager tabanli zamanlayici. */
class SystemAlarmScheduler(private val ctx: Context) : AlarmScheduler {
    override fun sync(endAtMs: Long?) = RestAlarm.sync(ctx, endAtMs)
}

/** Alarm gelince (uygulama kapali olsa da) dinlenme bitisini bildirir. */
class RestAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RestAlarm.ACTION) return
        val end = intent.getLongExtra(RestAlarm.EXTRA_END, 0L)
        if (end <= 0L || !RestAlarm.claim(context, end)) return
        RestNotifier.fire(context)
        // Antrenman modu aciksa bildirim 'Set N' durumuna gecer (eklemeli; oturum yoksa bildirim zaten kaldirilmis olur).
        com.emir.gym.workout.WorkoutModeNotifier.refreshAsync(context.applicationContext, goAsync())
    }
}

/** Bildirim kanali, bildirim ve titresim. */
object RestNotifier {
    const val CHANNEL_ID = "rest_timer"
    const val NOTIF_ID = 4201
    private const val KEY_ASKED = "notif_asked"
    private val PATTERN = longArrayOf(0, 400, 200, 400, 200, 600)

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(CHANNEL_ID, ctx.getString(R.string.fix_notif_channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
            description = ctx.getString(R.string.fix_notif_channel_desc)
            enableVibration(true)
            vibrationPattern = PATTERN
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ch)
    }

    /** Bildirim gosterilebilir mi: uygulama bildirimi + izin (API 33+) + kanal engellenmemis. */
    fun canNotify(ctx: Context): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val ch = nm.getNotificationChannel(CHANNEL_ID)
        return ch == null || ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun wasAsked(ctx: Context): Boolean = ctx.getSharedPreferences(RestAlarm.PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false)
    fun markAsked(ctx: Context) { ctx.getSharedPreferences(RestAlarm.PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ASKED, true).apply() }

    /** Uygulamanin bildirim ayar sayfasi. */
    fun settingsIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun cancelNotification(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    /**
     * Dinlenme bitti. Uygulama ekrandaysa yalnizca titresim (bildirim yok). Degilse bildirim gosterilir ve
     * kanal titresimi sistemce calar; bildirim gosterilemiyorsa (izin yok/engelli) Vibrator ile alarm
     * kullanimli titresim yapilir. Boylece her durumda tek titresim olur.
     */
    fun fire(ctx: Context) {
        RestAlarmLogic.deliver(
            foreground = AppForeground.visible,
            post = { post(ctx) },
            vibrate = { RestTimer.vibrate(ctx) },
            vibrateAlarm = { RestTimer.vibrateAsAlarm(ctx) },
        )
    }

    private fun post(ctx: Context): Boolean {
        return try {
            ensureChannel(ctx)
            if (!canNotify(ctx)) return false
            val open = PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_rest)
                .setContentTitle(ctx.getString(R.string.fix_notif_title))
                .setContentText(ctx.getString(R.string.fix_notif_text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
            true
        } catch (e: Exception) {
            Log.w("RestNotifier", "bildirim gosterilemedi", e)
            false
        }
    }
}
