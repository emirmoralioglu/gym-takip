package com.emir.gym.workout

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
import com.emir.gym.data.AppDatabase
import com.emir.gym.data.PlanLogic
import com.emir.gym.reminder.ReminderNotifier
import com.emir.gym.rest.PrefsEndStore
import com.emir.gym.ui.FolderLogic
import com.emir.gym.widget.WidgetUpdater
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Antrenman modu bildirimi: kanal, icerik ve eylemler. Durum her guncellemede DB'den hesaplanir. */
object WorkoutModeNotifier {
    const val CHANNEL_ID = "workout_mode"
    const val NOTIF_ID = 4401
    private const val TAG = "WorkoutModeNotifier"

    /** Oturum durumu + bildirim + DB okuma/yazma tek seferde sirayla calissin (cift dokunus yarisi). */
    val lock = Mutex()
    private val scope = CoroutineScope(Dispatchers.IO)

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        // Sessiz ve titresimsiz; kilit ekrani gorunurlugu bildirim bazinda (ayara gore) belirlenir.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, ctx.getString(R.string.workout_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.workout_channel_desc)
                enableVibration(false)
                setSound(null, null)
                setShowBadge(false)
            }
        )
    }

    fun canNotify(ctx: Context): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val ch = nm.getNotificationChannel(CHANNEL_ID)
        return ch == null || ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun cancel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    private fun openApp(ctx: Context, code: Int, weekday: Int): PendingIntent = PendingIntent.getActivity(
        ctx, code,
        Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(ReminderNotifier.EXTRA_NAV, ReminderNotifier.NAV_DAY_PREFIX + weekday),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(ctx: Context, code: Int, act: String, seq: Long): PendingIntent = PendingIntent.getBroadcast(
        ctx, code,
        Intent(ctx, WorkoutActionReceiver::class.java).setAction(act).putExtra(WorkoutActionReceiver.EXTRA_SEQ, seq),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun label(ctx: Context, k: WorkoutModeCore.ActionKind) = ctx.getString(
        when (k) {
            WorkoutModeCore.ActionKind.SET_DONE -> R.string.workout_action_set_done
            WorkoutModeCore.ActionKind.SKIP -> R.string.workout_action_skip
            WorkoutModeCore.ActionKind.ADD30 -> R.string.workout_action_add30
            WorkoutModeCore.ActionKind.FINISH -> R.string.workout_action_finish
            WorkoutModeCore.ActionKind.OPEN_APP -> R.string.workout_action_open
        }
    )

    private fun kgReps(ctx: Context, r: WorkoutModeCore.Ready): String =
        r.kg?.let { ctx.getString(R.string.workout_kg_reps, FolderLogic.kgText(it), r.reps) } ?: ctx.getString(R.string.workout_kg_unknown)

    /** Bildirimi olusturur (saf Android; kararlar WorkoutModeCore'da). */
    fun build(
        ctx: Context, state: SessionState, next: WorkoutModeCore.Next, restEndMs: Long?, note: String?, showOnLock: Boolean,
    ): Notification {
        val resting = restEndMs != null
        val generic = ctx.getString(R.string.workout_generic_title)
        val title: String
        var text: String
        when (next) {
            is WorkoutModeCore.Next.Pending -> {
                val r = next.ready
                val name = com.emir.gym.data.ExerciseCatalog.displayName(r.exercise.name)
                if (resting) {
                    title = ctx.getString(R.string.workout_rest_title)
                    text = ctx.getString(R.string.workout_rest_next, name, r.setNumber, r.totalSets, kgReps(ctx, r))
                } else {
                    title = ctx.getString(R.string.workout_set_title, name, r.setNumber, r.totalSets)
                    text = kgReps(ctx, r)
                }
            }
            WorkoutModeCore.Next.AllDone -> { title = ctx.getString(R.string.workout_all_done_title); text = ctx.getString(R.string.workout_all_done_text) }
            WorkoutModeCore.Next.NoWorkout -> { title = generic; text = ctx.getString(R.string.workout_no_moves) }
        }
        if (note != null) text = "$text · $note"

        val b = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rest)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp(ctx, 6300, state.weekday))
        if (restEndMs != null) {
            b.setShowWhen(true).setWhen(restEndMs).setUsesChronometer(true).setChronometerCountDown(true)
        } else b.setShowWhen(false)

        if (showOnLock) {
            b.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        } else {
            // Kilit ekraninda jenerik surum (hareket adi ve eylem yok); kilit acikken tam bildirim.
            val pub = NotificationCompat.Builder(ctx, CHANNEL_ID).setSmallIcon(R.drawable.ic_stat_rest).setContentTitle(generic).build()
            b.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(pub)
        }
        WorkoutModeCore.actions(next, resting).forEachIndexed { i, k ->
            val pi = when (k) {
                WorkoutModeCore.ActionKind.SET_DONE -> action(ctx, 6310, WorkoutActionReceiver.ACTION_SET_DONE, state.seq)
                WorkoutModeCore.ActionKind.SKIP -> action(ctx, 6311, WorkoutActionReceiver.ACTION_SKIP, state.seq)
                WorkoutModeCore.ActionKind.ADD30 -> action(ctx, 6312, WorkoutActionReceiver.ACTION_ADD30, state.seq)
                WorkoutModeCore.ActionKind.FINISH -> action(ctx, 6313, WorkoutActionReceiver.ACTION_FINISH, state.seq)
                // Uygulamayi acmak etkinlik niyetiyle yapilir (alicidan etkinlik baslatmak arka planda engellidir).
                WorkoutModeCore.ActionKind.OPEN_APP -> openApp(ctx, 6314 + i, state.weekday)
            }
            b.addAction(0, label(ctx, k), pi)
        }
        return b.build()
    }

    /**
     * Oturum varsa DB'den siradaki seti hesaplar ve bildirimi gunceller; oturum yoksa bildirimi kaldirir.
     * [bumpOnChange]: icerik degistiyse seq artar (uygulamadan yazilan set, eski bildirim eylemini gecersiz kilar).
     * Cagiran [lock]'u tutuyorsa bu fonksiyon kilit almaz (refreshLocked).
     */
    suspend fun refresh(ctx: Context, bumpOnChange: Boolean = false, nowMs: Long = System.currentTimeMillis(), today: Long = LocalDate.now().toEpochDay()) {
        lock.withLock { refreshLocked(ctx, bumpOnChange, nowMs, today) }
    }

    suspend fun refreshLocked(ctx: Context, bumpOnChange: Boolean, nowMs: Long, today: Long) {
        val app = ctx.applicationContext
        val session = WorkoutSession(app)
        var state = session.load()
        if (!state.active) { cancel(app); return }
        if (WorkoutModeCore.shouldAutoEnd(state, nowMs, today)) {
            session.end(); cancel(app); WidgetUpdater.requestUpdate(app); return
        }
        val db = AppDatabase.get(app)
        val entries = db.workoutDao().observeAll().first()
        val plan = PlanLogic.planOf(state.weekday, db.planDao().observeDays().first(), db.planDao().observeExercises().first())
        val next = WorkoutModeCore.next(plan?.exercises.orEmpty(), entries, state.epochDay, state.skipped)
        val restEnd = PrefsEndStore(app).get()?.takeIf { it > nowMs }
        val key = WorkoutModeCore.contentKey(next, restEnd != null)
        if (bumpOnChange && session.lastKey != null && session.lastKey != key) {
            state = state.copy(seq = state.seq + 1, lastEventMs = nowMs)
            session.save(state)
        }
        session.lastKey = key
        post(app, state, next, restEnd, session.noteFor(key), session.showOnLock)
    }

    private fun post(ctx: Context, state: SessionState, next: WorkoutModeCore.Next, restEndMs: Long?, note: String?, showOnLock: Boolean) {
        try {
            ensureChannel(ctx)
            if (!canNotify(ctx)) return
            ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(ctx, state, next, restEndMs, note, showOnLock))
        } catch (e: Exception) {
            Log.w(TAG, "antrenman bildirimi gosterilemedi", e)
        }
    }

    /** Arka planda yenile (ViewModel/alarm yollari); [pending] varsa bitince sonlandirilir. */
    fun refreshAsync(ctx: Context, pending: BroadcastReceiver.PendingResult? = null, bumpOnChange: Boolean = false) {
        val app = ctx.applicationContext
        scope.launch {
            try { refresh(app, bumpOnChange) } catch (e: Exception) { Log.w(TAG, "antrenman bildirimi yenilenemedi", e) } finally { pending?.finish() }
        }
    }
}
