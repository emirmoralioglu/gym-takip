package com.emir.gym.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.emir.gym.data.ReminderKind
import com.emir.gym.data.ReminderPlan
import com.emir.gym.data.SettingsStore
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Su / haftalik ozet / uyku hatirlatmalari icin AlarmManager zinciri. Tam zamanli alarm gerekmez
 * (setAndAllowWhileIdle): sistem biraz geciktirebilir. Karar [ReminderPlan]'da (saf).
 * Uygulama acilisinda, ayar degisince ve BOOT_COMPLETED'ta yeniden kurulur; alarm gelince bir sonraki kurulur.
 */
object ReminderScheduler {
    const val ACTION = "com.emir.gym.REMINDER"
    const val EXTRA_KIND = "kind"
    private const val TAG = "ReminderScheduler"

    private fun pending(ctx: Context, kind: ReminderKind): PendingIntent {
        val i = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION).putExtra(EXTRA_KIND, kind.name)
        return PendingIntent.getBroadcast(ctx, 6100 + kind.ordinal, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun rescheduleAll(ctx: Context) {
        ReminderKind.entries.forEach { reschedule(ctx, it) }
    }

    /** Ayara gore [kind] alarmini kurar ya da (kapaliysa) iptal eder. Doner: kurulan an ya da null. */
    fun reschedule(ctx: Context, kind: ReminderKind, now: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return null
        return try {
            val settings = SettingsStore(ctx).reminders.value
            val at = ReminderPlan.next(kind, settings, now)
            val pi = pending(ctx, kind)
            if (at == null) {
                am.cancel(pi)
                null
            } else {
                val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
                at
            }
        } catch (e: Exception) {
            // Alarm kurulamazsa hatirlatma gelmez; hata gunluge yazilir (kullaniciya sessiz basari gosterilmez: ayar yine kayitli).
            Log.w(TAG, "hatirlatma alarmi kurulamadi: $kind", e)
            null
        }
    }
}
