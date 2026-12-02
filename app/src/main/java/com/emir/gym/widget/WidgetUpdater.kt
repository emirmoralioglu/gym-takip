package com.emir.gym.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.glance.appwidget.updateAll
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Widget'i yenilemenin tek kapisi: veri yazan yollar [requestUpdate] cagirir (kisa sure biriktirilir). */
object WidgetUpdater {
    private const val TAG = "WidgetUpdater"
    private const val COALESCE_MS = 250L
    private const val ALARM_CODE = 9100
    const val ACTION_REFRESH = "com.emir.gym.WIDGET_REFRESH"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Her yenileme istegiyle artar; acik widget oturumlari durumunu bundan yeniden yukler. */
    val ticks = MutableStateFlow(0)
    private val pending = AtomicBoolean(false)

    /** Arayuzu yavaslatmaz: arka planda, art arda cagrilari tek guncellemede birlestirir. */
    fun requestUpdate(context: Context) {
        val app = context.applicationContext
        if (!pending.compareAndSet(false, true)) return
        scope.launch {
            delay(COALESCE_MS)
            pending.set(false)
            updateNow(app)
        }
    }

    /** Yerlestirilmis tum widget'lari hemen yeniler; hata yutulur ama gunluge yazilir. */
    suspend fun updateNow(context: Context) {
        try {
            ticks.update { it + 1 } // acik Glance oturumlari bu sayactan yeniden okur
            GymWidget().updateAll(context.applicationContext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "widget guncellenemedi", e)
        }
        // Kalici su takibi bildirimi (aciksa) ayni tetikleyicilerle tazelenir; widget hatasindan bagimsiz.
        com.emir.gym.reminder.WaterTracker.refresh(context.applicationContext)
    }

    /** Sonraki otomatik yenileme: yerel gece yarisi, sayac calisiyorsa bitisi (hangisi once). Tek alarm. */
    fun scheduleNext(context: Context, restEndAtMs: Long?, nowMs: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val at = nextRefreshAt(nowMs, restEndAtMs, ZoneId.systemDefault())
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC, at, pendingIntent(app))
        } catch (e: SecurityException) {
            Log.w(TAG, "alarm kurulamadi", e)
        }
    }

    fun cancelAlarm(context: Context) {
        val app = context.applicationContext
        app.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(app))
    }

    /** Saf: gece yarisindan 5 sn sonra ya da (varsa, daha erkense) sayac bitisinden 1 sn sonra. */
    fun nextRefreshAt(nowMs: Long, restEndAtMs: Long?, zone: ZoneId): Long {
        val midnight = LocalDate.ofInstant(java.time.Instant.ofEpochMilli(nowMs), zone)
            .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 5_000L
        val rest = restEndAtMs?.takeIf { it > nowMs }?.plus(1_000L)
        return if (rest != null) minOf(midnight, rest) else midnight
    }

    private fun pendingIntent(app: Context): PendingIntent =
        PendingIntent.getBroadcast(
            app, ALARM_CODE,
            Intent(app, GymWidgetReceiver::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
