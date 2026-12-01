package com.emir.gym.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.emir.gym.MainActivity
import com.emir.gym.R
import com.emir.gym.data.ReminderKind

/** Hatirlatma kanallari ve bildirimleri. Kilit ekraninda jenerik metin (VISIBILITY_PRIVATE + public surum). */
object ReminderNotifier {
    const val CH_WATER = "water_reminder"
    const val CH_WEEKLY = "weekly_report"
    const val CH_SLEEP = "sleep_reminder"
    const val ID_WATER = 4301
    const val ID_WEEKLY = 4302
    const val ID_SLEEP = 4303

    /** MainActivity'ye giden hedef: "nutrition" ya da "report". */
    const val EXTRA_NAV = "nav"
    const val NAV_NUTRITION = "nutrition"
    const val NAV_REPORT = "report"
    /** Widget: "day:<hafta gunu 1..7>" gun klasorunu acar. */
    const val NAV_DAY_PREFIX = "day:"

    private const val TAG = "ReminderNotifier"

    fun channelOf(kind: ReminderKind) = when (kind) {
        ReminderKind.WATER -> CH_WATER
        ReminderKind.WEEKLY -> CH_WEEKLY
        ReminderKind.SLEEP -> CH_SLEEP
    }

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        fun make(id: String, name: Int, desc: Int) {
            if (nm.getNotificationChannel(id) != null) return
            nm.createNotificationChannel(
                NotificationChannel(id, ctx.getString(name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = ctx.getString(desc)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
        }
        make(CH_WATER, R.string.rem_ch_water_name, R.string.rem_ch_water_desc)
        make(CH_WEEKLY, R.string.rem_ch_weekly_name, R.string.rem_ch_weekly_desc)
        make(CH_SLEEP, R.string.rem_ch_sleep_name, R.string.rem_ch_sleep_desc)
    }

    /** Uygulama bildirimi acik ve [channel] engellenmemis mi. */
    fun canNotify(ctx: Context, channel: String): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val ch = nm.getNotificationChannel(channel)
        return ch == null || ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun open(ctx: Context, code: Int, nav: String): PendingIntent = PendingIntent.getActivity(
        ctx, code,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_NAV, nav),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun base(ctx: Context, channel: String, title: String, text: String): NotificationCompat.Builder {
        val public = NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_rest).setContentTitle(title).build()
        return NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_rest)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(true)
    }

    private fun show(ctx: Context, id: Int, n: Notification, channel: String): Boolean = try {
        ensureChannels(ctx)
        if (!canNotify(ctx, channel)) false
        else { ctx.getSystemService(NotificationManager::class.java).notify(id, n); true }
    } catch (e: Exception) {
        Log.w(TAG, "bildirim gosterilemedi", e)
        false
    }

    /** Su hatirlatmasi: '+amount ml' ve '+250 ml' eylemleri. [token] bu bildirimin tekil kimligi (cift dokunus). */
    fun postWater(ctx: Context, loggedMl: Int, goalMl: Int, amountMl: Int, token: Long, suggested: Boolean = false): Boolean {
        val text = if (suggested) ctx.getString(R.string.rem_water_text_auto, amountMl, loggedMl, goalMl) else ctx.getString(R.string.rem_water_text, loggedMl, goalMl)
        val b = base(ctx, CH_WATER, ctx.getString(R.string.rem_water_title), text)
            .setContentIntent(open(ctx, 6200, NAV_NUTRITION))
            .setOnlyAlertOnce(true)
        val amounts = listOf(amountMl, if (amountMl == SECOND_AMOUNT) 250 else SECOND_AMOUNT)
        amounts.forEachIndexed { i, ml ->
            b.addAction(0, ctx.getString(R.string.rem_water_action, ml), WaterActionReceiver.pending(ctx, 6210 + i, ml, token))
        }
        return show(ctx, ID_WATER, b.build(), CH_WATER)
    }

    /** Eylemden sonra: 'Eklendi · X / Y ml'; eylemsiz, kisa sure sonra kendiliginden kalkar. */
    fun postWaterAdded(ctx: Context, loggedMl: Int, goalMl: Int, undoToken: Long? = null): Boolean {
        val b = base(ctx, CH_WATER, ctx.getString(R.string.rem_water_title), ctx.getString(R.string.rem_water_added, loggedMl, goalMl))
            .setContentIntent(open(ctx, 6200, NAV_NUTRITION))
            .setOnlyAlertOnce(true)
        // 'Geri al' varsa yaklasik 60 sn gorunur; yoksa eskisi gibi kisa sure.
        if (undoToken != null) {
            b.addAction(0, ctx.getString(R.string.rem_water_undo_action), WaterUndoReceiver.pending(ctx, undoToken))
            b.setTimeoutAfter(UNDO_TIMEOUT_MS)
        } else b.setTimeoutAfter(8_000)
        return show(ctx, ID_WATER, b.build(), CH_WATER)
    }

    /** 'Geri alindi · X / Y ml'; eylemsiz, kisa sure sonra kalkar. */
    fun postWaterUndone(ctx: Context, loggedMl: Int, goalMl: Int): Boolean {
        val n = base(ctx, CH_WATER, ctx.getString(R.string.rem_water_title), ctx.getString(R.string.rem_water_undone, loggedMl, goalMl))
            .setContentIntent(open(ctx, 6200, NAV_NUTRITION))
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(8_000)
            .build()
        return show(ctx, ID_WATER, n, CH_WATER)
    }

    const val UNDO_TIMEOUT_MS = 60_000L

    fun postWeekly(ctx: Context): Boolean {
        val n = base(ctx, CH_WEEKLY, ctx.getString(R.string.rem_weekly_title), ctx.getString(R.string.rem_weekly_text))
            .setContentIntent(open(ctx, 6201, NAV_REPORT)).build()
        return show(ctx, ID_WEEKLY, n, CH_WEEKLY)
    }

    fun postSleep(ctx: Context): Boolean {
        val n = base(ctx, CH_SLEEP, ctx.getString(R.string.rem_sleep_title), ctx.getString(R.string.rem_sleep_text))
            .setContentIntent(open(ctx, 6202, "")).build()
        return show(ctx, ID_SLEEP, n, CH_SLEEP)
    }

    const val SECOND_AMOUNT = 500
}
